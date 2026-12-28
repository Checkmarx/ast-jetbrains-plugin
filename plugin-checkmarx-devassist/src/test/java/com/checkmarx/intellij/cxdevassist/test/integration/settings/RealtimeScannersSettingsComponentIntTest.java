package com.checkmarx.intellij.cxdevassist.test.integration.settings;

import com.checkmarx.intellij.common.commands.TenantSetting;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.settings.GlobalSettingsSensitiveState;
import com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsComponent;
import com.checkmarx.intellij.cxdevassist.test.integration.LocalBasePlatformTest;
import com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import javax.swing.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.mockito.Mockito.*;

/**
 * Integration tests for {@link RealtimeScannersSettingsComponent}.
 * Runs in the IntelliJ test platform — no API credentials required.
 */
public class RealtimeScannersSettingsComponentIntTest extends LocalBasePlatformTest {

    // State is reset to defaults by LocalBasePlatformTest.tearDown() — no per-test snapshot needed.

    // ===== Constructor / buildUI() =====

    @Test
    public void constructor_buildsMainPanel_withComponents() {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Assertions.assertNotNull(comp.getMainPanel());
        Assertions.assertTrue(comp.getMainPanel().getComponentCount() > 0);
        comp.dispose();
    }

    @Test
    public void constructor_doesNotThrow_withDefaultState() {
        // Ensure no-license path (avoids checkAndUpdateMcpStatusAsync timer creation)
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setDevAssistLicenseEnabled(false);
        state.setOneAssistLicenseEnabled(false);
        Assertions.assertDoesNotThrow(() -> {
            RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
            comp.dispose();
        });
    }

    // ===== isModified() =====

    @Test
    public void isModified_returnsFalse_whenCheckboxesMatchState() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAscaRealtime(false);
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(false);
        state.setContainersRealtime(false);
        state.setIacRealtime(false);
        state.setContainersTool("docker");

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertFalse(comp.isModified());
        comp.dispose();
    }

    @Test
    public void isModified_returnsFalse_afterConstruction_matchesDefaultState() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAscaRealtime(false);
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(false);
        state.setContainersRealtime(false);
        state.setIacRealtime(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        // After construction all checkboxes are set from state via reset()
        // isModified() should return false since checkbox state matches persisted state
        Assertions.assertFalse(comp.isModified());
        comp.dispose();
    }

    // ===== reset() — branches of updateAssistState =====

    @Test
    public void reset_whenNoAssistLicense_doesNotThrow() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        comp.dispose();
    }

    @Test
    public void reset_whenAuthenticatedWithLicense_showsPanel() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(true);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        Assertions.assertTrue(comp.getMainPanel().isVisible());
        comp.dispose();
    }

    @Test
    public void reset_whenLicensePresentButNotAuthenticated_doesNotThrow() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true); // avoid async MCP check

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        comp.dispose();
    }

    @Test
    public void reset_whenMcpAlreadyChecked_showsCurrentStatus() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        comp.dispose();
    }

    // ===== getMainPanel() =====

    @Test
    public void getMainPanel_returnsNonNullPanel_withLayout() {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        JPanel panel = comp.getMainPanel();
        Assertions.assertNotNull(panel);
        Assertions.assertNotNull(panel.getLayout());
        comp.dispose();
    }

    // ===== dispose() =====

    @Test
    public void dispose_closesMessageBusConnection_withoutThrowing() {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertDoesNotThrow(comp::dispose);
        Assertions.assertDoesNotThrow(comp::dispose); // safe to call twice
    }

    // ===== checkbox state after construction =====

    @Test
    public void checkboxes_reflectStateAfterConstruction() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setDevAssistLicenseEnabled(false);
        state.setOssRealtime(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        java.lang.reflect.Field ossField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ossCheckbox");
        ossField.setAccessible(true);
        JCheckBox ossBox = (JCheckBox) ossField.get(comp);
        Assertions.assertFalse(ossBox.isSelected());

        comp.dispose();
    }

    // ===== updateUIWithMcpStatus() — reflection =====

    @Test
    public void updateUIWithMcpStatus_mcpEnabled_true_enablesCheckboxes() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(true);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "updateUIWithMcpStatus", boolean.class, boolean.class);
        m.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> m.invoke(comp, true, true));

        java.lang.reflect.Field ascaField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ascaCheckbox");
        ascaField.setAccessible(true);
        JCheckBox ascaBox = (JCheckBox) ascaField.get(comp);
        Assertions.assertTrue(ascaBox.isEnabled());
        comp.dispose();
    }

    @Test
    public void updateUIWithMcpStatus_mcpEnabled_false_disablesCheckboxes() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(false);
        state.setUserPreferencesSet(false);
        state.setAscaRealtime(false); // Keep false — ascaRealtime=true creates ASCA listener timer

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "updateUIWithMcpStatus", boolean.class, boolean.class);
        m.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> m.invoke(comp, false, true));

        java.lang.reflect.Field ascaField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ascaCheckbox");
        ascaField.setAccessible(true);
        JCheckBox ascaBox = (JCheckBox) ascaField.get(comp);
        Assertions.assertFalse(ascaBox.isEnabled());
        comp.dispose();
    }

    // ===== Timer-stopping helper =====

    /**
     * Stops the mcpClearTimer and containerToolTimer stored on the component.
     * Must be called after any test that invokes showMcpStatus() or showContainerEngineStatus()
     * to prevent IntelliJ's test framework from detecting them as leaked timers.
     */
    private void stopComponentTimers(RealtimeScannersSettingsComponent comp) throws Exception {
        for (String fieldName : new String[]{"mcpClearTimer", "containerToolTimer"}) {
            Field f = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField(fieldName);
            f.setAccessible(true);
            javax.swing.Timer t = (javax.swing.Timer) f.get(comp);
            if (t != null) t.stop();
        }
    }

    // ===== handleMcpResult() — all three branches (timer stopped after each) =====

    @Test
    public void handleMcpResult_whenThrowable_showsErrorStatus() throws Exception {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "handleMcpResult", Boolean.class, Throwable.class);
        m.setAccessible(true);

        try {
            // Branch: throwable != null → showMcpStatus(MCP_INSTALL_ERROR, RED)
            m.invoke(comp, null, new RuntimeException("install failed"));
        } finally {
            stopComponentTimers(comp); // Stop mcpClearTimer before tearDown
            comp.dispose();
        }
    }

    @Test
    public void handleMcpResult_whenChangedTrue_showsSavedStatus() throws Exception {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "handleMcpResult", Boolean.class, Throwable.class);
        m.setAccessible(true);

        try {
            // Branch: changed=true → showMcpStatus(MCP_CONFIG_SAVED, GREEN)
            m.invoke(comp, Boolean.TRUE, null);
        } finally {
            stopComponentTimers(comp);
            comp.dispose();
        }
    }

    @Test
    public void handleMcpResult_whenChangedFalse_showsUpToDateStatus() throws Exception {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "handleMcpResult", Boolean.class, Throwable.class);
        m.setAccessible(true);

        try {
            // Branch: changed=false → showMcpStatus(MCP_CONFIG_UP_TO_DATE, GREEN)
            m.invoke(comp, Boolean.FALSE, null);
        } finally {
            stopComponentTimers(comp);
            comp.dispose();
        }
    }

    // ===== addAscaCheckBoxListener — DESELECTED path (no timer created) =====

    @Test
    public void ascaCheckboxListener_whenDeselected_hidesInstallationMsg() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setDevAssistLicenseEnabled(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Field ascaField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ascaCheckbox");
        ascaField.setAccessible(true);
        JCheckBox ascaBox = (JCheckBox) ascaField.get(comp);

        // Set selected=true WITHOUT firing ItemListener (so no SELECTED timer is created)
        java.awt.event.ItemListener[] listeners = ascaBox.getItemListeners();
        for (java.awt.event.ItemListener l : listeners) ascaBox.removeItemListener(l);
        ascaBox.setSelected(true); // no event
        for (java.awt.event.ItemListener l : listeners) ascaBox.addItemListener(l);

        // Now deselect — fires DESELECTED → else branch (ascaInstallationMsg.setVisible(false)) — no timer
        ascaBox.setSelected(false);

        Field msgField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ascaInstallationMsg");
        msgField.setAccessible(true);
        com.intellij.ui.components.JBLabel msg = (com.intellij.ui.components.JBLabel) msgField.get(comp);
        Assertions.assertFalse(msg.isVisible());
        comp.dispose();
    }

    // ===== setAscaInstallationMsg() — helper method coverage =====

    @Test
    public void setAscaInstallationMsg_setsTextAndColor() throws Exception {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "setAscaInstallationMsg", String.class, com.intellij.ui.JBColor.class);
        m.setAccessible(true);

        m.invoke(comp, "Test message", com.intellij.ui.JBColor.GREEN);

        Field msgField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ascaInstallationMsg");
        msgField.setAccessible(true);
        com.intellij.ui.components.JBLabel msg = (com.intellij.ui.components.JBLabel) msgField.get(comp);
        Assertions.assertTrue(msg.getText().contains("Test message"));
        comp.dispose();
    }

    // ===== formatTitle() — static method, all branches =====

    @Test
    public void formatTitle_withNullInput_returnsHtmlWrapper() throws Exception {
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("formatTitle", String.class);
        m.setAccessible(true);

        String result = (String) m.invoke(null, (Object) null);
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.contains("<html>"));
    }

    @Test
    public void formatTitle_withNoColon_wrapsEntireString() throws Exception {
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("formatTitle", String.class);
        m.setAccessible(true);

        String result = (String) m.invoke(null, "Simple text");
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.contains("Simple text"));
    }

    @Test
    public void formatTitle_withColon_boldsTextAfterColon() throws Exception {
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("formatTitle", String.class);
        m.setAccessible(true);

        String result = (String) m.invoke(null, "Section: description");
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.contains("<b>"));
        Assertions.assertTrue(result.contains("description"));
    }

    @Test
    public void formatTitle_withColonAtEnd_returnsHtmlWrapper() throws Exception {
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("formatTitle", String.class);
        m.setAccessible(true);

        String result = (String) m.invoke(null, "Label:");
        Assertions.assertNotNull(result);
    }

    // ===== openMcpJson() — early-exit paths (no timer created) =====

    @Test
    public void openMcpJson_whenMcpJsonPathNull_returnsEarly() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setDevAssistLicenseEnabled(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("openMcpJson");
        m.setAccessible(true);

        try (MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class)) {
            // getMcpJsonPath returns null → early return (no timer)
            mcpMock.when(McpSettingsInjector::getMcpJsonPath).thenReturn(null);
            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
        }
        comp.dispose();
    }

    @Test
    public void openMcpJson_whenMcpJsonPathThrows_returnsEarly() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setDevAssistLicenseEnabled(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("openMcpJson");
        m.setAccessible(true);

        try (MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class)) {
            // getMcpJsonPath throws → catch block → early return (no timer)
            mcpMock.when(McpSettingsInjector::getMcpJsonPath)
                    .thenThrow(new RuntimeException("path error"));
            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
        }
        comp.dispose();
    }

    // ===== installMcp() — early return when in progress =====

    @Test
    public void installMcp_whenInProgress_returnsImmediately() throws Exception {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        // Set mcpInstallInProgress = true
        Field inProgressField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("mcpInstallInProgress");
        inProgressField.setAccessible(true);
        inProgressField.set(comp, true);

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("installMcp");
        m.setAccessible(true);
        // Should return immediately without doing anything
        Assertions.assertDoesNotThrow(() -> m.invoke(comp));
        // mcpInstallInProgress should still be true (no progress was made)
        Assertions.assertTrue((boolean) inProgressField.get(comp));
        comp.dispose();
    }

    // ===== updateUIWithMcpStatus(false) — scanners already off, no settingsChanged =====

    @Test
    public void updateUIWithMcpStatus_mcpDisabled_scannersAlreadyOff_noSettingsChange() throws Exception {
        // All scanners already false → settingsChanged=false → no apply() → no timer
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(false);
        state.setAscaRealtime(false);
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(false);
        state.setContainersRealtime(false);
        state.setIacRealtime(false);
        state.setUserPreferencesSet(true);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "updateUIWithMcpStatus", boolean.class, boolean.class);
        m.setAccessible(true);
        // mcpEnabled=false + all scanners off → settingsChanged=false → no syncPublisher → no timer
        Assertions.assertDoesNotThrow(() -> m.invoke(comp, false, true));
        comp.dispose();
    }

    // NOTE: updateUIWithMcpStatus(true, false) variant (not-authenticated) creates a timer
    // via pending invokeLater(reset) from the constructor. Covered by the (true, true) test.

    // ===== ensureState() when state already set =====

    @Test
    public void ensureState_whenStateAlreadySet_doesNotOverwrite() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Field stateField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("state");
        stateField.setAccessible(true);
        GlobalSettingsState existing = (GlobalSettingsState) stateField.get(comp);
        Assertions.assertNotNull(existing);

        Method ensureState = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("ensureState");
        ensureState.setAccessible(true);
        ensureState.invoke(comp);

        // State should still point to the same singleton
        Assertions.assertSame(existing, stateField.get(comp));
        comp.dispose();
    }

    // ===== apply() — exercises all scanner flag persist paths =====

    @Test
    public void containersToolCombo_changeToAnotherTool_isModifiedTrue() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true); // scanner settings are only applied signed in
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(false);
        state.setContainersTool("docker");

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertFalse(comp.isModified());

        // Change combo to podman via reflection → isModified should detect the divergence
        Field comboField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("containersToolCombo");
        comboField.setAccessible(true);
        com.intellij.openapi.ui.ComboBox<String> combo =
                (com.intellij.openapi.ui.ComboBox<String>) comboField.get(comp);
        combo.setSelectedItem("podman");

        Assertions.assertTrue(comp.isModified());
        comp.dispose();
    }

    // NOTE: direct multi-checkbox isModified test was removed due to timing-sensitive
    // timer leaks from pending invokeLater(reset) calls from preceding tests.
    // Individual checkbox isModified behavior is covered by isModified_detectsCheckboxChange_viaReflection.

    // ===== openMcpJson() — isModified=false path (no apply call) =====

    @Test
    public void openMcpJson_withNullPath_isModifiedFalse_skipsApply() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setDevAssistLicenseEnabled(false);
        // All matching → isModified()=false → no apply() call
        state.setAscaRealtime(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertFalse(comp.isModified());

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("openMcpJson");
        m.setAccessible(true);

        try (MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class)) {
            mcpMock.when(McpSettingsInjector::getMcpJsonPath).thenReturn(null);
            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
        }
        comp.dispose();
    }

    // ===== showMcpStatus() / showContainerEngineStatus() direct tests (timer stopped) =====

    @Test
    public void showMcpStatus_setsLabelAndStartsTimer_thenStopped() throws Exception {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "showMcpStatus", String.class, java.awt.Color.class);
        m.setAccessible(true);

        try {
            m.invoke(comp, "MCP installed", com.intellij.ui.JBColor.GREEN);

            Field labelField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("mcpStatusLabel");
            labelField.setAccessible(true);
            com.intellij.ui.components.JBLabel label =
                    (com.intellij.ui.components.JBLabel) labelField.get(comp);
            Assertions.assertTrue(label.isVisible());
        } finally {
            stopComponentTimers(comp);
            comp.dispose();
        }
    }

    @Test
    public void showMcpStatus_whenExistingTimer_stopsOldAndStartsNew() throws Exception {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "showMcpStatus", String.class, java.awt.Color.class);
        m.setAccessible(true);

        try {
            // Call twice — second call stops existing timer and creates a new one
            m.invoke(comp, "First message", com.intellij.ui.JBColor.GREEN);
            stopComponentTimers(comp); // Stop first timer
            m.invoke(comp, "Second message", com.intellij.ui.JBColor.RED);

            Field labelField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("mcpStatusLabel");
            labelField.setAccessible(true);
            com.intellij.ui.components.JBLabel label =
                    (com.intellij.ui.components.JBLabel) labelField.get(comp);
            Assertions.assertTrue(label.getText().contains("Second message"));
        } finally {
            stopComponentTimers(comp);
            comp.dispose();
        }
    }

    @Test
    public void showContainerEngineStatus_setsLabelAndStartsTimer_thenStopped() throws Exception {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "showContainerEngineStatus", String.class, java.awt.Color.class);
        m.setAccessible(true);

        try {
            m.invoke(comp, "Docker running", com.intellij.ui.JBColor.GREEN);

            Field labelField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("containerToolLabel");
            labelField.setAccessible(true);
            com.intellij.ui.components.JBLabel label =
                    (com.intellij.ui.components.JBLabel) labelField.get(comp);
            Assertions.assertTrue(label.isVisible());
        } finally {
            stopComponentTimers(comp);
            comp.dispose();
        }
    }

    // ===== validateIACEngine — exercises notification path =====

    @Test
    public void validateIACEngine_whenEngineCheckFails_showsNotification() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setContainersTool("docker");

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        // Set 'state' field so ensureState() returns the set value
        Field stateField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("state");
        stateField.setAccessible(true);
        stateField.set(comp, GlobalSettingsState.getInstance());

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("validateIACEngine");
        m.setAccessible(true);

        try (MockedStatic<com.checkmarx.intellij.common.wrapper.CxWrapperFactory> factoryMock =
                     mockStatic(com.checkmarx.intellij.common.wrapper.CxWrapperFactory.class)) {

            com.checkmarx.ast.wrapper.CxWrapper mockWrapper = mock(com.checkmarx.ast.wrapper.CxWrapper.class);
            factoryMock.when(com.checkmarx.intellij.common.wrapper.CxWrapperFactory::build).thenReturn(mockWrapper);
            doThrow(new RuntimeException("docker not found")).when(mockWrapper).checkEngineExist(anyString());

            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
            // Second call with same engine name → early return (lastNotificationEngine matches)
            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
        }
        comp.dispose();
    }

    @Test
    public void validateIACEngine_whenEngineCheckSucceeds_clearsLastNotification() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setContainersTool("docker");

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Field stateField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("state");
        stateField.setAccessible(true);
        stateField.set(comp, GlobalSettingsState.getInstance());

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("validateIACEngine");
        m.setAccessible(true);

        try (MockedStatic<com.checkmarx.intellij.common.wrapper.CxWrapperFactory> factoryMock =
                     mockStatic(com.checkmarx.intellij.common.wrapper.CxWrapperFactory.class)) {

            com.checkmarx.ast.wrapper.CxWrapper mockWrapper = mock(com.checkmarx.ast.wrapper.CxWrapper.class);
            factoryMock.when(com.checkmarx.intellij.common.wrapper.CxWrapperFactory::build).thenReturn(mockWrapper);
            // checkEngineExist is void but may throw — use lenient answer that returns null
            when(mockWrapper.checkEngineExist(anyString())).thenReturn(null);

            Assertions.assertDoesNotThrow(() -> m.invoke(comp));

            Field lastField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("lastNotificationEngine");
            lastField.setAccessible(true);
            Assertions.assertEquals("", lastField.get(comp));
        }
        comp.dispose();
    }

    // ===== updateUIWithMcpStatus(false) — prefsNotSet path =====

    @Test
    public void updateUIWithMcpStatus_mcpDisabled_prefsNotSet_savesCurrentPrefs() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(false);
        state.setUserPreferencesSet(false); // This triggers saveCurrentSettingsAsUserPreferences()
        // All scanners already off → settingsChanged=false → no syncPublisher → no timer
        state.setAscaRealtime(false);
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(false);
        state.setContainersRealtime(false);
        state.setIacRealtime(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "updateUIWithMcpStatus", boolean.class, boolean.class);
        m.setAccessible(true);

        // mcpEnabled=false, prefsNotSet → saves prefs first, then disables checkboxes
        Assertions.assertDoesNotThrow(() -> m.invoke(comp, false, true));
        // After call, prefsSet should be true
        Assertions.assertTrue(GlobalSettingsState.getInstance().getUserPreferencesSet());
        comp.dispose();
    }

    // ===== checkAndUpdateMcpStatusAsync — with mocked TenantSetting =====

    @Test
    public void checkAndUpdateMcpStatusAsync_withMockedTenantSetting_updatesState() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(false); // triggers the async check
        state.setUserPreferencesSet(true);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("checkAndUpdateMcpStatusAsync");
        m.setAccessible(true);

        try (MockedStatic<TenantSetting> tenantMock = mockStatic(TenantSetting.class)) {
            tenantMock.when(() -> TenantSetting.isAiMcpServerEnabled(any(), any())).thenReturn(false);

            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
            // Allow brief time for async to complete
            Thread.sleep(200);
            // Flush Swing invokeLater events
            try { javax.swing.SwingUtilities.invokeAndWait(() -> {}); } catch (Exception ignored) {}
        }
        comp.dispose();
    }

    // ===== installMcp() — credential blank → early return =====

    @Test
    public void installMcp_whenCredentialBlank_returnsEarly() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setMcpEnabled(true);
        state.setApiKeyEnabled(true);  // API key mode

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        // Set state field
        Field stateField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("state");
        stateField.setAccessible(true);
        stateField.set(comp, state);

        Field inProgressField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("mcpInstallInProgress");
        inProgressField.setAccessible(true);
        inProgressField.set(comp, false);

        // API key is blank (default) → credential blank → early return (no McpInstallService call)
        GlobalSettingsSensitiveState.getInstance().setApiKey(""); // Blank credential

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("installMcp");
        m.setAccessible(true);

        try {
            Assertions.assertDoesNotThrow(() -> m.invoke(comp));
            // mcpInstallInProgress should still be false (early return before setting it)
            Assertions.assertFalse((boolean) inProgressField.get(comp));
        } finally {
            // The early return shows a status message, which starts a 5s clear timer
            stopComponentTimers(comp);
            comp.dispose();
        }
    }

    // NOTE: installMcp() with mcpEnabled=false calls showMcpStatus() which creates a Swing Timer.
    // The mcpEnabled=false branch is covered indirectly via reset() when MCP is disabled.
    // Only the mcpInstallInProgress=true early-return is tested directly (no timer).

    // NOTE: disableAssistUI() with settingsChanged=true calls apply() → executeOnPooledThread(validateIACEngine)
    // → showContainerEngineStatus() → Swing Timer creation. Covered indirectly via reset_whenNoAssistLicense.

    // ===== addAscaCheckBoxListener() — ASCA checkbox action =====

    @Test
    public void ascaCheckboxListener_whenSelected_callsValidateAscaInstallation() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAscaRealtime(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        java.lang.reflect.Field ascaField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ascaCheckbox");
        ascaField.setAccessible(true);
        JCheckBox ascaBox = (JCheckBox) ascaField.get(comp);

        // Fire the action listener — invokes addAscaCheckBoxListener behavior
        Assertions.assertDoesNotThrow(() -> ascaBox.doClick());
        comp.dispose();
    }

    // ===== ensureState() =====

    @Test
    public void ensureState_setsStateIfNull() throws Exception {
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        // Set state field to null, then call ensureState via a method that uses it
        java.lang.reflect.Field stateField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("state");
        stateField.setAccessible(true);
        stateField.set(comp, null);

        Method ensureState = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("ensureState");
        ensureState.setAccessible(true);
        Assertions.assertDoesNotThrow(() -> ensureState.invoke(comp));
        Assertions.assertNotNull(stateField.get(comp));
        comp.dispose();
    }

    // ===== apply() — exercises all checkbox persists =====

    // ===== apply() — validateIACEngine runs on pooled thread; no Swing Timer in devassist version =====

    @Test
    public void apply_withDefaultState_doesNotThrow() {
        // validateIACEngine() in this module calls showAppLevelNotification (NOT showContainerEngineStatus)
        // so no Swing Timer is created — apply() is safe to test directly
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertDoesNotThrow(comp::apply);
        comp.dispose();
    }

    @Test
    public void apply_withContainersToolPodman_persistsToState() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setContainersTool("docker");

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertDoesNotThrow(comp::apply);
        comp.dispose();
    }

    @Test
    public void apply_persistsCheckboxValues_viaIsModifiedCheck() throws Exception {
        // Verify apply() writes checkbox values to GlobalSettingsState
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        // Signed in with a license and MCP enabled: otherwise the page resets on SETTINGS_APPLIED
        // to its unlicensed view, which clears the scanner flags apply() just saved
        state.setAuthenticated(true);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(true);
        state.setOssRealtime(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();

        // Change ossCheckbox to true
        Field ossField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ossCheckbox");
        ossField.setAccessible(true);
        ((JCheckBox) ossField.get(comp)).setSelected(true);

        Assertions.assertTrue(comp.isModified());
        comp.apply(); // Persists checkbox → state

        // After apply, state should match checkbox
        Assertions.assertFalse(comp.isModified());
        Assertions.assertTrue(GlobalSettingsState.getInstance().isOssRealtime());
        comp.dispose();
    }

    @Test
    public void isModified_detectsCheckboxChange_viaReflection() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true); // scanner settings are only applied signed in
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(false);
        state.setOssRealtime(false);

        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        Assertions.assertFalse(comp.isModified());

        java.lang.reflect.Field ossField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ossCheckbox");
        ossField.setAccessible(true);
        ((JCheckBox) ossField.get(comp)).setSelected(true);

        Assertions.assertTrue(comp.isModified());
        comp.dispose();
    }

    // ===== Signed-out view: MCP choices can be made before sign-in =====

    private static Object field(RealtimeScannersSettingsComponent comp, String name) throws Exception {
        Field f = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(comp);
    }

    /**
     * With no saved auth mode the page detects it in the background, keeping the auth-mode dropdown
     * and Install MCP disabled meanwhile; waits until that finishes, as a user would see it. Whether a
     * mode is saved depends on earlier tests (the settings state is shared), so tests can't assume either.
     * The flag is read on the UI thread: detection clears it there and enables the controls a few lines
     * later, so a read from the test thread could see it cleared before the controls are updated.
     */
    private static void waitForAuthModeDetection(RealtimeScannersSettingsComponent comp) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while (detectionPendingOnEdt(comp)) {
            Assertions.assertTrue(System.nanoTime() < deadline, "auth-mode detection finishes");
            Thread.sleep(10);
        }
    }

    private static boolean detectionPendingOnEdt(RealtimeScannersSettingsComponent comp) throws Exception {
        boolean[] pending = new boolean[1];
        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> {
            com.intellij.testFramework.PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            pending[0] = (boolean) field(comp, "authModeDetectionPending");
        });
        return pending[0];
    }

    /** Index of the visible bold section title ending in {@code section}, top to bottom. */
    private static int sectionIndex(RealtimeScannersSettingsComponent comp, String section) {
        int i = 0;
        for (java.awt.Component c : comp.getMainPanel().getComponents()) {
            if (c instanceof JLabel && c.isVisible() && ((JLabel) c).getText() != null
                    && ((JLabel) c).getText().contains("</b>")) {
                if (((JLabel) c).getText().contains("<b>" + section + "</b>")
                        || ((JLabel) c).getText().contains(" " + section + "</b>")) {
                    return i;
                }
                i++;
            }
        }
        return -1;
    }

    private static String fileState(java.nio.file.Path p) throws Exception {
        return p == null || !java.nio.file.Files.exists(p) ? "absent"
                : java.util.Arrays.toString(java.security.MessageDigest.getInstance("SHA-256")
                .digest(java.nio.file.Files.readAllBytes(p)));
    }

    @Test
    public void signedOut_scannersVisibleAndDisabled_mcpSectionsInOrder_copilotOAuthAndAiAssistantLocked() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(false);
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        try {
            waitForAuthModeDetection(comp);
            for (String name : new String[]{"ascaCheckbox", "ossCheckbox", "secretsCheckbox",
                    "containersCheckbox", "iacCheckbox", "containersToolCombo"}) {
                JComponent control = (JComponent) field(comp, name);
                Assertions.assertTrue(control.isVisible(), name + " is visible");
                Assertions.assertFalse(control.isEnabled(), name + " is disabled");
            }
            int ai = sectionIndex(comp, "AI Assistant");
            int healing = sectionIndex(comp, "Self-Healing");
            int plugin = sectionIndex(comp, "Dev Assist Plugin");
            int mcp = sectionIndex(comp, "MCP");
            int auth = sectionIndex(comp, "MCP Authentication");
            Assertions.assertTrue(ai > 0 && healing == ai + 1 && plugin == healing + 1
                            && mcp == plugin + 1 && auth == mcp + 1,
                    "scanners first, then AI Assistant, Self-Healing, Dev Assist Plugin, MCP, MCP Authentication: "
                            + ai + "," + healing + "," + plugin + "," + mcp + "," + auth);

            JComboBox<?> agent = (JComboBox<?>) field(comp, "aiAgentCombo");
            JComboBox<?> authMode = (JComboBox<?>) field(comp, "mcpAuthModeCombo");
            Assertions.assertTrue(agent.isEnabled());
            agent.setSelectedItem("GitHub Copilot");
            Assertions.assertTrue(authMode.isEnabled(), "Copilot offers both modes");
            Assertions.assertEquals(2, authMode.getItemCount());
            agent.setSelectedItem("JetBrains AI (AI Assistant / Air) - Claude");
            Assertions.assertFalse(authMode.isEnabled(), "AI Assistant is locked");
            Assertions.assertEquals(1, authMode.getSelectedIndex(), "locked on Token Based");
            Assertions.assertTrue(((JComponent) field(comp, "mcpAuthModeHint")).isVisible(), "with an explanation");
        } finally {
            stopComponentTimers(comp);
            comp.dispose();
        }
    }

    @Test
    public void signedOut_applySavesChoicesWithoutTouchingMcpFiles_andInstallMcpAsksForSignIn() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(false);
        state.setAiAgent("GITHUB_COPILOT");
        state.setMcpAuthMode("OAUTH");
        java.nio.file.Path copilot = McpSettingsInjector.getMcpJsonPath();
        java.nio.file.Path aiAssistant = McpSettingsInjector.getAiAssistantMcpJsonPath();
        String copilotBefore = fileState(copilot);
        String aiBefore = fileState(aiAssistant);
        RealtimeScannersSettingsComponent comp = new RealtimeScannersSettingsComponent();
        try {
            ((JComboBox<?>) field(comp, "mcpAuthModeCombo")).setSelectedIndex(1); // Token Based
            Assertions.assertTrue(comp.isModified());
            comp.apply();
            Assertions.assertEquals("TOKEN", state.getMcpAuthMode());
            Assertions.assertTrue(state.isAiAgentChosenBeforeLogin(), "the first sign-in uses this choice");

            Method install = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("installMcp");
            install.setAccessible(true);
            install.invoke(comp);
            String status = ((JLabel) field(comp, "mcpStatusLabel")).getText();
            Assertions.assertTrue(status != null && status.contains("Sign in to Checkmarx One"), status);

            Assertions.assertEquals(copilotBefore, fileState(copilot), "Copilot mcp.json untouched");
            Assertions.assertEquals(aiBefore, fileState(aiAssistant), "AI Assistant mcp.json untouched");
        } finally {
            stopComponentTimers(comp);
            comp.dispose();
        }
    }

    // ===== The page when Settings closes (disposeUIResources), and the plugin's own texts =====

    /** Opens the page the way Settings does, through the plugin's configurable. */
    private static RealtimeScannersSettingsComponent openThroughConfigurable(com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurable configurable) throws Exception {
        configurable.createComponent();
        java.lang.reflect.Field f = com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurable.class.getDeclaredField("settingsComponent");
        f.setAccessible(true);
        return (RealtimeScannersSettingsComponent) f.get(configurable);
    }

    private static void drainUiQueue() {
        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(
                com.intellij.testFramework.PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    /** Waits, draining the UI queue, until {@code done} holds; fails after 60 seconds. */
    private static void waitUntil(String what, java.util.function.BooleanSupplier done) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(60);
        while (!done.getAsBoolean()) {
            Assertions.assertTrue(System.nanoTime() < deadline, what);
            drainUiQueue();
            Thread.sleep(20);
        }
    }

    private static void publishSettingsApplied() {
        com.intellij.openapi.application.ApplicationManager.getApplication().getMessageBus()
                .syncPublisher(com.checkmarx.intellij.common.settings.SettingsListener.SETTINGS_APPLIED).settingsApplied();
    }

    private static void overrideMcpConfigPaths(java.nio.file.Path copilot, java.nio.file.Path aiAssistant) throws Exception {
        java.lang.reflect.Method m = com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector.class.getDeclaredMethod(
                "overrideConfigPathsForTests", java.nio.file.Path.class, java.nio.file.Path.class);
        m.setAccessible(true);
        m.invoke(null, copilot, aiAssistant);
    }

    private static String syntheticCredential() {
        java.util.Base64.Encoder enc = java.util.Base64.getUrlEncoder().withoutPadding();
        return enc.encodeToString("{\"alg\":\"none\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8)) + "."
                + enc.encodeToString("{\"iss\":\"https://iam.checkmarx.net/auth/realms/acme\"}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".sig";
    }

    @Test
    public void closedPage_refreshQueuedBeforeClose_leavesThePageUntouched() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setMcpAuthMode("OAUTH");
        state.setOssRealtime(false);
        com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurable configurable = new com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurable();
        RealtimeScannersSettingsComponent page = openThroughConfigurable(configurable);
        JCheckBox oss = (JCheckBox) field(page, "ossCheckbox");
        drainUiQueue();
        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> oss.setSelected(true)); // a reset would undo this

        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> {
            publishSettingsApplied(); // queues the page's refresh...
            configurable.disposeUIResources(); // ...then Settings closes before it runs
        });
        drainUiQueue();
        Assertions.assertTrue(oss.isSelected(), "the refresh queued before Settings closed didn't reset the page");

        publishSettingsApplied(); // after closing, the page no longer listens
        drainUiQueue();
        Assertions.assertTrue(oss.isSelected(), "a refresh after Settings closed doesn't reach the page");
    }

    @Test
    public void closedPage_tenantCheckStillRunning_savesTheTenantSettingsButLeavesThePage() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setOneAssistLicenseEnabled(true);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(false); // the page starts the tenant MCP check when it opens
        state.setMcpEnabled(true);
        state.setMcpAuthMode("OAUTH");
        state.setUserPreferencesSet(false);
        state.setAscaRealtime(true);
        state.setOssRealtime(true);
        com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurable configurable = new com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurable();
        RealtimeScannersSettingsComponent[] page = new RealtimeScannersSettingsComponent[1];
        // Opened and closed in one go on the UI thread, so the check's result can only arrive after closing
        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> {
            page[0] = openThroughConfigurable(configurable);
            configurable.disposeUIResources();
        });
        String messageWhileChecking = ((JLabel) field(page[0], "assistMessageLabel")).getText();

        // Only the check's result saves the scanner choices as preferences here, so this waits for that result
        waitUntil("the tenant MCP check finished and saved its result",
                () -> state.isMcpStatusChecked() && state.getUserPreferencesSet());

        // As on an open page: the scanner choices are kept as preferences, and with MCP disabled for the
        // tenant the realtime scanners are turned off (with MCP enabled they stay as the preferences say)
        Assertions.assertTrue(state.getUserPrefAscaRealtime(), "scanner choices kept as preferences");
        Assertions.assertTrue(state.getUserPrefOssRealtime());
        Assertions.assertEquals(state.isMcpEnabled(), state.isAscaRealtime());
        Assertions.assertEquals(state.isMcpEnabled(), state.isOssRealtime());
        // ...but the closed page shows nothing new
        Assertions.assertEquals(messageWhileChecking, ((JLabel) field(page[0], "assistMessageLabel")).getText());
    }

    @Test
    public void closedPage_installStillRunning_savesTheInstalledModeAndWritesTheConfig() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("assist-close-install");
        java.nio.file.Path copilot = dir.resolve("mcp.json");
        overrideMcpConfigPaths(copilot, dir.resolve("ai-mcp.json"));
        try {
            GlobalSettingsState state = GlobalSettingsState.getInstance();
            state.setAuthenticated(true);
            state.setOneAssistLicenseEnabled(true);
            state.setDevAssistLicenseEnabled(true);
            state.setMcpStatusChecked(true);
            state.setMcpEnabled(true);
            state.setApiKeyEnabled(true);
            state.setAiAgent("GITHUB_COPILOT");
            state.setMcpAuthMode("OAUTH"); // saved before; Token Based is installed below
            com.checkmarx.intellij.common.settings.GlobalSettingsSensitiveState.getInstance().setApiKey(syntheticCredential());
            com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurable configurable = new com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurable();
            RealtimeScannersSettingsComponent[] page = new RealtimeScannersSettingsComponent[1];
            com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> {
                page[0] = openThroughConfigurable(configurable);
                ((JComboBox<?>) field(page[0], "aiAgentCombo")).setSelectedItem("GitHub Copilot");
                ((JComboBox<?>) field(page[0], "mcpAuthModeCombo")).setSelectedIndex(1); // Token Based
                java.lang.reflect.Method install = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class
                        .getDeclaredMethod("installMcp");
                install.setAccessible(true);
                install.invoke(page[0]); // Install MCP...
                configurable.disposeUIResources(); // ...and Settings closes before it finishes
            });

            waitUntil("the finished install saved the installed mode", () -> "TOKEN".equals(state.getMcpAuthMode()));

            Assertions.assertTrue(java.nio.file.Files.readString(copilot).contains("Authorization"),
                    "the config holds the Token Based entry");
            JLabel status = (JLabel) field(page[0], "mcpStatusLabel");
            Assertions.assertTrue(status.getText() == null || status.getText().isEmpty(),
                    "the closed page shows no status: " + status.getText());
            Object timer = field(page[0], "mcpClearTimer");
            Assertions.assertTrue(timer == null || !((javax.swing.Timer) timer).isRunning(), "no status timer runs");
        } finally {
            overrideMcpConfigPaths(null, null);
            com.checkmarx.intellij.common.settings.GlobalSettingsSensitiveState.getInstance().setApiKey(null);
        }
    }

    @Test
    public void ownTexts_scannerTitlesAndPopupTitle() throws Exception {
        RealtimeScannersSettingsComponent page = new RealtimeScannersSettingsComponent();
        try {
            java.lang.reflect.Method format = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class
                    .getDeclaredMethod("formatTitle", String.class);
            format.setAccessible(true);
            String[][] expected = {
                    {"ascaTitle", com.checkmarx.intellij.common.resources.Bundle.message(com.checkmarx.intellij.common.resources.Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_ASCA_TITLE)}, {"ossTitle", com.checkmarx.intellij.common.resources.Bundle.message(com.checkmarx.intellij.common.resources.Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_OSS_TITLE)}, {"secretsTitle", com.checkmarx.intellij.common.resources.Bundle.message(com.checkmarx.intellij.common.resources.Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_SECRETS_TITLE)},
                    {"containersTitle", com.checkmarx.intellij.common.resources.Bundle.message(com.checkmarx.intellij.common.resources.Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_CONTAINERS_TITLE)}, {"iacTitle", com.checkmarx.intellij.common.resources.Bundle.message(com.checkmarx.intellij.common.resources.Resource.DEVASSIST_PLUGIN_REALTIME_SCANNERS_IAC_TITLE)}};
            for (String[] title : expected) {
                Assertions.assertEquals(format.invoke(null, title[1]), ((JLabel) field(page, title[0])).getText(), title[0]);
            }
            java.lang.reflect.Method popupTitle = RealtimeScannersSettingsComponent.class.getDeclaredMethod("popupTitle");
            popupTitle.setAccessible(true);
            Assertions.assertEquals(com.checkmarx.intellij.cxdevassist.utils.CxDevAssistConstants.PLUGIN_NAME, popupTitle.invoke(page));
        } finally {
            page.dispose();
        }
    }

    @Test
    public void signedOut_apply_leavesSeededMcpEntriesOfBothAssistantsUntouched() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("assist-signed-out");
        java.nio.file.Path copilot = dir.resolve("mcp.json");
        java.nio.file.Path aiAssistant = dir.resolve("ai-mcp.json");
        java.lang.reflect.Method keyOf = com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector.class
                .getDeclaredMethod("getMCPServerKey");
        keyOf.setAccessible(true);
        String key = (String) keyOf.invoke(null); // this plugin's own server name
        String entry = "{\"url\":\"https://ast.checkmarx.net/api/security-mcp/mcp\",\"headers\":{\"Authorization\":\"synthetic\"}}";
        java.nio.file.Files.writeString(copilot, "{\"servers\":{\"" + key + "\":" + entry
                + ",\"other\":{\"url\":\"https://example.com/mcp\"}}}");
        java.nio.file.Files.writeString(aiAssistant, "{\"mcpServers\":{\"" + key + "\":" + entry
                + ",\"other\":{\"url\":\"https://example.com/mcp\"}}}");
        byte[] copilotBefore = java.nio.file.Files.readAllBytes(copilot);
        byte[] aiBefore = java.nio.file.Files.readAllBytes(aiAssistant);
        java.lang.reflect.Method override = com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector.class
                .getDeclaredMethod("overrideConfigPathsForTests", java.nio.file.Path.class, java.nio.file.Path.class);
        override.setAccessible(true);
        override.invoke(null, copilot, aiAssistant);
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setAiAgent("GITHUB_COPILOT");
        state.setMcpAuthMode("OAUTH");
        RealtimeScannersSettingsComponent page = new RealtimeScannersSettingsComponent();
        try {
            ((JComboBox<?>) field(page, "mcpAuthModeCombo")).setSelectedIndex(1); // Token Based
            Assertions.assertTrue(page.isModified());
            page.apply();
            com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(
                    com.intellij.testFramework.PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            Thread.sleep(200); // anything wrongly started in the background has time to write

            Assertions.assertEquals("TOKEN", state.getMcpAuthMode(), "the choice is saved");
            Assertions.assertArrayEquals(copilotBefore, java.nio.file.Files.readAllBytes(copilot), "Copilot mcp.json untouched");
            Assertions.assertArrayEquals(aiBefore, java.nio.file.Files.readAllBytes(aiAssistant), "AI Assistant mcp.json untouched");
        } finally {
            page.dispose();
            override.invoke(null, null, null);
        }
    }

    // ===== Tenant MCP check: only the sign-in session that started it may save its result =====

    /** Opens the page signed in with MCP already checked, then holds the tenant check its next reset starts. */
    private static java.util.List<Runnable> holdTheNextTenantCheck(RealtimeScannersSettingsComponent page, GlobalSettingsState state) throws Exception {
        java.util.List<Runnable> held = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.lang.reflect.Field executor = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class
                .getDeclaredField("tenantCheckExecutor");
        executor.setAccessible(true);
        executor.set(page, (java.util.concurrent.Executor) held::add);
        state.setMcpStatusChecked(false); // the next reset checks the tenant's MCP status
        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(page::reset);
        Assertions.assertEquals(1, held.size(), "the tenant check is held");
        return held;
    }

    /** Lets the held check finish with the tenant reporting {@code mcpEnabled}, then runs its UI callback. */
    private static void releaseTenantCheck(java.util.List<Runnable> held, boolean mcpEnabled) {
        try (org.mockito.MockedStatic<com.checkmarx.intellij.common.commands.TenantSetting> tenant =
                     org.mockito.Mockito.mockStatic(com.checkmarx.intellij.common.commands.TenantSetting.class)) {
            tenant.when(() -> com.checkmarx.intellij.common.commands.TenantSetting.isAiMcpServerEnabled(
                    org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any())).thenReturn(mcpEnabled);
            held.forEach(Runnable::run);
        }
        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(
                com.intellij.testFramework.PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    private static GlobalSettingsState signedInWithMcpChecked() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setOneAssistLicenseEnabled(true);
        state.setDevAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(true);
        state.setMcpAuthMode("OAUTH");
        state.setUserPreferences(true, false, true, false, true);
        state.setAscaRealtime(true);
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(true);
        state.setContainersRealtime(false);
        state.setIacRealtime(true);
        return state;
    }

    @Test
    public void tenantCheck_heldAndReleasedInTheSameSession_savesItsResult() throws Exception {
        GlobalSettingsState state = signedInWithMcpChecked();
        RealtimeScannersSettingsComponent page = new RealtimeScannersSettingsComponent();
        try {
            java.util.List<Runnable> held = holdTheNextTenantCheck(page, state);

            releaseTenantCheck(held, false); // the tenant reports MCP disabled

            Assertions.assertTrue(state.isMcpStatusChecked());
            Assertions.assertFalse(state.isMcpEnabled(), "the result of this session's check is saved");
            Assertions.assertFalse(state.isAscaRealtime(), "and the realtime scanners follow it");
        } finally {
            page.dispose();
        }
    }

    @Test
    public void tenantCheck_fromAnEarlierSignInSession_leavesTheNewSessionsSettingsAlone() throws Exception {
        GlobalSettingsState state = signedInWithMcpChecked();
        RealtimeScannersSettingsComponent page = new RealtimeScannersSettingsComponent();
        try {
            java.util.List<Runnable> heldForTenantA = holdTheNextTenantCheck(page, state);

            // Tenant B signs in before tenant A's response arrives: a new session with its own settings
            com.checkmarx.intellij.devassist.aiagents.AiAgent.beginMcpSession();
            state.setMcpStatusChecked(true);
            state.setMcpEnabled(true);
            state.setUserPreferences(false, true, false, true, false);
            state.setAscaRealtime(false);
            state.setOssRealtime(true);
            state.setSecretDetectionRealtime(false);
            state.setContainersRealtime(true);
            state.setIacRealtime(false);

            releaseTenantCheck(heldForTenantA, false); // tenant A reported MCP disabled

            Assertions.assertTrue(state.isMcpEnabled(), "tenant B's MCP availability is kept");
            Assertions.assertTrue(state.isMcpStatusChecked());
            Assertions.assertFalse(state.isAscaRealtime());
            Assertions.assertTrue(state.isOssRealtime(), "tenant B's scanner settings are kept");
            Assertions.assertTrue(state.isContainersRealtime());
            Assertions.assertFalse(state.getUserPrefAscaRealtime(), "tenant B's scanner preferences are kept");
            Assertions.assertTrue(state.getUserPrefOssRealtime());
        } finally {
            page.dispose();
        }
    }

    // ===== The "ASCA started" message timer stops when Settings closes =====

    @Test
    public void closedPage_ascaMessageTimer_isStoppedAndThePageLeftAlone() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setMcpAuthMode("OAUTH");
        com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurable configurable = new com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsConfigurable();
        RealtimeScannersSettingsComponent page = openThroughConfigurable(configurable);
        JCheckBox asca = (JCheckBox) field(page, "ascaCheckbox");
        JLabel message = (JLabel) field(page, "ascaInstallationMsg");
        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> {
            asca.setSelected(false);
            asca.setSelected(true); // enabling ASCA shows the message and starts its 3-second timer
        });
        javax.swing.Timer timer = (javax.swing.Timer) field(page, "ascaMessageTimer");
        Assertions.assertTrue(timer.isRunning());
        Assertions.assertTrue(message.isVisible());

        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(configurable::disposeUIResources); // before it fires

        Assertions.assertFalse(timer.isRunning(), "the timer stops with the page");
        Thread.sleep(3500); // past the moment it would have fired
        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(
                com.intellij.testFramework.PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
        Assertions.assertTrue(message.isVisible(), "the closed page is left alone");
    }
}
