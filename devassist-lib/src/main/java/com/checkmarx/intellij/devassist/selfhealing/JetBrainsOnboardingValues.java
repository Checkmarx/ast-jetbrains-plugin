package com.checkmarx.intellij.devassist.selfhealing;

import lombok.Builder;
import lombok.Value;

/**
 * What the JetBrains onboarding file says: the Self-Healing switch, which realtime scanners the Claude Code and
 * Codex hooks may run, and the minimum severity that blocks. Same keys as the VS Code onboarding file, so the
 * readers (cx-agentic-ai hooks and ast-cli) parse both files with one schema.
 */
@Value
@Builder
public class JetBrainsOnboardingValues {

    boolean selfHealingEnabled;
    boolean ascaEnabled;
    boolean scaEnabled;
    boolean secretEnabled;
    boolean kicsEnabled;
    boolean containersEnabled;

    /** {@code low | medium | high | critical}: the IDE's severity threshold setting, lower-cased. */
    String severityThreshold;
}
