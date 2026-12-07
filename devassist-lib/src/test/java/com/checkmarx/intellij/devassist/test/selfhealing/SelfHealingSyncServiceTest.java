package com.checkmarx.intellij.devassist.test.selfhealing;

import com.checkmarx.intellij.common.settings.DevAssistSeverityThreshold;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.devassist.selfhealing.JetBrainsOnboardingValues;
import com.checkmarx.intellij.devassist.selfhealing.JetBrainsOnboardingWriter;
import com.checkmarx.intellij.devassist.selfhealing.SelfHealingSyncService;
import com.checkmarx.intellij.devassist.telemetry.TelemetryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * What the JetBrains onboarding file says for a given IDE settings state: OFF by default, all OFF signed out,
 * the IDE's own scanner switches and severity threshold otherwise.
 */
class SelfHealingSyncServiceTest {

    @TempDir
    Path home;

    private String previousHome;
    private MockedStatic<GlobalSettingsState> settingsStatic;
    private MockedStatic<TelemetryService> telemetryStatic;
    private GlobalSettingsState state;

    @BeforeEach
    void setUp() {
        previousHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        state = mock(GlobalSettingsState.class);
        when(state.getDevAssistSeverityThreshold()).thenReturn(DevAssistSeverityThreshold.DEFAULT.name());
        settingsStatic = mockStatic(GlobalSettingsState.class);
        settingsStatic.when(GlobalSettingsState::getInstance).thenReturn(state);
        telemetryStatic = mockStatic(TelemetryService.class);
    }

    @AfterEach
    void tearDown() {
        telemetryStatic.close();
        settingsStatic.close();
        System.setProperty("user.home", previousHome);
    }

    private void signedIn() {
        when(state.isAuthenticated()).thenReturn(true);
        when(state.isMcpEnabled()).thenReturn(true);
    }

    private Path file() {
        return home.resolve(".checkmarx").resolve(JetBrainsOnboardingWriter.FILE_NAME);
    }

    private String content() throws IOException {
        return new String(Files.readAllBytes(file()), StandardCharsets.UTF_8);
    }

    // ----- default OFF -----

    @Test
    void anUntouchedInstallHasSelfHealingOff() {
        // A fresh settings object, not a mock: the persisted default itself must be OFF.
        assertFalse(new GlobalSettingsState().isSelfHealingEnabled());
    }

    @Test
    void signedInWithoutOptingInIsOff() {
        signedIn();
        when(state.isSelfHealingEnabled()).thenReturn(false);

        assertFalse(SelfHealingSyncService.computeValues(state).isSelfHealingEnabled());
    }

    @Test
    void optingInWhileSignedInIsOn() {
        signedIn();
        when(state.isSelfHealingEnabled()).thenReturn(true);

        assertTrue(SelfHealingSyncService.computeValues(state).isSelfHealingEnabled());
    }

    // ----- signed out -----

    @Test
    void signedOutIsAllOffEvenWhenTheUserOptedIn() {
        when(state.isAuthenticated()).thenReturn(false);
        when(state.isMcpEnabled()).thenReturn(true);
        when(state.isSelfHealingEnabled()).thenReturn(true);
        when(state.isAscaRealtime()).thenReturn(true);
        when(state.isOssRealtime()).thenReturn(true);
        when(state.isSecretDetectionRealtime()).thenReturn(true);
        when(state.isIacRealtime()).thenReturn(true);
        when(state.isContainersRealtime()).thenReturn(true);

        JetBrainsOnboardingValues values = SelfHealingSyncService.computeValues(state);

        assertFalse(values.isSelfHealingEnabled());
        assertFalse(values.isAscaEnabled());
        assertFalse(values.isScaEnabled());
        assertFalse(values.isSecretEnabled());
        assertFalse(values.isKicsEnabled());
        assertFalse(values.isContainersEnabled());
    }

    @Test
    void theUsersChoiceComesBackAtTheNextSignIn() {
        when(state.isSelfHealingEnabled()).thenReturn(true);
        when(state.isAuthenticated()).thenReturn(false);
        assertFalse(SelfHealingSyncService.computeValues(state).isSelfHealingEnabled());

        when(state.isAuthenticated()).thenReturn(true);
        assertTrue(SelfHealingSyncService.computeValues(state).isSelfHealingEnabled());
    }

    // ----- scanner switches -----

    @Test
    void scannerSwitchesFollowTheIdeCheckboxes() {
        signedIn();
        when(state.isAscaRealtime()).thenReturn(true);
        when(state.isOssRealtime()).thenReturn(false);
        when(state.isSecretDetectionRealtime()).thenReturn(true);
        when(state.isIacRealtime()).thenReturn(false);
        when(state.isContainersRealtime()).thenReturn(true);

        JetBrainsOnboardingValues values = SelfHealingSyncService.computeValues(state);

        assertTrue(values.isAscaEnabled());
        assertFalse(values.isScaEnabled());
        assertTrue(values.isSecretEnabled());
        assertFalse(values.isKicsEnabled());
        assertTrue(values.isContainersEnabled());
    }

    @Test
    void scannersAreOffWhenTheTenantHasMcpDisabled_LikeTheIdeScanners() {
        when(state.isAuthenticated()).thenReturn(true);
        when(state.isMcpEnabled()).thenReturn(false);
        when(state.isAscaRealtime()).thenReturn(true);
        when(state.isOssRealtime()).thenReturn(true);
        when(state.isSecretDetectionRealtime()).thenReturn(true);
        when(state.isIacRealtime()).thenReturn(true);
        when(state.isContainersRealtime()).thenReturn(true);

        JetBrainsOnboardingValues values = SelfHealingSyncService.computeValues(state);

        assertFalse(values.isAscaEnabled() || values.isScaEnabled() || values.isSecretEnabled()
                || values.isKicsEnabled() || values.isContainersEnabled());
    }

    // ----- severity threshold: the IDE's own setting, not a separate JetBrains default -----

    @Test
    void theThresholdIsTheIdeDefaultWhenNothingWasChosen() {
        signedIn();
        when(state.getDevAssistSeverityThreshold()).thenReturn(DevAssistSeverityThreshold.DEFAULT.name());

        assertEquals("high", SelfHealingSyncService.computeValues(state).getSeverityThreshold());
        assertEquals(DevAssistSeverityThreshold.HIGH, DevAssistSeverityThreshold.DEFAULT);
    }

    @Test
    void theThresholdFollowsEveryIdeLevel() {
        signedIn();
        for (DevAssistSeverityThreshold level : DevAssistSeverityThreshold.values()) {
            when(state.getDevAssistSeverityThreshold()).thenReturn(level.name());

            assertEquals(level.name().toLowerCase(), SelfHealingSyncService.computeValues(state).getSeverityThreshold());
        }
    }

    @Test
    void anUnknownOrMissingThresholdFallsBackToTheIdeDefault() {
        signedIn();
        for (String stored : new String[]{null, "", "banana"}) {
            when(state.getDevAssistSeverityThreshold()).thenReturn(stored);

            assertEquals("high", SelfHealingSyncService.computeValues(state).getSeverityThreshold(), String.valueOf(stored));
        }
    }

    @Test
    void theThresholdIsWrittenWhileSignedOutToo() {
        when(state.isAuthenticated()).thenReturn(false);
        when(state.getDevAssistSeverityThreshold()).thenReturn(DevAssistSeverityThreshold.CRITICAL.name());

        assertEquals("critical", SelfHealingSyncService.computeValues(state).getSeverityThreshold());
    }

    // ----- sync writes the file, and only the JetBrains file -----

    private SelfHealingSyncService service() {
        // The constructor subscribes to the IDE message bus; the logic under test does not need it.
        return mock(SelfHealingSyncService.class, withSettings().defaultAnswer(CALLS_REAL_METHODS));
    }

    @Test
    void syncWritesTheJetBrainsFileInTheUsersHome() throws IOException {
        signedIn();
        when(state.isSelfHealingEnabled()).thenReturn(true);
        when(state.isAscaRealtime()).thenReturn(true);

        service().sync();

        String content = content();
        assertTrue(content.contains("cx_self_healing_enabled=true\n"));
        assertTrue(content.contains("cx_asca_scanner_enabled=true\n"));
        assertTrue(content.contains("cx_severity_threshold=high\n"));
        assertFalse(Files.exists(home.resolve(".checkmarx").resolve("cx-onboarding-ide.properties")),
                "the VS Code file must never be written by the JetBrains plugin");
        assertFalse(Files.exists(home.resolve(".checkmarx").resolve("cx-onboarding.properties")),
                "the standalone CLI's file must never be written by the JetBrains plugin");
    }

    @Test
    void syncWritesOffByDefaultWhenSignedIn() throws IOException {
        signedIn();

        service().sync();

        assertTrue(content().contains("cx_self_healing_enabled=false\n"));
    }

    @Test
    void syncAfterSignOutTurnsEverythingOff() throws IOException {
        SelfHealingSyncService service = service();
        signedIn();
        when(state.isSelfHealingEnabled()).thenReturn(true);
        when(state.isAscaRealtime()).thenReturn(true);
        service.sync();
        assertTrue(content().contains("cx_self_healing_enabled=true\n"));

        when(state.isAuthenticated()).thenReturn(false);
        service.sync();

        String content = content();
        assertTrue(content.contains("cx_self_healing_enabled=false\n"));
        assertTrue(content.contains("cx_asca_scanner_enabled=false\n"));
    }

    @Test
    void syncNeverThrowsWhenTheFileCannotBeWritten() throws IOException {
        signedIn();
        Files.write(home.resolve(".checkmarx"), new byte[]{1}); // a file where the directory should be

        service().sync();
    }

    // ----- telemetry: only the user's own change, while signed in -----

    @Test
    void telemetryIsSentOnlyWhenTheUserChangesTheSettingWhileSignedIn() {
        SelfHealingSyncService service = service();
        signedIn();
        when(state.isSelfHealingEnabled()).thenReturn(false);
        service.sync();                                          // first sync: nothing to compare with
        telemetryStatic.verify(() -> TelemetryService.setUserEventDataForLogs(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()), never());

        when(state.isSelfHealingEnabled()).thenReturn(true);
        service.sync();
        telemetryStatic.verify(() -> TelemetryService.setUserEventDataForLogs("settings", "selfHealingEnabled", "", ""), times(1));

        service.sync();                                          // unchanged: no repeat
        telemetryStatic.verify(() -> TelemetryService.setUserEventDataForLogs("settings", "selfHealingEnabled", "", ""), times(1));

        when(state.isSelfHealingEnabled()).thenReturn(false);
        service.sync();
        telemetryStatic.verify(() -> TelemetryService.setUserEventDataForLogs("settings", "selfHealingDisabled", "", ""), times(1));
    }

    @Test
    void signingOutIsNotAUserChangeAndSendsNoTelemetry() {
        SelfHealingSyncService service = service();
        signedIn();
        when(state.isSelfHealingEnabled()).thenReturn(true);
        service.sync();

        when(state.isAuthenticated()).thenReturn(false);
        service.sync();

        telemetryStatic.verify(() -> TelemetryService.setUserEventDataForLogs(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()), never());
    }
}
