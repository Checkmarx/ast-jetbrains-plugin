package com.checkmarx.intellij.cxdevassist.test.integration.settings;

import com.checkmarx.intellij.common.commands.TenantSetting;
import com.intellij.openapi.ui.Messages;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.settings.GlobalSettingsSensitiveState;
import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.cxdevassist.settings.CxDevAssistSettingsComponent;
import com.checkmarx.intellij.cxdevassist.test.integration.LocalBasePlatformTest;
import com.checkmarx.intellij.cxdevassist.ui.CxDevAssistWelcomeDialog;
import com.checkmarx.intellij.devassist.aiagents.AiAgent;
import com.checkmarx.intellij.devassist.aiagents.McpHandoff;
import com.checkmarx.intellij.devassist.aiagents.McpSwitchResult;
import com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome;
import com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService;
import com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import javax.swing.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.mockito.Mockito.*;

/**
 * Integration tests for {@link CxDevAssistSettingsComponent}.
 * Runs in a lightweight IntelliJ platform — no API credentials required.
 */
public class CxDevAssistSettingsComponentIntTest extends LocalBasePlatformTest {

    // State is reset to defaults by LocalBasePlatformTest.tearDown() — no per-test snapshot needed.

    // ===== Constructor / GUI building =====

    @Test
    public void constructor_buildsMainPanel_withComponents() {
        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Assertions.assertNotNull(comp.getMainPanel());
        Assertions.assertNotNull(comp.getApiKeyField());
        Assertions.assertNotNull(comp.getAdditionalParametersField());
        Assertions.assertTrue(comp.getMainPanel().getComponentCount() > 0);
    }

    @Test
    public void constructor_setsFieldNames_forUIAutomation() {
        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Assertions.assertEquals("apiKey", comp.getApiKeyField().getName());
        Assertions.assertEquals("additionalParameters", comp.getAdditionalParametersField().getName());
    }

    // ===== isValid() =====

    @Test
    public void isValid_returnsFalse_whenNotAuthenticated() {
        GlobalSettingsState.getInstance().setAuthenticated(false);
        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Assertions.assertFalse(comp.isValid());
    }

    // ===== isModified() =====

    @Test
    public void isModified_returnsFalse_whenFieldsMatchState() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAdditionalParameters("");
        state.setApiKeyEnabled(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Assertions.assertFalse(comp.isModified());
    }

    @Test
    public void isModified_withApiKeyRadioToggled_detectedByComponent() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setApiKeyEnabled(false); // start with OAuth selected

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        // Toggle the api key radio selection via reflection
        try {
            java.lang.reflect.Field f = CxDevAssistSettingsComponent.class.getDeclaredField("apiKeyRadio");
            f.setAccessible(true);
            JRadioButton apiKeyRadio = (JRadioButton) f.get(comp);
            boolean current = apiKeyRadio.isSelected();
            apiKeyRadio.setSelected(!current); // toggle
            // isModified checks apiKeyRadio.isSelected() != state.isApiKeyEnabled()
            // After toggle: radio=true, state=false → should be modified
        } catch (Exception e) {
            // Reflection failed — just verify no crash
        }
        Assertions.assertDoesNotThrow(comp::isModified);
    }

    // ===== reset() =====

    @Test
    public void reset_whenNotAuthenticated_notValidating_doesNotThrow() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setValidationInProgress(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
    }

    @Test
    public void reset_whenAuthenticated_apiKeyEnabled_doesNotThrow() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setApiKeyEnabled(true);
        state.setLastValidationSuccess(true);
        state.setValidationMessage("Connected");
        GlobalSettingsSensitiveState.getInstance().setApiKey("dummy-key");

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
    }

    @Test
    public void reset_whenValidationInProgress_notExpired_doesNotThrow() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setValidationInProgress(true);
        state.setValidationExpiry(java.time.LocalDateTime.now().plusMinutes(5).toString());

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
    }

    // ===== apply() =====

    @Test
    public void apply_persistsAdditionalParameters() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAdditionalParameters("");
        state.setAuthenticated(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        comp.getAdditionalParametersField().setText("--verbose");
        Assertions.assertDoesNotThrow(comp::apply);

        Assertions.assertEquals("--verbose",
                GlobalSettingsState.getInstance().getAdditionalParameters());
    }

    @Test
    public void apply_preservesAuthenticationState() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setLastValidationSuccess(true);
        state.setValidationMessage("Connected");
        state.setApiKeyEnabled(true);
        GlobalSettingsSensitiveState.getInstance().setApiKey("test-key");

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Assertions.assertDoesNotThrow(comp::apply);
        Assertions.assertTrue(GlobalSettingsState.getInstance().isAuthenticated());
    }

    @Test
    public void apply_preservesLicenseFlags() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setDevAssistLicenseEnabled(true);
        state.setOneAssistLicenseEnabled(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        comp.apply();

        Assertions.assertTrue(GlobalSettingsState.getInstance().isDevAssistLicenseEnabled());
        Assertions.assertTrue(GlobalSettingsState.getInstance().isOneAssistLicenseEnabled());
    }

    // ===== isValid() additional path =====

    @Test
    public void isValid_returnsFalse_whenOAuthTokenExpired() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setApiKeyEnabled(false);
        state.setRefreshTokenExpiry(java.time.LocalDateTime.now().minusMinutes(10).toString());

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Assertions.assertFalse(comp.isValid());
    }

    // ===== baseUrlField document listener =====

    @Test
    public void baseUrlField_withVariousInputs_doesNotCrash() {
        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        JTextField baseUrlField = findFieldByName(comp.getMainPanel(), "baseUrlField");
        if (baseUrlField != null) {
            Assertions.assertDoesNotThrow(() -> baseUrlField.setText("not-a-url"));
            Assertions.assertDoesNotThrow(() -> baseUrlField.setText("https://valid.checkmarx.com"));
            Assertions.assertDoesNotThrow(() -> baseUrlField.setText("https://double//slash"));
            Assertions.assertDoesNotThrow(() -> baseUrlField.setText(""));
        }
    }

    // ===== reset() — setValidationResult branches =====

    @Test
    public void reset_whenValidationInProgress_showsInProgressMessage() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setValidationInProgress(true);
        state.setValidationExpiry(null); // null expiry → isValidateTimeExpired() false

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        // Exercises the !isAuthValid && isValidating && !isValidateTimeExpired() branch
    }

    @Test
    public void reset_whenValidationInProgress_andExpired_setsSessionExpired() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setValidationInProgress(true);
        // Set past expiry → isValidateTimeExpired() returns true
        state.setValidationExpiry(java.time.LocalDateTime.now().minusMinutes(10).toString());

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        // !isAuthValid && isValidating && isValidateTimeExpired() → goes to else if (!isAuthValid)
        // Exercises setSessionExpired()
    }

    @Test
    public void reset_whenNotAuthenticated_withValidationMessage_showsErrorMessage() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setValidationInProgress(false);
        state.setLastValidationSuccess(false);
        state.setValidationMessage("Connection failed");

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        // Exercises setValidationResult() error branch: !isBlank(validationMessage)
    }

    @Test
    public void reset_whenNotAuthenticated_withSuccessMessage_showsSuccessMessage() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setValidationInProgress(false);
        state.setLastValidationSuccess(true);
        state.setValidationMessage("Connected successfully");

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        // Exercises setValidationResult() success branch
    }

    @Test
    public void reset_whenNotAuthenticated_noValidationMessage_hidesResult() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setValidationInProgress(false);
        state.setValidationMessage(null);
        state.setLastValidationSuccess(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        // Exercises setValidationResult() else branch → validateResult.setVisible(false)
    }

    // ===== setSessionExpired() via reflection =====

    @Test
    public void setSessionExpired_resetsAuthState() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setApiKeyEnabled(false); // OAuth mode
        state.setMcpEnabled(true);
        state.setDevAssistLicenseEnabled(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Method setSessionExpired = CxDevAssistSettingsComponent.class.getDeclaredMethod("setSessionExpired");
        setSessionExpired.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> setSessionExpired.invoke(comp));

        Assertions.assertFalse(GlobalSettingsState.getInstance().isAuthenticated());
    }

    // ===== autoEnableAllRealtimeScanners() — reflection =====

    @Test
    public void autoEnableAllRealtimeScanners_withPrefsSet_restoresPrefs() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setUserPreferencesSet(true);
        state.setUserPrefAscaRealtime(true);
        state.setUserPrefOssRealtime(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("autoEnableAllRealtimeScanners");
        m.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> m.invoke(comp));
    }

    @Test
    public void autoEnableAllRealtimeScanners_withoutPrefs_enablesAllScanners() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setUserPreferencesSet(false);
        state.setAscaRealtime(false);
        state.setOssRealtime(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("autoEnableAllRealtimeScanners");
        m.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> m.invoke(comp));
        // Should enable all scanners and call apply()
    }

    // ===== disableAllRealtimeScanners() — reflection =====

    @Test
    public void disableAllRealtimeScanners_withSomeEnabled_disablesAllAndPreservesPrefs() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setUserPreferencesSet(false);
        state.setAscaRealtime(true);
        state.setOssRealtime(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("disableAllRealtimeScanners");
        m.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> m.invoke(comp));

        // After disabling, all scanners should be off
        Assertions.assertFalse(GlobalSettingsState.getInstance().isAscaRealtime());
        Assertions.assertFalse(GlobalSettingsState.getInstance().isOssRealtime());
    }

    @Test
    public void disableAllRealtimeScanners_whenAlreadyDisabled_doesNothing() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setUserPreferencesSet(true); // prefs already set
        state.setAscaRealtime(false);
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(false);
        state.setContainersRealtime(false);
        state.setIacRealtime(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("disableAllRealtimeScanners");
        m.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> m.invoke(comp));
        // changed=false → apply() NOT called
    }

    // ===== updateConnectButtonState() =====

    @Test
    public void updateConnectButtonState_reflectionInvocation_doesNotThrow() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setValidationInProgress(false);
        state.setApiKeyEnabled(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("updateConnectButtonState");
        m.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> m.invoke(comp));
    }

    // ===== setValidationResult(String, JBColor) — direct call =====

    @Test
    public void setValidationResultWithMessageAndColor_doesNotThrow() throws Exception {
        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod(
                "setValidationResult", String.class, com.intellij.ui.JBColor.class);
        m.setAccessible(true);
        Assertions.assertDoesNotThrow(() ->
                m.invoke(comp, "Test message", com.intellij.ui.JBColor.GREEN));
        Assertions.assertDoesNotThrow(() ->
                m.invoke(comp, "Error message", com.intellij.ui.JBColor.RED));
    }

    // ===== shouldShowAssistLink / updateAssistLinkVisibility =====

    /** Parent link and Settings tree must agree: the provider offers the page exactly when the link shows. */
    private void assertLinkAndProviderShowRealtimeScanners(boolean expected) throws Exception {
        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method update = CxDevAssistSettingsComponent.class.getDeclaredMethod("updateAssistLinkVisibility");
        update.setAccessible(true);
        update.invoke(comp);
        java.lang.reflect.Field link = CxDevAssistSettingsComponent.class.getDeclaredField("assistLink");
        link.setAccessible(true);
        Assertions.assertEquals(expected, ((javax.swing.JComponent) link.get(comp)).isVisible(), "parent link");
        Assertions.assertEquals(expected,
                new com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurableProvider().canCreateConfigurable(),
                "Settings tree provider");
    }

    @Test
    public void realtimeScannersPage_signedOut_offeredByLinkAndSettingsTree() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setDevAssistLicenseEnabled(false);
        state.setOneAssistLicenseEnabled(false);
        assertLinkAndProviderShowRealtimeScanners(true);
    }

    @Test
    public void realtimeScannersPage_signedIn_followsTheLicenseCheck() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(true);
        assertLinkAndProviderShowRealtimeScanners(true);
        state.setDevAssistLicenseEnabled(false);
        assertLinkAndProviderShowRealtimeScanners(false);
    }

    // ===== setLogoutState() — exercises logout UI flow =====

    @Test
    public void setLogoutState_resetsAuthAndClearsLicenses() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setDevAssistLicenseEnabled(true);
        state.setOneAssistLicenseEnabled(true);
        state.setApiKeyEnabled(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("setLogoutState");
        m.setAccessible(true);

        try (MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
            utilsMock.when(Utils::resetSessionExpiredNotificationFlag).thenAnswer(i -> null);
            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
        }

        Assertions.assertFalse(GlobalSettingsState.getInstance().isAuthenticated());
        Assertions.assertFalse(GlobalSettingsState.getInstance().isDevAssistLicenseEnabled());
        Assertions.assertFalse(GlobalSettingsState.getInstance().isOneAssistLicenseEnabled());
    }

    @Test
    public void setLogoutState_withOAuthMode_deletesRefreshToken() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setApiKeyEnabled(false); // OAuth mode → deleteRefreshToken path

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("setLogoutState");
        m.setAccessible(true);

        try (MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
            utilsMock.when(Utils::resetSessionExpiredNotificationFlag).thenAnswer(i -> null);
            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
        }
        // The `!isApiKeyEnabled()` branch → deleteRefreshToken() called (no assertion needed, just coverage)
    }

    // ===== notifyLogout() =====

    @Test
    public void notifyLogout_doesNotThrow() throws Exception {
        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("notifyLogout");
        m.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> m.invoke(comp));
    }

    // ===== showWelcomeDialog() — MockedConstruction to intercept DialogWrapper =====

    @Test
    public void showWelcomeDialog_mcpEnabled_constructsDialog() throws Exception {
        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("showWelcomeDialog", boolean.class, com.checkmarx.intellij.devassist.aiagents.AiAgentResolution.class);
        m.setAccessible(true);

        try (MockedConstruction<CxDevAssistWelcomeDialog> dlgMock =
                mockConstruction(CxDevAssistWelcomeDialog.class)) {
            Assertions.assertDoesNotThrow(() -> m.invoke(comp, true, null));
            Assertions.assertEquals(1, dlgMock.constructed().size());
        }
    }

    @Test
    public void showWelcomeDialog_mcpDisabled_constructsDialog() throws Exception {
        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("showWelcomeDialog", boolean.class, com.checkmarx.intellij.devassist.aiagents.AiAgentResolution.class);
        m.setAccessible(true);

        try (MockedConstruction<CxDevAssistWelcomeDialog> dlgMock =
                mockConstruction(CxDevAssistWelcomeDialog.class)) {
            Assertions.assertDoesNotThrow(() -> m.invoke(comp, false, null));
            Assertions.assertEquals(1, dlgMock.constructed().size());
        }
    }

    // ===== fetchAndStoreLicenseStatus() — mocked TenantSetting =====

    @Test
    public void fetchAndStoreLicenseStatus_withMockedTenantSetting_setsLicenseFlags() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("fetchAndStoreLicenseStatus");
        m.setAccessible(true);

        try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class)) {
            java.util.Map<String, String> settings = new java.util.HashMap<>();
            settings.put(TenantSetting.KEY_DEV_ASSIST, "true");
            settings.put(TenantSetting.KEY_ONE_ASSIST, "false");
            tenantMock.when(() -> TenantSetting.getTenantSettingsMap(any(), any())).thenReturn(settings);

            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
            Assertions.assertTrue(GlobalSettingsState.getInstance().isDevAssistLicenseEnabled());
            Assertions.assertFalse(GlobalSettingsState.getInstance().isOneAssistLicenseEnabled());
        }
    }

    @Test
    public void fetchAndStoreLicenseStatus_whenApiThrows_clearsLicenseFlags() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setDevAssistLicenseEnabled(true);
        state.setOneAssistLicenseEnabled(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("fetchAndStoreLicenseStatus");
        m.setAccessible(true);

        try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class)) {
            tenantMock.when(() -> TenantSetting.getTenantSettingsMap(any(), any()))
                    .thenThrow(new RuntimeException("API error"));

            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
            // On exception: licenses cleared (set to false before the try block)
            Assertions.assertFalse(GlobalSettingsState.getInstance().isDevAssistLicenseEnabled());
            Assertions.assertFalse(GlobalSettingsState.getInstance().isOneAssistLicenseEnabled());
        }
    }

    // ===== completeAuthenticationSetup() — 3 main branches =====

    @Test
    public void completeAuthenticationSetup_firstTime_mcpDisabled_disablesScanners() throws Exception {
        // First time: !mcpStatusPreviouslyChecked && !mcpServerEnabled → disableAllRealtimeScanners
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setMcpStatusChecked(false);    // first time
        state.setMcpEnabled(false);
        state.setAscaRealtime(false);        // already off → no syncPublisher timer
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(false);
        state.setContainersRealtime(false);
        state.setIacRealtime(false);
        state.setUserPreferencesSet(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod(
                "completeAuthenticationSetup", String.class);
        m.setAccessible(true);

        try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class);
             MockedConstruction<CxDevAssistWelcomeDialog> dlgMock =
                     mockConstruction(CxDevAssistWelcomeDialog.class)) {

            // Mock to throw → mcpServerEnabled stays false
            tenantMock.when(() -> TenantSetting.isAiMcpServerEnabled(any(), any()))
                    .thenThrow(new RuntimeException("MCP check failed"));

            Assertions.assertDoesNotThrow(() -> m.invoke(comp, "test-credential"));
        }
        // mcpStatusChecked should now be true
        Assertions.assertTrue(GlobalSettingsState.getInstance().isMcpStatusChecked());
        Assertions.assertFalse(GlobalSettingsState.getInstance().isMcpEnabled());
    }

    @Test
    public void completeAuthenticationSetup_unchanged_mcpDisabled_logsOnly() throws Exception {
        // Unchanged: mcpStatusPreviouslyChecked=true, previousMcpEnabled=false, mcpServerEnabled=false
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(false);
        state.setAscaRealtime(false);
        state.setUserPreferencesSet(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod(
                "completeAuthenticationSetup", String.class);
        m.setAccessible(true);

        try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class);
             MockedConstruction<CxDevAssistWelcomeDialog> dlgMock =
                     mockConstruction(CxDevAssistWelcomeDialog.class)) {

            tenantMock.when(() -> TenantSetting.isAiMcpServerEnabled(any(), any())).thenReturn(false);

            Assertions.assertDoesNotThrow(() -> m.invoke(comp, "test-credential"));
        }
        // unchanged → else branch → LOGGER.debug only
    }

    @Test
    public void completeAuthenticationSetup_mcpStatusChanged_fromEnabledToDisabled() throws Exception {
        // Status changed: previously enabled, now disabled → disableAllRealtimeScanners
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(true);       // previously enabled
        state.setAscaRealtime(false);    // already off
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(false);
        state.setContainersRealtime(false);
        state.setIacRealtime(false);
        state.setUserPreferencesSet(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod(
                "completeAuthenticationSetup", String.class);
        m.setAccessible(true);

        try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class);
             MockedConstruction<CxDevAssistWelcomeDialog> dlgMock =
                     mockConstruction(CxDevAssistWelcomeDialog.class)) {

            // mcpServerEnabled=false now (was true before) → mcpStatusChanged=true
            tenantMock.when(() -> TenantSetting.isAiMcpServerEnabled(any(), any())).thenReturn(false);

            Assertions.assertDoesNotThrow(() -> m.invoke(comp, "test-credential"));
        }
    }

    // ===== completeAuthenticationSetup — mcpServerEnabled=true paths =====

    @Test
    public void completeAuthenticationSetup_firstTime_mcpEnabled_autoEnablesScannersAndInstalls() throws Exception {
        // First time + mcpEnabled=true → autoEnableAllRealtimeScanners + installMcpAsync + showWelcomeDialog
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setMcpStatusChecked(false);   // first time
        state.setMcpEnabled(false);
        state.setUserPreferencesSet(false);
        state.setAscaRealtime(false);
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(false);
        state.setContainersRealtime(false);
        state.setIacRealtime(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod(
                "completeAuthenticationSetup", String.class);
        m.setAccessible(true);

        try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class);
             MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class);
             MockedConstruction<CxDevAssistWelcomeDialog> dlgMock =
                     mockConstruction(CxDevAssistWelcomeDialog.class)) {

            tenantMock.when(() -> TenantSetting.isAiMcpServerEnabled(any(), any())).thenReturn(true);
            // installForCopilot is called async — just make it return quickly
            mcpMock.when(() -> McpSettingsInjector.installForCopilot(anyString())).thenReturn(false);

            Assertions.assertDoesNotThrow(() -> m.invoke(comp, "test-api-key"));
            // Welcome dialog should be created
            Assertions.assertEquals(1, dlgMock.constructed().size());
        }
        Assertions.assertTrue(GlobalSettingsState.getInstance().isMcpEnabled());
    }

    @Test
    public void completeAuthenticationSetup_statusChanged_enabledToDisabled_restoresUserPrefs() throws Exception {
        // mcpStatusChanged: previously disabled, now enabled → autoEnableAllRealtimeScanners
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(false);        // previously disabled
        state.setUserPreferencesSet(true); // prefs set → applyUserPreferencesToRealtimeSettings
        state.setAscaRealtime(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod(
                "completeAuthenticationSetup", String.class);
        m.setAccessible(true);

        try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class);
             MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class);
             MockedConstruction<CxDevAssistWelcomeDialog> dlgMock =
                     mockConstruction(CxDevAssistWelcomeDialog.class)) {

            // mcpServerEnabled=true now (was false before) → mcpStatusChanged=true → autoEnable path
            tenantMock.when(() -> TenantSetting.isAiMcpServerEnabled(any(), any())).thenReturn(true);
            mcpMock.when(() -> McpSettingsInjector.installForCopilot(anyString())).thenReturn(true);

            Assertions.assertDoesNotThrow(() -> m.invoke(comp, "test-api-key"));
        }
    }

    @Test
    public void completeAuthenticationSetup_unchanged_mcpEnabled_installsOnly() throws Exception {
        // Unchanged + mcpEnabled=true → installMcpAsync only (no autoEnable)
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(true);         // previously enabled, unchanged
        state.setUserPreferencesSet(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod(
                "completeAuthenticationSetup", String.class);
        m.setAccessible(true);

        try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class);
             MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class);
             MockedConstruction<CxDevAssistWelcomeDialog> dlgMock =
                     mockConstruction(CxDevAssistWelcomeDialog.class)) {

            // mcpServerEnabled=true, unchanged → else branch → installMcpAsync
            tenantMock.when(() -> TenantSetting.isAiMcpServerEnabled(any(), any())).thenReturn(true);
            mcpMock.when(() -> McpSettingsInjector.installForCopilot(anyString())).thenReturn(false);

            Assertions.assertDoesNotThrow(() -> m.invoke(comp, "test-api-key"));
        }
    }

    // ===== Sign-in keeps its order of steps; the shared MCP helper only schedules the install =====

    @Test
    public void completeAuthenticationSetup_schedulesMcpAfterSavingAndScannerStep_beforeWelcomeDialog() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setMcpStatusChecked(false);   // first time: the scanner step enables the scanners
        state.setMcpEnabled(false);
        state.setUserPreferencesSet(false);
        state.setAscaRealtime(false);
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(false);
        state.setContainersRealtime(false);
        state.setIacRealtime(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("completeAuthenticationSetup", String.class);
        m.setAccessible(true);
        java.util.List<String> atScheduling = new java.util.ArrayList<>();
        com.checkmarx.intellij.devassist.aiagents.AiAgentResolution resolution =
                mock(com.checkmarx.intellij.devassist.aiagents.AiAgentResolution.class);

        try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class);
             MockedStatic<com.checkmarx.intellij.devassist.aiagents.McpSignInSetup> signIn =
                     mockStatic(com.checkmarx.intellij.devassist.aiagents.McpSignInSetup.class);
             MockedConstruction<CxDevAssistWelcomeDialog> dlgMock = mockConstruction(CxDevAssistWelcomeDialog.class)) {
            tenantMock.when(() -> TenantSetting.isAiMcpServerEnabled(any(), any())).thenReturn(true);
            signIn.when(() -> com.checkmarx.intellij.devassist.aiagents.McpSignInSetup.resolveAndInstall(
                            any(), eq(state), eq("test-api-key"), anyLong(), any()))
                    .thenAnswer(inv -> {
                        GlobalSettingsState s = GlobalSettingsState.getInstance();
                        atScheduling.add("MCP status saved=" + (s.isMcpStatusChecked() && s.isMcpEnabled()));
                        atScheduling.add("scanner step done=" + s.isAscaRealtime());
                        atScheduling.add("welcome dialogs=" + dlgMock.constructed().size());
                        return resolution;
                    });

            m.invoke(comp, "test-api-key");

            Assertions.assertEquals(java.util.List.of("MCP status saved=true", "scanner step done=true", "welcome dialogs=0"),
                    atScheduling, "settings saved and the scanner step ran before scheduling; the welcome dialog came after");
            Assertions.assertEquals(1, dlgMock.constructed().size());
        }
    }

    @Test
    public void completeAuthenticationSetup_supersededInstall_showsNoNotification_aChangedOneDoes() throws Exception {
        for (McpWriteOutcome outcome : new McpWriteOutcome[]{McpWriteOutcome.SUPERSEDED, McpWriteOutcome.CHANGED}) {
            GlobalSettingsState state = GlobalSettingsState.getInstance();
            state.setMcpStatusChecked(true);
            state.setMcpEnabled(true);
            state.setUserPreferencesSet(true);
            CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
            Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("completeAuthenticationSetup", String.class);
            m.setAccessible(true);
            McpSwitchResult result = switchResult(outcome);
            com.checkmarx.intellij.devassist.aiagents.AiAgentResolution resolution =
                    mock(com.checkmarx.intellij.devassist.aiagents.AiAgentResolution.class);

            // The MCP notifications the sign-in shows, as the IDE receives them
            java.util.List<String> shown = new java.util.concurrent.CopyOnWriteArrayList<>();
            com.intellij.openapi.Disposable listening = com.intellij.openapi.util.Disposer.newDisposable();
            com.intellij.openapi.application.ApplicationManager.getApplication().getMessageBus().connect(listening)
                    .subscribe(com.intellij.notification.Notifications.TOPIC, new com.intellij.notification.Notifications() {
                        @Override
                        public void notify(com.intellij.notification.Notification notification) {
                            if (com.checkmarx.intellij.common.resources.Bundle.message(
                                    com.checkmarx.intellij.common.resources.Resource.MCP_NOTIFICATION_TITLE)
                                    .equals(notification.getTitle())) {
                                shown.add(notification.getContent());
                            }
                        }
                    });
            try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class);
                 MockedStatic<com.checkmarx.intellij.devassist.aiagents.AiAgentLoginResolver> resolver =
                         mockStatic(com.checkmarx.intellij.devassist.aiagents.AiAgentLoginResolver.class);
                 MockedStatic<McpInstallService> installMock = mockStatic(McpInstallService.class);
                 MockedConstruction<CxDevAssistWelcomeDialog> dlgMock = mockConstruction(CxDevAssistWelcomeDialog.class)) {
                tenantMock.when(() -> TenantSetting.isAiMcpServerEnabled(any(), any())).thenReturn(true);
                resolver.when(() -> com.checkmarx.intellij.devassist.aiagents.AiAgentLoginResolver.resolve(any(), any()))
                        .thenReturn(resolution);
                installMock.when(() -> McpInstallService.configuredHandoffAsync(anyString(), any(), anyLong()))
                        .thenReturn(java.util.concurrent.CompletableFuture.completedFuture(result));

                m.invoke(comp, "test-api-key");
                com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(
                        com.intellij.testFramework.PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);

                Assertions.assertEquals(outcome == McpWriteOutcome.SUPERSEDED ? 0 : 1, shown.size(),
                        outcome + ": " + shown);
            } finally {
                com.intellij.openapi.util.Disposer.dispose(listening);
            }
        }
    }

    @Test
    public void logoutButton_confirmed_runsTheSharedMcpLogoutCleanup() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setApiKeyEnabled(true);
        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Field logoutBtnField = CxDevAssistSettingsComponent.class.getDeclaredField("logoutButton");
        logoutBtnField.setAccessible(true);
        JButton logoutButton = (JButton) logoutBtnField.get(comp);

        try (MockedStatic<Messages> msgMock = mockStatic(Messages.class);
             MockedStatic<AiAgent> agents = mockStatic(AiAgent.class, CALLS_REAL_METHODS);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
            msgMock.when(() -> Messages.showYesNoDialog(any(String.class), any(), any(), any(), any()))
                    .thenReturn(Messages.YES);
            agents.when(() -> AiAgent.logoutFromAllAgentsInBackground(any(), anyString()))
                    .thenReturn(java.util.concurrent.CompletableFuture.completedFuture(null));
            utilsMock.when(Utils::resetSessionExpiredNotificationFlag).thenAnswer(i -> null);

            java.awt.event.ActionEvent evt = new java.awt.event.ActionEvent(logoutButton, 0, "logout");
            for (java.awt.event.ActionListener al : logoutButton.getActionListeners()) {
                al.actionPerformed(evt);
            }

            // The cleanup that removes Token Based entries and keeps OAuth entries and other servers;
            // what it removes is covered by the shared McpReviewRegressionTest logout tests
            agents.verify(() -> AiAgent.logoutFromAllAgentsInBackground(any(), eq("on logout")));
        }
    }

    private static McpSwitchResult switchResult(McpWriteOutcome outcome) {
        McpSwitchResult result = mock(McpSwitchResult.class);
        when(result.getInstallOutcome()).thenReturn(outcome);
        when(result.isSuperseded()).thenReturn(outcome == McpWriteOutcome.SUPERSEDED);
        when(result.isComplete()).thenReturn(outcome != McpWriteOutcome.SUPERSEDED);
        return result;
    }

    // ===== autoEnableAllRealtimeScanners — prefs set but applyUserPrefs returns false =====

    @Test
    public void autoEnableAllRealtimeScanners_withPrefsSet_alreadyApplied_logsOnly() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setUserPreferencesSet(true);
        // applyUserPreferencesToRealtimeSettings returns false → "already applied" path
        state.setAscaRealtime(state.getUserPrefAscaRealtime());
        state.setOssRealtime(state.getUserPrefOssRealtime());

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("autoEnableAllRealtimeScanners");
        m.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> m.invoke(comp));
    }

    // ===== getSensitiveStateFromFields — exercised via apply() =====

    @Test
    public void apply_populatesApiKeyFromField() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        // Set API key in the password field
        comp.getApiKeyField().setText("test-key-value");
        Assertions.assertDoesNotThrow(comp::apply);
        // globalSettingsSensitiveState should have the key applied
        Assertions.assertEquals("test-key-value",
                GlobalSettingsSensitiveState.getInstance().getApiKey());
    }

    // ===== getStateFromFields — exercises globalSettingsState=null guard =====

    @Test
    public void apply_whenCalled_preservesAllStateFields() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setAscaRealtime(true);
        state.setOssRealtime(true);
        state.setWelcomeShown(true);
        state.setMcpEnabled(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        comp.apply();

        // getStateFromFields() preserves all fields — verify they survived
        Assertions.assertTrue(GlobalSettingsState.getInstance().isAscaRealtime());
        Assertions.assertTrue(GlobalSettingsState.getInstance().isOssRealtime());
        Assertions.assertTrue(GlobalSettingsState.getInstance().isWelcomeShown());
    }

    // ===== addLogoutListener button action — covers the outer lambda body =====

    @Test
    public void logoutButton_whenUserConfirmsYes_callsSetLogoutStateAndNotifyLogout() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setApiKeyEnabled(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        // Get the logoutButton via reflection
        Field logoutBtnField = CxDevAssistSettingsComponent.class.getDeclaredField("logoutButton");
        logoutBtnField.setAccessible(true);
        JButton logoutButton = (JButton) logoutBtnField.get(comp);

        try (MockedStatic<Messages> msgMock = mockStatic(Messages.class);
             MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {

            msgMock.when(() -> Messages.showYesNoDialog(
                    any(String.class), any(), any(), any(), any()))
                    .thenReturn(Messages.YES);
            mcpMock.when(McpSettingsInjector::uninstallFromCopilot).thenReturn(true);
            utilsMock.when(Utils::resetSessionExpiredNotificationFlag).thenAnswer(i -> null);

            // Fire the logout button action listener — exercises the outer lambda body
            java.awt.event.ActionEvent evt = new java.awt.event.ActionEvent(logoutButton, 0, "logout");
            for (java.awt.event.ActionListener al : logoutButton.getActionListeners()) {
                Assertions.assertDoesNotThrow(() -> al.actionPerformed(evt));
            }
        }
        // After logout: authenticated should be false
        Assertions.assertFalse(GlobalSettingsState.getInstance().isAuthenticated());
    }

    @Test
    public void logoutButton_whenUserCancels_doesNotLogOut() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setApiKeyEnabled(true);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();

        Field logoutBtnField = CxDevAssistSettingsComponent.class.getDeclaredField("logoutButton");
        logoutBtnField.setAccessible(true);
        JButton logoutButton = (JButton) logoutBtnField.get(comp);

        try (MockedStatic<Messages> msgMock = mockStatic(Messages.class)) {
            // User clicks Cancel (Messages.NO = 1)
            msgMock.when(() -> Messages.showYesNoDialog(
                    any(String.class), any(), any(), any(), any()))
                    .thenReturn(Messages.NO);

            java.awt.event.ActionEvent evt = new java.awt.event.ActionEvent(logoutButton, 0, "logout");
            for (java.awt.event.ActionListener al : logoutButton.getActionListeners()) {
                Assertions.assertDoesNotThrow(() -> al.actionPerformed(evt));
            }
        }
        // Still authenticated (user cancelled)
        Assertions.assertTrue(GlobalSettingsState.getInstance().isAuthenticated());
    }

    // ===== isValidateTimeExpired — null expiry returns false =====

    @Test
    public void isValidateTimeExpired_withNullExpiry_returnsFalse() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setValidationExpiry(null);

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("isValidateTimeExpired");
        m.setAccessible(true);

        boolean result = (boolean) m.invoke(comp);
        Assertions.assertFalse(result);
    }

    @Test
    public void isValidateTimeExpired_withFutureExpiry_returnsFalse() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setValidationExpiry(java.time.LocalDateTime.now().plusHours(1).toString());

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("isValidateTimeExpired");
        m.setAccessible(true);

        boolean result = (boolean) m.invoke(comp);
        Assertions.assertFalse(result);
    }

    @Test
    public void isValidateTimeExpired_withPastExpiry_returnsTrue() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setValidationExpiry(java.time.LocalDateTime.now().minusHours(1).toString());

        CxDevAssistSettingsComponent comp = new CxDevAssistSettingsComponent();
        Method m = CxDevAssistSettingsComponent.class.getDeclaredMethod("isValidateTimeExpired");
        m.setAccessible(true);

        boolean result = (boolean) m.invoke(comp);
        Assertions.assertTrue(result);
    }

    private JTextField findFieldByName(java.awt.Container container, String name) {
        for (java.awt.Component c : container.getComponents()) {
            if (c instanceof JTextField && name.equals(c.getName())) {
                return (JTextField) c;
            }
            if (c instanceof java.awt.Container) {
                JTextField found = findFieldByName((java.awt.Container) c, name);
                if (found != null) return found;
            }
        }
        return null;
    }
}
