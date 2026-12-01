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

    /**
     * Saves a signed-in Apply; a switch stays pending until the replacement entry is written. A null
     * {@code mode} (not decided yet) leaves the saved mode unset and returns no handoff: the caller
     * then runs {@link com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService#configuredHandoffAsync},
     * which decides the mode off the UI thread and finishes any pending switch.
     */
    public static @Nullable McpHandoff saveApplied(@NotNull GlobalSettingsState state, @NotNull AiAgent previous,
                                                   @NotNull AiAgent next, @Nullable McpAuthMode mode,
                                                   @Nullable String credential, boolean reinstall) {
        synchronized (McpCoordination.LOCK) {
            state.setAiAgent(next.name());
            if (mode != null) {
                state.setMcpAuthMode(mode.name());
            }
            state.setAiAgentChosenBeforeLogin(false); // a signed-in choice replaces one saved before sign-in
            if (previous != next) {
                McpPendingCleanup.Marker marker = McpPendingCleanup.mark(state, previous);
                if (credential == null || mode == null) {
                    // Supersede queued writes until the replacement can be written: on sign-in or the
                    // next Apply without a credential, or by the caller's background setup without a mode
                    previous.newMcpRequest();
                    next.newMcpRequest();
                    return null;
                }
                return McpHandoff.withPendingCleanup(next.newInstallRequest(credential, mode), marker);
            }
            if (credential != null && mode != null && (reinstall || McpPendingCleanup.isPending(state))) {
                return McpHandoff.withPendingCleanup(next.newInstallRequest(credential, mode),
                        McpPendingCleanup.current(state));
            }
            return null;
        }
    }

    /**
     * Replaces the whole settings bean with {@code copy}, keeping the MCP fields that are guarded by
     * {@link McpCoordination#LOCK} as they are now, so a handoff finishing after {@code copy} was
     * taken (e.g. clearing a pending cleanup) isn't reverted.
     */
    public static void applyWholeState(@NotNull GlobalSettingsState target, @NotNull GlobalSettingsState copy) {
        synchronized (McpCoordination.LOCK) {
            copy.setAiAgent(target.getAiAgent());
            copy.setAiAgentChosenBeforeLogin(target.isAiAgentChosenBeforeLogin());
            copy.setMcpAuthMode(target.getMcpAuthMode());
            copy.setMcpPendingCleanupAgent(target.getMcpPendingCleanupAgent());
            copy.setMcpPendingCleanupId(target.getMcpPendingCleanupId());
            target.apply(copy);
        }
    }

    /**
     * Signed-out Apply: saves the choice and records any switch for the next sign-in, touching no MCP
     * config. A null {@code mode} (not decided yet) stays unset, so the first sign-in decides it.
     */
    public static void saveSignedOut(@NotNull GlobalSettingsState state, @NotNull AiAgent previous,
                                     @NotNull AiAgent next, @Nullable McpAuthMode mode) {
        synchronized (McpCoordination.LOCK) {
            if (mode != null) {
                state.setMcpAuthMode(mode.name());
            }
            state.setAiAgentChosenBeforeLogin(true);
            if (previous != next) {
                McpPendingCleanup.saveSignedOutSwitch(state, next, previous);
            } else {
                state.setAiAgent(next.name());
            }
        }
    }
}
