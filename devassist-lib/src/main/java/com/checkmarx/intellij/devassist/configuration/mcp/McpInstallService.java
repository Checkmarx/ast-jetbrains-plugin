package com.checkmarx.intellij.devassist.configuration.mcp;

import com.checkmarx.intellij.common.commands.TenantSetting;
import com.checkmarx.intellij.common.settings.GlobalSettingsSensitiveState;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.devassist.aiagents.AiAgent;
import com.checkmarx.intellij.devassist.aiagents.McpHandoff;
import com.checkmarx.intellij.devassist.aiagents.McpInstallRequest;
import com.checkmarx.intellij.devassist.aiagents.McpPendingCleanup;
import com.checkmarx.intellij.devassist.aiagents.McpSettingsSnapshot;
import com.checkmarx.intellij.devassist.aiagents.McpSwitchResult;
import com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome;
import com.intellij.openapi.diagnostic.ControlFlowException;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.StartupActivity;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/**
 * Centralized asynchronous MCP installation logic and IDE startup auto-install activity.
 * <p>
 * Acts both as a service utility (static installSilentlyAsync) and as a post-startup activity when
 * registered in plugin.xml. On startup it auto-installs MCP configuration if:
 * <ul>
 *   <li>User is authenticated</li>
 *   <li>AI MCP server flag is enabled (TenantSetting.isAiMcpServerEnabled(state, sensitiveState))</li>
 *   <li>A credential token/API key is available</li>
 * </ul>
 * If any condition fails the auto-install silently skips (debug logged).
 * <p>
 * Installs and removals for an agent are ordered: only the most recently scheduled one writes.
 */
public final class McpInstallService implements StartupActivity.DumbAware {

    private static final Logger LOG = Logger.getInstance(McpInstallService.class);

    private McpInstallService() {
        // utility + startup activity
    }

    /**
     * Post-startup hook invoked by IntelliJ Platform. Performs conditional auto-install.
     */
    @Override
    public void runActivity(@NotNull Project project) {
        // Bound to the login session it starts in: a logout or new sign-in while this runs makes it a no-op
        long session = AiAgent.currentMcpSession();
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        GlobalSettingsSensitiveState sensitive = GlobalSettingsSensitiveState.getInstance();

        if (!state.isAuthenticated()) {
            LOG.debug("MCP auto-install skipped: user not authenticated.");
            return;
        }

        boolean aiMcpEnabled;
        try {
            aiMcpEnabled = TenantSetting.isAiMcpServerEnabled(state, sensitive);
        } catch (Exception e) {
            LOG.warn("Failed to check AI MCP server status; skipping MCP auto-install.", e);
            return;
        }

        if (!aiMcpEnabled) {
            LOG.debug("AI MCP server disabled; skipping MCP auto-install.");
            return;
        }

        startupInstall(session, state, sensitive, AppExecutorUtil.getAppExecutorService(), project);
    }

    /** Schedules only while {@code session} is current, so it can't recreate an entry after logout. */
    static @Nullable CompletableFuture<McpSwitchResult> startupInstall(long session, @NotNull GlobalSettingsState state,
                                                                       @NotNull GlobalSettingsSensitiveState sensitive,
                                                                       @NotNull Executor executor) {
        return startupInstall(session, state, sensitive, executor, null);
    }

    private static @Nullable CompletableFuture<McpSwitchResult> startupInstall(long session, @NotNull GlobalSettingsState state,
                                                                               @NotNull GlobalSettingsSensitiveState sensitive,
                                                                               @NotNull Executor executor,
                                                                               @Nullable Project project) {
        String token = state.isApiKeyEnabled()
                ? sensitive.getApiKey()
                : sensitive.getRefreshToken();

        if (token == null || token.isBlank()) {
            LOG.debug("MCP auto-install skipped: no credential token available.");
            return null;
        }

        McpSettingsSnapshot snapshot = McpSettingsSnapshot.capture(state);
        if (isMissing(snapshot.getAgent(), project)) {
            // Also keeps a pending switch's cleanup, so the previous assistant's working entry stays
            LOG.debug("MCP auto-install skipped: the selected AI assistant's plugin is not installed.");
            return null;
        }
        McpSettingsInjector.migrateLegacyServerNames();
        McpHandoff handoff = newConfiguredHandoff(token, state, session, snapshot);
        if (handoff == null) {
            LOG.debug("MCP auto-install skipped: the login session changed while it was starting.");
            return null;
        }
        return runHandoffAsync(handoff, state, executor)
                .whenComplete((result, error) -> {
                    Throwable failure = error != null ? error : result.getInstallError();
                    if (failure != null) {
                        LOG.warn("MCP auto-install failed: " + failure.getMessage());
                    }
                });
    }

    /** True only if the agent's plugin is known to be missing; if that can't be checked, startup goes ahead. */
    private static boolean isMissing(@NotNull AiAgent agent, @Nullable Project project) {
        try {
            return !agent.chatIntegration().isAvailable(project);
        } catch (RuntimeException e) {
            if (e instanceof ControlFlowException) {
                throw e;
            }
            LOG.debug("Could not check whether " + agent.getAgentName() + " is installed; installing MCP anyway", e);
            return false;
        }
    }

    /** Also removes the entry an unfinished agent switch left behind, so a retried install finishes it. */
    public static McpHandoff newHandoff(@NotNull McpInstallRequest install, @NotNull GlobalSettingsState state) {
        return McpHandoff.withPendingCleanup(install, McpPendingCleanup.current(state));
    }

    /**
     * Both request ids are reserved together under the session guard, so a logout can't land between
     * them. Returns null if the session has ended.
     */
    public static @Nullable McpHandoff newConfiguredHandoff(@NotNull String credential,
                                                            @NotNull GlobalSettingsState state, long session) {
        return newConfiguredHandoff(credential, state, session, McpSettingsSnapshot.capture(state));
    }

    /**
     * Builds the handoff for the saved assistant and mode and runs it on {@code executor}, since
     * building it may read Copilot's config. Its place in the request order and the settings it
     * applies to are taken now, when the user acts: it resolves to null, writing nothing, if the
     * session ended, the settings changed, or a newer request (e.g. Install MCP) was made meanwhile.
     */
    public static CompletableFuture<McpSwitchResult> configuredHandoffAsync(@NotNull String credential,
                                                                            @NotNull GlobalSettingsState state,
                                                                            long session, @NotNull Executor executor) {
        McpSettingsSnapshot snapshot = McpSettingsSnapshot.capture(state);
        Map<AiAgent, Long> ticket = AiAgent.mcpRequestTicket();
        return CompletableFuture.supplyAsync(() -> {
            McpHandoff handoff = newConfiguredHandoff(credential, state, session, snapshot, ticket);
            return handoff == null ? null : finishHandoff(state, handoff, handoff.run());
        }, executor);
    }

    public static CompletableFuture<McpSwitchResult> configuredHandoffAsync(@NotNull String credential,
                                                                            @NotNull GlobalSettingsState state,
                                                                            long session) {
        return configuredHandoffAsync(credential, state, session, AppExecutorUtil.getAppExecutorService());
    }

    private static @Nullable McpHandoff newConfiguredHandoff(@NotNull String credential, @NotNull GlobalSettingsState state,
                                                             long session, @NotNull McpSettingsSnapshot snapshot) {
        return newConfiguredHandoff(credential, state, session, snapshot, null);
    }

    private static @Nullable McpHandoff newConfiguredHandoff(@NotNull String credential, @NotNull GlobalSettingsState state,
                                                             long session, @NotNull McpSettingsSnapshot snapshot,
                                                             @Nullable Map<AiAgent, Long> ticket) {
        // File I/O outside the lock; don't save the mode yet - stale work must leave settings alone
        McpAuthMode mode;
        McpAuthMode modeToSave = null;
        if (snapshot.hasSavedAuthMode()) {
            mode = McpAuthMode.fromSettingsValue(snapshot.getSavedAuthMode());
        } else {
            UnsetModeDecision decision = decideUnsetAuthMode();
            mode = decision.mode;
            modeToSave = decision.save ? decision.mode : null;
        }
        // Under the lock: save the mode and reserve both ids only if session and snapshot are current
        return AiAgent.newSessionHandoff(credential, mode, modeToSave, session, snapshot, state, ticket);
    }

    /**
     * Writes the new entry before removing the previous agent's; the pending cleanup is cleared only
     * once both succeed.
     */
    public static CompletableFuture<McpSwitchResult> runHandoffAsync(@NotNull McpHandoff handoff,
                                                                     @NotNull GlobalSettingsState state,
                                                                     @NotNull Executor executor) {
        return CompletableFuture.supplyAsync(() -> finishHandoff(state, handoff, handoff.run()), executor);
    }

    /** Clears the pending-cleanup marker only if this handoff completed and still owns it. */
    static McpSwitchResult finishHandoff(@NotNull GlobalSettingsState state, @NotNull McpHandoff handoff,
                                         @NotNull McpSwitchResult result) {
        if (result.isComplete()) {
            McpPendingCleanup.clearIfOwned(state, handoff.getMarker());
        }
        return result;
    }

    public static CompletableFuture<McpSwitchResult> runHandoffAsync(@NotNull McpHandoff handoff,
                                                                     @NotNull GlobalSettingsState state) {
        return runHandoffAsync(handoff, state, AppExecutorUtil.getAppExecutorService());
    }

    public static McpInstallRequest newConfiguredInstallRequest(@NotNull String credential) {
        AiAgent agent = resolveConfiguredAgent();
        return agent.newInstallRequest(credential, resolveConfiguredAuthMode());
    }

    public static McpInstallRequest newConfiguredInstallRequest(@NotNull String credential,
                                                                @NotNull GlobalSettingsState state) {
        AiAgent agent = AiAgent.fromSettingsValue(state.getAiAgent());
        return agent.newInstallRequest(credential, resolveAuthMode(state));
    }

    /** Null (nothing issued) if login session {@code session} has ended. */
    public static @Nullable McpInstallRequest newConfiguredInstallRequest(@NotNull String credential,
                                                                          @NotNull GlobalSettingsState state,
                                                                          long session) {
        AiAgent agent = AiAgent.fromSettingsValue(state.getAiAgent());
        return agent.newInstallRequest(credential, resolveAuthMode(state), session);
    }

    /**
     * Resolves to SUPERSEDED if a newer request for the agent was issued first. Fails with
     * {@link McpConfigUnreadableException} (file untouched) or {@link McpOAuthTenantUnresolvedException}.
     */
    public static CompletableFuture<McpWriteOutcome> installAsync(@NotNull McpInstallRequest request) {
        return installAsync(request, AppExecutorUtil.getAppExecutorService());
    }

    public static CompletableFuture<McpWriteOutcome> installAsync(@NotNull McpInstallRequest request,
                                                                  @NotNull Executor executor) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return request.getAgent().install(request);
            } catch (Exception ex) {
                LOG.warn("MCP install failed for " + request.getAgent().getAgentName() + ": " + ex.getMessage());
                throw new CompletionException(ex);
            }
        }, executor);
    }

    /**
     * Installs MCP configuration asynchronously, without user notifications, against the
     * currently persisted {@link GlobalSettingsState#getAiAgent()} and auth mode.
     *
     * @param credential token / API key for Authorization header
     * @return future resolving to Boolean (true = changed, false = unchanged or superseded, null = error)
     */
    public static CompletableFuture<Boolean> installSilentlyAsync(String credential) {
        return installSilentlyAsync(credential, resolveConfiguredAgent());
    }

    /**
     * Installs MCP configuration asynchronously against an explicitly-chosen agent, without
     * user notifications. Used by manual "Install MCP" clicks so that the target reflects
     * whatever the user currently has selected in the AI Agent dropdown, even if they haven't
     * clicked Apply/OK yet - installing against the last-persisted agent in that case would
     * silently register the wrong MCP client.
     *
     * @param credential token / API key for Authorization header
     * @param agent      the AI agent whose MCP client config should receive the Checkmarx server entry
     * @return future resolving to Boolean (true = changed, false = unchanged or superseded, null = error)
     */
    public static CompletableFuture<Boolean> installSilentlyAsync(String credential, @NotNull AiAgent agent) {
        return installSilentlyAsync(credential, agent, resolveConfiguredAuthMode());
    }

    /** Ordered when called, so a later install or removal for the agent supersedes it. */
    public static CompletableFuture<Boolean> installSilentlyAsync(String credential, @NotNull AiAgent agent,
                                                                  @NotNull McpAuthMode authMode) {
        if (credential == null || credential.isBlank()) {
            LOG.debug("MCP install skipped: empty credential.");
            return CompletableFuture.completedFuture(Boolean.FALSE);
        }
        return installSilentlyAsync(credential, agent, authMode, agent.newMcpRequest());
    }

    /**
     * A superseded {@code requestId} writes nothing and resolves to false; null writes regardless of
     * ordering. An unreadable config or unresolved tenant completes exceptionally, writing nothing.
     */
    public static CompletableFuture<Boolean> installSilentlyAsync(String credential, @NotNull AiAgent agent,
                                                                  @NotNull McpAuthMode authMode,
                                                                  @Nullable Long requestId) {
        if (credential == null || credential.isBlank()) {
            LOG.debug("MCP install skipped: empty credential.");
            return CompletableFuture.completedFuture(Boolean.FALSE);
        }

        return CompletableFuture.supplyAsync(() -> {
            try {
                // true if modified; serialized against any concurrent install/uninstall for this agent
                return requestId == null
                        ? agent.installMcp(credential, authMode)
                        : agent.installMcp(credential, authMode, requestId);
            } catch (McpConfigUnreadableException | McpOAuthTenantUnresolvedException ex) {
                LOG.warn(ex.getMessage());
                throw new CompletionException(ex); // surfaced so the UI can say why nothing was written
            } catch (Exception ex) {
                LOG.warn("MCP install failed", ex);
                return null; // null signals failure
            }
        }, AppExecutorUtil.getAppExecutorService());
    }

    /**
     * Resolves the user's configured AI agent, defaulting to {@link AiAgent#GITHUB_COPILOT} if the
     * settings service is unavailable (e.g. application not fully initialized).
     */
    private static AiAgent resolveConfiguredAgent() {
        try {
            return AiAgent.fromSettingsValue(GlobalSettingsState.getInstance().getAiAgent());
        } catch (Exception e) {
            LOG.warn("Failed to resolve configured AI agent; defaulting to COPILOT.", e);
            return AiAgent.GITHUB_COPILOT;
        }
    }

    /** If settings are unavailable, keeps TOKEN rather than rewriting an existing entry to OAuth. */
    public static McpAuthMode resolveConfiguredAuthMode() {
        GlobalSettingsState state;
        try {
            state = GlobalSettingsState.getInstance();
        } catch (Exception e) {
            LOG.warn("Failed to resolve configured MCP auth mode; defaulting to TOKEN.", e);
            return McpAuthMode.TOKEN;
        }
        return state == null ? McpAuthMode.TOKEN : resolveAuthMode(state);
    }

    /**
     * A saved mode wins. Otherwise an existing Copilot Token Based entry (older plugin) keeps TOKEN,
     * else OAuth; either is saved. An unreadable Copilot config gives TOKEN unsaved, file untouched.
     */
    public static McpAuthMode resolveAuthMode(@NotNull GlobalSettingsState state) {
        String saved = state.getMcpAuthMode();
        if (saved != null && !saved.isBlank()) {
            return McpAuthMode.fromSettingsValue(saved);
        }
        UnsetModeDecision decision = decideUnsetAuthMode();
        if (decision.save) {
            state.setMcpAuthMode(decision.mode.name());
        }
        return decision.mode;
    }

    /** The saved mode, or null if none is saved yet; never reads a file. */
    public static @Nullable McpAuthMode savedAuthMode(@NotNull GlobalSettingsState state) {
        String saved = state.getMcpAuthMode();
        return saved == null || saved.isBlank() ? null : McpAuthMode.fromSettingsValue(saved);
    }

    /**
     * What an unset mode resolves to, without saving it, and whether that is final. Reads Copilot's
     * config, so keep it off the UI thread.
     */
    public static UnsetModeDecision detectUnsetAuthMode() {
        return decideUnsetAuthMode();
    }

    /**
     * The mode for an unset setting, and whether that decision is final (so it should be saved). A
     * provisional one, e.g. TOKEN while Copilot's config can't be read, is only a fallback to show
     * and use now; it is never saved, so the mode is decided again once the config can be read.
     */
    public static final class UnsetModeDecision {
        final McpAuthMode mode;
        final boolean save;

        UnsetModeDecision(McpAuthMode mode, boolean save) {
            this.mode = mode;
            this.save = save;
        }

        public static UnsetModeDecision finalDecision(@NotNull McpAuthMode mode) {
            return new UnsetModeDecision(mode, true);
        }

        public static UnsetModeDecision provisional(@NotNull McpAuthMode mode) {
            return new UnsetModeDecision(mode, false);
        }

        public @NotNull McpAuthMode getMode() {
            return mode;
        }

        /** Final: the mode may be saved. Otherwise it is a fallback that must not be saved. */
        public boolean isFinal() {
            return save;
        }
    }

    /** Decides without saving; reads Copilot's config, so never call it under the coordination lock. */
    private static UnsetModeDecision decideUnsetAuthMode() {
        if (!AiAgent.GITHUB_COPILOT.supportsMcpOAuth()) {
            return new UnsetModeDecision(McpAuthMode.DEFAULT, false); // Token Based for every agent in this plugin
        }
        McpSettingsInjector.CopilotEntryKind existing;
        try {
            existing = McpSettingsInjector.findCopilotCheckmarxEntry();
        } catch (McpConfigUnreadableException e) {
            LOG.warn("Cannot tell whether Copilot already uses Token Based MCP: " + e.getMessage());
            return new UnsetModeDecision(McpAuthMode.TOKEN, false);
        }
        McpAuthMode mode = existing == McpSettingsInjector.CopilotEntryKind.TOKEN
                ? McpAuthMode.TOKEN
                : McpAuthMode.DEFAULT;
        LOG.info("No MCP authentication mode saved; using " + mode
                + (mode == McpAuthMode.TOKEN ? " to keep the existing Copilot Token Based entry" : " for a new Copilot setup"));
        return new UnsetModeDecision(mode, true);
    }
}
