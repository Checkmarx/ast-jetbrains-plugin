package com.checkmarx.intellij.devassist.aiagents;

import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.configuration.mcp.McpConfigUnreadableException;
import com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService;
import com.checkmarx.intellij.devassist.configuration.mcp.McpOAuthTenantUnresolvedException;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.SwingUtilities;
import java.util.function.Consumer;

/**
 * The MCP part of signing in, shared by the Checkmarx One and Developer Assist sign-in pages: resolves
 * the assistant to set up, schedules its install and reports the result. Each page keeps its own
 * sequence (session, tenant check, saving settings, scanner preferences, welcome dialog) and calls
 * this where it schedules the install today.
 */
public final class McpSignInSetup {

    private static final Logger LOGGER = Utils.getLogger(McpSignInSetup.class);

    private McpSignInSetup() {
    }

    /** How a sign-in install ended, for the notification. */
    public enum Outcome {CHANGED, UNCHANGED, FAILED}

    /** A finished sign-in install: its outcome, and the error when it failed. */
    public static final class McpSignInResult {
        private final Outcome outcome;
        private final @Nullable Throwable error;

        private McpSignInResult(Outcome outcome, @Nullable Throwable error) {
            this.outcome = outcome;
            this.error = error;
        }

        public static McpSignInResult changed(boolean changed) {
            return new McpSignInResult(changed ? Outcome.CHANGED : Outcome.UNCHANGED, null);
        }

        public static McpSignInResult failed(@NotNull Throwable error) {
            return new McpSignInResult(Outcome.FAILED, error);
        }

        public Outcome getOutcome() {
            return outcome;
        }

        public @Nullable Throwable getError() {
            return error;
        }
    }

    /**
     * Resolves the assistant for this sign-in and, unless setup is skipped, schedules its MCP install.
     *
     * @param mcpSession the session the page began with {@link AiAgent#beginMcpSession()}; a later
     *                   logout ends it, so a queued install then writes nothing
     * @param onResult   called on the UI thread once the install finished, unless the session ended
     *                   or a newer request superseded it
     * @return the resolution, for the page's welcome dialog
     */
    public static @NotNull AiAgentResolution resolveAndInstall(@Nullable Project project,
                                                               @NotNull GlobalSettingsState state,
                                                               @Nullable String credential, long mcpSession,
                                                               @NotNull Consumer<McpSignInResult> onResult) {
        AiAgentResolution resolution = AiAgentLoginResolver.resolve(project, state);
        if (!resolution.isMcpSetupSkipped()) {
            install(credential, state, mcpSession, onResult);
        }
        return resolution;
    }

    /**
     * Schedules the sign-in install. Called synchronously where the user acts, so the settings
     * snapshot and request order are taken now: a later Apply, switch or Install MCP supersedes it,
     * and a logout ends its session. Building and running it happens off the UI thread, since
     * deciding an unset mode reads Copilot's config.
     */
    public static void install(@Nullable String credential, @NotNull GlobalSettingsState state, long mcpSession,
                               @NotNull Consumer<McpSignInResult> onResult) {
        if (credential == null || credential.isBlank()) {
            return;
        }
        McpInstallService.configuredHandoffAsync(credential, state, mcpSession)
                .handle((switchResult, error) -> {
                    if (error == null && switchResult == null) {
                        return null; // the sign-in session ended before the install was reserved
                    }
                    if (switchResult != null && switchResult.isSuperseded()) {
                        return null; // a newer request owns the config and its notification
                    }
                    Throwable failure = error != null ? error
                            : switchResult.getInstallError() != null ? switchResult.getInstallError()
                            : switchResult.getCleanupError();
                    McpSignInResult result = failure != null ? McpSignInResult.failed(failure)
                            : McpSignInResult.changed(switchResult.getInstallOutcome() == McpWriteOutcome.CHANGED);
                    SwingUtilities.invokeLater(() -> onResult.accept(result));
                    return null;
                });
    }

    /** The notification both sign-in pages show for a finished sign-in install. */
    public static void notifyResult(@Nullable Project project, @NotNull McpSignInResult result) {
        if (result.getOutcome() == Outcome.FAILED) {
            Throwable error = result.getError();
            McpConfigUnreadableException unreadable = McpConfigUnreadableException.find(error);
            String message;
            if (unreadable != null) {
                message = Bundle.message(Resource.MCP_CONFIG_UNREADABLE, unreadable.getConfigPath());
            } else if (McpOAuthTenantUnresolvedException.find(error) != null) {
                message = Bundle.message(Resource.MCP_OAUTH_TENANT_UNRESOLVED);
            } else {
                message = Bundle.message(Resource.MCP_INSTALL_ERROR);
            }
            Utils.showNotification(Bundle.message(Resource.MCP_NOTIFICATION_TITLE), message,
                    NotificationType.ERROR, project, false, "");
            LOGGER.warn("MCP install error: " + (error == null ? "unknown" : error.getMessage()));
        } else {
            Utils.showNotification(Bundle.message(Resource.MCP_NOTIFICATION_TITLE),
                    Bundle.message(result.getOutcome() == Outcome.CHANGED
                            ? Resource.MCP_CONFIG_SAVED : Resource.MCP_CONFIG_UP_TO_DATE),
                    NotificationType.INFORMATION, project, false, "");
        }
    }
}
