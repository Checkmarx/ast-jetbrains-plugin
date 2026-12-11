package com.checkmarx.intellij.devassist.aiagents;

/**
 * Single lock for login sessions, pending-cleanup markers, settings snapshots and request id
 * reservation. Never do file I/O while holding it.
 */
final class McpCoordination {

    static final Object LOCK = new Object();

    private McpCoordination() {
    }
}
