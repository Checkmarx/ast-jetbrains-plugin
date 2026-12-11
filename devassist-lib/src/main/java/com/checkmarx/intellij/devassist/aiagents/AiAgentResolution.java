package com.checkmarx.intellij.devassist.aiagents;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.jetbrains.annotations.Nullable;

/**
 * Result of {@link AiAgentLoginResolver#resolve}: the agent to use, and an optional user-facing
 * notice to surface in the welcome dialog.
 */
@Getter
@AllArgsConstructor
public class AiAgentResolution {

    private final AiAgent agent;

    @Nullable
    private final String noticeMessage;

    @Nullable
    private final String noticeTitle;

    /** True when the agent chosen before login isn't installed; existing MCP entries are left as they are. */
    private final boolean mcpSetupSkipped;

    public AiAgentResolution(AiAgent agent, @Nullable String noticeMessage, @Nullable String noticeTitle) {
        this(agent, noticeMessage, noticeTitle, false);
    }
}
