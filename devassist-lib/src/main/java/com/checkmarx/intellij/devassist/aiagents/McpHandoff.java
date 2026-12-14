package com.checkmarx.intellij.devassist.aiagents;

import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * An install plus the removal of another agent's entry that must follow it. Both are issued
 * together, so a later choice supersedes both; the removal runs only after the install succeeded.
 */
@Getter
public final class McpHandoff {

    private final @NotNull McpInstallRequest install;
    /** The agent whose entry is removed afterwards, or null for a plain install. */
    private final @Nullable AiAgent previous;
    private final long cleanupId;
    /** The pending-cleanup marker this handoff owns, or null if it owns none. */
    private final @Nullable McpPendingCleanup.Marker marker;

    private McpHandoff(@NotNull McpInstallRequest install, @Nullable AiAgent previous, long cleanupId,
                       @Nullable McpPendingCleanup.Marker marker) {
        this.install = install;
        this.previous = previous;
        this.cleanupId = cleanupId;
        this.marker = marker;
    }

    public static McpHandoff of(@NotNull McpInstallRequest install, @Nullable AiAgent previous) {
        return create(install, previous, null);
    }

    /** Captures {@code install} followed by the cleanup {@code marker} records, and owns that marker. */
    public static McpHandoff withPendingCleanup(@NotNull McpInstallRequest install,
                                                @Nullable McpPendingCleanup.Marker marker) {
        return create(install, marker == null ? null : marker.getAgent(), marker);
    }

    /** For a cleanup id already reserved in the request order, together with the install. */
    static McpHandoff withReservedCleanup(@NotNull McpInstallRequest install, @NotNull AiAgent previous,
                                          long cleanupId, @Nullable McpPendingCleanup.Marker marker) {
        return new McpHandoff(install, previous, cleanupId, marker);
    }

    private static McpHandoff create(McpInstallRequest install, @Nullable AiAgent previous,
                                     @Nullable McpPendingCleanup.Marker marker) {
        if (previous == null || previous == install.getAgent()) {
            return new McpHandoff(install, null, 0, marker);
        }
        return new McpHandoff(install, previous, previous.newMcpRequest(), marker);
    }

    public McpSwitchResult run() {
        return AiAgent.switchMcp(install, previous, cleanupId);
    }
}
