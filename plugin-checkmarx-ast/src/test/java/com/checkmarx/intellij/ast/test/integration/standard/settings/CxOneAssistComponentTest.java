package com.checkmarx.intellij.ast.test.integration.standard.settings;

import com.checkmarx.intellij.ast.settings.CxOneAssistComponent;
import com.checkmarx.intellij.ast.test.integration.standard.LocalBasePlatformTest;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import javax.swing.*;

/**
 * Integration tests for {@link CxOneAssistComponent}.
 * Tests UI construction, state reading/writing, and lifecycle management
 * without any live API credentials.
 */
public class CxOneAssistComponentTest extends LocalBasePlatformTest {

    private GlobalSettingsState savedState;

    @BeforeEach
    public void snapshotState() {
        savedState = GlobalSettingsState.getInstance().getState();
    }

    @AfterEach
    public void restoreState() {
        if (savedState != null) {
            GlobalSettingsState.getInstance().loadState(savedState);
        }
    }

    // ===== Constructor / buildUI() =====

    @Test
    public void constructor_buildsMainPanel_withComponents() {
        CxOneAssistComponent comp = new CxOneAssistComponent();
        Assertions.assertNotNull(comp.getMainPanel());
        Assertions.assertTrue(comp.getMainPanel().getComponentCount() > 0);
        comp.dispose();
    }

    @Test
    public void constructor_doesNotThrow_withDefaultState() {
        Assertions.assertDoesNotThrow(() -> {
            CxOneAssistComponent comp = new CxOneAssistComponent();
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

        CxOneAssistComponent comp = new CxOneAssistComponent();
        Assertions.assertFalse(comp.isModified());
        comp.dispose();
    }

    @Test
    public void isModified_returnsTrue_whenStateChangedAfterConstruction() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true); // scanner settings are only applied signed in
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(false);
        state.setAscaRealtime(false);

        CxOneAssistComponent comp = new CxOneAssistComponent();
        // Mutate state — checkbox still shows false but state says true → modified
        state.setAscaRealtime(true);

        Assertions.assertTrue(comp.isModified());
        comp.dispose();
    }

    // ===== reset() — branches of updateAssistState =====

    @Test
    public void reset_whenNoAssistLicense_doesNotThrow() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(false);

        CxOneAssistComponent comp = new CxOneAssistComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        comp.dispose();
    }

    @Test
    public void reset_whenAuthenticatedWithLicense_makesMainPanelVisible() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setOneAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(true);
        state.setAscaRealtime(true);
        state.setOssRealtime(true);

        CxOneAssistComponent comp = new CxOneAssistComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        Assertions.assertTrue(comp.getMainPanel().isVisible());
        comp.dispose();
    }

    @Test
    public void reset_whenLicensePresentButNotAuthenticated_doesNotThrow() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setOneAssistLicenseEnabled(true);

        CxOneAssistComponent comp = new CxOneAssistComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        comp.dispose();
    }

    @Test
    public void reset_whenMcpAlreadyChecked_showsCurrentStatus() {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setOneAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true); // already checked → no async timer created
        state.setMcpEnabled(false);

        CxOneAssistComponent comp = new CxOneAssistComponent();
        Assertions.assertDoesNotThrow(comp::reset);
        comp.dispose();
    }

    // ===== apply() =====

    @Test
    public void checkboxValues_matchStateAfterConstruction() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAscaRealtime(true);
        state.setOssRealtime(false);

        CxOneAssistComponent comp = new CxOneAssistComponent();

        // Verify checkbox initialized from state
        java.lang.reflect.Field ascaField = CxOneAssistComponent.class.getDeclaredField("ascaCheckbox");
        ascaField.setAccessible(true);
        JCheckBox ascaBox = (JCheckBox) ascaField.get(comp);
        // ASCA checkbox: isAscaRealtime(true) OR isAsca() — should reflect state
        Assertions.assertNotNull(ascaBox);

        java.lang.reflect.Field ossField = CxOneAssistComponent.class.getDeclaredField("ossCheckbox");
        ossField.setAccessible(true);
        JCheckBox ossBox = (JCheckBox) ossField.get(comp);
        Assertions.assertFalse(ossBox.isSelected()); // state was false

        comp.dispose();
    }

    @Test
    public void isModified_detectsCheckboxChange() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true); // scanner settings are only applied signed in
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(false);
        state.setOssRealtime(false);

        CxOneAssistComponent comp = new CxOneAssistComponent();
        // ossCheckbox initialized to false (from state)
        Assertions.assertFalse(comp.isModified());

        // Change the checkbox to true — diverges from state
        java.lang.reflect.Field ossField = CxOneAssistComponent.class.getDeclaredField("ossCheckbox");
        ossField.setAccessible(true);
        ((JCheckBox) ossField.get(comp)).setSelected(true);

        Assertions.assertTrue(comp.isModified());
        comp.dispose();
    }

    // ===== Section order and signed-out view =====

    private static final String[] MCP_SECTIONS = {"AI Assistant</b>", "MCP</b>", "MCP Authentication</b>"};

    /** Titles of the visible sections, top to bottom. */
    private static java.util.List<String> visibleSectionTitles(CxOneAssistComponent comp) {
        java.util.List<String> titles = new java.util.ArrayList<>();
        for (java.awt.Component c : comp.getMainPanel().getComponents()) {
            if (c instanceof JLabel && c.isVisible() && ((JLabel) c).getText() != null
                    && ((JLabel) c).getText().contains("</b>")) {
                titles.add(((JLabel) c).getText());
            }
        }
        return titles;
    }

    private static int indexOfSection(java.util.List<String> titles, String section) {
        for (int i = 0; i < titles.size(); i++) {
            if (titles.get(i).endsWith(section + "</html>") || titles.get(i).contains(" <b>" + section.replace("</b>", "") + "</b>")) {
                return i;
            }
        }
        return -1;
    }

    private static void assertMcpSectionsInVsCodeOrder(java.util.List<String> titles) {
        int ai = indexOfSection(titles, MCP_SECTIONS[0]);
        int mcp = indexOfSection(titles, MCP_SECTIONS[1]);
        int auth = indexOfSection(titles, MCP_SECTIONS[2]);
        Assertions.assertTrue(ai >= 0 && mcp >= 0 && auth >= 0, titles.toString());
        Assertions.assertTrue(ai < mcp && mcp < auth, "AI Assistant, then MCP, then MCP Authentication: " + titles);
        Assertions.assertEquals(ai + 1, mcp, "separate, adjacent sections: " + titles);
        Assertions.assertEquals(mcp + 1, auth, "separate, adjacent sections: " + titles);
    }

    private static Object field(CxOneAssistComponent comp, String name) throws Exception {
        java.lang.reflect.Field f = CxOneAssistComponent.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(comp);
    }

    /**
     * With no saved auth mode the page detects it in the background, keeping the auth-mode dropdown
     * and Install MCP disabled meanwhile; waits until that finishes, as a user would see it. Whether a
     * mode is saved depends on earlier tests (the settings state is shared), so tests can't assume either.
     */
    private static void waitForAuthModeDetection(CxOneAssistComponent comp) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while ((boolean) field(comp, "authModeDetectionPending")) {
            Assertions.assertTrue(System.nanoTime() < deadline, "auth-mode detection finishes");
            com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(
                    com.intellij.testFramework.PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
            Thread.sleep(10);
        }
    }

    @Test
    public void signedOut_disablesVisibleScannerSettings_andKeepsMcpSectionsUsable() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(false);

        CxOneAssistComponent comp = new CxOneAssistComponent();
        waitForAuthModeDetection(comp);
        java.util.List<String> titles = visibleSectionTitles(comp);
        Assertions.assertTrue(indexOfSection(titles, MCP_SECTIONS[0]) > 0, "scanner headings are visible");
        assertMcpSectionsInVsCodeOrder(titles);
        Assertions.assertTrue(comp.getMainPanel().isVisible());
        Assertions.assertTrue(((JComponent) field(comp, "aiAgentCombo")).isEnabled(), "assistant selector enabled");
        Assertions.assertTrue(((JComponent) field(comp, "installMcpLink")).isEnabled(), "Install MCP clickable");
        Assertions.assertTrue(((JComponent) field(comp, "editMcpConfigLink")).isEnabled(), "Edit MCP Settings clickable");
        assertScannerControls(comp, false);
        comp.dispose();
    }

    @Test
    public void signedIn_showsScannerSettings_thenTheThreeMcpSections_inVsCodeOrder() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(true);
        state.setOneAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(false);

        CxOneAssistComponent comp = new CxOneAssistComponent();
        java.util.List<String> titles = visibleSectionTitles(comp);
        assertMcpSectionsInVsCodeOrder(titles);
        Assertions.assertTrue(titles.size() > 3, "scanner sections are revealed: " + titles);
        Assertions.assertTrue(indexOfSection(titles, MCP_SECTIONS[0]) > 0, "scanner sections come first: " + titles);
        Assertions.assertTrue(((JComponent) field(comp, "ascaCheckbox")).isVisible());
        comp.dispose();
    }

    private static void assertScannerControls(CxOneAssistComponent comp, boolean enabled) throws Exception {
        for (String name : java.util.List.of("ascaCheckbox", "ossCheckbox", "secretsCheckbox",
                "containersCheckbox", "iacCheckbox", "containersToolCombo")) {
            JComponent control = (JComponent) field(comp, name);
            Assertions.assertTrue(control.isVisible(), name + " is visible");
            Assertions.assertEquals(enabled, control.isEnabled(), name + " enabled state");
        }
    }

    @Test
    public void signInThenLogOut_sameComponent_enablesThenDisablesScannerSettings() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAsca(false);
        state.setAscaRealtime(false);
        state.setUserPreferences(false, false, false, false, false);
        state.setAuthenticated(false);
        state.setOneAssistLicenseEnabled(false);
        state.setDevAssistLicenseEnabled(false);
        CxOneAssistComponent comp = new CxOneAssistComponent();
        assertScannerControls(comp, false);

        // Sign-in in the same Settings dialog (the page resets on SETTINGS_APPLIED)
        state.setAuthenticated(true);
        state.setOneAssistLicenseEnabled(true);
        state.setMcpStatusChecked(true);
        state.setMcpEnabled(true);
        comp.reset();
        assertScannerControls(comp, true);
        Assertions.assertTrue(((JComponent) field(comp, "aiAgentCombo")).isEnabled());

        // Logout: back to the signed-out view, with the assistant selector usable again
        state.setAuthenticated(false);
        state.setOneAssistLicenseEnabled(false);
        comp.reset();
        java.util.List<String> titles = visibleSectionTitles(comp);
        assertScannerControls(comp, false);
        assertMcpSectionsInVsCodeOrder(titles);
        Assertions.assertTrue(((JComponent) field(comp, "aiAgentCombo")).isEnabled());
        comp.dispose();
    }

    @Test
    public void signedOut_openResetAndApply_leaveScannerStateAndPreferencesUntouched() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        // Fresh install: default scanner flags, no saved preferences yet
        GlobalSettingsState fresh = new GlobalSettingsState();
        state.loadState(fresh);
        state.setAuthenticated(false);
        String before = scannerState(state);

        CxOneAssistComponent comp = new CxOneAssistComponent(); // open
        comp.reset();                                            // reset
        waitForAuthModeDetection(comp); // a late detection must not race the user's pick below
        // Change only the auth mode (no assistant change, so no plugin dialogs in this headless test)
        JComboBox<?> authCombo = (JComboBox<?>) field(comp, "mcpAuthModeCombo");
        authCombo.setSelectedIndex(authCombo.getSelectedIndex() == 0 ? 1 : 0);
        Assertions.assertTrue(comp.isModified());
        comp.apply();                                            // save
        Assertions.assertTrue(state.isAiAgentChosenBeforeLogin());
        Assertions.assertEquals(before, scannerState(state), "scanner flags and preferences are unchanged");
        Assertions.assertFalse(state.getUserPreferencesSet(), "no preferences were recorded before login");
        comp.dispose();
    }

    @Test
    public void signedOut_existingUserChoices_arePreserved() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setAscaRealtime(true);
        state.setOssRealtime(false);
        state.setSecretDetectionRealtime(true);
        state.setContainersRealtime(false);
        state.setIacRealtime(true);
        state.setUserPreferences(true, false, true, false, true);
        String before = scannerState(state);

        CxOneAssistComponent comp = new CxOneAssistComponent();
        comp.reset();
        Assertions.assertEquals(before, scannerState(state));
        comp.dispose();
    }

    private static String scannerState(GlobalSettingsState s) {
        return s.isAscaRealtime() + "," + s.isAsca() + "," + s.isOssRealtime() + "," + s.isSecretDetectionRealtime()
                + "," + s.isContainersRealtime() + "," + s.isIacRealtime() + "," + s.getContainersTool()
                + "," + s.getUserPreferencesSet() + "," + s.getUserPrefAscaRealtime() + "," + s.getUserPrefOssRealtime()
                + "," + s.getUserPrefSecretDetectionRealtime() + "," + s.getUserPrefContainersRealtime()
                + "," + s.getUserPrefIacRealtime();
    }

    // ===== dispose() =====

    @Test
    public void dispose_closesConnection_withoutThrowing() {
        CxOneAssistComponent comp = new CxOneAssistComponent();
        Assertions.assertDoesNotThrow(comp::dispose);
        // Second dispose call should also not throw (defensive close)
        Assertions.assertDoesNotThrow(comp::dispose);
    }

    // ===== getMainPanel() =====

    @Test
    public void getMainPanel_returnsNonNullPanel_withExpectedLayout() {
        CxOneAssistComponent comp = new CxOneAssistComponent();
        JPanel panel = comp.getMainPanel();
        Assertions.assertNotNull(panel);
        Assertions.assertNotNull(panel.getLayout());
        comp.dispose();
    }

    // ===== Helpers =====

    private void setCheckbox(CxOneAssistComponent comp, String fieldName, boolean selected) {
        try {
            java.lang.reflect.Field f = CxOneAssistComponent.class.getDeclaredField(fieldName);
            f.setAccessible(true);
            JCheckBox cb = (JCheckBox) f.get(comp);
            cb.setSelected(selected);
        } catch (Exception e) {
            Assertions.fail("Could not set checkbox field " + fieldName + ": " + e.getMessage());
        }
    }
}
