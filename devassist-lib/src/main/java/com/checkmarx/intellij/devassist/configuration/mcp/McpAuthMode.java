package com.checkmarx.intellij.devassist.configuration.mcp;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * How the agent's MCP client authenticates to the Checkmarx MCP server: {@link #OAUTH} writes a
 * credential-free entry and the agent signs in itself; {@link #TOKEN} writes the credential as a header.
 */
public enum McpAuthMode {

    OAUTH,
    TOKEN;

    /** Default, matching the VS Code extension. */
    public static final McpAuthMode DEFAULT = OAUTH;

    /** Resolves a persisted value, falling back to {@link #DEFAULT} for null/blank/unknown values. */
    public static @NotNull McpAuthMode fromSettingsValue(@Nullable String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT;
        }
        try {
            return McpAuthMode.valueOf(value);
        } catch (IllegalArgumentException e) {
            return DEFAULT;
        }
    }
}
