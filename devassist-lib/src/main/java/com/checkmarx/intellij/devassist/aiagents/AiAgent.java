package com.checkmarx.intellij.devassist.aiagents;

import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.configuration.mcp.AiAssistantMcpTarget;
import com.checkmarx.intellij.devassist.configuration.mcp.CopilotMcpTarget;
import com.checkmarx.intellij.devassist.configuration.mcp.McpAgentTarget;
import com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode;
import com.checkmarx.intellij.devassist.aiagents.aiassistant.AiAssistantChatIntegration;
import com.checkmarx.intellij.devassist.aiagents.aiassistant.AiAssistantIntegration;
import com.checkmarx.intellij.devassist.aiagents.copilot.CopilotChatIntegration;
import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.util.concurrency.AppExecutorUtil;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * This enum doubles as the extension registry: each constant wires a {@link ChatIntegration}
 * and an {@link McpAgentTarget} implementation. To add support for a new agent:
 * <ol>
 *   <li>Implement {@link ChatIntegration} (how to open its chat and deliver a prompt)</li>
 *   <li>Implement {@link McpAgentTarget} (how to install/uninstall the MCP entry, and where its
 *       config file / settings page lives)</li>
 *   <li>Add one constant here wiring the two</li>
 * </ol>
 */
public enum AiAgent {

    GITHUB_COPILOT("GitHub Copilot", "GitHub Copilot", CopilotChatIntegration::new, CopilotMcpTarget::new, "GitHub Copilot", () -> true),
    JETBRAINS_AI_ASSISTANT("JetBrains AI Assistant", "JetBrains AI (AI Assistant / Air)", AiAssistantChatIntegration::new,
            AiAssistantMcpTarget::new, "JetBrains AI Assistant", AiAssistantIntegration::supportsAcp);

    /**
     * Static ranking used to pick a default agent - see {@link #preferenceOrder()}. Declared
     * highest-preference first; any new {@link AiAgent} constant just needs adding here in its
     * intended rank.
     */
    private static final List<AiAgent> PREFERENCE_ORDER = List.of(JETBRAINS_AI_ASSISTANT, GITHUB_COPILOT);

    @Getter
    private final String agentName;

    /** The label of this agent in the settings dropdown only; everywhere else {@link #agentName} is used. */
    @Getter
    private final String dropdownLabel;
    private final Supplier<ChatIntegration> chatIntegrationFactory;
    private final Supplier<McpAgentTarget> mcpTargetFactory;

    /**
     * Whether this agent is currently eligible to occupy its declared slot in
     * {@link #PREFERENCE_ORDER} (e.g. JetBrains AI Chat only while the IDE version supports ACP -
     */
    private final Supplier<Boolean> defaultEligible;

    /**
     * Query used to pre-search the IDE's Marketplace tab for this agent's plugin
     * - the plugin's actual Marketplace listing name
     */
    private final String marketplaceSearchQuery;

    /**
     * Serializes {@link #installMcp(String)}/{@link #uninstallMcp()} calls for this specific agent.
     */
    private final Object mcpLock = new Object();

    /** Id of this agent's latest MCP install/uninstall request; older requests are skipped. */
    private final AtomicLong mcpRequestSeq = new AtomicLong();

    AiAgent(String agentName, String dropdownLabel, Supplier<ChatIntegration> chatIntegrationFactory,
            Supplier<McpAgentTarget> mcpTargetFactory, String marketplaceSearchQuery, Supplier<Boolean> defaultEligible) {
        this.agentName = agentName;
        this.dropdownLabel = dropdownLabel;
        this.chatIntegrationFactory = chatIntegrationFactory;
        this.mcpTargetFactory = mcpTargetFactory;
        this.marketplaceSearchQuery = marketplaceSearchQuery;
        this.defaultEligible = defaultEligible;
    }

    /**
     * The chat integration to send fix/explanation prompts to for this agent.
     */
    public ChatIntegration chatIntegration() {
        return chatIntegrationFactory.get();
    }

    /**
     * Whether this agent's plugin is installed (and enabled) in the current IDE
     * @param project the project context; may be {@code null} for a global (non-project-scoped) check
     */
    public boolean isInstalled(@Nullable Project project) {
        return chatIntegration().canDeliverPrompt(project);
    }

    /**
     * Opens the JetBrains Marketplace in the default browser for this agent's plugin.
     * Avoids internal IDE APIs which block plugin publishing on the JetBrains Marketplace.
     *
     * @param project the project context; may be {@code null}
     */
    public void openMarketplacePage(@Nullable Project project) {
        String marketplaceUrl = "https://plugins.jetbrains.com/search?search=" +
                marketplaceSearchQuery.replace(" ", "+");
        try{
            BrowserUtil.browse(marketplaceUrl);
        }catch (Exception e) {
            Utils.getLogger(AiAgent.class).warn("Failed to open marketplace page for " + agentName, e);
        }
    }

    /**
     * The MCP client target to install/uninstall the Checkmarx MCP server entry against for this agent.
     */
    public McpAgentTarget mcpTarget() {
        return mcpTargetFactory.get();
    }

    /**
     * Installs the Checkmarx MCP server entry for this agent, serialized against any concurrent
     * {@link #uninstallMcp()} call for the same agent.
     *
     * @return true if the config file was modified, false if it was already up to date
     */
    public boolean installMcp(String credential) throws Exception {
        return installMcp(credential, McpAuthMode.TOKEN);
    }

    /** Installs the MCP entry in the given auth mode; OAuth falls back to Token Based if unsupported. */
    public boolean installMcp(String credential, McpAuthMode authMode) throws Exception {
        synchronized (mcpLock) {
            return doInstallMcp(credential, authMode);
        }
    }

    /**
     * Like {@link #installMcp(String, McpAuthMode)}, but writes nothing if a newer request was issued
     * since, so a slow earlier request can't overwrite the latest choice.
     */
    public boolean installMcp(String credential, McpAuthMode authMode, long requestId) throws Exception {
        synchronized (mcpLock) {
            if (!isLatestMcpRequest(requestId)) {
                Utils.getLogger(AiAgent.class).debug("Skipping superseded MCP install for " + agentName);
                return false;
            }
            return doInstallMcp(credential, authMode);
        }
    }

    /** Captures an install and its place in the request order; call it when the install is scheduled. */
    public McpInstallRequest newInstallRequest(@NotNull String credential, @Nullable McpAuthMode requestedMode) {
        return new McpInstallRequest(this, effectiveAuthMode(requestedMode), credential, newMcpRequest());
    }

    /**
     * Like {@link #newInstallRequest(String, McpAuthMode)}, but returns null if login session
     * {@code session} has ended, so stale work can't get an id newer than a logout or new sign-in.
     */
    public @Nullable McpInstallRequest newInstallRequest(@NotNull String credential, @Nullable McpAuthMode requestedMode,
                                                         long session) {
        synchronized (McpCoordination.LOCK) {
            if (session != McpSessions.current) {
                Utils.getLogger(AiAgent.class).debug("Skipping MCP install from an ended login session for " + agentName);
                return null;
            }
            return newInstallRequest(credential, requestedMode);
        }
    }

    /**
     * Reserves the install and the pending cleanup together under the coordination lock, or returns
     * null if the session ended or the settings changed since {@code snapshot}. Logout and Apply
     * write under the same lock, so they land wholly before or after this step.
     *
     * @param modeToSave the mode to save because none was saved yet, or null to save nothing
     */
    public static @Nullable McpHandoff newSessionHandoff(@NotNull String credential, @NotNull McpAuthMode mode,
                                                         @Nullable McpAuthMode modeToSave, long session,
                                                         @NotNull McpSettingsSnapshot snapshot,
                                                         @NotNull GlobalSettingsState state) {
        return newSessionHandoff(credential, mode, modeToSave, session, snapshot, state, null);
    }

    /**
     * Like {@link #newSessionHandoff(String, McpAuthMode, McpAuthMode, long, McpSettingsSnapshot, GlobalSettingsState)},
     * for work prepared in the background after a user action: with a {@code ticket} from
     * {@link #mcpRequestTicket()} taken at that action, it takes its place in the request order only
     * if no newer request was issued since, so a later Install MCP, Apply or logout always wins.
     */
    public static @Nullable McpHandoff newSessionHandoff(@NotNull String credential, @NotNull McpAuthMode mode,
                                                         @Nullable McpAuthMode modeToSave, long session,
                                                         @NotNull McpSettingsSnapshot snapshot,
                                                         @NotNull GlobalSettingsState state,
                                                         @Nullable Map<AiAgent, Long> ticket) {
        synchronized (McpCoordination.LOCK) {
            if (session != McpSessions.current) {
                Utils.getLogger(AiAgent.class).debug("Skipping MCP handoff from an ended login session");
                return null;
            }
            if (!snapshot.matches(state)) {
                Utils.getLogger(AiAgent.class).debug("Skipping MCP handoff: the MCP settings changed since it started");
                return null;
            }
            AiAgent agent = snapshot.getAgent();
            long installId = ticket == null ? agent.newMcpRequest() : agent.newMcpRequestIfNoneSince(ticket.get(agent));
            if (installId < 0) {
                Utils.getLogger(AiAgent.class).debug("Skipping MCP handoff: a newer request for " + agent.agentName
                        + " was made after it started");
                return null;
            }
            if (modeToSave != null) {
                state.setMcpAuthMode(modeToSave.name());
            }
            McpInstallRequest install = new McpInstallRequest(agent, agent.effectiveAuthMode(mode), credential, installId);
            McpPendingCleanup.Marker pending = McpPendingCleanup.markerFromSnapshot(state, snapshot);
            if (ticket == null || pending == null || pending.getAgent() == agent) {
                return McpHandoff.withPendingCleanup(install, pending);
            }
            AiAgent previous = pending.getAgent();
            long cleanupId = previous.newMcpRequestIfNoneSince(ticket.get(previous));
            // A newer request for the previous agent owns its entry now; leave the marker for a later retry
            return cleanupId < 0 ? McpHandoff.of(install, null)
                    : McpHandoff.withReservedCleanup(install, previous, cleanupId, pending);
        }
    }

    /** Every agent's latest request id; take it when the user acts, for background work started by it. */
    public static Map<AiAgent, Long> mcpRequestTicket() {
        Map<AiAgent, Long> ticket = new EnumMap<>(AiAgent.class);
        for (AiAgent agent : values()) {
            ticket.put(agent, agent.mcpRequestSeq.get());
        }
        return ticket;
    }

    /** The next request id, or -1 if an id was issued after {@code latestSeen}. */
    long newMcpRequestIfNoneSince(long latestSeen) {
        return mcpRequestSeq.compareAndSet(latestSeen, latestSeen + 1) ? latestSeen + 1 : -1;
    }

    /** Login-session counter shared by all agents. Guarded by {@link McpCoordination#LOCK}. */
    private static final class McpSessions {
        private static long current;
    }

    public static long currentMcpSession() {
        synchronized (McpCoordination.LOCK) {
            return McpSessions.current;
        }
    }

    /** Starts a new login session on sign-in; work begun in the previous one can no longer schedule installs. */
    public static long beginMcpSession() {
        synchronized (McpCoordination.LOCK) {
            return ++McpSessions.current;
        }
    }

    /** Runs a captured install unless a newer request for this agent was issued since. */
    public McpWriteOutcome install(@NotNull McpInstallRequest request) throws Exception {
        if (request.getAgent() != this) {
            throw new IllegalArgumentException("Install request for " + request.getAgent() + " run against " + this);
        }
        synchronized (mcpLock) {
            if (!isLatestMcpRequest(request.getRequestId())) {
                Utils.getLogger(AiAgent.class).debug("Skipping superseded MCP install for " + agentName);
                return McpWriteOutcome.SUPERSEDED;
            }
            return doInstallMcp(request.getCredential(), request.getAuthMode())
                    ? McpWriteOutcome.CHANGED : McpWriteOutcome.UNCHANGED;
        }
    }

    /**
     * Removes this agent's entry unless a newer request was issued since, so a slow removal never
     * deletes an entry installed by a later sign-in or switch.
     */
    public McpWriteOutcome uninstall(long requestId) throws Exception {
        synchronized (mcpLock) {
            if (!isLatestMcpRequest(requestId)) {
                Utils.getLogger(AiAgent.class).debug("Skipping superseded MCP removal for " + agentName);
                return McpWriteOutcome.SUPERSEDED;
            }
            return mcpTarget().uninstall() ? McpWriteOutcome.CHANGED : McpWriteOutcome.UNCHANGED;
        }
    }

    /**
     * Moves the MCP entry to {@code install}'s agent: writes the new entry first and only then removes
     * {@code previous}'s, so a failed write never leaves the user without a working entry.
     *
     * @param cleanupId the removal request issued for {@code previous} together with {@code install}
     */
    public static McpSwitchResult switchMcp(@NotNull McpInstallRequest install, @Nullable AiAgent previous, long cleanupId) {
        McpWriteOutcome installOutcome;
        try {
            installOutcome = install.getAgent().install(install);
        } catch (Exception e) {
            return new McpSwitchResult(null, e, null, null); // previous entry kept
        }
        if (previous == null) {
            return new McpSwitchResult(installOutcome, null, null, null); // nothing to hand off
        }
        if (installOutcome == McpWriteOutcome.SUPERSEDED) {
            // A newer request owns the new entry; keep the previous one rather than risk removing the only working entry
            return new McpSwitchResult(installOutcome, null, null, null);
        }
        try {
            return new McpSwitchResult(installOutcome, null, previous.uninstall(cleanupId), null);
        } catch (Exception e) {
            return new McpSwitchResult(installOutcome, null, null, e);
        }
    }

    private boolean doInstallMcp(String credential, McpAuthMode authMode) throws Exception {
        McpAgentTarget target = mcpTarget();
        if (effectiveAuthMode(authMode) == McpAuthMode.OAUTH) {
            return target.installOAuth(credential);
        }
        return target.install(credential);
    }

    /**
     * Issues a new MCP request id. Call it when the user acts, not when background work starts,
     * so ids follow the user's order and only the latest may write.
     */
    public long newMcpRequest() {
        return mcpRequestSeq.incrementAndGet();
    }

    public boolean isLatestMcpRequest(long requestId) {
        return mcpRequestSeq.get() == requestId;
    }

    /** Whether this agent's MCP client supports OAuth, in both the Checkmarx and Developer Assist plugins. */
    public boolean supportsMcpOAuth() {
        return mcpTarget().supportsOAuth();
    }

    public McpAuthMode effectiveAuthMode(@Nullable McpAuthMode requested) {
        if (requested == McpAuthMode.OAUTH && supportsMcpOAuth()) {
            return McpAuthMode.OAUTH;
        }
        return McpAuthMode.TOKEN;
    }

    /**
     * Removes the Checkmarx MCP server entry for this agent, serialized against any concurrent
     * {@link #installMcp(String)} call for the same agent.
     *
     * @return true if an entry was actually removed
     */
    public boolean uninstallMcp() throws Exception {
        synchronized (mcpLock) {
            return mcpTarget().uninstall();
        }
    }

    /**
     * Removes this agent's MCP entry on a background thread, logging (and optionally notifying
     * the EDT via {@code onFailure}) rather than propagating if it fails.
     *
     * @param logger    the caller's logger (kept caller-side so log lines carry the calling
     *                  class's category, matching the rest of this codebase's logging convention)
     * @param context   short phrase describing why this is happening, appended to the log line
     *                  (e.g. {@code "after switching to AI Assistant"})
     * @param onFailure optional callback invoked on the EDT if the uninstall throws, so the UI
     *                  can surface that manual cleanup may be needed; may be {@code null}
     */
    public void uninstallMcpInBackground(Logger logger, String context, @Nullable Runnable onFailure) {
        // Issued now, in user-action order, so this removal can't land after a later re-install
        long requestId = newMcpRequest();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                if (uninstall(requestId) == McpWriteOutcome.SUPERSEDED) {
                    logger.debug("Skipping superseded MCP removal for " + agentName + " " + context);
                }
            } catch (Exception ex) {
                logger.warn("Failed to remove Checkmarx MCP entry for " + agentName + " " + context, ex);
                if (onFailure != null) {
                    ApplicationManager.getApplication().invokeLater(onFailure);
                }
            }
        });
    }

    /**
     * Removes the Checkmarx MCP entry for every known agent, continuing even if one fails -
     * used wherever ALL agents' entries must be cleaned up (logout, full plugin uninstall).
     *
     * @param logger  the caller's logger
     * @param context short phrase describing why this is happening, appended to each log line
     *                (e.g. {@code "during plugin uninstallation"}, {@code "on logout"})
     */
    public static void uninstallFromAllAgents(Logger logger, String context) {
        Map<AiAgent, Long> removals;
        synchronized (McpCoordination.LOCK) {
            McpSessions.current++;
            removals = issueRemovalForAllAgents();
        }
        removeAll(removals, logger, context);
    }

    /**
     * Like {@link #uninstallFromAllAgents(Logger, String)}, but runs on {@code executor}. Removals are
     * issued now, so earlier installs are superseded and a later sign-in supersedes these removals.
     */
    public static CompletableFuture<Void> uninstallFromAllAgentsInBackground(Logger logger, String context,
                                                                           Executor executor) {
        Map<AiAgent, Long> removals;
        synchronized (McpCoordination.LOCK) {
            // End the session atomically with issuing the removals, so earlier startup work can't install
            McpSessions.current++;
            removals = issueRemovalForAllAgents();
        }
        return CompletableFuture.runAsync(() -> removeAll(removals, logger, context), executor);
    }

    public static CompletableFuture<Void> uninstallFromAllAgentsInBackground(Logger logger, String context) {
        return uninstallFromAllAgentsInBackground(logger, context, AppExecutorUtil.getAppExecutorService());
    }

    /**
     * Logout, as in VS Code: removes every Token Based entry and keeps credential-free OAuth entries.
     * The mode is read from each installed entry, so an unapplied choice can never keep a token entry.
     */
    public static CompletableFuture<Void> logoutFromAllAgentsInBackground(Logger logger, String context,
                                                                        Executor executor) {
        Map<AiAgent, Long> removals;
        synchronized (McpCoordination.LOCK) {
            McpSessions.current++;
            removals = issueRemovalForAllAgents();
        }
        return CompletableFuture.runAsync(() -> removals.forEach((agent, requestId) -> {
            try {
                McpWriteOutcome outcome = agent.removeTokenEntryOnLogout(requestId);
                logger.debug("Logout MCP cleanup for " + agent.agentName + " " + context + ": " + outcome);
            } catch (Exception ex) {
                logger.warn("Failed to remove Checkmarx MCP configuration for " + agent.agentName + " " + context, ex);
            }
        }), executor);
    }

    public static CompletableFuture<Void> logoutFromAllAgentsInBackground(Logger logger, String context) {
        return logoutFromAllAgentsInBackground(logger, context, AppExecutorUtil.getAppExecutorService());
    }

    McpWriteOutcome removeTokenEntryOnLogout(long requestId) throws Exception {
        synchronized (mcpLock) {
            if (!isLatestMcpRequest(requestId)) {
                return McpWriteOutcome.SUPERSEDED;
            }
            return mcpTarget().uninstallTokenEntry() ? McpWriteOutcome.CHANGED : McpWriteOutcome.UNCHANGED;
        }
    }

    private static Map<AiAgent, Long> issueRemovalForAllAgents() {
        Map<AiAgent, Long> removals = new EnumMap<>(AiAgent.class);
        for (AiAgent agent : values()) {
            removals.put(agent, agent.newMcpRequest());
        }
        return removals;
    }

    private static void removeAll(Map<AiAgent, Long> removals, Logger logger, String context) {
        removals.forEach((agent, requestId) -> {
            try {
                McpWriteOutcome outcome = agent.uninstall(requestId);
                if (outcome == McpWriteOutcome.CHANGED) {
                    logger.debug("Checkmarx MCP configuration removed for " + agent.agentName + " " + context);
                } else if (outcome == McpWriteOutcome.UNCHANGED) {
                    logger.debug("No Checkmarx MCP configuration found for " + agent.agentName + " " + context);
                } else {
                    logger.debug("Skipping superseded MCP removal for " + agent.agentName + " " + context);
                }
            } catch (Exception ex) {
                logger.warn("Failed to remove Checkmarx MCP configuration for " + agent.agentName + " " + context, ex);
            }
        });
    }

    /**
     * Resolves a persisted {@link com.checkmarx.intellij.common.settings.GlobalSettingsState#getAiAgent()}
     * value to an {@link AiAgent}, defaulting to {@link #GITHUB_COPILOT} for null/unknown/legacy values.
     */
    public static AiAgent fromSettingsValue(String value) {
        if (value == null || value.isBlank()) {
            return GITHUB_COPILOT;
        }
        try {
            return AiAgent.valueOf(value);
        } catch (IllegalArgumentException e) {
            return GITHUB_COPILOT;
        }
    }

    /**
     * Resolves a persisted settings value to an {@link AiAgent} without defaulting - returns
     * {@link Optional#empty()} for a blank/null/unrecognized value instead of silently.
     */
    public static Optional<AiAgent> tryResolveConfigured(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(AiAgent.valueOf(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * All agents whose plugin is currently installed and enabled, in declaration order.
     */
    public static List<AiAgent> installedAgents(@Nullable Project project) {
        return Arrays.stream(values())
                .filter(agent -> agent.isInstalled(project))
                .collect(Collectors.toList());
    }

    /**
     * {@link #PREFERENCE_ORDER}, with any currently-ineligible agent (see
     * {@link #defaultEligible}) demoted behind the next one - e.g. JetBrains AI Chat drops behind
     * Copilot when the current IDE version doesn't support ACP - rather than removed, so the
     * ranking always contains every known agent.
     */
    public static List<AiAgent> preferenceOrder() {
        return PREFERENCE_ORDER.stream()
                .sorted(Comparator.comparing(agent -> Boolean.TRUE.equals(agent.defaultEligible.get()) ? 0 : 1))
                .collect(Collectors.toList());
    }

    /**
     * The agent to default to when nothing is configured yet (or the configured agent is no
     * longer installed and nothing else is either) - the top of {@link #preferenceOrder()},
     * regardless of whether it's actually installed.
     */
    public static AiAgent computeVersionBasedDefault() {
        return preferenceOrder().get(0);
    }

    /**
     * Picks the best installed agent to use as a default: the highest-{@link #preferenceOrder()}
     * agent that's also actually installed, or empty if none are installed.
     * <p>
     * Adding a new {@link AiAgent} constant needs no change here - it participates automatically
     * through {@link #isInstalled(Project)} and its slot in {@link #PREFERENCE_ORDER}.
     */
    public static Optional<AiAgent> resolveBestInstalledAgent(List<AiAgent> installedAgents) {
        return preferenceOrder().stream()
                .filter(installedAgents::contains)
                .findFirst();
    }

    /**
     * Resolves an agent name to an {@link AiAgent}, defaulting to {@link #GITHUB_COPILOT} for null/unknown values.
     */
    public static AiAgent fromAgentName(String agentName) {
        for (AiAgent agent : AiAgent.values()) {
            if (agent.getAgentName().equalsIgnoreCase(agentName) || agent.getDropdownLabel().equalsIgnoreCase(agentName)) {
                return agent;
            }
        }
        return GITHUB_COPILOT; // Default to COPILOT if no match is found
    }

}
