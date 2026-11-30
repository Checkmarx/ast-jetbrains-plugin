package com.checkmarx.intellij.devassist.configuration.mcp;

import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Thrown when an existing MCP config can't be read or parsed; the file is left untouched so other
 * servers configured there aren't lost. The message never quotes file content (it may hold credentials).
 */
@Getter
public class McpConfigUnreadableException extends IOException {

    private final transient Path configPath;

    public McpConfigUnreadableException(@NotNull Path configPath, @NotNull String reason, @Nullable Throwable cause) {
        super("Existing MCP config " + configPath + " " + reason + "; it was left unchanged.", cause);
        this.configPath = configPath;
    }

    /** First instance in {@code throwable}'s cause chain, or null. */
    public static @Nullable McpConfigUnreadableException find(@Nullable Throwable throwable) {
        for (Throwable t = throwable; t != null; t = t.getCause()) {
            if (t instanceof McpConfigUnreadableException) {
                return (McpConfigUnreadableException) t;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }
}
