package com.checkmarx.intellij.devassist.selfhealing;

import com.checkmarx.intellij.common.settings.DevAssistSeverityThreshold;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.settings.SettingsListener;
import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.telemetry.TelemetryService;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;

/**
 * Keeps the JetBrains onboarding file ({@link JetBrainsOnboardingWriter#FILE_NAME}) in step with the IDE
 * settings, so Claude Code running inside this IDE (AI chat or integrated terminal) sees the user's
 * Checkmarx Self-Healing choice, scanner switches and severity threshold.
 * <p>
 * It writes on IDE start and whenever settings are applied. Sign-in, sign-out and session expiry all end in
 * an apply, so the file follows them too. While signed out the file says Self-Healing and every scanner are
 * OFF; the user's own choices stay in the IDE settings and come back at the next sign-in.
 * Self-Healing is OFF by default: only an explicit opt-in while signed in writes {@code true}.
 */
@Service(Service.Level.APP)
public final class SelfHealingSyncService implements SettingsListener, Disposable {

    private static final Logger LOGGER = Utils.getLogger(SelfHealingSyncService.class);

    private static final String EVENT_TYPE_SETTINGS = "settings";
    private static final String SUB_TYPE_ENABLED = "selfHealingEnabled";
    private static final String SUB_TYPE_DISABLED = "selfHealingDisabled";

    /** The user's Self-Healing choice at the last sync; null before the first one. Guarded by {@code this}. */
    private Boolean lastChoice;

    public static SelfHealingSyncService getInstance() {
        return ApplicationManager.getApplication().getService(SelfHealingSyncService.class);
    }

    public SelfHealingSyncService() {
        ApplicationManager.getApplication().getMessageBus()
                .connect(this)
                .subscribe(SettingsListener.SETTINGS_APPLIED, this);
    }

    @Override
    public void settingsApplied() {
        syncAsync();
    }

    /** Syncs on a pooled thread: the callers (settings Apply, startup) must not wait for the disk. */
    public void syncAsync() {
        Application application = ApplicationManager.getApplication();
        if (application == null) {
            sync();
            return;
        }
        application.executeOnPooledThread(this::sync);
    }

    /** Writes the file from the current settings. Never throws. */
    public void sync() {
        try {
            GlobalSettingsState state = GlobalSettingsState.getInstance();
            synchronized (this) {
                JetBrainsOnboardingWriter.write(computeValues(state));
                sendTelemetryOnChange(state);
            }
        } catch (RuntimeException e) {
            LOGGER.warn("RTS: Failed to sync the JetBrains onboarding file.", e);
        }
    }

    /**
     * The file content for the given settings. Signed out is all OFF. Signed in, a scanner is on only when the
     * IDE would run it (its checkbox AND the tenant's MCP status, as {@code GlobalScannerController} decides),
     * and the threshold is the IDE's own severity setting.
     */
    public static @NotNull JetBrainsOnboardingValues computeValues(@NotNull GlobalSettingsState state) {
        String threshold = DevAssistSeverityThreshold.fromValue(state.getDevAssistSeverityThreshold()).getCliValue();
        if (!state.isAuthenticated()) {
            return JetBrainsOnboardingValues.builder().severityThreshold(threshold).build();
        }
        boolean mcp = state.isMcpEnabled();
        return JetBrainsOnboardingValues.builder()
                .selfHealingEnabled(state.isSelfHealingEnabled())
                .ascaEnabled(mcp && state.isAscaRealtime())
                .scaEnabled(mcp && state.isOssRealtime())
                .secretEnabled(mcp && state.isSecretDetectionRealtime())
                .kicsEnabled(mcp && state.isIacRealtime())
                .containersEnabled(mcp && state.isContainersRealtime())
                .severityThreshold(threshold)
                .build();
    }

    /** Sends the settings event only for the user's own change while signed in, like the VS Code extension. */
    private void sendTelemetryOnChange(GlobalSettingsState state) {
        boolean choice = state.isSelfHealingEnabled();
        Boolean previous = lastChoice;
        lastChoice = choice;
        if (previous != null && previous != choice && state.isAuthenticated()) {
            TelemetryService.setUserEventDataForLogs(EVENT_TYPE_SETTINGS,
                    choice ? SUB_TYPE_ENABLED : SUB_TYPE_DISABLED, "", "");
        }
    }

    @Override
    public void dispose() {
        // The message bus connection is tied to this service and closed with it.
    }
}
