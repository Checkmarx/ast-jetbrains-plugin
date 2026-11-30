package com.checkmarx.intellij.devassist.aiagents;

import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Saves the Settings assistant and auth mode together with reserving the resulting MCP work, as one
 * step under {@link McpCoordination#LOCK}, so startup and sign-in land wholly before or after it.
 * No file I/O or dialogs run inside the step.
 */
public final class McpSettingsSave {

    private McpSettingsSave() {
    }

    /** Saves a signed-in Apply; a switch stays pending until the replacement entry is written. */
    public static @Nullable McpHandoff saveApplied(@NotNull GlobalSettingsState state, @NotNull AiAgent previous,
                                                   @NotNull AiAgent next, @NotNull McpAuthMode mode,
                                                   @Nullable String credential, boolean reinstall) {
        synchronized (McpCoordination.LOCK) {
            state.setAiAgent(next.name());
            state.setMcpAuthMode(mode.name());
            if (previous != next) {
                McpPendingCleanup.Marker marker = McpPendingCleanup.mark(state, previous);
                if (credential == null) {
                    // Supersede queued writes while the replacement is unavailable. Retry on sign-in or Apply.
                    previous.newMcpRequest();
                    next.newMcpRequest();
                    return null;
                }
                return McpHandoff.withPendingCleanup(next.newInstallRequest(credential, mode), marker);
            }
            if (credential != null && (reinstall || McpPendingCleanup.isPending(state))) {
                return McpHandoff.withPendingCleanup(next.newInstallRequest(credential, mode),
                        McpPendingCleanup.current(state));
            }
            return null;
        }
    }

    /** Signed-out Apply: saves the choice and records any switch for the next sign-in, touching no MCP config. */
    public static void saveSignedOut(@NotNull GlobalSettingsState state, @NotNull AiAgent previous,
                                     @NotNull AiAgent next, @NotNull McpAuthMode mode) {
        synchronized (McpCoordination.LOCK) {
            state.setMcpAuthMode(mode.name());
            state.setAiAgentChosenBeforeLogin(true);
            if (previous != next) {
                McpPendingCleanup.saveSignedOutSwitch(state, next, previous);
            } else {
                state.setAiAgent(next.name());
            }
        }
    }
}
