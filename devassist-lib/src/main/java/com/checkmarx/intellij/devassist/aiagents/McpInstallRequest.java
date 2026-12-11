package com.checkmarx.intellij.devassist.aiagents;

import com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;

/**
 * One MCP install captured when it is scheduled, with its place in the agent's request order.
 * Created only through {@link AiAgent#newInstallRequest(String, McpAuthMode)}.
 */
@Getter
public final class McpInstallRequest {

    private final @NotNull AiAgent agent;
    private final @NotNull McpAuthMode authMode;
    private final @NotNull String credential;
    private final long requestId;

    McpInstallRequest(@NotNull AiAgent agent, @NotNull McpAuthMode authMode, @NotNull String credential, long requestId) {
        this.agent = agent;
        this.authMode = authMode;
        this.credential = credential;
        this.requestId = requestId;
    }

    public boolean isLatest() {
        return agent.isLatestMcpRequest(requestId);
    }

    /** Never includes the credential. */
    @Override
    public String toString() {
        return "McpInstallRequest{agent=" + agent.name() + ", authMode=" + authMode + ", requestId=" + requestId + "}";
    }
}
