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
        java.lang.reflect.Field ascaField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ascaCheckbox");
        ascaField.setAccessible(true);
        JCheckBox ascaBox = (JCheckBox) ascaField.get(comp);
        // ASCA checkbox: isAscaRealtime(true) OR isAsca() — should reflect state
        Assertions.assertNotNull(ascaBox);

        java.lang.reflect.Field ossField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ossCheckbox");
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
        java.lang.reflect.Field ossField = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField("ossCheckbox");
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
        java.lang.reflect.Field f = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField(name);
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
    private static void waitForAuthModeDetection(CxOneAssistComponent comp) throws Exception {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while (detectionPendingOnEdt(comp)) {
            Assertions.assertTrue(System.nanoTime() < deadline, "auth-mode detection finishes");
            Thread.sleep(10);
        }
    }

    private static boolean detectionPendingOnEdt(CxOneAssistComponent comp) throws Exception {
        boolean[] pending = new boolean[1];
        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> {
            com.intellij.testFramework.PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            pending[0] = (boolean) field(comp, "authModeDetectionPending");
        });
        return pending[0];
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

    @Test
    public void ossHeadingStaysBelowAscaCheckboxWhenStatusVisibilityChanges() throws Exception {
        GlobalSettingsState state = GlobalSettingsState.getInstance();
        state.setAuthenticated(false);
        state.setMcpAuthMode("OAUTH");

        com.intellij.testFramework.EdtTestUtil.runInEdtAndWait(() -> {
            CxOneAssistComponent comp = new CxOneAssistComponent();
            try {
                JPanel panel = comp.getMainPanel();
                JComponent ascaCheckbox = (JComponent) field(comp, "ascaCheckbox");
                JLabel ascaStatus = (JLabel) field(comp, "ascaInstallationMsg");
                JComponent ossHeading = (JComponent) field(comp, "ossTitle");
                ascaStatus.setText("ASCA started");

                for (boolean statusVisible : new boolean[]{false, true, false}) {
                    ascaStatus.setVisible(statusVisible);
                    panel.invalidate();
                    panel.setSize(1000, panel.getPreferredSize().height);
                    panel.doLayout();
                    Assertions.assertTrue(ascaCheckbox.getHeight() > 0, "ASCA checkbox was laid out");
                    Assertions.assertTrue(ossHeading.getY() >= ascaCheckbox.getY() + ascaCheckbox.getHeight(),
                            "OSS heading stays on a separate row with the ASCA status visible=" + statusVisible);
                }
            } finally {
                comp.dispose();
            }
        });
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
            java.lang.reflect.Field f = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredField(fieldName);
            f.setAccessible(true);
            JCheckBox cb = (JCheckBox) f.get(comp);
            cb.setSelected(selected);
        } catch (Exception e) {
            Assertions.fail("Could not set checkbox field " + fieldName + ": " + e.getMessage());
        }
    }

    // ===== The page when Settings closes (disposeUIResources), and the plugin's own texts =====

    /** Opens the page the way Settings does, through the plugin's configurable. */
    private static CxOneAssistComponent openThroughConfigurable(com.checkmarx.intellij.ast.settings.CxOneAssistConfigurable configurable) throws Exception {
        configurable.createComponent();
        java.lang.reflect.Field f = com.checkmarx.intellij.ast.settings.CxOneAssistConfigurable.class.getDeclaredField("settingsComponent");
        f.setAccessible(true);
        return (CxOneAssistComponent) f.get(configurable);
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
        com.checkmarx.intellij.ast.settings.CxOneAssistConfigurable configurable = new com.checkmarx.intellij.ast.settings.CxOneAssistConfigurable();
        CxOneAssistComponent page = openThroughConfigurable(configurable);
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
        com.checkmarx.intellij.ast.settings.CxOneAssistConfigurable configurable = new com.checkmarx.intellij.ast.settings.CxOneAssistConfigurable();
        CxOneAssistComponent[] page = new CxOneAssistComponent[1];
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
            com.checkmarx.intellij.ast.settings.CxOneAssistConfigurable configurable = new com.checkmarx.intellij.ast.settings.CxOneAssistConfigurable();
            CxOneAssistComponent[] page = new CxOneAssistComponent[1];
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
        CxOneAssistComponent page = new CxOneAssistComponent();
        try {
            java.lang.reflect.Method format = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class
                    .getDeclaredMethod("formatTitle", String.class);
            format.setAccessible(true);
            String[][] expected = {
                    {"ascaTitle", com.checkmarx.intellij.common.resources.Bundle.message(com.checkmarx.intellij.common.resources.Resource.ASCA_DESCRIPTION)}, {"ossTitle", com.checkmarx.intellij.common.resources.Bundle.message(com.checkmarx.intellij.common.resources.Resource.OSS_REALTIME_TITLE)}, {"secretsTitle", com.checkmarx.intellij.common.resources.Bundle.message(com.checkmarx.intellij.common.resources.Resource.SECRETS_REALTIME_TITLE)},
                    {"containersTitle", com.checkmarx.intellij.common.resources.Bundle.message(com.checkmarx.intellij.common.resources.Resource.CONTAINERS_REALTIME_TITLE)}, {"iacTitle", com.checkmarx.intellij.common.resources.Bundle.message(com.checkmarx.intellij.common.resources.Resource.IAC_REALTIME_TITLE)}};
            for (String[] title : expected) {
                Assertions.assertEquals(format.invoke(null, title[1]), ((JLabel) field(page, title[0])).getText(), title[0]);
            }
            java.lang.reflect.Method popupTitle = CxOneAssistComponent.class.getDeclaredMethod("popupTitle");
            popupTitle.setAccessible(true);
            Assertions.assertEquals(com.checkmarx.intellij.devassist.utils.DevAssistConstants.CX_AGENT_NAME, popupTitle.invoke(page));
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
        CxOneAssistComponent page = new CxOneAssistComponent();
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
    private static java.util.List<Runnable> holdTheNextTenantCheck(CxOneAssistComponent page, GlobalSettingsState state) throws Exception {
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
        CxOneAssistComponent page = new CxOneAssistComponent();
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
        CxOneAssistComponent page = new CxOneAssistComponent();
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
        com.checkmarx.intellij.ast.settings.CxOneAssistConfigurable configurable = new com.checkmarx.intellij.ast.settings.CxOneAssistConfigurable();
        CxOneAssistComponent page = openThroughConfigurable(configurable);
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
