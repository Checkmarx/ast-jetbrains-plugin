package com.checkmarx.intellij.devassist.configuration.mcp;

import java.nio.file.Path;
import java.util.Optional;

/**
 * McpAgentTarget interface responsible to provide services for MCP configuration for different agents.
 */
public interface McpAgentTarget {

    /**
     * Adds or updates the Checkmarx MCP server entry for this agent.
     *
     * @return true if the config file was modified, false if it was already up to date
     */
    boolean install(String credential) throws Exception;

    /**
     * Whether this agent's MCP client runs the MCP OAuth flow itself; only then is
     * {@link #installOAuth(String)} called.
     */
    default boolean supportsOAuth() {
        return false;
    }

    /**
     * Writes an OAuth entry (tenant-scoped URL, no {@code Authorization} header). The credential is
     * used only to derive the tenant and is never written to the config.
     */
    default boolean installOAuth(String credential) throws Exception {
        throw new UnsupportedOperationException("OAuth-based MCP authentication is not supported by this agent");
    }

    /**
     * Removes the Checkmarx MCP server entry for this agent.
     *
     * @return true if an entry was actually removed
     */
    boolean uninstall() throws Exception;

    /**
     * On logout: removes a Token Based entry and keeps a credential-free OAuth entry (as in VS Code).
     * Returns true if an entry was removed.
     */
    default boolean uninstallTokenEntry() throws Exception {
        return uninstall();
    }

    /**
     * The MCP client config file this agent reads, for "open the raw file" UIs.
     */
    Path getConfigPath();

    /**
     * ID of this agent's own IDE Settings page for managing MCP servers, if it has one.
     */
    default Optional<String> getSettingsConfigurableId() {
        return Optional.empty();
    }
}
