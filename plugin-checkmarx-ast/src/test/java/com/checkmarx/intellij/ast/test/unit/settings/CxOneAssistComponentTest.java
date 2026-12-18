package com.checkmarx.intellij.ast.test.unit.settings;

import com.checkmarx.ast.wrapper.CxWrapper;
import com.checkmarx.intellij.ast.settings.CxOneAssistComponent;
import com.checkmarx.intellij.common.components.CxLinkLabel;
import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.settings.DevAssistSeverityThreshold;
import com.checkmarx.intellij.common.settings.GlobalSettingsSensitiveState;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.settings.SettingsListener;
import com.checkmarx.intellij.common.utils.Constants;
import com.checkmarx.intellij.common.wrapper.CxWrapperFactory;
import com.checkmarx.intellij.devassist.aiagents.aiassistant.AiAssistantIntegration;
import com.checkmarx.intellij.devassist.configuration.mcp.AiAssistantMcpTarget;
import com.checkmarx.intellij.devassist.configuration.mcp.CopilotMcpTarget;
import com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode;
import com.checkmarx.intellij.devassist.configuration.mcp.McpConfigUnreadableException;
import com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector;
import com.checkmarx.intellij.devassist.aiagents.AiAgent;
import com.checkmarx.intellij.devassist.selfhealing.SelfHealingPluginManager;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.messages.MessageBus;
import com.intellij.util.messages.MessageBusConnection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import javax.swing.*;
import java.awt.*;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link CxOneAssistComponent}.
 *
 * Static formatting tests invoke the private static helper directly via reflection.
 * Behaviour tests use sun.misc.Unsafe to bypass the constructor (which requires the
 * IntelliJ platform) and then inject mocks/stubs via reflection.
 *
 * Note: containersToolCombo is IntelliJ's ComboBox (not JComboBox), so we mock it.
 */
class CxOneAssistComponentTest {

    // ===== Static formatting tests =====

    private static String formatTitle(String raw) throws Exception {
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("formatTitle", String.class);
        m.setAccessible(true);
        return (String) m.invoke(null, raw);
    }

    @Test
    void formatTitle_WithNull_ReturnsEmptyHtml() throws Exception {
        assertEquals("<html></html>", formatTitle(null));
    }

    @Test
    void formatTitle_WithoutColon_WrapsEntireText() throws Exception {
        assertEquals(String.format(Constants.HTML_WRAPPER_FORMAT, "Simple Title"), formatTitle("Simple Title"));
    }

    @Test
    void formatTitle_WithColonAndValue_BoldsTextAfterColon() throws Exception {
        assertEquals(
                String.format(Constants.HTML_WRAPPER_FORMAT, "Prefix: <b>Value Part</b>"),
                formatTitle("Prefix: Value Part"));
    }

    @Test
    void formatTitle_WithColonAtEnd_TreatsAsNoValue() throws Exception {
        assertEquals(String.format(Constants.HTML_WRAPPER_FORMAT, "Heading:"), formatTitle("Heading:"));
    }

    // ===== Behaviour tests via Unsafe + reflection =====

    private CxOneAssistComponent component;
    private GlobalSettingsState mockState;

    private static CxOneAssistComponent newInstanceWithoutConstructor() throws Exception {
        Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) f.get(null);
        return (CxOneAssistComponent) unsafe.allocateInstance(CxOneAssistComponent.class);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = findField(target.getClass(), name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Object getField(Object target, String name) throws Exception {
        Field f = findField(target.getClass(), name);
        f.setAccessible(true);
        return f.get(target);
    }

    private static Object invokePrivate(Object target, String methodName, Class<?>[] paramTypes,
                                        Object... args) throws Exception {
        Method m = findMethod(target.getClass(), methodName, paramTypes);
        m.setAccessible(true);
        return m.invoke(target, args);
    }

    /** The field on the class or a superclass: the page's members live in the shared AssistSettingsComponent. */
    private static Field findField(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                // look in the superclass
            }
        }
        throw new NoSuchFieldException(type.getName() + "." + name);
    }

    /** The method on the class or a superclass, like {@link #findField}. */
    private static Method findMethod(Class<?> type, String name, Class<?>... params) throws NoSuchMethodException {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredMethod(name, params);
            } catch (NoSuchMethodException ignored) {
                // look in the superclass
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    /** ComboBox is IntelliJ's class (not JComboBox), mock it to avoid type-injection errors. */
    @SuppressWarnings("unchecked")
    private static ComboBox<String> mockCombo(String selectedItem) {
        ComboBox<String> combo = mock(ComboBox.class);
        when(combo.getSelectedItem()).thenReturn(selectedItem);
        return combo;
    }

    /** Injects all checkbox and combo fields plus the state field. */
    private void injectUIFields() throws Exception {
        setField(component, "ascaCheckbox", new JBCheckBox());
        setField(component, "ossCheckbox", new JBCheckBox());
        setField(component, "secretsCheckbox", new JBCheckBox());
        setField(component, "containersCheckbox", new JBCheckBox());
        setField(component, "iacCheckbox", new JBCheckBox());
        setField(component, "containersToolCombo", mockCombo("docker"));
        ComboBox<DevAssistSeverityThreshold> severityCombo = new ComboBox<>(DevAssistSeverityThreshold.values());
        severityCombo.setSelectedItem(DevAssistSeverityThreshold.HIGH);
        setField(component, "severityThresholdCombo", severityCombo);
        setField(component, "severityThresholdHint", new JBLabel());
        setField(component, "selfHealingCheckbox", new JBCheckBox());
        setField(component, "aiAgentCombo", mockCombo("GitHub Copilot"));
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(0)); // index 0 = OAuth (default)
        setField(component, "mcpAuthModeHint", new JBLabel());
        setField(component, "mcpStatusLabel", new JBLabel());
        setField(component, "assistMessageLabel", new JBLabel());
        setField(component, "state", mockState);
        setField(component, "ascaInstallationMsg", new JBLabel());
    }

    /** MCP auth-mode dropdown; items are [OAuth, Token Based], matching AUTH_MODE_ITEMS. */
    @SuppressWarnings("unchecked")
    private static ComboBox<String> mockAuthModeCombo(int selectedIndex) {
        ComboBox<String> combo = mock(ComboBox.class);
        when(combo.getSelectedIndex()).thenReturn(selectedIndex);
        return combo;
    }

    /**
     * These tests run without the IntelliJ platform, so the plugin-registry lookup behind
     * AiAgent#supportsMcpOAuth (which detects the standalone Developer Assist plugin) is stubbed
     * to "no owning plugin", i.e. the Checkmarx plugin.
     */
    private MockedStatic<com.intellij.ide.plugins.PluginManager> pluginManagerMock;

    @BeforeEach
    void setUp() throws Exception {
        pluginManagerMock = mockStatic(com.intellij.ide.plugins.PluginManager.class);
        pluginManagerMock.when(() -> com.intellij.ide.plugins.PluginManager.getPluginByClass(any())).thenReturn(null);
        mockState = mock(GlobalSettingsState.class);
        // Most tests cover the signed-in page; the signed-out tests stub this to false
        when(mockState.isAuthenticated()).thenReturn(true);
        component = newInstanceWithoutConstructor();
        injectUIFields();
    }

    @org.junit.jupiter.api.AfterEach
    void tearDownPluginManager() throws Exception {
        pluginManagerMock.close();
        // Status messages start 5s clear timers; a later platform test fails its teardown if one
        // is still running
        for (String timer : new String[]{"mcpClearTimer", "containerToolTimer"}) {
            Object t = getField(component, timer);
            if (t instanceof javax.swing.Timer) {
                ((javax.swing.Timer) t).stop();
            }
        }
    }

    // ===== isModified() =====

    @Test
    void isModified_WhenAllCheckboxesMatchState_ReturnsFalse() throws Exception {
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertFalse(component.isModified());
        }
    }

    @Test
    void isModified_WhenAscaCheckboxDiffersFromState_ReturnsTrue() throws Exception {
        JBCheckBox ascaCheckbox = (JBCheckBox) getField(component, "ascaCheckbox");
        ascaCheckbox.setSelected(true); // UI = true
        when(mockState.isAscaRealtime()).thenReturn(false); // state = false

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertTrue(component.isModified());
        }
    }

    @Test
    void isModified_WhenContainersToolDiffers_ReturnsTrue() throws Exception {
        // Inject combo that returns "podman"
        setField(component, "containersToolCombo", mockCombo("podman"));

        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertTrue(component.isModified());
        }
    }

    @Test
    void isModified_WhenAiAgentDiffersFromState_ReturnsTrue() throws Exception {
        setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
        // As the agent-change listener does in the real UI: AI Assistant defaults to Token Based
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));

        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertTrue(component.isModified());
        }
    }

    // ===== apply() =====

    /**
     * Common apply() fixture for the AI-agent-switch tests below: stubs executeOnPooledThread to
     * run its Runnable synchronously (both the agent-cleanup task and the unrelated
     * validateIACEngine task submitted later in apply() will run inline - harmless here since
     * CxWrapperFactory failures are caught internally by validateIACEngine).
     */
    private Application mockApplicationRunningPooledThreadInline() {
        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(mockApp).executeOnPooledThread(any(Runnable.class));
        return mockApp;
    }

    @Test
    void apply_WhenAiAgentChangesWithoutCredential_SavesChoiceAndDefersCleanup() throws Exception {
        setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
        // As the agent-change listener does in the real UI: AI Assistant defaults to Token Based
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        // apply() also schedules the unrelated validateIACEngine background task; since this
        // fixture actually runs executeOnPooledThread's Runnable inline, stub containersTool the
        // same way the other apply()/isModified() tests in this class do, so that pre-existing
        // task doesn't run with a null engine name.
        when(mockState.getContainersTool()).thenReturn("docker");

        Application mockApp = mockApplicationRunningPooledThreadInline();
        ProjectManager mockProjectManager = mock(ProjectManager.class);
        when(mockProjectManager.getOpenProjects()).thenReturn(new Project[0]);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<AiAssistantIntegration> aiAssistantMock = mockStatic(AiAssistantIntegration.class);
             MockedConstruction<CopilotMcpTarget> copilotTarget = mockConstruction(CopilotMcpTarget.class,
                     (target, context) -> when(target.supportsOAuth()).thenReturn(true)); // as the real target
             MockedConstruction<AiAssistantMcpTarget> aiAssistantTarget = mockConstruction(AiAssistantMcpTarget.class);
             MockedStatic<Messages> messagesMock = mockStatic(Messages.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            pmMock.when(ProjectManager::getInstance).thenReturn(mockProjectManager);
            // The new agent (JetBrains AI Assistant) is available, so apply() takes the
            // "installed" path rather than showing the not-installed popup - it shows the
            // restart-IDE popup instead, since switching to it doesn't take effect until restart.
            aiAssistantMock.when(() -> AiAssistantIntegration.isAiAssistantAvailable(any())).thenReturn(true);
            // Mocked static int methods default to 0 ("Restart" button index) - stub it to the
            // "OK" index instead so this test doesn't trigger an actual IDE restart.
            messagesMock.when(() -> Messages.showDialog(nullable(Component.class), any(), any(), any(), anyInt(), any()))
                    .thenReturn(1);

            component.apply();

            // The pending switch must preserve the working configuration until Install MCP can replace it.
            long copilotUninstalls = copilotTarget.constructed().stream()
                    .flatMap(t -> mockingDetails(t).getInvocations().stream())
                    .filter(inv -> inv.getMethod().getName().equals("uninstall"))
                    .count();
            assertEquals(0, copilotUninstalls);
            for (AiAssistantMcpTarget t : aiAssistantTarget.constructed()) {
                verify(t, never()).uninstall();
            }
        }

        verify(mockState).setAiAgent("JETBRAINS_AI_ASSISTANT");
        verify(mockState).setMcpPendingCleanupAgent("GITHUB_COPILOT");
    }

    @Test
    void apply_WhenAiAgentUnchanged_DoesNotUninstallAnyMcpEntry() throws Exception {
        setField(component, "aiAgentCombo", mockCombo("GitHub Copilot"));
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getContainersTool()).thenReturn("docker");

        Application mockApp = mockApplicationRunningPooledThreadInline();

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedConstruction<CopilotMcpTarget> copilotTarget = mockConstruction(CopilotMcpTarget.class,
                     (target, context) -> when(target.supportsOAuth()).thenReturn(true)); // as the real target
             MockedConstruction<AiAssistantMcpTarget> aiAssistantTarget = mockConstruction(AiAssistantMcpTarget.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            component.apply();

            // Agent unchanged - no agent's MCP entry is touched.
            for (CopilotMcpTarget t : copilotTarget.constructed()) {
                verify(t, never()).install(any());
                verify(t, never()).installOAuth(any());
                verify(t, never()).uninstall();
            }
            for (AiAssistantMcpTarget t : aiAssistantTarget.constructed()) {
                verify(t, never()).install(any());
                verify(t, never()).uninstall();
            }
        }

        verify(mockState).setAiAgent("GITHUB_COPILOT");
    }

    @Test
    void apply_WhenPreviousAgentUninstallThrows_ShowsMcpStatusAndDoesNotPropagate() throws Exception {
        setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
        // As the agent-change listener does in the real UI: AI Assistant defaults to Token Based
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));
        setField(component, "mcpStatusLabel", new JBLabel());
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn("OAUTH"); // a mode is saved, so Apply switches directly
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);
        GlobalSettingsSensitiveState sensitive = mock(GlobalSettingsSensitiveState.class);
        when(sensitive.getApiKey()).thenReturn("test-credential");

        Application mockApp = mockApplicationRunningPooledThreadInline();
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(mockApp).invokeLater(any(Runnable.class));

        // Keep the unrelated validateIACEngine background task on its happy path (matching the
        // existing validateIACEngine_WhenEngineExists_* tests) since invokeLater now actually
        // runs inline in this test and would otherwise reach its own notification codepath.
        CxWrapper mockWrapper = mock(CxWrapper.class);
        ProjectManager mockProjectManager = mock(ProjectManager.class);
        when(mockProjectManager.getOpenProjects()).thenReturn(new Project[0]);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> installMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock =
                     mockStatic(javax.swing.SwingUtilities.class, CALLS_REAL_METHODS);
             MockedConstruction<AiAssistantMcpTarget> aiTarget = mockConstruction(AiAssistantMcpTarget.class,
                     (target, ignored) -> when(target.install("test-credential")).thenReturn(true));
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<AiAssistantIntegration> aiAssistantMock = mockStatic(AiAssistantIntegration.class);
             MockedConstruction<CopilotMcpTarget> copilotTarget = mockConstruction(CopilotMcpTarget.class,
                     (m, c) -> when(m.uninstall()).thenThrow(new RuntimeException("io error")));
             MockedStatic<CxWrapperFactory> wfMock = mockStatic(CxWrapperFactory.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class);
             MockedStatic<Messages> messagesMock = mockStatic(Messages.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(sensitive);
            installMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(any(), any()))
                    .thenAnswer(inv -> java.util.concurrent.CompletableFuture.completedFuture(
                            inv.getArgument(0, com.checkmarx.intellij.devassist.aiagents.McpHandoff.class).run()));
            swingMock.when(() -> javax.swing.SwingUtilities.invokeLater(any(Runnable.class)))
                    .thenAnswer(inv -> { inv.getArgument(0, Runnable.class).run(); return null; });
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            pmMock.when(ProjectManager::getInstance).thenReturn(mockProjectManager);
            // The new agent (JetBrains AI Assistant) is available, so apply() takes the "installed"
            // path rather than showing the not-installed popup (which would need a real UI) -
            // it shows the restart-IDE popup instead, which Messages is mocked to swallow here.
            aiAssistantMock.when(() -> AiAssistantIntegration.isAiAssistantAvailable(any())).thenReturn(true);
            wfMock.when(CxWrapperFactory::build).thenReturn(mockWrapper);
            bundleMock.when(() -> Bundle.message(eq(Resource.MCP_PREVIOUS_AGENT_CLEANUP_FAILED), any()))
                    .thenReturn("Cleanup failed");
            // Mocked static int methods default to 0 ("Restart" button index) - stub it to the
            // "OK" index instead so this test doesn't trigger an actual IDE restart.
            messagesMock.when(() -> Messages.showDialog(nullable(Component.class), any(), any(), any(), anyInt(), any()))
                    .thenReturn(1);

            assertDoesNotThrow(() -> component.apply());
            assertEquals(1, invocations(aiTarget, "install"));
            assertEquals(1, invocations(copilotTarget, "uninstall"));
        }

        JBLabel label = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("Cleanup failed"), label.getText());
    }

    @Test
    void apply_SetsStateFieldsFromCheckboxValues() throws Exception {
        JBCheckBox ascaCheckbox = (JBCheckBox) getField(component, "ascaCheckbox");
        JBCheckBox ossCheckbox = (JBCheckBox) getField(component, "ossCheckbox");
        JBCheckBox secretsCheckbox = (JBCheckBox) getField(component, "secretsCheckbox");
        JBCheckBox containersCheckbox = (JBCheckBox) getField(component, "containersCheckbox");
        JBCheckBox iacCheckbox = (JBCheckBox) getField(component, "iacCheckbox");

        ascaCheckbox.setSelected(true);
        ossCheckbox.setSelected(true);
        secretsCheckbox.setSelected(false);
        containersCheckbox.setSelected(true);
        iacCheckbox.setSelected(false);
        setField(component, "containersToolCombo", mockCombo("podman"));

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            component.apply();
        }

        verify(mockState).setAscaRealtime(true);
        verify(mockState).setAsca(true);
        verify(mockState).setOssRealtime(true);
        verify(mockState).setSecretDetectionRealtime(false);
        verify(mockState).setContainersRealtime(true);
        verify(mockState).setIacRealtime(false);
        verify(mockState).setContainersTool("podman");
        verify(mockState).setUserPreferences(true, true, false, true, false);
    }

    // ===== reset() =====

    @Test
    void reset_SetsCheckboxesFromState() throws Exception {
        when(mockState.isAscaRealtime()).thenReturn(true);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(true);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(true);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isAuthenticated()).thenReturn(false);
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(false);

        // reset() injects a new combo via setSelectedItem(), but our combo is mocked so no-op
        JPanel mainPanel = new JPanel();
        setField(component, "mainPanel", mainPanel);

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            component.reset();
        }

        // Signed out: the disabled checkboxes show the saved values, and nothing is written back
        assertTrue(((JBCheckBox) getField(component, "ascaCheckbox")).isSelected());
        assertTrue(((JBCheckBox) getField(component, "ossCheckbox")).isSelected());
        assertFalse(((JBCheckBox) getField(component, "iacCheckbox")).isSelected());
        verify(mockState, never()).setAscaRealtime(anyBoolean());
        verify(mockState, never()).setOssRealtime(anyBoolean());
        verify(mockState, never()).saveCurrentSettingsAsUserPreferences();
    }

    @Test
    void reset_WhenAscaFalseButLegacyAscaTrue_SetsAscaCheckboxTrue() throws Exception {
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isAsca()).thenReturn(true); // legacy flag
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isAuthenticated()).thenReturn(false);
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(false);

        JPanel mainPanel = new JPanel();
        setField(component, "mainPanel", mainPanel);

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            component.reset();
        }

        // Signed out: the legacy ASCA flag still shows as checked, and neither flag is cleared
        assertTrue(((JBCheckBox) getField(component, "ascaCheckbox")).isSelected());
        verify(mockState, never()).setAscaRealtime(anyBoolean());
        verify(mockState, never()).setAsca(anyBoolean());
    }

    // ===== handleMcpResult() =====

    @Test
    void handleMcpResult_WhenThrowableNotNull_ShowsErrorStatus() throws Exception {
        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.MCP_INSTALL_ERROR)).thenReturn("Install failed");

            invokePrivate(component, "handleMcpResult",
                    new Class[]{Boolean.class, Throwable.class},
                    null, new RuntimeException("test"));
        }

        JBLabel mcpStatusLabel = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("Install failed"), mcpStatusLabel.getText());
        assertEquals(JBColor.RED, mcpStatusLabel.getForeground());
        assertTrue(mcpStatusLabel.isVisible());
        assertFalse((boolean) getField(component, "mcpInstallInProgress"));
    }

    @Test
    void handleMcpResult_WhenChangedIsNull_ShowsErrorStatus() throws Exception {
        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.MCP_INSTALL_ERROR)).thenReturn("Install failed");

            invokePrivate(component, "handleMcpResult",
                    new Class[]{Boolean.class, Throwable.class},
                    null, null);
        }

        JBLabel mcpStatusLabel = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("Install failed"), mcpStatusLabel.getText());
    }

    @Test
    void handleMcpResult_WhenChangedTrue_ShowsSuccessStatus() throws Exception {
        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.MCP_CONFIG_SAVED)).thenReturn("Config saved");

            invokePrivate(component, "handleMcpResult",
                    new Class[]{Boolean.class, Throwable.class},
                    Boolean.TRUE, null);
        }

        JBLabel mcpStatusLabel = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("Config saved"), mcpStatusLabel.getText());
        assertEquals(JBColor.GREEN, mcpStatusLabel.getForeground());
    }

    @Test
    void handleMcpResult_WhenChangedFalse_ShowsUpToDateStatus() throws Exception {
        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.MCP_CONFIG_UP_TO_DATE)).thenReturn("Up to date");

            invokePrivate(component, "handleMcpResult",
                    new Class[]{Boolean.class, Throwable.class},
                    Boolean.FALSE, null);
        }

        JBLabel mcpStatusLabel = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("Up to date"), mcpStatusLabel.getText());
        assertEquals(JBColor.GREEN, mcpStatusLabel.getForeground());
    }

    // ===== showMcpStatus() =====

    @Test
    void showMcpStatus_SetsLabelTextColorAndVisibility() throws Exception {
        invokePrivate(component, "showMcpStatus",
                new Class[]{String.class, Color.class},
                "Status message", JBColor.GREEN);

        JBLabel mcpStatusLabel = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("Status message"), mcpStatusLabel.getText());
        assertTrue(mcpStatusLabel.isVisible());
    }

    @Test
    void showMcpStatus_StopsPreviousTimerBeforeStartingNew() throws Exception {
        Timer existingTimer = mock(Timer.class);
        setField(component, "mcpClearTimer", existingTimer);

        invokePrivate(component, "showMcpStatus",
                new Class[]{String.class, Color.class},
                "msg", JBColor.GREEN); // only success messages clear themselves

        verify(existingTimer).stop();
        Timer newTimer = (Timer) getField(component, "mcpClearTimer");
        assertNotNull(newTimer);
        assertNotSame(existingTimer, newTimer);
    }

    // ===== ensureState() =====

    @Test
    void ensureState_AlwaysRefreshesStateFromSingleton() throws Exception {
        GlobalSettingsState freshState = mock(GlobalSettingsState.class);
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(freshState);
            invokePrivate(component, "ensureState", new Class[]{});
        }
        assertSame(freshState, (GlobalSettingsState) getField(component, "state"));
    }

    // ===== disableAssistUI() =====

    @Test
    void disableAssistUI_WithKeepVisibleTrue_ShowsMessageAndDisablesCheckboxes() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);

        JPanel mainPanel = new JPanel();
        setField(component, "mainPanel", mainPanel);
        setField(component, "installMcpLink", null);

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            invokePrivate(component, "disableAssistUI",
                    new Class[]{String.class, Color.class, boolean.class},
                    "No license", JBColor.RED, true);
        }

        JBLabel assistMessageLabel = (JBLabel) getField(component, "assistMessageLabel");
        assertTrue(assistMessageLabel.isVisible());
        assertEquals("No license", assistMessageLabel.getText());
        assertFalse(((JBCheckBox) getField(component, "ascaCheckbox")).isEnabled());
        assertFalse(((JBCheckBox) getField(component, "ossCheckbox")).isEnabled());
    }

    @Test
    void disableAssistUI_WithKeepVisibleFalse_HidesPanelAndMessage() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);

        JPanel mainPanel = new JPanel();
        mainPanel.setVisible(true);
        setField(component, "mainPanel", mainPanel);
        setField(component, "installMcpLink", null);

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            invokePrivate(component, "disableAssistUI",
                    new Class[]{String.class, Color.class, boolean.class},
                    "msg", JBColor.RED, false);
        }

        assertFalse(mainPanel.isVisible());
        assertFalse(((JBLabel) getField(component, "assistMessageLabel")).isVisible());
    }

    // ===== dispose() =====

    @Test
    void dispose_WhenConnectionNull_DoesNothing() throws Exception {
        setField(component, "connection", null);
        assertDoesNotThrow(() -> component.dispose());
    }

    @Test
    void dispose_WhenConnectionNotNull_CallsConnectionDispose() throws Exception {
        MessageBusConnection mockConnection = mock(MessageBusConnection.class);
        setField(component, "connection", mockConnection);
        component.dispose();
        verify(mockConnection).dispose();
    }

    @Test
    void dispose_WhenConnectionThrowsException_DoesNotPropagate() throws Exception {
        MessageBusConnection mockConnection = mock(MessageBusConnection.class);
        doThrow(new RuntimeException("fail")).when(mockConnection).dispose();
        setField(component, "connection", mockConnection);
        assertDoesNotThrow(() -> component.dispose());
    }

    // ===== setAscaInstallationMsg() =====

    @Test
    void setAscaInstallationMsg_SetsHtmlTextAndColor() throws Exception {
        JBLabel ascaInstallationMsg = new JBLabel();
        setField(component, "ascaInstallationMsg", ascaInstallationMsg);

        invokePrivate(component, "setAscaInstallationMsg",
                new Class[]{String.class, JBColor.class},
                "ASCA started", JBColor.GREEN);

        assertEquals("<html>ASCA started</html>", ascaInstallationMsg.getText());
        assertEquals(JBColor.GREEN, ascaInstallationMsg.getForeground());
    }

    // ===== showContainerEngineStatus() =====

    @Test
    void showContainerEngineStatus_SetsLabelTextColorAndStartsTimer() throws Exception {
        JBLabel containerToolLabel = new JBLabel();
        setField(component, "containerToolLabel", containerToolLabel);
        setField(component, "containerToolTimer", null);

        invokePrivate(component, "showContainerEngineStatus",
                new Class[]{String.class, Color.class},
                "docker found", JBColor.GREEN);

        assertEquals("docker found", containerToolLabel.getText());
        assertEquals(JBColor.GREEN, containerToolLabel.getForeground());
        assertTrue(containerToolLabel.isVisible());
        assertNotNull(getField(component, "containerToolTimer"));
    }

    @Test
    void showContainerEngineStatus_StopsPreviousTimerBeforeStartingNew() throws Exception {
        JBLabel containerToolLabel = new JBLabel();
        setField(component, "containerToolLabel", containerToolLabel);
        Timer existingTimer = mock(Timer.class);
        setField(component, "containerToolTimer", existingTimer);

        invokePrivate(component, "showContainerEngineStatus",
                new Class[]{String.class, Color.class},
                "msg", JBColor.RED);

        verify(existingTimer).stop();
        Timer newTimer = (Timer) getField(component, "containerToolTimer");
        assertNotNull(newTimer);
        assertNotSame(existingTimer, newTimer);
    }

    // ===== updateAssistState() =====

    private void injectPanelAndLink() throws Exception {
        JPanel mainPanel = new JPanel();
        setField(component, "mainPanel", mainPanel);
        CxLinkLabel mockLink = mock(CxLinkLabel.class);
        setField(component, "installMcpLink", mockLink);
    }

    @Test
    void updateAssistState_WhenNoLicense_HidesPanelAndDisablesCheckboxes() throws Exception {
        injectPanelAndLink();
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(false);
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            invokePrivate(component, "updateAssistState", new Class[]{});
        }

        JPanel mainPanel = (JPanel) getField(component, "mainPanel");
        assertFalse(mainPanel.isVisible());
    }

    @Test
    void updateAssistState_WhenNotAuthenticated_ShowsSignedOutView() throws Exception {
        injectPanelAndLink();
        JBCheckBox scannerSetting = (JBCheckBox) getField(component, "ascaCheckbox");
        ComboBox<String> agentCombo = mockCombo("GitHub Copilot");
        setField(component, "aiAgentCombo", agentCombo);
        ComboBox<String> authCombo = mockAuthModeCombo(0);
        setField(component, "mcpAuthModeCombo", authCombo);
        // License flags are cleared while signed out; the page must not treat that as "no license"
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isAuthenticated()).thenReturn(false);
        when(mockState.getUserPreferencesSet()).thenReturn(true);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class, CALLS_REAL_METHODS)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_SIGNED_OUT_MESSAGE)).thenReturn("Sign in first");

            invokePrivate(component, "updateAssistState", new Class[]{});
        }

        JPanel mainPanel = (JPanel) getField(component, "mainPanel");
        assertTrue(mainPanel.isVisible(), "the page is shown before sign-in");
        assertTrue(scannerSetting.isVisible(), "the scanner setting stays visible");
        assertFalse(scannerSetting.isEnabled(), "the scanner setting waits for sign-in");
        JBLabel msg = (JBLabel) getField(component, "assistMessageLabel");
        assertEquals("Sign in first", msg.getText());
        assertEquals(JBColor.GRAY, msg.getForeground(), "an explanation, not an error");
        verify(agentCombo, atLeastOnce()).setEnabled(true);
        verify(authCombo, atLeastOnce()).setEnabled(true); // Copilot: OAuth and Token Based offered
        CxLinkLabel installLink = (CxLinkLabel) getField(component, "installMcpLink");
        verify(installLink, atLeastOnce()).setEnabled(true); // Install MCP stays clickable
        assertTrue((Boolean) getField(component, "mcpControlsEnabled"));
        // Scanner flags and saved preferences are left alone before login
        verify(mockState, never()).setAscaRealtime(anyBoolean());
        verify(mockState, never()).setAsca(anyBoolean());
        verify(mockState, never()).setOssRealtime(anyBoolean());
        verify(mockState, never()).setSecretDetectionRealtime(anyBoolean());
        verify(mockState, never()).setContainersRealtime(anyBoolean());
        verify(mockState, never()).setIacRealtime(anyBoolean());
        verify(mockState, never()).saveCurrentSettingsAsUserPreferences();
        verify(mockState, never()).apply(any());
    }

    @Test
    void updateAssistState_WhenAuthenticatedAndMcpStatusChecked_EnablesOrDisablesUI() throws Exception {
        injectPanelAndLink();
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(false);
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE)).thenReturn("MCP disabled");

            invokePrivate(component, "updateAssistState", new Class[]{});
        }

        JBLabel msg = (JBLabel) getField(component, "assistMessageLabel");
        assertTrue(msg.isVisible());
    }

    // ===== updateUIWithMcpStatus() =====

    @Test
    void updateUIWithMcpStatus_WhenMcpDisabled_DisablesCheckboxesAndShowsMessage() throws Exception {
        injectPanelAndLink();
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE)).thenReturn("MCP off");

            invokePrivate(component, "updateUIWithMcpStatus",
                    new Class[]{boolean.class, boolean.class}, false, true);
        }

        assertFalse(((JBCheckBox) getField(component, "ascaCheckbox")).isEnabled());
        JBLabel msg = (JBLabel) getField(component, "assistMessageLabel");
        assertEquals("MCP off", msg.getText());
        assertTrue(msg.isVisible());
    }

    @Test
    void updateUIWithMcpStatus_WhenMcpEnabled_EnablesCheckboxesAndRestoresState() throws Exception {
        injectPanelAndLink();
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(true);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);

            invokePrivate(component, "updateUIWithMcpStatus",
                    new Class[]{boolean.class, boolean.class}, true, true);
        }

        assertTrue(((JBCheckBox) getField(component, "ascaCheckbox")).isEnabled());
        assertTrue(((JBCheckBox) getField(component, "ascaCheckbox")).isSelected());
        JBLabel msg = (JBLabel) getField(component, "assistMessageLabel");
        assertFalse(msg.isVisible());
    }

    @Test
    void updateUIWithMcpStatus_WhenMcpEnabledWithPreferences_AppliesPreferences() throws Exception {
        injectPanelAndLink();
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        when(mockState.applyUserPreferencesToRealtimeSettings()).thenReturn(true);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            invokePrivate(component, "updateUIWithMcpStatus",
                    new Class[]{boolean.class, boolean.class}, true, true);
        }

        verify(mockListener).settingsApplied();
    }

    @Test
    void disableAssistUI_WhenScannerEnabled_PublishesSettingsApplied() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(true);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);

        JPanel mainPanel = new JPanel();
        setField(component, "mainPanel", mainPanel);
        setField(component, "installMcpLink", null);

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            invokePrivate(component, "disableAssistUI",
                    new Class[]{String.class, Color.class, boolean.class},
                    "No license", JBColor.RED, true);
        }

        verify(mockState).setOssRealtime(false);
        verify(mockListener).settingsApplied();
    }

    @Test
    void disableAssistUI_WhenInstallMcpLinkNotNull_DisablesLink() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);

        JPanel mainPanel = new JPanel();
        setField(component, "mainPanel", mainPanel);
        CxLinkLabel mockLink = mock(CxLinkLabel.class);
        setField(component, "installMcpLink", mockLink);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);

            invokePrivate(component, "disableAssistUI",
                    new Class[]{String.class, Color.class, boolean.class},
                    "msg", JBColor.RED, false);
        }

        verify(mockLink, atLeastOnce()).setEnabled(false);
        verify(mockLink, never()).setEnabled(true);
    }

    @Test
    void updateUIWithMcpStatus_WhenMcpDisabledAndScannerEnabled_PublishesSettings() throws Exception {
        injectPanelAndLink();
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(true);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE)).thenReturn("MCP off");
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            invokePrivate(component, "updateUIWithMcpStatus",
                    new Class[]{boolean.class, boolean.class}, false, true);
        }

        verify(mockState).setAscaRealtime(false);
        verify(mockListener).settingsApplied();
    }

    @Test
    void disableAssistUI_WhenSecretAndIacAndContainersEnabled_DisablesThemAll() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(true);
        when(mockState.isContainersRealtime()).thenReturn(true);
        when(mockState.isIacRealtime()).thenReturn(true);

        JPanel mainPanel = new JPanel();
        setField(component, "mainPanel", mainPanel);
        setField(component, "installMcpLink", null);

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            invokePrivate(component, "disableAssistUI",
                    new Class[]{String.class, Color.class, boolean.class},
                    "No license", JBColor.RED, true);
        }

        verify(mockState).setSecretDetectionRealtime(false);
        verify(mockState).setContainersRealtime(false);
        verify(mockState).setIacRealtime(false);
        verify(mockListener).settingsApplied();
    }

    @Test
    void updateUIWithMcpStatus_WhenMcpDisabledAndSecretAndContainersEnabled_DisablesThemAndPublishes() throws Exception {
        injectPanelAndLink();
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(true);
        when(mockState.isContainersRealtime()).thenReturn(true);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE)).thenReturn("MCP off");
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            invokePrivate(component, "updateUIWithMcpStatus",
                    new Class[]{boolean.class, boolean.class}, false, true);
        }

        verify(mockState).setSecretDetectionRealtime(false);
        verify(mockState).setContainersRealtime(false);
        verify(mockListener).settingsApplied();
    }

    @Test
    void updateUIWithMcpStatus_WhenMcpEnabledAndPreferencesSet_RestoresPreferences() throws Exception {
        injectPanelAndLink();
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        when(mockState.applyUserPreferencesToRealtimeSettings()).thenReturn(true);
        when(mockState.isAscaRealtime()).thenReturn(true);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            invokePrivate(component, "updateUIWithMcpStatus",
                    new Class[]{boolean.class, boolean.class}, true, true);
        }

        verify(mockState).applyUserPreferencesToRealtimeSettings();
        verify(mockListener).settingsApplied();
    }

    // ===== getMainPanel() =====

    @Test
    void getMainPanel_ReturnsInjectedPanel() throws Exception {
        JPanel panel = new JPanel();
        setField(component, "mainPanel", panel);
        assertSame(panel, component.getMainPanel());
    }

    // ===== reset() — authenticated path =====

    @Test
    void reset_WhenAuthenticatedWithLicenseAndMcpEnabled_SetsCheckboxesFromState() throws Exception {
        when(mockState.isAscaRealtime()).thenReturn(true);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(true);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.getUserPreferencesSet()).thenReturn(false);

        injectPanelAndLink();

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            component.reset();
        }

        assertTrue(((JBCheckBox) getField(component, "ascaCheckbox")).isSelected());
        assertTrue(((JBCheckBox) getField(component, "ossCheckbox")).isSelected());
        assertFalse(((JBCheckBox) getField(component, "secretsCheckbox")).isSelected());
    }

    // ===== installMcp() =====

    @Test
    void installMcp_WhenInstallInProgress_ReturnsImmediately() throws Exception {
        setField(component, "mcpInstallInProgress", true);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            invokePrivate(component, "installMcp", new Class[]{});
        }

        verify(mockState, never()).isMcpEnabled();
    }

    @Test
    void installMcp_WhenMcpNotEnabled_ShowsErrorStatus() throws Exception {
        setField(component, "mcpInstallInProgress", false);
        when(mockState.isMcpEnabled()).thenReturn(false);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE)).thenReturn("MCP disabled");
            invokePrivate(component, "installMcp", new Class[]{});
        }

        JBLabel mcpStatusLabel = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("MCP disabled"), mcpStatusLabel.getText());
        assertTrue(mcpStatusLabel.isVisible());
    }

    @Test
    void installMcp_WhenCredentialBlank_DoesNotStartInstall() throws Exception {
        setField(component, "mcpInstallInProgress", false);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);

        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getApiKey()).thenReturn("  ");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);
            invokePrivate(component, "installMcp", new Class[]{});
        }

        assertFalse((boolean) getField(component, "mcpInstallInProgress"));
    }

    // ===== validateIACEngine() =====

    @Test
    void validateIACEngine_WhenEngineExists_ClearsLastNotificationEngine() throws Exception {
        setField(component, "lastNotificationEngine", "docker");
        when(mockState.getContainersTool()).thenReturn("docker");

        CxWrapper mockWrapper = mock(CxWrapper.class);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<CxWrapperFactory> wfMock = mockStatic(CxWrapperFactory.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            wfMock.when(CxWrapperFactory::build).thenReturn(mockWrapper);
            invokePrivate(component, "validateIACEngine", new Class[]{});
        }

        assertEquals("", getField(component, "lastNotificationEngine"));
    }

    @Test
    void validateIACEngine_WhenEngineNotFoundAndSameAsPrevious_ReturnsEarlyWithoutNotification() throws Exception {
        setField(component, "lastNotificationEngine", "docker");
        when(mockState.getContainersTool()).thenReturn("docker");

        CxWrapper mockWrapper = mock(CxWrapper.class);
        doThrow(new RuntimeException("docker not found")).when(mockWrapper).checkEngineExist("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<CxWrapperFactory> wfMock = mockStatic(CxWrapperFactory.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            wfMock.when(CxWrapperFactory::build).thenReturn(mockWrapper);
            invokePrivate(component, "validateIACEngine", new Class[]{});
        }

        assertEquals("docker", getField(component, "lastNotificationEngine"));
    }

    @Test
    void validateIACEngine_WhenEngineNotFoundAndDifferentFromPrevious_SetsLastNotificationEngine() throws Exception {
        setField(component, "lastNotificationEngine", "");
        when(mockState.getContainersTool()).thenReturn("podman");

        CxWrapper mockWrapper = mock(CxWrapper.class);
        doThrow(new RuntimeException("podman not found")).when(mockWrapper).checkEngineExist("podman");

        Application mockApp = mock(Application.class);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<CxWrapperFactory> wfMock = mockStatic(CxWrapperFactory.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            wfMock.when(CxWrapperFactory::build).thenReturn(mockWrapper);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            bundleMock.when(() -> Bundle.message(any(Resource.class))).thenReturn("doc-link");
            invokePrivate(component, "validateIACEngine", new Class[]{});
        }

        assertEquals("podman", getField(component, "lastNotificationEngine"));
    }

    // ===== updateAssistState() — MCP status not yet checked =====

    @Test
    void updateAssistState_WhenAuthenticatedAndMcpStatusNotChecked_ShowsCheckingMessage() throws Exception {
        injectPanelAndLink();
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(false);
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            bundleMock.when(() -> Bundle.message(Resource.CHECKING_MCP_STATUS)).thenReturn("Checking MCP...");
            // The async call will be submitted to a thread pool; mock TenantSetting to avoid real call
            try (MockedStatic<com.checkmarx.intellij.common.commands.TenantSetting> tsMock =
                         mockStatic(com.checkmarx.intellij.common.commands.TenantSetting.class)) {
                tsMock.when(() -> com.checkmarx.intellij.common.commands.TenantSetting.isAiMcpServerEnabled(any(), any()))
                      .thenReturn(false);
                invokePrivate(component, "updateAssistState", new Class[]{});
            }
        }

        JBLabel msg = (JBLabel) getField(component, "assistMessageLabel");
        assertEquals("Checking MCP...", msg.getText());
        assertTrue(msg.isVisible());
        assertFalse(((JBCheckBox) getField(component, "ascaCheckbox")).isEnabled());
    }

    // ===== installMcp() — OAuth credential path =====

    @Test
    void installMcp_WhenOAuthCredentialValid_SetsInstallInProgress() throws Exception {
        // Token Based MCP auth (index 1): this test covers the refresh-token install flow
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));
        setField(component, "mcpInstallInProgress", false);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(false); // OAuth

        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getRefreshToken()).thenReturn("valid-refresh-token");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);

            java.util.concurrent.CompletableFuture<com.checkmarx.intellij.devassist.aiagents.McpSwitchResult> future = new java.util.concurrent.CompletableFuture<>();
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(any(), any()))
                   .thenReturn(future);

            invokePrivate(component, "installMcp", new Class[]{});
        }

        assertTrue((boolean) getField(component, "mcpInstallInProgress"));
    }

    // ===== isModified() — all checkboxes differ =====

    @Test
    void isModified_WhenMultipleCheckboxesDiffer_ReturnsTrue() throws Exception {
        JBCheckBox ossCheckbox = (JBCheckBox) getField(component, "ossCheckbox");
        JBCheckBox secretsCheckbox = (JBCheckBox) getField(component, "secretsCheckbox");
        ossCheckbox.setSelected(true);
        secretsCheckbox.setSelected(true);

        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);  // differs
        when(mockState.isSecretDetectionRealtime()).thenReturn(false); // differs
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertTrue(component.isModified());
        }
    }

    // ===== reset() — authenticated path with MCP enabled and user preferences =====

    @Test
    void reset_WhenAuthenticatedMcpEnabledWithUserPreferences_RestoresPreferences() throws Exception {
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        when(mockState.applyUserPreferencesToRealtimeSettings()).thenReturn(true);

        injectPanelAndLink();

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            component.reset();
        }

        verify(mockState).applyUserPreferencesToRealtimeSettings();
        verify(mockListener).settingsApplied();
    }

    // ===== apply() — executeOnPooledThread calls validateIACEngine =====

    @Test
    void apply_ExecutesOnPooledThreadForIACValidation() throws Exception {
        JBCheckBox ascaCheckbox = (JBCheckBox) getField(component, "ascaCheckbox");
        ascaCheckbox.setSelected(false);

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            component.apply();
        }

        verify(mockApp).executeOnPooledThread(any(Runnable.class));
    }

    // ===== updateAssistState() — DevAssist-only license path =====

    @Test
    void updateAssistState_WhenDevAssistOnlyLicense_ShowsPanelAndChecksMcpStatus() throws Exception {
        injectPanelAndLink();
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(false);
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE)).thenReturn("MCP disabled");

            invokePrivate(component, "updateAssistState", new Class[]{});
        }

        JPanel mainPanel = (JPanel) getField(component, "mainPanel");
        assertTrue(mainPanel.isVisible());
    }

    @Test
    void updateAssistState_WhenDevAssistOnlyLicenseAndMcpEnabled_EnablesCheckboxes() throws Exception {
        injectPanelAndLink();
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(true);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            invokePrivate(component, "updateAssistState", new Class[]{});
        }

        assertTrue(((JBCheckBox) getField(component, "ascaCheckbox")).isEnabled());
        assertTrue(((JBCheckBox) getField(component, "ascaCheckbox")).isSelected());
    }

    // ===== reset() — DevAssist-only license path =====

    @Test
    void reset_WhenAuthenticatedDevAssistOnlyMcpEnabled_ShowsPanelWithCheckboxes() throws Exception {
        when(mockState.isAscaRealtime()).thenReturn(true);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.getUserPreferencesSet()).thenReturn(false);

        injectPanelAndLink();

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            component.reset();
        }

        assertTrue(((JBCheckBox) getField(component, "ascaCheckbox")).isSelected());
        assertTrue(((JPanel) getField(component, "mainPanel")).isVisible());
    }

    // ===== installMcp() — API key valid path sets install in progress =====

    @Test
    void installMcp_WhenApiKeyValid_SetsInstallInProgress() throws Exception {
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1)); // Token Based MCP auth
        setField(component, "mcpInstallInProgress", false);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);

        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getApiKey()).thenReturn("valid-api-key");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);

            java.util.concurrent.CompletableFuture<com.checkmarx.intellij.devassist.aiagents.McpSwitchResult> future = new java.util.concurrent.CompletableFuture<>();
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(any(), any()))
                   .thenReturn(future);

            invokePrivate(component, "installMcp", new Class[]{});
        }

        assertTrue((boolean) getField(component, "mcpInstallInProgress"));
    }

    // ===== updateAssistState() — authenticated, MCP checked and disabled =====

    @Test
    void updateAssistState_WhenAuthenticatedMcpCheckedAndDisabled_ShowsDisabledMessage() throws Exception {
        injectPanelAndLink();
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(false);
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE)).thenReturn("MCP disabled");

            invokePrivate(component, "updateAssistState", new Class[]{});
        }

        JBLabel msg = (JBLabel) getField(component, "assistMessageLabel");
        assertEquals("MCP disabled", msg.getText());
        assertTrue(msg.isVisible());
    }

    // ===== installMcp() — whenComplete callback coverage via completedFuture =====

    @Test
    void installMcp_WhenFutureCompletesTrue_SetsConfigSavedStatus() throws Exception {
        injectUIFields();
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1)); // Token Based MCP auth
        setField(component, "mcpInstallInProgress", false);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);

        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getApiKey()).thenReturn("valid-api-key");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock =
                     mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock =
                     mockStatic(javax.swing.SwingUtilities.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                           .runHandoffAsync(any(), any()))
                   .thenAnswer(inv -> java.util.concurrent.CompletableFuture.completedFuture(switchResult(com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome.CHANGED)));
            bundleMock.when(() -> Bundle.message(Resource.MCP_CONFIG_SAVED)).thenReturn("Config saved");
            swingMock.when(() -> javax.swing.SwingUtilities.invokeLater(any(Runnable.class)))
                     .thenAnswer(inv -> { inv.getArgument(0, Runnable.class).run(); return null; });

            invokePrivate(component, "installMcp", new Class[]{});
        }

        JBLabel mcpStatusLabel = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("Config saved"), mcpStatusLabel.getText());
        assertTrue(mcpStatusLabel.isVisible());
        assertFalse((boolean) getField(component, "mcpInstallInProgress"));
    }

    @Test
    void installMcp_WhenFutureCompletesFalse_SetsUpToDateStatus() throws Exception {
        injectUIFields();
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1)); // Token Based MCP auth
        setField(component, "mcpInstallInProgress", false);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(false);

        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getRefreshToken()).thenReturn("valid-token");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock =
                     mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock =
                     mockStatic(javax.swing.SwingUtilities.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                           .runHandoffAsync(any(), any()))
                   .thenAnswer(inv -> java.util.concurrent.CompletableFuture.completedFuture(switchResult(com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome.UNCHANGED)));
            bundleMock.when(() -> Bundle.message(Resource.MCP_CONFIG_UP_TO_DATE)).thenReturn("Up to date");
            swingMock.when(() -> javax.swing.SwingUtilities.invokeLater(any(Runnable.class)))
                     .thenAnswer(inv -> { inv.getArgument(0, Runnable.class).run(); return null; });

            invokePrivate(component, "installMcp", new Class[]{});
        }

        JBLabel mcpStatusLabel = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("Up to date"), mcpStatusLabel.getText());
        assertFalse((boolean) getField(component, "mcpInstallInProgress"));
    }

    @Test
    void installMcp_WhenFutureCompletesWithThrowable_SetsErrorStatus() throws Exception {
        injectUIFields();
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1)); // Token Based MCP auth
        setField(component, "mcpInstallInProgress", false);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);

        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getApiKey()).thenReturn("valid-api-key");

        java.util.concurrent.CompletableFuture<com.checkmarx.intellij.devassist.aiagents.McpSwitchResult> failedFuture =
                java.util.concurrent.CompletableFuture.failedFuture(new RuntimeException("install error"));

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock =
                     mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock =
                     mockStatic(javax.swing.SwingUtilities.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                           .runHandoffAsync(any(), any()))
                   .thenReturn(failedFuture);
            bundleMock.when(() -> Bundle.message(Resource.MCP_INSTALL_ERROR)).thenReturn("Install failed");
            swingMock.when(() -> javax.swing.SwingUtilities.invokeLater(any(Runnable.class)))
                     .thenAnswer(inv -> { inv.getArgument(0, Runnable.class).run(); return null; });

            invokePrivate(component, "installMcp", new Class[]{});
        }

        JBLabel mcpStatusLabel = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("Install failed"), mcpStatusLabel.getText());
        assertFalse((boolean) getField(component, "mcpInstallInProgress"));
    }


    // ===== Signed out: MCP settings before Checkmarx One login =====

    /** Signed out with Copilot + OAuth saved; the page shows the given selection. */
    private void signedOut(String selectedAgent, int authIndex) throws Exception {
        when(mockState.isAuthenticated()).thenReturn(false);
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn("OAUTH");
        when(mockState.getContainersTool()).thenReturn("docker");
        setField(component, "aiAgentCombo", mockCombo(selectedAgent));
        setField(component, "mcpAuthModeCombo", statefulAuthModeCombo(authIndex));
        setField(component, "mcpControlsEnabled", true);
        setField(component, "mainPanel", new JPanel());
    }

    @Test
    void signedOut_IsModified_OnlyForAssistantAndAuthMode() throws Exception {
        signedOut("GitHub Copilot", 0);
        when(mockState.getMcpPendingCleanupAgent()).thenReturn("JETBRAINS_AI_ASSISTANT"); // unfinished switch
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertFalse(component.isModified(), "a pending cleanup is finished by sign-in, not Apply");
            ((JBCheckBox) getField(component, "ascaCheckbox")).setSelected(true);
            assertFalse(component.isModified(), "disabled scanner settings can't be applied signed out");

            setField(component, "mcpAuthModeCombo", statefulAuthModeCombo(1));
            assertTrue(component.isModified(), "Copilot: Token Based differs from saved OAuth");

            setField(component, "mcpAuthModeCombo", statefulAuthModeCombo(0));
            setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
            assertTrue(component.isModified(), "a different assistant");
        }
    }

    @org.junit.jupiter.api.TestFactory
    java.util.stream.Stream<org.junit.jupiter.api.DynamicTest> signedOut_ApplySavesAssistantAndMode_WithoutMcpWork() {
        return java.util.stream.Stream.of(
                new Object[]{"GitHub Copilot", 1, "GITHUB_COPILOT", "TOKEN"},
                new Object[]{"JetBrains AI Assistant", 1, "JETBRAINS_AI_ASSISTANT", "OAUTH"} // keeps the Copilot preference
        ).map(c -> org.junit.jupiter.api.DynamicTest.dynamicTest(c[0] + " / " + c[3], () -> {
            // a fresh component and state per case (the plugin-registry stub from setUp stays)
            mockState = mock(GlobalSettingsState.class);
            component = newInstanceWithoutConstructor();
            injectUIFields();
            {
                signedOut((String) c[0], (Integer) c[1]);
                boolean agentChanges = !"GITHUB_COPILOT".equals(c[2]);
                Application mockApp = mock(Application.class);
                MessageBus mockBus = mock(MessageBus.class);
                SettingsListener mockListener = mock(SettingsListener.class);
                when(mockApp.getMessageBus()).thenReturn(mockBus);
                when(mockBus.syncPublisher(any())).thenReturn(mockListener);
                ProjectManager mockProjectManager = mock(ProjectManager.class);
                when(mockProjectManager.getOpenProjects()).thenReturn(new Project[0]);

                try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
                     MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
                     MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
                     MockedStatic<AiAssistantIntegration> aiAssistantMock = mockStatic(AiAssistantIntegration.class);
                     MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock =
                             mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class);
                     MockedConstruction<CopilotMcpTarget> copilotTarget = mockConstruction(CopilotMcpTarget.class,
                             (target, context) -> when(target.supportsOAuth()).thenReturn(true));
                     MockedConstruction<AiAssistantMcpTarget> aiAssistantTarget = mockConstruction(AiAssistantMcpTarget.class);
                     MockedStatic<Messages> messagesMock = mockStatic(Messages.class)) {
                    stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
                    appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
                    pmMock.when(ProjectManager::getInstance).thenReturn(mockProjectManager);
                    aiAssistantMock.when(() -> AiAssistantIntegration.isAiAssistantAvailable(any())).thenReturn(true);
                    messagesMock.when(() -> Messages.showDialog(nullable(Component.class), any(), any(), any(), anyInt(), any()))
                            .thenReturn(1); // don't restart

                    assertTrue(component.isModified());
                    component.apply();

                    // No MCP config is touched: no handoff, no install, no removal, no background work
                    mcpMock.verifyNoInteractions();
                    for (CopilotMcpTarget t : copilotTarget.constructed()) {
                        verify(t, never()).install(any());
                        verify(t, never()).installOAuth(any());
                        verify(t, never()).uninstall();
                        verify(t, never()).uninstallTokenEntry();
                    }
                    for (AiAssistantMcpTarget t : aiAssistantTarget.constructed()) {
                        verify(t, never()).install(any());
                        verify(t, never()).uninstall();
                    }
                    verify(mockApp, never()).executeOnPooledThread(any(Runnable.class));
                    verify(mockListener).settingsApplied();
                }

                verify(mockState).setMcpAuthMode((String) c[3]);
                verify(mockState, atLeastOnce()).setAiAgent((String) c[2]);
                verify(mockState).setAiAgentChosenBeforeLogin(true); // the first login keeps it
                if (agentChanges) {
                    // the old assistant's entry is left for the first sign-in's handoff to remove
                    verify(mockState).setMcpPendingCleanupAgent("GITHUB_COPILOT");
                } else {
                    verify(mockState, never()).setMcpPendingCleanupAgent(any());
                }
                verify(mockState, never()).setUserPreferencesSet(anyBoolean());
                verify(mockState, never()).saveCurrentSettingsAsUserPreferences();
                // The disabled scanner settings and preferences keep their saved values
                verify(mockState, never()).setAscaRealtime(anyBoolean());
                verify(mockState, never()).setContainersTool(any());
                verify(mockState, never()).setUserPreferences(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean());
            }
        }));
    }

    @Test
    void signedOut_InstallMcp_SaysSignInRequired_AndKeepsTheSelection() throws Exception {
        signedOut("JetBrains AI Assistant", 1);
        ComboBox<String> agentCombo = (ComboBox<String>) getField(component, "aiAgentCombo");
        ComboBox<String> authCombo = (ComboBox<String>) getField(component, "mcpAuthModeCombo");
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            invokePrivate(component, "installMcp", new Class[]{});
            mcpMock.verifyNoInteractions();
        }
        JBLabel status = (JBLabel) getField(component, "mcpStatusLabel");
        assertTrue(status.getText().contains("Authentication required. Sign in to Checkmarx One to install MCP."),
                status.getText());
        assertEquals(JBColor.RED, status.getForeground());
        assertFalse((Boolean) getField(component, "mcpInstallInProgress"));
        verify(agentCombo, never()).setSelectedItem(any());
        assertEquals(1, authCombo.getSelectedIndex(), "the selections stay as they were");
        verify(mockState, never()).setAiAgent(any());
        verify(mockState, never()).setMcpAuthMode(any());
    }

    @Test
    void signedOut_AiAssistantKeepsOption1LockedTokenBased() throws Exception {
        signedOut("JetBrains AI Assistant", 1);
        ComboBox<String> authCombo = (ComboBox<String>) getField(component, "mcpAuthModeCombo");
        CxLinkLabel installLink = mock(CxLinkLabel.class);
        setField(component, "installMcpLink", installLink);
        invokePrivate(component, "updateMcpAuthModeControls", new Class[]{});
        verify(authCombo).setEnabled(false);
        JBLabel hint = (JBLabel) getField(component, "mcpAuthModeHint");
        assertTrue(hint.getText().contains("OAuth sign-in is available only for GitHub Copilot."), hint.getText());
        assertEquals(JBColor.GRAY, hint.getForeground());
        verify(installLink).setEnabled(true);
    }

    @Test
    void editMcpSettings_SignedOutAndConfigMissing_ExplainsInstallAfterSignIn_WithoutApplying() throws Exception {
        signedOut("GitHub Copilot", 1);
        ((JBCheckBox) getField(component, "ascaCheckbox")).setSelected(true);
        LocalFileSystem mockLfs = mock(LocalFileSystem.class);
        when(mockLfs.refreshAndFindFileByNioFile(any())).thenReturn(null);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock = mockStatic(javax.swing.SwingUtilities.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            mcpMock.when(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector::getMcpJsonPath)
                    .thenReturn(java.nio.file.Paths.get("mcp.json"));
            lfsMock.when(LocalFileSystem::getInstance).thenReturn(mockLfs);

            invokePrivate(component, "openMcpJson", new Class[]{});

            swingMock.verify(() -> javax.swing.SwingUtilities.getWindowAncestor(any()), never()); // dialog stays open
        }
        JBLabel status = (JBLabel) getField(component, "mcpStatusLabel");
        assertTrue(status.getText().contains("No MCP configuration was found for GitHub Copilot. "
                + "You can install MCP after you sign in to Checkmarx One."), status.getText());
        verify(mockState, never()).setMcpAuthMode(any());
        verify(mockState, never()).setAiAgent(any());
        verify(mockState, never()).setAscaRealtime(anyBoolean());
    }

    @Test
    void editMcpSettings_SignedIn_OpensExistingConfigWithoutApplyingPendingChanges() throws Exception {
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");
        when(mockState.getMcpAuthMode()).thenReturn("TOKEN");
        when(mockState.getContainersTool()).thenReturn("docker");
        setField(component, "aiAgentCombo", mockCombo("GitHub Copilot")); // unapplied agent change
        setField(component, "mcpAuthModeCombo", statefulAuthModeCombo(0));
        ((JBCheckBox) getField(component, "ascaCheckbox")).setSelected(true);
        setField(component, "mainPanel", new JPanel());
        ProjectManager mockPm = mock(ProjectManager.class);
        Project mockProject = mock(Project.class);
        when(mockPm.getOpenProjects()).thenReturn(new Project[]{mockProject});
        VirtualFile vf = mock(VirtualFile.class);
        when(vf.exists()).thenReturn(true);
        LocalFileSystem mockLfs = mock(LocalFileSystem.class);
        when(mockLfs.refreshAndFindFileByNioFile(any())).thenReturn(vf);
        FileEditorManager fem = mock(FileEditorManager.class);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> installMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<FileEditorManager> femMock = mockStatic(FileEditorManager.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock = mockStatic(javax.swing.SwingUtilities.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            pmMock.when(ProjectManager::getInstance).thenReturn(mockPm);
            mcpMock.when(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector::getMcpJsonPath)
                    .thenReturn(java.nio.file.Paths.get("mcp.json"));
            lfsMock.when(LocalFileSystem::getInstance).thenReturn(mockLfs);
            femMock.when(() -> FileEditorManager.getInstance(mockProject)).thenReturn(fem);
            swingMock.when(() -> javax.swing.SwingUtilities.getWindowAncestor(any())).thenReturn(null);

            invokePrivate(component, "openMcpJson", new Class[]{});

            verify(fem).openFile(vf, true); // the selected (unapplied) agent's config
            installMock.verifyNoInteractions();
        }
        verify(mockState, never()).setAiAgent(any());
        verify(mockState, never()).setMcpAuthMode(any());
        verify(mockState, never()).setAscaRealtime(anyBoolean());
    }


    // ===== Signed-in Apply vs IDE-startup auto-install (real Apply path, real files) =====

    private static final String RACE_KEY = "TestPlugin";
    private static final String RACE_TOKEN = raceToken();

    /** Unsigned JWT carrying only an issuer for a made-up tenant; never a real credential. */
    private static String raceToken() {
        java.util.Base64.Encoder enc = java.util.Base64.getUrlEncoder().withoutPadding();
        return enc.encodeToString("{\"alg\":\"none\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8)) + "."
                + enc.encodeToString("{\"iss\":\"https://iam.checkmarx.net/auth/realms/acme\"}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8)) + ".sig";
    }

    /** Runs submitted background tasks only when the test says so. */
    private static final class RaceQueue implements java.util.concurrent.Executor {
        private final java.util.Deque<Runnable> tasks = new java.util.ArrayDeque<>();

        @Override
        public synchronized void execute(Runnable task) {
            tasks.add(task);
        }

        void runAll(boolean newestFirst) {
            while (true) {
                Runnable next;
                synchronized (this) {
                    if (tasks.isEmpty()) return;
                    next = newestFirst ? tasks.removeLast() : tasks.removeFirst();
                }
                next.run();
            }
        }
    }

    private static void overrideMcpConfigPaths(java.nio.file.Path copilot, java.nio.file.Path ai) throws Exception {
        Method m = com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector.class
                .getDeclaredMethod("overrideConfigPathsForTests", java.nio.file.Path.class, java.nio.file.Path.class);
        m.setAccessible(true);
        m.invoke(null, copilot, ai);
    }

    private static Object coordinationLock() throws Exception {
        Field f = Class.forName("com.checkmarx.intellij.devassist.aiagents.McpCoordination").getDeclaredField("LOCK");
        f.setAccessible(true);
        return f.get(null);
    }

    /**
     * Starts IDE-startup's real auto-install on another thread and waits until it has either
     * finished or is blocked on the MCP coordination lock - so the interleaving is decided, not timed.
     */
    private static Thread startStartupAndWait(GlobalSettingsState settings, GlobalSettingsSensitiveState sensitive,
                                              RaceQueue queue, java.util.concurrent.atomic.AtomicReference<Throwable> failure)
            throws Exception {
        Method startup = com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class.getDeclaredMethod(
                "startupInstall", long.class, GlobalSettingsState.class, GlobalSettingsSensitiveState.class,
                java.util.concurrent.Executor.class);
        startup.setAccessible(true);
        long session = com.checkmarx.intellij.devassist.aiagents.AiAgent.currentMcpSession();
        Thread t = new Thread(() -> {
            try {
                startup.invoke(null, session, settings, sensitive, queue);
            } catch (Throwable e) {
                failure.set(e);
            }
        }, "startup-auto-install");
        t.start();
        int lockId = System.identityHashCode(coordinationLock());
        java.lang.management.ThreadMXBean mx = java.lang.management.ManagementFactory.getThreadMXBean();
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            if (t.getState() == Thread.State.TERMINATED) return t;
            java.lang.management.ThreadInfo info = mx.getThreadInfo(t.getId());
            // Compares the lock object itself, not a formatted name; WAITING covers a j.u.c. lock
            java.lang.management.LockInfo waitingOn = info == null ? null : info.getLockInfo();
            boolean parked = info != null && (info.getThreadState() == Thread.State.BLOCKED
                    || info.getThreadState() == Thread.State.WAITING);
            if (parked && waitingOn != null && waitingOn.getIdentityHashCode() == lockId) {
                return t;
            }
            Thread.onSpinWait();
        }
        throw new AssertionError("startup neither finished nor blocked on the MCP coordination lock");
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<String, Object> servers(java.nio.file.Path file, String rootKey) throws Exception {
        if (!java.nio.file.Files.exists(file)) return java.util.Map.of();
        java.util.Map<String, Object> rootMap = new com.fasterxml.jackson.databind.ObjectMapper()
                .readValue(java.nio.file.Files.readString(file), java.util.Map.class);
        Object s = rootMap.get(rootKey);
        return s == null ? java.util.Map.of() : (java.util.Map<String, Object>) s;
    }

    /**
     * Real Apply (Copilot -> JetBrains AI Assistant) with IDE startup's auto-install injected at
     * {@code hook}: while Apply saves the agent, or while it reserves the handoff. Startup either
     * lands wholly before the save step (and is superseded) or wholly after it (and carries the
     * cleanup itself); it can never take the newer install while the switch keeps the cleanup.
     */
    private void applyRacingStartup(String hook, boolean newestFirst, boolean replacementFails,
                                    @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        java.nio.file.Path copilot = dir.resolve("copilot.json");
        java.nio.file.Path ai = dir.resolve("ai.json");
        overrideMcpConfigPaths(copilot, ai);
        try (MockedStatic<com.checkmarx.intellij.common.utils.Utils> utils =
                     mockStatic(com.checkmarx.intellij.common.utils.Utils.class, CALLS_REAL_METHODS)) {
            utils.when(com.checkmarx.intellij.common.utils.Utils::getPluginDisplayName).thenReturn(RACE_KEY);
            java.nio.file.Files.writeString(copilot, "{\"servers\":{\"other\":{\"url\":\"https://example.com/mcp\"}}}");
            assertTrue(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector.installForCopilotOAuth(RACE_TOKEN));
            java.nio.file.Files.writeString(ai, replacementFails ? "{\"mcpServers\": [1, 2]}"
                    : "{\"mcpServers\":{\"other\":{\"url\":\"https://example.com/mcp\"}}}");
            byte[] copilotBefore = java.nio.file.Files.readAllBytes(copilot);

            GlobalSettingsState real = new GlobalSettingsState();
            real.setAuthenticated(true);
            real.setMcpEnabled(true);
            real.setMcpStatusChecked(true);
            real.setApiKeyEnabled(true);
            real.setAiAgent("GITHUB_COPILOT");
            real.setMcpAuthMode("OAUTH");
            real.setContainersTool("docker");
            GlobalSettingsState settings = spy(real);
            GlobalSettingsSensitiveState sensitive = mock(GlobalSettingsSensitiveState.class);
            when(sensitive.getApiKey()).thenReturn(RACE_TOKEN);
            setField(component, "state", settings);
            setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
            setField(component, "mcpAuthModeCombo", statefulAuthModeCombo(1)); // shown as Token Based
            setField(component, "userAuthMode", McpAuthMode.OAUTH);
            setField(component, "mainPanel", new JPanel());

            RaceQueue queue = new RaceQueue();
            java.util.concurrent.atomic.AtomicReference<Throwable> startupFailure = new java.util.concurrent.atomic.AtomicReference<>();
            java.util.concurrent.atomic.AtomicReference<Thread> startupThread = new java.util.concurrent.atomic.AtomicReference<>();
            org.mockito.stubbing.Answer<Object> injectStartup = inv -> {
                if (startupThread.get() == null) {
                    startupThread.set(startStartupAndWait(settings, sensitive, queue, startupFailure));
                }
                return inv.callRealMethod();
            };
            if (hook.equals("save")) {
                doAnswer(injectStartup).when(settings).setAiAgent(anyString());
            }

            Application mockApp = mock(Application.class);
            MessageBus mockBus = mock(MessageBus.class);
            when(mockApp.getMessageBus()).thenReturn(mockBus);
            when(mockBus.syncPublisher(any())).thenReturn(mock(SettingsListener.class));
            ProjectManager pm = mock(ProjectManager.class);
            when(pm.getOpenProjects()).thenReturn(new Project[0]);

            try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
                 MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
                 MockedStatic<ApplicationManager> appMgr = mockStatic(ApplicationManager.class);
                 MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
                 MockedStatic<AiAssistantIntegration> aiMock = mockStatic(AiAssistantIntegration.class);
                 MockedStatic<Messages> messages = mockStatic(Messages.class);
                 MockedStatic<javax.swing.SwingUtilities> swing = mockStatic(javax.swing.SwingUtilities.class);
                 MockedStatic<com.checkmarx.intellij.devassist.aiagents.McpHandoff> handoffs =
                         mockStatic(com.checkmarx.intellij.devassist.aiagents.McpHandoff.class, CALLS_REAL_METHODS);
                 MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> install =
                         mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class, CALLS_REAL_METHODS)) {
                stateMock.when(GlobalSettingsState::getInstance).thenReturn(settings);
                sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(sensitive);
                appMgr.when(ApplicationManager::getApplication).thenReturn(mockApp);
                pmMock.when(ProjectManager::getInstance).thenReturn(pm);
                aiMock.when(() -> AiAssistantIntegration.isAiAssistantAvailable(any())).thenReturn(true);
                messages.when(() -> Messages.showDialog(nullable(Component.class), any(), any(), any(), anyInt(), any()))
                        .thenReturn(1); // no restart
                // Apply's background work goes to the test's queue
                install.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(
                                any(com.checkmarx.intellij.devassist.aiagents.McpHandoff.class), any(GlobalSettingsState.class)))
                        .thenAnswer(inv -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(
                                inv.getArgument(0), inv.getArgument(1), queue));
                if (hook.equals("reserve")) {
                    // Between the switch's install id and its cleanup id (Apply's thread only)
                    handoffs.when(() -> com.checkmarx.intellij.devassist.aiagents.McpHandoff.withPendingCleanup(any(), any()))
                            .thenAnswer(injectStartup);
                }

                component.apply(); // the real Apply path
            }
            assertNotNull(startupThread.get(), "startup was interleaved at " + hook);
            startupThread.get().join(20_000);
            assertNull(startupFailure.get(), () -> String.valueOf(startupFailure.get()));

            assertEquals("JETBRAINS_AI_ASSISTANT", settings.getAiAgent());
            assertEquals("OAUTH", settings.getMcpAuthMode(), "the Copilot preference is saved with the switch");
            assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent(), "the switch is recorded before it runs");

            queue.runAll(newestFirst);

            if (replacementFails) {
                assertArrayEquals(copilotBefore, java.nio.file.Files.readAllBytes(copilot),
                        "the previous entry stays while its replacement can't be written");
                assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent());
            } else {
                assertNotNull(servers(ai, "mcpServers").get(RACE_KEY), "the replacement is written");
                assertNull(servers(copilot, "servers").get(RACE_KEY),
                        "the previous entry is removed: startup never superseded the switch without its cleanup");
                assertEquals("", settings.getMcpPendingCleanupAgent(), "the handoff finished");
            }
            assertTrue(servers(copilot, "servers").containsKey("other"));
        } finally {
            overrideMcpConfigPaths(null, null);
        }
    }

    @org.junit.jupiter.api.TestFactory
    java.util.stream.Stream<org.junit.jupiter.api.DynamicTest> apply_InterleavedWithStartup_NeverLosesTheCleanup(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) {
        java.util.List<org.junit.jupiter.api.DynamicTest> tests = new java.util.ArrayList<>();
        int[] n = {0};
        for (String hook : new String[]{"save", "reserve"}) {
            for (boolean newestFirst : new boolean[]{false, true}) {
                for (boolean fails : new boolean[]{false, true}) {
                    String name = "startup during " + hook + ", " + (newestFirst ? "newest" : "oldest") + " task first"
                            + (fails ? ", replacement fails" : "");
                    tests.add(org.junit.jupiter.api.DynamicTest.dynamicTest(name, () -> {
                        mockState = mock(GlobalSettingsState.class);
                        component = newInstanceWithoutConstructor();
                        injectUIFields();
                        java.nio.file.Path caseDir = java.nio.file.Files.createDirectories(dir.resolve("case" + (n[0]++)));
                        applyRacingStartup(hook, newestFirst, fails, caseDir);
                    }));
                }
            }
        }
        return tests.stream();
    }

    // ===== openMcpJson() =====

    private void setupOpenMcpJsonBase() throws Exception {
        setField(component, "mainPanel", new JPanel());
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");
    }

    @Test
    void openMcpJson_WhenNoProjectAndDefaultProjectNull_ReturnsEarly() throws Exception {
        setupOpenMcpJsonBase();

        ProjectManager mockPm = mock(ProjectManager.class);
        when(mockPm.getOpenProjects()).thenReturn(new Project[0]);
        when(mockPm.getDefaultProject()).thenReturn(null);

        java.nio.file.Path path = java.nio.file.Path.of("mcp.json");
        LocalFileSystem mockLfs = mock(LocalFileSystem.class);
        VirtualFile file = mock(VirtualFile.class);
        when(mockLfs.refreshAndFindFileByNioFile(path)).thenReturn(file);
        when(file.exists()).thenReturn(true);

        try (MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedConstruction<CopilotMcpTarget> target = mockConstruction(CopilotMcpTarget.class,
                     (copilot, ignored) -> {
                         when(copilot.getSettingsConfigurableId()).thenReturn(java.util.Optional.empty());
                         when(copilot.getConfigPath()).thenReturn(path);
                     })) {
            pmMock.when(ProjectManager::getInstance).thenReturn(mockPm);
            lfsMock.when(LocalFileSystem::getInstance).thenReturn(mockLfs);

            assertDoesNotThrow(() -> invokePrivate(component, "openMcpJson", new Class[]{}));
            verify(mockPm).getDefaultProject();
        }
    }

    @Test
    void openMcpJson_WhenGetMcpJsonPathReturnsNull_ReturnsEarly() throws Exception {
        setupOpenMcpJsonBase();

        ProjectManager mockPm = mock(ProjectManager.class);
        Project mockProject = mock(Project.class);
        when(mockPm.getOpenProjects()).thenReturn(new Project[]{mockProject});

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock = mockStatic(javax.swing.SwingUtilities.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            pmMock.when(ProjectManager::getInstance).thenReturn(mockPm);
            swingMock.when(() -> javax.swing.SwingUtilities.getWindowAncestor(any())).thenReturn(null);
            mcpMock.when(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector::getMcpJsonPath)
                   .thenReturn(null);

            assertDoesNotThrow(() -> invokePrivate(component, "openMcpJson", new Class[]{}));
        }
    }

    @Test
    void openMcpJson_WhenVirtualFileNotFound_ShowsMcpStatus() throws Exception {
        setupOpenMcpJsonBase();
        setField(component, "mcpStatusLabel", new JBLabel());

        ProjectManager mockPm = mock(ProjectManager.class);
        Project mockProject = mock(Project.class);
        when(mockPm.getOpenProjects()).thenReturn(new Project[]{mockProject});

        java.nio.file.Path mockPath = java.nio.file.Paths.get("mcp.json");

        LocalFileSystem mockLfs = mock(LocalFileSystem.class);
        when(mockLfs.refreshAndFindFileByNioFile(any())).thenReturn(null);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock = mockStatic(javax.swing.SwingUtilities.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            pmMock.when(ProjectManager::getInstance).thenReturn(mockPm);
            swingMock.when(() -> javax.swing.SwingUtilities.getWindowAncestor(any())).thenReturn(null);
            mcpMock.when(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector::getMcpJsonPath)
                   .thenReturn(mockPath);
            lfsMock.when(LocalFileSystem::getInstance).thenReturn(mockLfs);
            bundleMock.when(() -> Bundle.message(Resource.MCP_NOT_FOUND)).thenReturn("File not found");

            assertDoesNotThrow(() -> invokePrivate(component, "openMcpJson", new Class[]{}));
        }

        JBLabel label = (JBLabel) getField(component, "mcpStatusLabel");
        assertEquals(shown("File not found"), label.getText());
    }

    @Test
    void openMcpJson_WhenVirtualFileFound_OpensInEditor() throws Exception {
        setupOpenMcpJsonBase();

        ProjectManager mockPm = mock(ProjectManager.class);
        Project mockProject = mock(Project.class);
        when(mockPm.getOpenProjects()).thenReturn(new Project[]{mockProject});

        java.nio.file.Path mockPath = java.nio.file.Paths.get("mcp.json");

        LocalFileSystem mockLfs = mock(LocalFileSystem.class);
        VirtualFile mockVf = mock(VirtualFile.class);
        when(mockVf.exists()).thenReturn(true);
        when(mockLfs.refreshAndFindFileByNioFile(any())).thenReturn(mockVf);

        FileEditorManager mockFem = mock(FileEditorManager.class);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<FileEditorManager> femMock = mockStatic(FileEditorManager.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock = mockStatic(javax.swing.SwingUtilities.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            pmMock.when(ProjectManager::getInstance).thenReturn(mockPm);
            swingMock.when(() -> javax.swing.SwingUtilities.getWindowAncestor(any())).thenReturn(null);
            mcpMock.when(com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector::getMcpJsonPath)
                   .thenReturn(mockPath);
            lfsMock.when(LocalFileSystem::getInstance).thenReturn(mockLfs);
            femMock.when(() -> FileEditorManager.getInstance(mockProject)).thenReturn(mockFem);

            assertDoesNotThrow(() -> invokePrivate(component, "openMcpJson", new Class[]{}));
        }

        verify(mockFem).openFile(mockVf, true);
    }

    @Test
    void openMcpJson_WhenAiAssistantSelected_FallsBackToConfigFileWhenSettingsPageUnavailable() throws Exception {
        // The AI Assistant target exposes no settings page (empty configurable id), so
        // openMcpJson() must fall back to opening the raw config file rather than leaving the
        // user with nothing.
        setupOpenMcpJsonBase();
        setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
        // As the agent-change listener does in the real UI: AI Assistant defaults to Token Based
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));
        // Same agent selected as persisted, so isModified() is false and apply() is skipped.
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");

        ProjectManager mockPm = mock(ProjectManager.class);
        Project mockProject = mock(Project.class);
        when(mockPm.getOpenProjects()).thenReturn(new Project[]{mockProject});

        java.nio.file.Path mockPath = java.nio.file.Paths.get("ai-assistant-mcp.json");

        LocalFileSystem mockLfs = mock(LocalFileSystem.class);
        VirtualFile mockVf = mock(VirtualFile.class);
        when(mockVf.exists()).thenReturn(true);
        when(mockLfs.refreshAndFindFileByNioFile(any())).thenReturn(mockVf);

        FileEditorManager mockFem = mock(FileEditorManager.class);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedConstruction<AiAssistantMcpTarget> aiAssistantTarget = mockConstruction(AiAssistantMcpTarget.class,
                     (m, c) -> {
                         when(m.getSettingsConfigurableId()).thenReturn(java.util.Optional.empty());
                         when(m.getConfigPath()).thenReturn(mockPath);
                     });
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<FileEditorManager> femMock = mockStatic(FileEditorManager.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock = mockStatic(javax.swing.SwingUtilities.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            pmMock.when(ProjectManager::getInstance).thenReturn(mockPm);
            swingMock.when(() -> javax.swing.SwingUtilities.getWindowAncestor(any())).thenReturn(null);
            lfsMock.when(LocalFileSystem::getInstance).thenReturn(mockLfs);
            femMock.when(() -> FileEditorManager.getInstance(mockProject)).thenReturn(mockFem);

            assertDoesNotThrow(() -> invokePrivate(component, "openMcpJson", new Class[]{}));
        }

        // Fell all the way through to opening the AI Assistant's own raw config file.
        verify(mockFem).openFile(mockVf, true);
    }

    @Test
    void openAgentMcpSettingsPage_WhenNoLiveApplicationAvailable_ReturnsFalse() throws Exception {
        // DataManager.getInstance() requires a live ApplicationManager, which this bare unit-test
        // environment does not provide - the method must catch that and report failure rather
        // than letting the exception propagate out of the "Edit MCP" click handler.
        Object result = invokePrivate(component, "openAgentMcpSettingsPage",
                new Class[]{String.class}, "some.configurable.id");

        assertEquals(Boolean.FALSE, result);
    }

    // ===== addAscaCheckBoxListener() — item listener lambda branches =====

    @Test
    void addAscaCheckBoxListener_WhenItemSelected_ShowsSuccessMessage() throws Exception {
        JBCheckBox ascaCheckbox = (JBCheckBox) getField(component, "ascaCheckbox");
        JBLabel ascaInstallationMsg = new JBLabel();
        setField(component, "ascaInstallationMsg", ascaInstallationMsg);

        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.ASCA_STARTED_MSG)).thenReturn("ASCA started");
            invokePrivate(component, "addAscaCheckBoxListener", new Class[]{});
        }

        // Fire SELECTED item event
        for (java.awt.event.ItemListener l : ascaCheckbox.getItemListeners()) {
            l.itemStateChanged(new java.awt.event.ItemEvent(
                    ascaCheckbox, java.awt.event.ItemEvent.ITEM_STATE_CHANGED,
                    null, java.awt.event.ItemEvent.SELECTED));
        }

        assertTrue(ascaInstallationMsg.isVisible());
    }

    @Test
    void addAscaCheckBoxListener_WhenItemDeselected_HidesMessage() throws Exception {
        JBCheckBox ascaCheckbox = (JBCheckBox) getField(component, "ascaCheckbox");
        JBLabel ascaInstallationMsg = new JBLabel();
        ascaInstallationMsg.setVisible(true);
        setField(component, "ascaInstallationMsg", ascaInstallationMsg);

        invokePrivate(component, "addAscaCheckBoxListener", new Class[]{});

        // Fire DESELECTED item event
        for (java.awt.event.ItemListener l : ascaCheckbox.getItemListeners()) {
            l.itemStateChanged(new java.awt.event.ItemEvent(
                    ascaCheckbox, java.awt.event.ItemEvent.ITEM_STATE_CHANGED,
                    null, java.awt.event.ItemEvent.DESELECTED));
        }

        assertFalse(ascaInstallationMsg.isVisible());
    }

    // ===== validateIACEngine() — private method =====

    @Test
    void validateIACEngine_WhenEngineExistsSuccessfully_ClearsLastNotification() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<com.checkmarx.intellij.common.wrapper.CxWrapperFactory> factoryMock =
                     mockStatic(com.checkmarx.intellij.common.wrapper.CxWrapperFactory.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            com.checkmarx.ast.wrapper.CxWrapper mockWrapper =
                    mock(com.checkmarx.ast.wrapper.CxWrapper.class);
            factoryMock.when(com.checkmarx.intellij.common.wrapper.CxWrapperFactory::build).thenReturn(mockWrapper);
            // checkEngineExist is non-void; just let it return default (null)

            invokePrivate(component, "validateIACEngine", new Class[]{});
        }
    }

    @Test
    void validateIACEngine_WhenEngineMissing_PublishesNotification() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");
        setField(component, "lastNotificationEngine", "");

        Application mockApp = mock(Application.class);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<com.checkmarx.intellij.common.wrapper.CxWrapperFactory> factoryMock =
                     mockStatic(com.checkmarx.intellij.common.wrapper.CxWrapperFactory.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            com.checkmarx.ast.wrapper.CxWrapper mockWrapper =
                    mock(com.checkmarx.ast.wrapper.CxWrapper.class);
            factoryMock.when(com.checkmarx.intellij.common.wrapper.CxWrapperFactory::build).thenReturn(mockWrapper);
            doThrow(new RuntimeException("docker not found")).when(mockWrapper).checkEngineExist(any());
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            doNothing().when(mockApp).invokeLater(any());
            bundleMock.when(() -> Bundle.message(any())).thenReturn("doc link");

            invokePrivate(component, "validateIACEngine", new Class[]{});
        }

        assertEquals("docker", getField(component, "lastNotificationEngine"));
    }

    @Test
    void validateIACEngine_WhenSameEngineAlreadyNotified_ReturnsEarly() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");
        setField(component, "lastNotificationEngine", "docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<com.checkmarx.intellij.common.wrapper.CxWrapperFactory> factoryMock =
                     mockStatic(com.checkmarx.intellij.common.wrapper.CxWrapperFactory.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            com.checkmarx.ast.wrapper.CxWrapper mockWrapper =
                    mock(com.checkmarx.ast.wrapper.CxWrapper.class);
            factoryMock.when(com.checkmarx.intellij.common.wrapper.CxWrapperFactory::build).thenReturn(mockWrapper);
            doThrow(new RuntimeException("docker not found")).when(mockWrapper).checkEngineExist(any());

            invokePrivate(component, "validateIACEngine", new Class[]{});
        }

        // Should still be "docker" - returned early without changing anything
        assertEquals("docker", getField(component, "lastNotificationEngine"));
    }

    // ===== MCP Authentication dropdown =====

    /** Auth-mode dropdown mock that remembers setSelectedIndex, like a real combo. */
    @SuppressWarnings("unchecked")
    private static ComboBox<String> statefulAuthModeCombo(int initialIndex) {
        ComboBox<String> combo = mock(ComboBox.class);
        java.util.concurrent.atomic.AtomicInteger index = new java.util.concurrent.atomic.AtomicInteger(initialIndex);
        when(combo.getSelectedIndex()).thenAnswer(inv -> index.get());
        doAnswer(inv -> {
            index.set(inv.getArgument(0));
            return null;
        }).when(combo).setSelectedIndex(anyInt());
        return combo;
    }

    private static String jwtWithIssuer(String issuer) {
        String payload = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"iss\":\"" + issuer + "\"}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return "header." + payload + ".sig";
    }

    @Test
    void agentSwitch_AiAssistantLocksTokenBasedWithNote_CopilotRestoresUserChoice() throws Exception {
        ComboBox<String> authCombo = statefulAuthModeCombo(0); // Copilot + OAuth
        CxLinkLabel installLink = mock(CxLinkLabel.class);
        setField(component, "mcpAuthModeCombo", authCombo);
        setField(component, "installMcpLink", installLink);
        setField(component, "userAuthMode", McpAuthMode.OAUTH);
        setField(component, "mcpControlsEnabled", true);
        JBLabel hint = (JBLabel) getField(component, "mcpAuthModeHint");

        // -> AI Assistant: Token Based in a disabled dropdown, with a short note on why
        setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
        invokePrivate(component, "syncAuthModeWithAgent", new Class[]{});
        invokePrivate(component, "updateMcpAuthModeControls", new Class[]{});
        assertEquals(1, authCombo.getSelectedIndex(), "AI Assistant shows Token Based");
        verify(authCombo).setEnabled(false);
        assertTrue(hint.isVisible());
        assertTrue(hint.getText().contains("OAuth sign-in is available only for GitHub Copilot. "
                + "JetBrains AI Assistant uses Token Based authentication."), hint.getText());
        assertNotEquals(JBColor.RED, hint.getForeground(), "a note, not a warning");
        verify(installLink, never()).setEnabled(false); // Install MCP follows its normal rules
        assertEquals(McpAuthMode.OAUTH, getField(component, "userAuthMode"),
                "showing Token Based for AI Assistant keeps the remembered Copilot choice");

        // -> back to Copilot: dropdown enabled with both options and the user's OAuth choice restored
        setField(component, "aiAgentCombo", mockCombo("GitHub Copilot"));
        invokePrivate(component, "syncAuthModeWithAgent", new Class[]{});
        invokePrivate(component, "updateMcpAuthModeControls", new Class[]{});
        assertEquals(0, authCombo.getSelectedIndex(), "Copilot gets the user's OAuth choice back");
        verify(authCombo, atLeastOnce()).setEnabled(true);
        assertTrue(hint.getText().contains("cx-mcp-client"), "Copilot OAuth shows the sign-in and client ID hint");
    }

    @Test
    void aiAssistant_ApplyAndInstallFollowNormalRules() throws Exception {
        ComboBox<String> authCombo = statefulAuthModeCombo(1); // AI Assistant: Token Based
        CxLinkLabel installLink = mock(CxLinkLabel.class);
        setField(component, "mcpAuthModeCombo", authCombo);
        setField(component, "installMcpLink", installLink);
        setField(component, "userAuthMode", McpAuthMode.OAUTH);
        setField(component, "mcpControlsEnabled", true);
        setField(component, "mcpInstallInProgress", false);
        setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");
        when(mockState.getMcpAuthMode()).thenReturn("OAUTH"); // saved Copilot preference
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);
        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getApiKey()).thenReturn("api-key");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                    .runHandoffAsync(any(), any())).thenReturn(new java.util.concurrent.CompletableFuture<>());
            invokePrivate(component, "updateMcpAuthModeControls", new Class[]{});

            // Nothing changed yet: Apply has nothing to do, as usual
            assertFalse(component.isModified());
            // An unrelated change makes the page applicable, as usual
            ((JBCheckBox) getField(component, "ascaCheckbox")).setSelected(true);
            assertTrue(component.isModified());
            verify(installLink).setEnabled(true);

            // Install MCP installs AI Assistant's Token Based entry
            invokePrivate(component, "installMcp", new Class[]{});
            mcpMock.verify(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(
                    argThat(h -> h.getInstall().getAgent() == AiAgent.JETBRAINS_AI_ASSISTANT
                            && h.getInstall().getAuthMode() == McpAuthMode.TOKEN), any()));
        }
    }

    @Test
    void copilot_BothModesSelectableAndApplicable() throws Exception {
        ComboBox<String> authCombo = statefulAuthModeCombo(1);
        setField(component, "mcpAuthModeCombo", authCombo);
        setField(component, "mcpControlsEnabled", true);
        setField(component, "aiAgentCombo", mockCombo("GitHub Copilot"));
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn("TOKEN");
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            invokePrivate(component, "updateMcpAuthModeControls", new Class[]{});
            verify(authCombo).setEnabled(true);
            assertFalse(component.isModified());
            authCombo.setSelectedIndex(0); // OAuth
            invokePrivate(component, "onAuthModeSelected", new Class[]{});
            assertTrue(component.isModified(), "Copilot + OAuth is a normal, applicable change");
            assertEquals(McpAuthMode.OAUTH, getField(component, "userAuthMode"));
        }
    }

    @Test
    void isModified_AiAssistantWithSavedOAuth_ForcedTokenBasedIsNotAModification() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");
        when(mockState.getMcpAuthMode()).thenReturn("OAUTH");
        setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1)); // displayed: Token Based

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertFalse(component.isModified());
        }
    }

    @Test
    void installMcpOAuthThenApplyTokenBased_LatestApplyWins() throws Exception {
        ComboBox<String> authCombo = statefulAuthModeCombo(0); // OAuth selected, not applied
        setField(component, "mcpAuthModeCombo", authCombo);
        setField(component, "userAuthMode", McpAuthMode.OAUTH);
        setField(component, "aiAgentCombo", mockCombo("GitHub Copilot"));
        setField(component, "mcpInstallInProgress", false);
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn("TOKEN"); // saved: Token Based
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);
        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getApiKey()).thenReturn(jwtWithIssuer("https://iam.checkmarx.net/auth/realms/acme"));

        java.util.concurrent.CompletableFuture<com.checkmarx.intellij.devassist.aiagents.McpSwitchResult> oauthInstall = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<com.checkmarx.intellij.devassist.aiagents.McpSwitchResult> tokenApply = new java.util.concurrent.CompletableFuture<>();
        Application mockApp = mockApplicationRunningPooledThreadInline();

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class);
             // Only invokeLater is stubbed: Swing's HTML label rendering needs the real SwingUtilities
             MockedStatic<javax.swing.SwingUtilities> swingMock =
                     mockStatic(javax.swing.SwingUtilities.class, CALLS_REAL_METHODS)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                    .runHandoffAsync(argThat(h -> h.getInstall().getAuthMode() == McpAuthMode.OAUTH), any())).thenReturn(oauthInstall);
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                    .runHandoffAsync(argThat(h -> h.getInstall().getAuthMode() == McpAuthMode.TOKEN), any())).thenReturn(tokenApply);
            swingMock.when(() -> javax.swing.SwingUtilities.invokeLater(any(Runnable.class)))
                    .thenAnswer(inv -> { inv.getArgument(0, Runnable.class).run(); return null; });

            invokePrivate(component, "installMcp", new Class[]{}); // 1. Install MCP with OAuth
            authCombo.setSelectedIndex(1);                         // 2. pick Token Based...
            invokePrivate(component, "onAuthModeSelected", new Class[]{});
            component.apply();                                    // ...and Apply while 1 still runs

            // 3. the earlier OAuth install finishes last; it was superseded, so it wrote nothing
            oauthInstall.complete(switchResult(com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome.SUPERSEDED));
            tokenApply.complete(switchResult(com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome.CHANGED));

            // Apply re-installed with Token Based even though the saved mode was already TOKEN
            mcpMock.verify(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                    .runHandoffAsync(argThat(h -> h.getInstall().getAgent() == AiAgent.GITHUB_COPILOT
                            && h.getInstall().getAuthMode() == McpAuthMode.TOKEN), any()));
        }

        verify(mockState).setMcpAuthMode("TOKEN");
        verify(mockState, never()).setMcpAuthMode("OAUTH"); // the late OAuth install didn't save its mode
        assertFalse((boolean) getField(component, "mcpInstallInProgress"));
    }

    @Test
    void handleMcpResult_UnreadableConfig_ShowsSpecificError() throws Exception {
        java.nio.file.Path path = java.nio.file.Path.of("mcp.json");
        McpConfigUnreadableException unreadable = new McpConfigUnreadableException(path, "is not valid JSON", null);

        invokePrivate(component, "handleMcpResult", new Class[]{Boolean.class, Throwable.class},
                null, new java.util.concurrent.CompletionException(unreadable));

        JBLabel status = (JBLabel) getField(component, "mcpStatusLabel");
        assertTrue(status.getText().contains(path.toString()), status.getText());
        assertFalse(status.getText().contains(Bundle.message(Resource.MCP_INSTALL_ERROR)));
    }

    // ===== Agent switch on Apply: new entry first, previous entry removed only after =====

    @Test
    void apply_AgentSwitch_WritesNewEntryBeforeRemovingThePreviousOne() throws Exception {
        setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn("OAUTH"); // a mode is saved, so Apply switches directly
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);
        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getApiKey()).thenReturn("api-key");

        Application mockApp = mockApplicationRunningPooledThreadInline();
        ProjectManager mockProjectManager = mock(ProjectManager.class);
        when(mockProjectManager.getOpenProjects()).thenReturn(new Project[0]);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<AiAssistantIntegration> aiAssistantMock = mockStatic(AiAssistantIntegration.class);
             MockedConstruction<CopilotMcpTarget> copilotTarget = mockConstruction(CopilotMcpTarget.class,
                     (target, context) -> when(target.supportsOAuth()).thenReturn(true));
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class);
             MockedStatic<Messages> messagesMock = mockStatic(Messages.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            pmMock.when(ProjectManager::getInstance).thenReturn(mockProjectManager);
            aiAssistantMock.when(() -> AiAssistantIntegration.isAiAssistantAvailable(any())).thenReturn(true);
            messagesMock.when(() -> Messages.showDialog(nullable(Component.class), any(), any(), any(), anyInt(), any()))
                    .thenReturn(1);
            // The handoff is still running: nothing may have been removed yet
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                    .runHandoffAsync(any(), any())).thenReturn(new java.util.concurrent.CompletableFuture<>());

            component.apply();

            mcpMock.verify(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                    .runHandoffAsync(argThat(h -> h.getInstall().getAgent() == AiAgent.JETBRAINS_AI_ASSISTANT
                                    && h.getInstall().getAuthMode() == McpAuthMode.TOKEN
                                    && "api-key".equals(h.getInstall().getCredential())
                                    && h.getPrevious() == AiAgent.GITHUB_COPILOT), any()));
            // Until the handoff finishes, the Copilot entry is recorded as still to be removed
            verify(mockState).setMcpPendingCleanupAgent("GITHUB_COPILOT");
            for (CopilotMcpTarget t : copilotTarget.constructed()) {
                verify(t, never()).uninstall(); // the old entry is not removed up front any more
            }
        }
    }

    @Test
    void handleSwitchResult_NewEntryFailed_ExplainsAndSaysTheOldEntryWasKept() throws Exception {
        java.nio.file.Path path = java.nio.file.Path.of("ai-mcp.json");
        com.checkmarx.intellij.devassist.aiagents.McpInstallRequest install =
                AiAgent.JETBRAINS_AI_ASSISTANT.newInstallRequest("cred", McpAuthMode.TOKEN);
        com.checkmarx.intellij.devassist.aiagents.McpSwitchResult result =
                mock(com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class);
        when(result.getInstallError()).thenReturn(new java.util.concurrent.CompletionException(
                new McpConfigUnreadableException(path, "is not valid JSON", null)));

        invokePrivate(component, "handleSwitchResult",
                new Class[]{com.checkmarx.intellij.devassist.aiagents.McpHandoff.class, com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class, Throwable.class},
                com.checkmarx.intellij.devassist.aiagents.McpHandoff.of(install, AiAgent.GITHUB_COPILOT), result, (Throwable) null);

        JBLabel status = (JBLabel) getField(component, "mcpStatusLabel");
        String text = status.getText();
        assertTrue(status.isVisible());
        assertTrue(text.contains("JetBrains AI Assistant") && text.contains("GitHub Copilot"), text);
        assertTrue(text.contains("was kept"), text);
        assertTrue(text.contains(path.toString()), "says which file to fix: " + text);
    }

    @Test
    void handleSwitchResult_OAuthTenantUnresolved_ShowsTenantMessage() throws Exception {
        com.checkmarx.intellij.devassist.aiagents.McpInstallRequest install =
                AiAgent.GITHUB_COPILOT.newInstallRequest("cred", McpAuthMode.OAUTH);
        com.checkmarx.intellij.devassist.aiagents.McpSwitchResult result =
                mock(com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class);
        when(result.getInstallError()).thenReturn(
                new com.checkmarx.intellij.devassist.configuration.mcp.McpOAuthTenantUnresolvedException());

        invokePrivate(component, "handleSwitchResult",
                new Class[]{com.checkmarx.intellij.devassist.aiagents.McpHandoff.class, com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class, Throwable.class},
                com.checkmarx.intellij.devassist.aiagents.McpHandoff.of(install, AiAgent.JETBRAINS_AI_ASSISTANT), result, (Throwable) null);

        String text = ((JBLabel) getField(component, "mcpStatusLabel")).getText();
        assertTrue(text.contains("tenant"), text);
        assertTrue(text.contains("was kept"), text);
    }

    @Test
    void handleSwitchResult_SupersededByALaterChoice_ShowsNothing() throws Exception {
        com.checkmarx.intellij.devassist.aiagents.McpInstallRequest install =
                AiAgent.JETBRAINS_AI_ASSISTANT.newInstallRequest("cred", McpAuthMode.TOKEN);
        AiAgent.JETBRAINS_AI_ASSISTANT.newMcpRequest(); // e.g. the user switched back
        com.checkmarx.intellij.devassist.aiagents.McpSwitchResult result =
                mock(com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class);
        when(result.getInstallError()).thenReturn(new RuntimeException("late failure"));

        invokePrivate(component, "handleSwitchResult",
                new Class[]{com.checkmarx.intellij.devassist.aiagents.McpHandoff.class, com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class, Throwable.class},
                com.checkmarx.intellij.devassist.aiagents.McpHandoff.of(install, AiAgent.GITHUB_COPILOT), result, (Throwable) null);

        String text = ((JBLabel) getField(component, "mcpStatusLabel")).getText();
        assertTrue(text == null || text.isEmpty(), "no status for a superseded switch: " + text);
    }

    /** A finished handoff with the given install outcome and no errors. */
    private static com.checkmarx.intellij.devassist.aiagents.McpSwitchResult switchResult(com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome outcome) {
        com.checkmarx.intellij.devassist.aiagents.McpSwitchResult result = mock(com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class);
        when(result.getInstallOutcome()).thenReturn(outcome);
        when(result.isSuperseded()).thenReturn(outcome == com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome.SUPERSEDED);
        when(result.isComplete()).thenReturn(outcome != com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome.SUPERSEDED);
        return result;
    }

    /** Settings whose auth mode and pending cleanup are remembered, like the real state. */
    private void makeSavedMcpSettingsStateful(String savedMode, String pendingCleanup) {
        java.util.concurrent.atomic.AtomicReference<String> mode = new java.util.concurrent.atomic.AtomicReference<>(savedMode);
        java.util.concurrent.atomic.AtomicReference<String> pending = new java.util.concurrent.atomic.AtomicReference<>(pendingCleanup);
        when(mockState.getMcpAuthMode()).thenAnswer(inv -> mode.get());
        doAnswer(inv -> { mode.set(inv.getArgument(0)); return null; }).when(mockState).setMcpAuthMode(anyString());
        when(mockState.getMcpPendingCleanupAgent()).thenAnswer(inv -> pending.get());
        doAnswer(inv -> { pending.set(inv.getArgument(0)); return null; }).when(mockState).setMcpPendingCleanupAgent(anyString());
        java.util.concurrent.atomic.AtomicReference<String> pendingId = new java.util.concurrent.atomic.AtomicReference<>("");
        when(mockState.getMcpPendingCleanupId()).thenAnswer(inv -> pendingId.get());
        doAnswer(inv -> { pendingId.set(inv.getArgument(0)); return null; }).when(mockState).setMcpPendingCleanupId(anyString());
    }

    private static long invocations(MockedConstruction<?> targets, String method) {
        return targets.constructed().stream()
                .flatMap(t -> mockingDetails(t).getInvocations().stream())
                .filter(inv -> inv.getMethod().getName().equals(method))
                .count();
    }

    // ===== Review finding 1: a manual Install MCP keeps Apply in sync =====

    @Test
    void installMcpTokenThenReselectOAuth_ApplyIsAvailableAndWritesOAuth() throws Exception {
        ComboBox<String> authCombo = statefulAuthModeCombo(0); // Copilot OAuth, as saved
        setField(component, "mcpAuthModeCombo", authCombo);
        setField(component, "userAuthMode", McpAuthMode.OAUTH);
        setField(component, "savedAuthMode", McpAuthMode.OAUTH); // as reset() leaves it
        setField(component, "aiAgentCombo", mockCombo("GitHub Copilot"));
        setField(component, "mcpInstallInProgress", false);
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        makeSavedMcpSettingsStateful("OAUTH", "");
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);
        String credential = jwtWithIssuer("https://iam.checkmarx.net/auth/realms/acme");
        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getApiKey()).thenReturn(credential);
        Application mockApp = mockApplicationRunningPooledThreadInline();

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedConstruction<CopilotMcpTarget> copilotTarget = mockConstruction(CopilotMcpTarget.class,
                     (target, context) -> when(target.supportsOAuth()).thenReturn(true));
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock = mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock =
                     mockStatic(javax.swing.SwingUtilities.class, CALLS_REAL_METHODS)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            // Run each handoff for real, right away, against the (mocked) Copilot config target
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(any(), any()))
                    .thenAnswer(inv -> java.util.concurrent.CompletableFuture.completedFuture(
                            inv.getArgument(0, com.checkmarx.intellij.devassist.aiagents.McpHandoff.class).run()));
            swingMock.when(() -> javax.swing.SwingUtilities.invokeLater(any(Runnable.class)))
                    .thenAnswer(inv -> { inv.getArgument(0, Runnable.class).run(); return null; });

            authCombo.setSelectedIndex(1); // 1. select Token Based
            invokePrivate(component, "onAuthModeSelected", new Class[]{});
            assertTrue(component.isModified());

            invokePrivate(component, "installMcp", new Class[]{}); // 2. Install MCP writes Token Based
            assertEquals(1, invocations(copilotTarget, "install"));
            assertEquals("TOKEN", mockState.getMcpAuthMode());
            assertFalse(component.isModified(), "the selection now matches what Install MCP saved");

            authCombo.setSelectedIndex(0); // 3. select OAuth again, without reopening Settings
            invokePrivate(component, "onAuthModeSelected", new Class[]{});
            assertTrue(component.isModified(), "Apply must become available");

            component.apply(); // 4. Apply writes the OAuth entry
            assertEquals(1, invocations(copilotTarget, "installOAuth"));
            assertEquals("OAUTH", mockState.getMcpAuthMode());
            assertFalse(component.isModified());
        }
    }

    // ===== Review finding 4: an unfinished agent switch can be retried =====

    @Test
    void unfinishedSwitch_KeepsApplyAvailable_AndApplyRetriesTheHandoff() throws Exception {
        setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));
        setField(component, "savedAuthMode", McpAuthMode.TOKEN);
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");
        makeSavedMcpSettingsStateful("TOKEN", "GITHUB_COPILOT"); // the Copilot entry wasn't removed yet
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);
        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getApiKey()).thenReturn("api-key");
        Application mockApp = mockApplicationRunningPooledThreadInline();

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock = mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(any(), any()))
                    .thenReturn(new java.util.concurrent.CompletableFuture<>());

            assertTrue(component.isModified(), "Apply stays available to finish the switch");
            component.apply();

            mcpMock.verify(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(
                    argThat(h -> h.getInstall().getAgent() == AiAgent.JETBRAINS_AI_ASSISTANT
                            && h.getPrevious() == AiAgent.GITHUB_COPILOT), any()));
        }
    }

    @Test
    void unfinishedSwitch_InstallMcpRetriesTheHandoff_OnlyForTheSavedAgent() throws Exception {
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));
        setField(component, "mcpInstallInProgress", false);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");
        makeSavedMcpSettingsStateful("TOKEN", "GITHUB_COPILOT");
        GlobalSettingsSensitiveState mockSensitive = mock(GlobalSettingsSensitiveState.class);
        when(mockSensitive.getApiKey()).thenReturn("api-key");

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> mcpMock = mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class)) {

            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);
            mcpMock.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(any(), any()))
                    .thenReturn(new java.util.concurrent.CompletableFuture<>());

            // Install MCP for the saved agent (AI Assistant) finishes the switch
            setField(component, "aiAgentCombo", mockCombo("JetBrains AI Assistant"));
            invokePrivate(component, "installMcp", new Class[]{});
            mcpMock.verify(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(
                    argThat(h -> h.getInstall().getAgent() == AiAgent.JETBRAINS_AI_ASSISTANT
                            && h.getPrevious() == AiAgent.GITHUB_COPILOT), any()));

            // Install MCP for an unapplied agent never removes another agent's entry
            setField(component, "mcpInstallInProgress", false);
            setField(component, "aiAgentCombo", mockCombo("GitHub Copilot"));
            invokePrivate(component, "installMcp", new Class[]{});
            mcpMock.verify(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.runHandoffAsync(
                    argThat(h -> h.getInstall().getAgent() == AiAgent.GITHUB_COPILOT && h.getPrevious() == null), any()));
        }
    }

    // ===== Review follow-ups: nothing read or saved by reset, lasting errors, an actionable modified state =====

    private void appWithMessageBus(MockedStatic<ApplicationManager> appMgrMock) {
        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mock(SettingsListener.class));
        appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
    }

    private void detected(long generation, McpAuthMode mode) throws Exception {
        applyDetection(generation, com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.UnsetModeDecision.finalDecision(mode));
    }

    /** A fallback detection, e.g. Token Based while Copilot's config can't be read. */
    private void detectedProvisional(long generation, McpAuthMode mode) throws Exception {
        applyDetection(generation, com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.UnsetModeDecision.provisional(mode));
    }

    private void applyDetection(long generation,
                                com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.UnsetModeDecision decision)
            throws Exception {
        invokePrivate(component, "applyDetectedAuthMode",
                new Class[]{long.class, com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.UnsetModeDecision.class},
                generation, decision);
    }

    private McpAuthMode selectedAuthMode() throws Exception {
        return (McpAuthMode) invokePrivate(component, "getSelectedAuthMode", new Class[]{});
    }

    @Test
    void reset_UnsetAuthMode_ReadsNoMcpConfigAndSavesNothingOnTheUiThread() throws Exception {
        signedOut("GitHub Copilot", 0);
        when(mockState.getMcpAuthMode()).thenReturn(null); // an upgrade: no mode saved yet
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> install =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class, CALLS_REAL_METHODS)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appWithMessageBus(appMgrMock);
            component.reset();
            // Static mocks see this thread only: Copilot's config is not read here
            install.verify(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService::detectUnsetAuthMode, never());
            install.verify(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.resolveAuthMode(any()), never());
        }
        verify(mockState, never()).setMcpAuthMode(any());
    }

    @Test
    void detectedAuthMode_ShownUnlessTheUserPickedOne_AndIgnoredAfterAnotherReset() throws Exception {
        signedOut("GitHub Copilot", 0); // OAuth shown while the background detection runs
        setField(component, "authModeGeneration", 2L);
        setField(component, "userAuthMode", McpAuthMode.DEFAULT);
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            when(mockState.getMcpAuthMode()).thenReturn(null);

            detected(1L, McpAuthMode.TOKEN);
            assertNull(getField(component, "savedAuthMode"), "a detection from an earlier reset is ignored");

            detected(2L, McpAuthMode.TOKEN); // an upgrader's Token Based entry
            assertEquals(McpAuthMode.TOKEN, getField(component, "savedAuthMode"));
            assertEquals(McpAuthMode.TOKEN, selectedAuthMode());
            assertFalse(component.isModified(), "showing the detected mode is not a change");

            setField(component, "savedAuthMode", null);
            setField(component, "mcpAuthModeCombo", statefulAuthModeCombo(0));
            setField(component, "userAuthMode", McpAuthMode.OAUTH);
            setField(component, "authModeChangedByUser", true);
            detected(2L, McpAuthMode.TOKEN);
            assertEquals(McpAuthMode.OAUTH, selectedAuthMode(), "the user's pick is kept");
            assertTrue(component.isModified(), "and differs from what Apply would otherwise keep");
        }
        verify(mockState, never()).setMcpAuthMode(any());
    }

    @Test
    void signedOutApply_BeforeDetectionFinished_LeavesTheModeUnsetAndReadsNoFile() throws Exception {
        signedOut("GitHub Copilot", 0); // the OAuth placeholder is showing
        when(mockState.getMcpAuthMode()).thenReturn(null);
        setField(component, "state", mockState);
        setField(component, "userAuthMode", McpAuthMode.DEFAULT);
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> install =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appWithMessageBus(appMgrMock);
            component.apply();
            install.verify(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService::detectUnsetAuthMode, never());
        }
        verify(mockState, never()).setMcpAuthMode(any()); // the first sign-in decides it
        verify(mockState).setAiAgentChosenBeforeLogin(true);
    }

    @Test
    void signedInApply_BeforeDetectionFinished_LeavesTheModeToTheBackgroundSetup() throws Exception {
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn(null);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(true);
        when(mockState.getMcpPendingCleanupAgent()).thenReturn("JETBRAINS_AI_ASSISTANT"); // unfinished switch
        setField(component, "state", mockState);
        setField(component, "mainPanel", new JPanel());
        GlobalSettingsSensitiveState sensitive = mock(GlobalSettingsSensitiveState.class);
        when(sensitive.getApiKey()).thenReturn("api-key");
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> install =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(sensitive);
            appWithMessageBus(appMgrMock);
            install.when(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                            .configuredHandoffAsync(any(), any(), anyLong()))
                    .thenReturn(new java.util.concurrent.CompletableFuture<>());

            component.apply();

            install.verify(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService::detectUnsetAuthMode, never());
            install.verify(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                    .configuredHandoffAsync(eq("api-key"), eq(mockState), anyLong()));
            install.verify(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                    .runHandoffAsync(any(), any()), never());
        }
        verify(mockState, never()).setMcpAuthMode(any()); // decided and saved by the background setup
    }

    @Test
    void whileDetecting_AuthModeAndInstallMcpAreDisabled_ThenEnabled() throws Exception {
        when(mockState.isMcpEnabled()).thenReturn(true);
        setField(component, "state", mockState);
        setField(component, "mcpControlsEnabled", true);
        setField(component, "authModeDetectionPending", true);
        setField(component, "authModeGeneration", 1L);
        ComboBox<String> authCombo = statefulAuthModeCombo(0);
        setField(component, "mcpAuthModeCombo", authCombo);
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            invokePrivate(component, "updateMcpAuthModeControls", new Class[]{});
            verify(authCombo).setEnabled(false);

            invokePrivate(component, "installMcp", new Class[]{});
            sensitiveMock.verify(GlobalSettingsSensitiveState::getInstance, never()); // nothing installed

            detected(1L, McpAuthMode.TOKEN);
            verify(authCombo).setEnabled(true);
            assertEquals(McpAuthMode.TOKEN, selectedAuthMode(), "the upgrader's Token Based mode, not the placeholder");
        }
    }

    @Test
    void mcpErrorStatus_StaysUntilReplaced_SuccessHidesAfterTimer_DisposeStopsIt() throws Exception {
        Class<?>[] types = {String.class, Color.class};
        invokePrivate(component, "showMcpStatus", types, "Could not read mcp.json. Fix it, then try again.", JBColor.RED);
        JBLabel label = (JBLabel) getField(component, "mcpStatusLabel");
        assertTrue(label.isVisible());
        assertTrue(label.getText().startsWith("<html>") && label.getText().contains("Fix it, then try again."),
                "wrapped like the other help text");
        assertNull(getField(component, "mcpClearTimer"), "no timer hides an error");

        invokePrivate(component, "showMcpStatus", types, "MCP configuration saved", JBColor.GREEN);
        javax.swing.Timer timer = (javax.swing.Timer) getField(component, "mcpClearTimer");
        assertTrue(timer.isRunning(), "a success message still clears itself");
        component.dispose();
        assertFalse(timer.isRunning(), "dispose stops the timer");
    }

    @Test
    void isModified_PendingSwitch_OnlyWhenApplyCanFinishIt() throws Exception {
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn("OAUTH");
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getMcpPendingCleanupAgent()).thenReturn("JETBRAINS_AI_ASSISTANT"); // unfinished switch
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            when(mockState.isMcpEnabled()).thenReturn(false);
            assertFalse(component.isModified(), "MCP is off for the tenant, so Apply can't finish it");
            when(mockState.isMcpEnabled()).thenReturn(true);
            assertTrue(component.isModified(), "Apply retries the switch");
        }
    }

    @Test
    void applyCredential_ReadsTheCurrentCredentialEachTime() throws Exception {
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.isApiKeyEnabled()).thenReturn(false);
        setField(component, "state", mockState);
        GlobalSettingsSensitiveState sensitive = mock(GlobalSettingsSensitiveState.class);
        when(sensitive.getRefreshToken()).thenReturn("before-rotation", "after-rotation");
        try (MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class)) {
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(sensitive);
            assertEquals("before-rotation", invokePrivate(component, "applyCredential", new Class[]{}));
            assertEquals("after-rotation", invokePrivate(component, "applyCredential", new Class[]{}),
                    "a rotated refresh token is used, never a copy taken when the page opened");
        }
    }

    // ===== A provisional detection is shown, never saved; Edit MCP Settings never drops pending changes =====

    @Test
    void provisionalAuthMode_ShownButNotSavedByAnUnrelatedSignedInApply() throws Exception {
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn(null); // an upgrade whose Copilot config can't be read
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isMcpEnabled()).thenReturn(true);
        setField(component, "state", mockState);
        setField(component, "mainPanel", new JPanel());
        setField(component, "aiAgentCombo", mockCombo("GitHub Copilot"));
        setField(component, "mcpAuthModeCombo", statefulAuthModeCombo(0)); // the OAuth placeholder
        setField(component, "mcpControlsEnabled", true);
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> install =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appWithMessageBus(appMgrMock);

            detectedProvisional(0L, McpAuthMode.TOKEN);
            assertEquals(McpAuthMode.TOKEN, selectedAuthMode(), "the fallback is shown");
            assertNull(getField(component, "savedAuthMode"), "but not treated as saved");
            assertEquals(false, invokePrivate(component, "isAuthModeModified", new Class[]{}),
                    "showing the fallback is not a change");

            ((JBCheckBox) getField(component, "ascaCheckbox")).setSelected(true); // an unrelated change
            component.apply();
            install.verify(() -> com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService
                    .runHandoffAsync(any(), any()), never());
        }
        verify(mockState, never()).setMcpAuthMode(any());
        assertNull(getField(component, "savedAuthMode"), "still undecided, so it is detected again later");
    }

    @Test
    void provisionalAuthMode_SignedOutApplyLeavesItUnset_AnExplicitChoiceSaves() throws Exception {
        signedOut("GitHub Copilot", 0);
        when(mockState.getMcpAuthMode()).thenReturn(null);
        setField(component, "state", mockState);
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appWithMessageBus(appMgrMock);

            detectedProvisional(0L, McpAuthMode.TOKEN);
            assertEquals(McpAuthMode.TOKEN, selectedAuthMode());
            assertFalse(component.isModified(), "showing the fallback is not a change");
            component.apply();
            verify(mockState, never()).setMcpAuthMode(any());

            // The user explicitly picks Token Based, the mode that was shown: that is saved
            ComboBox<String> combo = (ComboBox<String>) getField(component, "mcpAuthModeCombo");
            combo.setSelectedIndex(0);
            combo.setSelectedIndex(1);
            setField(component, "userAuthMode", McpAuthMode.TOKEN);
            setField(component, "authModeChangedByUser", true);
            component.apply();
        }
        verify(mockState).setMcpAuthMode("TOKEN");
    }

    @Test
    void detectedFinalAuthMode_IsSavedByTheNextApply() throws Exception {
        signedOut("GitHub Copilot", 0);
        when(mockState.getMcpAuthMode()).thenReturn(null);
        setField(component, "state", mockState);
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appWithMessageBus(appMgrMock);
            detected(0L, McpAuthMode.TOKEN); // Copilot was read: it has a Token Based entry
            component.apply();
        }
        verify(mockState).setMcpAuthMode("TOKEN");
    }

    /** Signed in, with an unapplied scanner change, and the config file found. */
    private void pendingChangesAndConfigFileFound(MockedStatic<ProjectManager> pmMock,
                                                  MockedStatic<McpSettingsInjector> mcpMock,
                                                  MockedStatic<LocalFileSystem> lfsMock,
                                                  MockedStatic<FileEditorManager> femMock,
                                                  FileEditorManager fem, VirtualFile vf) throws Exception {
        setupOpenMcpJsonBase();
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn("OAUTH");
        setField(component, "state", mockState);
        setField(component, "aiAgentCombo", mockCombo("GitHub Copilot"));
        setField(component, "mcpAuthModeCombo", statefulAuthModeCombo(0));
        ((JBCheckBox) getField(component, "ascaCheckbox")).setSelected(true); // not applied yet

        ProjectManager pm = mock(ProjectManager.class);
        Project project = mock(Project.class);
        when(pm.getOpenProjects()).thenReturn(new Project[]{project});
        pmMock.when(ProjectManager::getInstance).thenReturn(pm);
        mcpMock.when(McpSettingsInjector::getMcpJsonPath).thenReturn(java.nio.file.Paths.get("mcp.json"));
        LocalFileSystem lfs = mock(LocalFileSystem.class);
        when(vf.exists()).thenReturn(true);
        when(vf.isValid()).thenReturn(true);
        when(lfs.refreshAndFindFileByNioFile(any())).thenReturn(vf);
        lfsMock.when(LocalFileSystem::getInstance).thenReturn(lfs);
        femMock.when(() -> FileEditorManager.getInstance(project)).thenReturn(fem);
    }

    /** The Settings dialog holding the page; disposing {@code closed} is the dialog closing. */
    private static com.intellij.openapi.ui.DialogWrapper settingsDialog(com.intellij.openapi.Disposable closed) {
        com.intellij.openapi.ui.DialogWrapper dialog = mock(com.intellij.openapi.ui.DialogWrapper.class);
        when(dialog.getDisposable()).thenReturn(closed);
        return dialog;
    }

    @Test
    void openMcpJson_InSettings_KeepsTheDialogOpenAndOpensTheFileOnceItCloses() throws Exception {
        FileEditorManager fem = mock(FileEditorManager.class);
        VirtualFile vf = mock(VirtualFile.class);
        com.intellij.openapi.Disposable closed = com.intellij.openapi.util.Disposer.newDisposable();
        Application app = mock(Application.class);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(app).invokeLater(any(Runnable.class));
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<FileEditorManager> femMock = mockStatic(FileEditorManager.class);
             MockedStatic<com.intellij.openapi.ui.DialogWrapper> dialogMock =
                     mockStatic(com.intellij.openapi.ui.DialogWrapper.class);
             MockedStatic<ApplicationManager> appMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMock.when(ApplicationManager::getApplication).thenReturn(app);
            pendingChangesAndConfigFileFound(pmMock, mcpMock, lfsMock, femMock, fem, vf);
            com.intellij.openapi.ui.DialogWrapper settings = settingsDialog(closed);
            dialogMock.when(() -> com.intellij.openapi.ui.DialogWrapper.findInstance(any())).thenReturn(settings);

            invokePrivate(component, "openMcpJson", new Class[]{});
            invokePrivate(component, "openMcpJson", new Class[]{}); // clicked twice: still opened once

            verify(fem, never()).openFile(any(VirtualFile.class), anyBoolean());
            assertTrue(component.isModified(), "this page's change is still there for Apply or OK");
            JBLabel status = (JBLabel) getField(component, "mcpStatusLabel");
            assertTrue(status.getText().contains("opens in the editor when you close Settings"), status.getText());

            com.intellij.openapi.util.Disposer.dispose(closed); // the user closes Settings (OK or Cancel)
        }
        verify(fem, times(1)).openFile(vf, true);
        verify(mockState, never()).setAscaRealtime(anyBoolean()); // nothing is applied here
    }

    @Test
    void openMcpJson_InSettings_OpensTheFileAfterThePageWasDisposed() throws Exception {
        FileEditorManager fem = mock(FileEditorManager.class);
        VirtualFile vf = mock(VirtualFile.class);
        com.intellij.openapi.Disposable closed = com.intellij.openapi.util.Disposer.newDisposable();
        Application app = mock(Application.class);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(app).invokeLater(any(Runnable.class));
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<FileEditorManager> femMock = mockStatic(FileEditorManager.class);
             MockedStatic<com.intellij.openapi.ui.DialogWrapper> dialogMock =
                     mockStatic(com.intellij.openapi.ui.DialogWrapper.class);
             MockedStatic<ApplicationManager> appMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMock.when(ApplicationManager::getApplication).thenReturn(app);
            pendingChangesAndConfigFileFound(pmMock, mcpMock, lfsMock, femMock, fem, vf);
            com.intellij.openapi.ui.DialogWrapper settings = settingsDialog(closed);
            dialogMock.when(() -> com.intellij.openapi.ui.DialogWrapper.findInstance(any())).thenReturn(settings);

            invokePrivate(component, "openMcpJson", new Class[]{});
            invokePrivate(component, "openMcpJson", new Class[]{}); // clicked twice: still opened once

            verify(fem, never()).openFile(any(VirtualFile.class), anyBoolean());
            assertTrue(component.isModified(), "this page's change is still there for Apply or OK");
            JBLabel status = (JBLabel) getField(component, "mcpStatusLabel");
            assertTrue(status.getText().contains("opens in the editor when you close Settings"), status.getText());

            // Settings disposes the page (disposeUIResources), then the dialog itself closes

            component.dispose();

            com.intellij.openapi.util.Disposer.dispose(closed); // the user closes Settings (OK or Cancel)
        }
        verify(fem, times(1)).openFile(vf, true);
        verify(mockState, never()).setAscaRealtime(anyBoolean()); // nothing is applied here
    }

    @Test
    void openMcpJson_OutsideADialog_OpensTheFileNow() throws Exception {
        FileEditorManager fem = mock(FileEditorManager.class);
        VirtualFile vf = mock(VirtualFile.class);
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<FileEditorManager> femMock = mockStatic(FileEditorManager.class);
             MockedStatic<com.intellij.openapi.ui.DialogWrapper> dialogMock =
                     mockStatic(com.intellij.openapi.ui.DialogWrapper.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            pendingChangesAndConfigFileFound(pmMock, mcpMock, lfsMock, femMock, fem, vf);
            dialogMock.when(() -> com.intellij.openapi.ui.DialogWrapper.findInstance(any())).thenReturn(null);

            invokePrivate(component, "openMcpJson", new Class[]{});
        }
        verify(fem).openFile(vf, true);
        verify(mockState, never()).setAscaRealtime(anyBoolean());
    }

    @Test
    void provisionalAuthMode_ApplyKeepsAModeSavedInTheBackgroundMeanwhile() throws Exception {
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn(null); // nothing saved when the page opened
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isMcpEnabled()).thenReturn(true);
        setField(component, "state", mockState);
        setField(component, "mainPanel", new JPanel());
        setField(component, "aiAgentCombo", mockCombo("GitHub Copilot"));
        setField(component, "mcpAuthModeCombo", statefulAuthModeCombo(0));
        setField(component, "mcpControlsEnabled", true);
        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService> install =
                     mockStatic(com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appWithMessageBus(appMgrMock);

            setField(component, "authModeUnsetWhenOpened", true); // as reset() records it
            detectedProvisional(0L, McpAuthMode.TOKEN); // Copilot's config couldn't be read
            assertEquals(McpAuthMode.TOKEN, selectedAuthMode());
            when(mockState.getMcpAuthMode()).thenReturn("OAUTH"); // a background install saved OAuth since

            ((JBCheckBox) getField(component, "ascaCheckbox")).setSelected(true); // an unrelated change
            component.apply();
        }
        verify(mockState, never()).setMcpAuthMode(any()); // the saved OAuth is kept
    }

    /** A status message as the page shows it, wrapped like its help text. */
    private static String shown(String message) throws Exception {
        Method wrap = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("wrapHelpText", String.class);
        wrap.setAccessible(true);
        return (String) wrap.invoke(null, message);
    }

    // ===== MCP failures after Settings closed: the warning is still logged, the closed page left alone =====

    private com.intellij.openapi.diagnostic.Logger closedPageWithMockLogger(com.intellij.ui.components.JBLabel status) throws Exception {
        com.intellij.openapi.diagnostic.Logger log = mock(com.intellij.openapi.diagnostic.Logger.class);
        setField(component, "logger", log);
        setField(component, "mcpStatusLabel", status);
        component.dispose(); // Settings closed
        return log;
    }

    @Test
    void closedPage_failedDestinationInstall_logsTheWarning_andLeavesThePageAlone() throws Exception {
        com.intellij.ui.components.JBLabel status = new com.intellij.ui.components.JBLabel();
        com.intellij.openapi.diagnostic.Logger log = closedPageWithMockLogger(status);
        com.checkmarx.intellij.devassist.aiagents.McpInstallRequest install =
                com.checkmarx.intellij.devassist.aiagents.AiAgent.GITHUB_COPILOT.newInstallRequest(
                        "cred", com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode.TOKEN);
        com.checkmarx.intellij.devassist.aiagents.McpSwitchResult result =
                mock(com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class);
        when(result.getInstallError()).thenReturn(new RuntimeException("destination config is not valid JSON"));

        invokePrivate(component, "handleSwitchResult",
                new Class[]{com.checkmarx.intellij.devassist.aiagents.McpHandoff.class,
                        com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class, Throwable.class},
                com.checkmarx.intellij.devassist.aiagents.McpHandoff.of(install,
                        com.checkmarx.intellij.devassist.aiagents.AiAgent.JETBRAINS_AI_ASSISTANT), result, (Throwable) null);

        verify(log).warn(contains("Could not configure MCP for GitHub Copilot; kept the JetBrains AI Assistant entry"));
        assertEquals("", status.getText(), "no status on the closed page");
        assertNull(getField(component, "mcpClearTimer"), "no timer started");
    }

    @Test
    void closedPage_failedPreviousEntryCleanup_logsTheWarning_andLeavesThePageAlone() throws Exception {
        com.intellij.ui.components.JBLabel status = new com.intellij.ui.components.JBLabel();
        com.intellij.openapi.diagnostic.Logger log = closedPageWithMockLogger(status);
        com.checkmarx.intellij.devassist.aiagents.McpInstallRequest install =
                com.checkmarx.intellij.devassist.aiagents.AiAgent.GITHUB_COPILOT.newInstallRequest(
                        "cred", com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode.TOKEN);
        RuntimeException cleanupError = new RuntimeException("previous config could not be written");
        com.checkmarx.intellij.devassist.aiagents.McpSwitchResult result =
                mock(com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class);
        when(result.getInstallOutcome()).thenReturn(com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome.CHANGED);
        when(result.isCleanupFailed()).thenReturn(true);
        when(result.getCleanupError()).thenReturn(cleanupError);

        invokePrivate(component, "handleSwitchResult",
                new Class[]{com.checkmarx.intellij.devassist.aiagents.McpHandoff.class,
                        com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class, Throwable.class},
                com.checkmarx.intellij.devassist.aiagents.McpHandoff.of(install,
                        com.checkmarx.intellij.devassist.aiagents.AiAgent.JETBRAINS_AI_ASSISTANT), result, (Throwable) null);

        verify(log).warn(contains("Could not remove the JetBrains AI Assistant MCP entry"), eq(cleanupError));
        assertEquals("", status.getText(), "no status on the closed page");
        assertNull(getField(component, "mcpClearTimer"), "no timer started");
    }

    // ===== severity threshold =====

    @SuppressWarnings("unchecked")
    private ComboBox<DevAssistSeverityThreshold> severityCombo() throws Exception {
        return (ComboBox<DevAssistSeverityThreshold>) getField(component, "severityThresholdCombo");
    }

    @Test
    void isModified_WhenSeverityThresholdDiffersFromState_ReturnsTrue() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getDevAssistSeverityThreshold()).thenReturn("HIGH");
        severityCombo().setSelectedItem(DevAssistSeverityThreshold.MEDIUM);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertTrue(component.isModified());
        }
    }

    @Test
    void apply_PersistsSelectedSeverityThresholdName() throws Exception {
        severityCombo().setSelectedItem(DevAssistSeverityThreshold.LOW);

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mock(SettingsListener.class));

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            component.apply();
        }

        verify(mockState).setDevAssistSeverityThreshold("LOW");
    }

    private void resetWithSeverityInState(String stored) throws Exception {
        when(mockState.getDevAssistSeverityThreshold()).thenReturn(stored);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(true);
        injectPanelAndLink();

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mock(SettingsListener.class));

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            component.reset();
        }
    }

    @Test
    void reset_SelectsSeverityThresholdFromStateAndShowsIncludedSeverities() throws Exception {
        resetWithSeverityInState("MEDIUM");

        assertEquals(DevAssistSeverityThreshold.MEDIUM, severityCombo().getSelectedItem());
        String hint = ((JBLabel) getField(component, "severityThresholdHint")).getText();
        assertTrue(hint.contains("Critical, High &amp; Medium") || hint.contains("Critical, High & Medium"), hint);
    }

    @Test
    void reset_WhenSeverityThresholdMissing_SelectsHigh() throws Exception {
        severityCombo().setSelectedItem(DevAssistSeverityThreshold.LOW);

        resetWithSeverityInState(null);

        assertEquals(DevAssistSeverityThreshold.HIGH, severityCombo().getSelectedItem());
    }

    // ===== Self-Healing (Claude Code and Codex in JetBrains): off by default, explicit opt-in =====

    private JBCheckBox selfHealingCheckbox() throws Exception {
        return (JBCheckBox) getField(component, "selfHealingCheckbox");
    }

    private void applyPage() throws Exception {
        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockBus.syncPublisher(any())).thenReturn(mock(SettingsListener.class));

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class);
             MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            appMgrMock.when(ApplicationManager::getApplication).thenReturn(mockApp);
            component.apply();
        }
    }

    @Test
    void selfHealing_CheckboxIsOffByDefault() throws Exception {
        assertFalse(selfHealingCheckbox().isSelected());
    }

    @Test
    void isModified_WhenSelfHealingIsOnlyTurnedOn_ReturnsTrue() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getDevAssistSeverityThreshold()).thenReturn("HIGH");
        when(mockState.isSelfHealingEnabled()).thenReturn(false);
        selfHealingCheckbox().setSelected(true);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertTrue(component.isModified());
        }
    }

    @Test
    void isModified_WhenSelfHealingIsOnlyTurnedOff_ReturnsTrue() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getDevAssistSeverityThreshold()).thenReturn("HIGH");
        when(mockState.isSelfHealingEnabled()).thenReturn(true);
        selfHealingCheckbox().setSelected(false);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertTrue(component.isModified());
        }
    }

    @Test
    void isModified_WhenSelfHealingMatchesState_ReturnsFalse() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getDevAssistSeverityThreshold()).thenReturn("HIGH");
        when(mockState.isSelfHealingEnabled()).thenReturn(true);
        selfHealingCheckbox().setSelected(true);

        try (MockedStatic<GlobalSettingsState> stateMock = mockStatic(GlobalSettingsState.class)) {
            stateMock.when(GlobalSettingsState::getInstance).thenReturn(mockState);
            assertFalse(component.isModified());
        }
    }

    @Test
    void apply_PersistsSelfHealingOptIn() throws Exception {
        selfHealingCheckbox().setSelected(true);

        applyPage();

        verify(mockState).setSelfHealingEnabled(true);
    }

    @Test
    void apply_PersistsSelfHealingStayingOff() throws Exception {
        applyPage();

        verify(mockState).setSelfHealingEnabled(false);
        verify(mockState, never()).setSelfHealingEnabled(true);
    }

    @Test
    void reset_ShowsTheSavedSelfHealingChoice() throws Exception {
        when(mockState.isSelfHealingEnabled()).thenReturn(true);
        resetWithSeverityInState("HIGH");
        assertTrue(selfHealingCheckbox().isSelected());

        when(mockState.isSelfHealingEnabled()).thenReturn(false);
        resetWithSeverityInState("HIGH");
        assertFalse(selfHealingCheckbox().isSelected());
    }

    @Test
    void selfHealingCheckbox_FollowsTheScannerControlsEnabledState() throws Exception {
        invokePrivate(component, "setScannerControlsEnabled", new Class<?>[]{boolean.class}, false);
        assertFalse(selfHealingCheckbox().isEnabled(), "disabled signed out / without MCP or a license");

        invokePrivate(component, "setScannerControlsEnabled", new Class<?>[]{boolean.class}, true);
        assertTrue(selfHealingCheckbox().isEnabled());
    }

    @Test
    void selfHealingChoice_IsKeptWhenTheControlsAreDisabled() throws Exception {
        selfHealingCheckbox().setSelected(true);

        invokePrivate(component, "setScannerControlsEnabled", new Class<?>[]{boolean.class}, false);

        assertTrue(selfHealingCheckbox().isSelected(), "the user's choice must survive a signed-out / no-MCP page");
    }

    // ===== Dev Assist install link =====

    private CxLinkLabel injectInstallControls() throws Exception {
        CxLinkLabel link = mock(CxLinkLabel.class);
        setField(component, "installClaudePluginLink", link);
        setField(component, "installCodexPluginLink", mock(CxLinkLabel.class));
        Class<?> inlineStatus = Class.forName("com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent$InlineStatus");
        java.lang.reflect.Constructor<?> constructor = inlineStatus.getDeclaredConstructor();
        constructor.setAccessible(true);
        setField(component, "devAssistStatus", constructor.newInstance());
        return link;
    }

    private static SelfHealingPluginManager.Status installStatus(SelfHealingPluginManager.Kind kind, String text) {
        SelfHealingPluginManager.Status status = mock(SelfHealingPluginManager.Status.class);
        when(status.getKind()).thenReturn(kind);
        when(status.getText()).thenReturn(text);
        return status;
    }

    private java.util.function.Consumer<SelfHealingPluginManager.Status> clickInstall(boolean started) throws Exception {
        java.util.concurrent.atomic.AtomicReference<java.util.function.Consumer<SelfHealingPluginManager.Status>> callback =
                new java.util.concurrent.atomic.AtomicReference<>();
        try (MockedStatic<SelfHealingPluginManager> manager = mockStatic(SelfHealingPluginManager.class)) {
            manager.when(() -> SelfHealingPluginManager.installFromSettings(any(), any())).thenAnswer(invocation -> {
                callback.set(invocation.getArgument(1));
                return started;
            });
            invokePrivate(component, "installPlugin", new Class<?>[]{SelfHealingPluginManager.Agent.class},
                    SelfHealingPluginManager.Agent.CLAUDE);
        }
        return callback.get();
    }

    private Object installStatusLine() throws Exception {
        return getField(component, "devAssistStatus");
    }

    private void stopInstallStatusTimer() throws Exception {
        Object timer = getField(installStatusLine(), "timer");
        if (timer instanceof javax.swing.Timer) {
            ((javax.swing.Timer) timer).stop();
        }
    }

    @Test
    void installLink_IsDisabledWhileTheInstallRunsAndEnabledAgainOnSuccess() throws Exception {
        CxLinkLabel link = injectInstallControls();

        java.util.function.Consumer<SelfHealingPluginManager.Status> callback = clickInstall(true);
        verify(link).setEnabled(false);

        callback.accept(installStatus(SelfHealingPluginManager.Kind.PROGRESS, "Installing..."));
        verify(link, never()).setEnabled(true);

        try {
            callback.accept(installStatus(SelfHealingPluginManager.Kind.SUCCESS, "Installed"));
            verify(link).setEnabled(true);
        } finally {
            stopInstallStatusTimer();
        }
    }

    @Test
    void installLink_IsEnabledAgainWhenTheInstallFails() throws Exception {
        CxLinkLabel link = injectInstallControls();

        java.util.function.Consumer<SelfHealingPluginManager.Status> callback = clickInstall(true);
        callback.accept(installStatus(SelfHealingPluginManager.Kind.PROGRESS, "Installing..."));
        callback.accept(installStatus(SelfHealingPluginManager.Kind.ERROR, "Install failed"));

        verify(link).setEnabled(true);
        JBLabel label = (JBLabel) getField(installStatusLine(), "label");
        assertTrue(label.isVisible());
        assertTrue(label.getText().contains("Install failed"));
    }

    @Test
    void installClick_LeavesTheLinkAloneWhenAnInstallIsAlreadyRunning() throws Exception {
        CxLinkLabel link = injectInstallControls();

        clickInstall(false);

        verify(link, never()).setEnabled(anyBoolean());
    }

    @Test
    void installProgress_StaysVisibleUntilTheFinalStatus() throws Exception {
        injectInstallControls();
        java.util.function.Consumer<SelfHealingPluginManager.Status> callback = clickInstall(true);

        callback.accept(installStatus(SelfHealingPluginManager.Kind.PROGRESS, "Installing..."));

        JBLabel label = (JBLabel) getField(installStatusLine(), "label");
        assertTrue(label.isVisible());
        assertTrue(label.getText().contains("Installing..."));
        assertNull(getField(installStatusLine(), "timer"), "progress must not start the 5 second auto-hide");
    }

    @Test
    void installSuccess_HidesItselfAfterAWhile() throws Exception {
        injectInstallControls();
        java.util.function.Consumer<SelfHealingPluginManager.Status> callback = clickInstall(true);

        try {
            callback.accept(installStatus(SelfHealingPluginManager.Kind.SUCCESS, "Installed"));

            Object timer = getField(installStatusLine(), "timer");
            assertTrue(timer instanceof javax.swing.Timer && ((javax.swing.Timer) timer).isRunning());
        } finally {
            stopInstallStatusTimer();
        }
    }
}
