package com.checkmarx.intellij.devassist.aiagents;

import lombok.Getter;
import org.jetbrains.annotations.Nullable;

/** Result of {@link AiAgent#switchMcp(McpInstallRequest, AiAgent, long)}. */
@Getter
public final class McpSwitchResult {

    /** Null if the write failed. */
    private final @Nullable McpWriteOutcome installOutcome;
    private final @Nullable Throwable installError;
    /** Null if the removal wasn't attempted or failed. */
    private final @Nullable McpWriteOutcome cleanupOutcome;
    private final @Nullable Throwable cleanupError;

    McpSwitchResult(@Nullable McpWriteOutcome installOutcome, @Nullable Throwable installError,
                    @Nullable McpWriteOutcome cleanupOutcome, @Nullable Throwable cleanupError) {
        this.installOutcome = installOutcome;
        this.installError = installError;
        this.cleanupOutcome = cleanupOutcome;
        this.cleanupError = cleanupError;
    }

    /** The new entry couldn't be written, so the previous one was kept. */
    public boolean isInstallFailed() {
        return installError != null;
    }

    public boolean isSuperseded() {
        return installOutcome == McpWriteOutcome.SUPERSEDED || cleanupOutcome == McpWriteOutcome.SUPERSEDED;
    }

    public boolean isCleanupFailed() {
        return cleanupError != null;
    }

    public boolean isComplete() {
        return installError == null && cleanupError == null && !isSuperseded();
    }
}
