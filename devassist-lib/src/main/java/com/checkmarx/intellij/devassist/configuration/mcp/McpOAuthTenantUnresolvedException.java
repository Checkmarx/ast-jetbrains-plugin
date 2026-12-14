package com.checkmarx.intellij.devassist.configuration.mcp;

import org.jetbrains.annotations.Nullable;

/**
 * Thrown when the tenant-scoped OAuth MCP URL can't be derived from the credential. Nothing is
 * written: falling back to a default host would send the user to the wrong sign-in page.
 */
public class McpOAuthTenantUnresolvedException extends IllegalStateException {

    public McpOAuthTenantUnresolvedException() {
        super("Cannot derive Checkmarx One base URL and tenant for OAuth MCP configuration");
    }

    /** First instance in {@code throwable}'s cause chain, or null. */
    public static @Nullable McpOAuthTenantUnresolvedException find(@Nullable Throwable throwable) {
        for (Throwable t = throwable; t != null; t = t.getCause()) {
            if (t instanceof McpOAuthTenantUnresolvedException) {
                return (McpOAuthTenantUnresolvedException) t;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return null;
    }
}
