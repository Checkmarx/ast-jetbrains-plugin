package com.checkmarx.intellij.devassist.aiagents;

import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * MCP settings read together under the coordination lock for background work; if they no longer
 * match when the work reserves its request ids, the work is stale and reserves nothing.
 */
public final class McpSettingsSnapshot {

    private final String aiAgent;
    private final boolean agentChosenBeforeLogin;
    private final String mcpAuthMode;
    private final String pendingCleanupAgent;
    private final String pendingCleanupId;

    private McpSettingsSnapshot(String aiAgent, boolean agentChosenBeforeLogin, String mcpAuthMode,
                                String pendingCleanupAgent, String pendingCleanupId) {
        this.aiAgent = aiAgent;
        this.agentChosenBeforeLogin = agentChosenBeforeLogin;
        this.mcpAuthMode = mcpAuthMode;
        this.pendingCleanupAgent = pendingCleanupAgent;
        this.pendingCleanupId = pendingCleanupId;
    }

    public static McpSettingsSnapshot capture(@NotNull GlobalSettingsState state) {
        synchronized (McpCoordination.LOCK) {
            return new McpSettingsSnapshot(state.getAiAgent(), state.isAiAgentChosenBeforeLogin(), state.getMcpAuthMode(),
                    state.getMcpPendingCleanupAgent(), state.getMcpPendingCleanupId());
        }
    }

    /** The saved agent (Copilot for a blank or unknown value). */
    public @NotNull AiAgent getAgent() {
        return AiAgent.fromSettingsValue(aiAgent);
    }

    public boolean isAgentChosenBeforeLogin() {
        return agentChosenBeforeLogin;
    }

    public @Nullable String getSavedAuthMode() {
        return mcpAuthMode;
    }

    public boolean hasSavedAuthMode() {
        return mcpAuthMode != null && !mcpAuthMode.isBlank();
    }

    @Nullable AiAgent getPendingCleanupAgent() {
        return AiAgent.tryResolveConfigured(pendingCleanupAgent).orElse(null);
    }

    @Nullable String getPendingCleanupId() {
        return pendingCleanupId;
    }

    /** Call with the coordination lock held. */
    boolean matches(@NotNull GlobalSettingsState state) {
        return agentChosenBeforeLogin == state.isAiAgentChosenBeforeLogin()
                && Objects.equals(blankToNull(aiAgent), blankToNull(state.getAiAgent()))
                && Objects.equals(blankToNull(mcpAuthMode), blankToNull(state.getMcpAuthMode()))
                && Objects.equals(blankToNull(pendingCleanupAgent), blankToNull(state.getMcpPendingCleanupAgent()))
                && Objects.equals(blankToNull(pendingCleanupId), blankToNull(state.getMcpPendingCleanupId()));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
