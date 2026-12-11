package com.checkmarx.intellij.devassist.aiagents;

/** Result of an ordered MCP install or removal. */
public enum McpWriteOutcome {
    CHANGED,
    UNCHANGED,
    /** A newer request for the same agent was issued first, so nothing was written. */
    SUPERSEDED;

    public boolean isApplied() {
        return this != SUPERSEDED;
    }
}
