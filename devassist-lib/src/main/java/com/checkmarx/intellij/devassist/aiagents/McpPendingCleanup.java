package com.checkmarx.intellij.devassist.aiagents;

import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Persisted marker for an agent whose entry an unfinished switch still has to remove. Each switch
 * gets its own id and only its handoff may clear it, so a slow earlier handoff can't erase a newer marker.
 */
public final class McpPendingCleanup {


    private McpPendingCleanup() {
    }

    @Getter
    public static final class Marker {
        private final @NotNull AiAgent agent;
        private final @NotNull String id;

        Marker(@NotNull AiAgent agent, @NotNull String id) {
            this.agent = agent;
            this.id = id;
        }
    }

    /** Records that a new switch away from {@code previous} is in progress, replacing any older marker. */
    public static Marker mark(@NotNull GlobalSettingsState state, @NotNull AiAgent previous) {
        synchronized (McpCoordination.LOCK) {
            String id = UUID.randomUUID().toString();
            state.setMcpPendingCleanupAgent(previous.name());
            state.setMcpPendingCleanupId(id);
            return new Marker(previous, id);
        }
    }

    /** Saves {@code newAgent} and marks {@code previous} in one step, making older snapshots stale. */
    public static Marker markSwitch(@NotNull GlobalSettingsState state, @NotNull AiAgent newAgent,
                                    @NotNull AiAgent previous) {
        synchronized (McpCoordination.LOCK) {
            state.setAiAgent(newAgent.name());
            return mark(state, previous);
        }
    }

    /**
     * Saves a signed-out switch for the next sign-in to hand off; switching back to the agent awaiting
     * cleanup clears the marker instead and returns null.
     */
    public static @Nullable Marker saveSignedOutSwitch(@NotNull GlobalSettingsState state, @NotNull AiAgent newAgent,
                                                       @NotNull AiAgent previous) {
        synchronized (McpCoordination.LOCK) {
            state.setAiAgent(newAgent.name());
            if (AiAgent.tryResolveConfigured(state.getMcpPendingCleanupAgent()).orElse(null) == newAgent) {
                clear(state);
                return null;
            }
            return mark(state, previous);
        }
    }

    /**
     * The marker recorded in {@code snapshot}. Call with the coordination lock held, after checking
     * the snapshot still matches {@code state}.
     */
    static @Nullable Marker markerFromSnapshot(@NotNull GlobalSettingsState state, @NotNull McpSettingsSnapshot snapshot) {
        AiAgent agent = snapshot.getPendingCleanupAgent();
        if (agent == null) {
            return null;
        }
        String id = snapshot.getPendingCleanupId();
        if (id == null || id.isBlank()) {
            id = UUID.randomUUID().toString();
            state.setMcpPendingCleanupId(id);
        }
        return new Marker(agent, id);
    }

    /** The current marker, or null; a marker saved without an id gets one so a retry can still clear it. */
    public static @Nullable Marker current(@NotNull GlobalSettingsState state) {
        synchronized (McpCoordination.LOCK) {
            AiAgent agent = AiAgent.tryResolveConfigured(state.getMcpPendingCleanupAgent()).orElse(null);
            if (agent == null) {
                return null;
            }
            String id = state.getMcpPendingCleanupId();
            if (id == null || id.isBlank()) {
                id = UUID.randomUUID().toString();
                state.setMcpPendingCleanupId(id);
            }
            return new Marker(agent, id);
        }
    }

    public static boolean isPending(@NotNull GlobalSettingsState state) {
        synchronized (McpCoordination.LOCK) {
            return AiAgent.tryResolveConfigured(state.getMcpPendingCleanupAgent()).isPresent();
        }
    }

    public static void clear(@NotNull GlobalSettingsState state) {
        synchronized (McpCoordination.LOCK) {
            state.setMcpPendingCleanupAgent("");
            state.setMcpPendingCleanupId("");
        }
    }

    /** Clears the marker only if it is still {@code owned} by the finishing handoff's switch. */
    public static boolean clearIfOwned(@NotNull GlobalSettingsState state, @Nullable Marker owned) {
        if (owned == null) {
            return false;
        }
        synchronized (McpCoordination.LOCK) {
            if (!owned.getId().equals(state.getMcpPendingCleanupId())) {
                return false; // a newer switch replaced it; that switch's handoff owns it now
            }
            state.setMcpPendingCleanupAgent("");
            state.setMcpPendingCleanupId("");
            return true;
        }
    }
}
