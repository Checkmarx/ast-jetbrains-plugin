package com.checkmarx.intellij.cxdevassist.test.unit.settings;

import com.checkmarx.ast.wrapper.CxWrapper;
import com.checkmarx.intellij.common.components.CxLinkLabel;
import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.settings.DevAssistSeverityThreshold;
import com.checkmarx.intellij.common.settings.GlobalSettingsSensitiveState;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.settings.SettingsListener;
import com.checkmarx.intellij.common.wrapper.CxWrapperFactory;
import com.checkmarx.intellij.cxdevassist.settings.RealtimeScannersSettingsComponent;
import com.checkmarx.intellij.devassist.aiagents.McpHandoff;
import com.checkmarx.intellij.devassist.aiagents.aiassistant.AiAssistantIntegration;
import com.checkmarx.intellij.devassist.configuration.mcp.AiAssistantMcpTarget;
import com.checkmarx.intellij.devassist.configuration.mcp.CopilotMcpTarget;
import com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService;
import com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import javax.swing.*;
import java.awt.Color;
import java.awt.Component;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

class RealtimeScannersSettingsComponentTest {

    private GlobalSettingsState mockState;
    private RealtimeScannersSettingsComponent component;
    private MockedStatic<GlobalSettingsState> mockedGlobalState;

    // ---- Reflection helpers ----

    private static RealtimeScannersSettingsComponent newInstanceWithoutConstructor() throws Exception {
        Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) f.get(null);
        return (RealtimeScannersSettingsComponent) unsafe.allocateInstance(RealtimeScannersSettingsComponent.class);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = findField(target.getClass(), name);
        f.setAccessible(true);
        f.set(target, value);
    }

    @SuppressWarnings("unchecked")
    private static <T> T getField(Object target, String name) throws Exception {
        Field f = findField(target.getClass(), name);
        f.setAccessible(true);
        return (T) f.get(target);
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

    private void injectCheckboxes() throws Exception {
        setField(component, "ascaCheckbox", new JBCheckBox());
        setField(component, "ossCheckbox", new JBCheckBox());
        setField(component, "secretsCheckbox", new JBCheckBox());
        setField(component, "containersCheckbox", new JBCheckBox());
        setField(component, "iacCheckbox", new JBCheckBox());
        setField(component, "containersToolCombo", new ComboBox<>(new String[]{"docker", "podman"}));
        ComboBox<DevAssistSeverityThreshold> severityCombo = new ComboBox<>(DevAssistSeverityThreshold.values());
        severityCombo.setSelectedItem(DevAssistSeverityThreshold.HIGH);
        setField(component, "severityThresholdCombo", severityCombo);
        setField(component, "severityThresholdHint", new JBLabel());
        setField(component, "selfHealingCheckbox", new JBCheckBox());
        setField(component, "aiAgentCombo", new ComboBox<>(new String[]{"GitHub Copilot", "JetBrains AI Assistant"}));
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(0)); // index 0 = OAuth (default)
        setField(component, "mcpAuthModeHint", new JBLabel());
        setField(component, "mcpStatusLabel", new JBLabel());
        setField(component, "ascaInstallationMsg", new JBLabel());
        setField(component, "assistMessageLabel", new com.intellij.ui.components.JBLabel());
        setField(component, "mainPanel", new JPanel());

        // CxLinkLabel extends HyperlinkLabel (IntelliJ platform) — mock to avoid Swing peer init
        setField(component, "installMcpLink", mock(CxLinkLabel.class));
    }

    /** MCP auth-mode dropdown; items are [OAuth, Token Based], matching AUTH_MODE_ITEMS. */
    @SuppressWarnings("unchecked")
    private static ComboBox<String> mockAuthModeCombo(int selectedIndex) {
        ComboBox<String> combo = mock(ComboBox.class);
        when(combo.getSelectedIndex()).thenReturn(selectedIndex);
        return combo;
    }

    private static long invocations(MockedConstruction<?> targets, String method) {
        return targets.constructed().stream()
                .flatMap(t -> mockingDetails(t).getInvocations().stream())
                .filter(inv -> inv.getMethod().getName().equals(method))
                .count();
    }

    // ---- Test lifecycle ----

    /**
     * These tests run without the IntelliJ platform, so the plugin-registry lookup behind
     * AiAgent#supportsMcpOAuth is stubbed to "no owning plugin".
     */
    private MockedStatic<com.intellij.ide.plugins.PluginManager> pluginManagerMock;

    @BeforeEach
    void setUp() throws Exception {
        pluginManagerMock = mockStatic(com.intellij.ide.plugins.PluginManager.class);
        pluginManagerMock.when(() -> com.intellij.ide.plugins.PluginManager.getPluginByClass(any())).thenReturn(null);
        mockState = mock(GlobalSettingsState.class);
        // Most tests cover the signed-in page; the signed-out test stubs this to false
        when(mockState.isAuthenticated()).thenReturn(true);
        mockedGlobalState = mockStatic(GlobalSettingsState.class);
        mockedGlobalState.when(GlobalSettingsState::getInstance).thenReturn(mockState);

        component = newInstanceWithoutConstructor();
        injectCheckboxes();
        setField(component, "state", mockState);
    }

    @AfterEach
    void tearDown() throws Exception {
        mockedGlobalState.close();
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
    void isModified_WhenCheckboxesMatchState_ReturnsFalse() throws Exception {
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");

        assertFalse(component.isModified());
    }

    @Test
    void isModified_WhenAscaCheckboxDiffersFromState_ReturnsTrue() throws Exception {
        JBCheckBox ascaCheckbox = getField(component, "ascaCheckbox");
        ascaCheckbox.setSelected(true);

        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        assertTrue(component.isModified());
    }

    @Test
    void isModified_WhenContainersToolDiffersFromState_ReturnsTrue() throws Exception {
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("podman");

        assertTrue(component.isModified());
    }

    // ===== apply() =====

    /**
     * Common apply() fixture for the AI-agent-switch tests below: stubs executeOnPooledThread to
     * run its Runnable synchronously (both the agent-cleanup task and the unrelated
     * validateIACEngine task submitted later in apply() will run inline).
     */
    private Application mockApplicationRunningPooledThreadInline() {
        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(mockApp).executeOnPooledThread(any(Runnable.class));
        return mockApp;
    }

    @Test
    void apply_WhenAiAgentChangesWithoutCredential_SavesChoiceAndDefersCleanup() throws Exception {
        setField(component, "aiAgentCombo", new ComboBox<>(new String[]{"JetBrains AI Assistant"}));
        // As the agent-change listener does in the real UI: AI Assistant defaults to Token Based
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getContainersTool()).thenReturn("docker");

        Application mockApp = mockApplicationRunningPooledThreadInline();
        ProjectManager mockProjectManager = mock(ProjectManager.class);
        when(mockProjectManager.getOpenProjects()).thenReturn(new Project[0]);

        try (MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<AiAssistantIntegration> aiAssistantMock = mockStatic(AiAssistantIntegration.class);
             MockedConstruction<CopilotMcpTarget> copilotTarget = mockConstruction(CopilotMcpTarget.class,
                     (target, context) -> when(target.supportsOAuth()).thenReturn(true)); // as the real target
             MockedConstruction<AiAssistantMcpTarget> aiAssistantTarget = mockConstruction(AiAssistantMcpTarget.class);
             MockedStatic<Messages> messagesMock = mockStatic(Messages.class)) {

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
            assertEquals(0, invocations(copilotTarget, "uninstall"));
            assertEquals(0, invocations(aiAssistantTarget, "uninstall"));
        }

        verify(mockState).setAiAgent("JETBRAINS_AI_ASSISTANT");
        verify(mockState).setMcpPendingCleanupAgent("GITHUB_COPILOT");
    }

    @Test
    void apply_WhenAiAgentUnchanged_DoesNotUninstallAnyMcpEntry() throws Exception {
        setField(component, "aiAgentCombo", new ComboBox<>(new String[]{"GitHub Copilot"}));
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getContainersTool()).thenReturn("docker");

        Application mockApp = mockApplicationRunningPooledThreadInline();

        try (MockedStatic<ApplicationManager> appMgrMock = mockStatic(ApplicationManager.class);
             MockedConstruction<CopilotMcpTarget> copilotTarget = mockConstruction(CopilotMcpTarget.class,
                     (target, context) -> when(target.supportsOAuth()).thenReturn(true)); // as the real target
             MockedConstruction<AiAssistantMcpTarget> aiAssistantTarget = mockConstruction(AiAssistantMcpTarget.class)) {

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
        setField(component, "aiAgentCombo", new ComboBox<>(new String[]{"JetBrains AI Assistant"}));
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

        // Keep the unrelated validateIACEngine background task on its happy path since
        // invokeLater now actually runs inline in this test.
        CxWrapper mockWrapper = mock(CxWrapper.class);
        ProjectManager mockProjectManager = mock(ProjectManager.class);
        when(mockProjectManager.getOpenProjects()).thenReturn(new Project[0]);

        try (MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class);
             MockedStatic<McpInstallService> installMock = mockStatic(McpInstallService.class);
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

            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(sensitive);
            // Run the ordered handoff (write the new entry, then remove the previous one) inline
            installMock.when(() -> McpInstallService.runHandoffAsync(any(), any()))
                    .thenAnswer(inv -> java.util.concurrent.CompletableFuture.completedFuture(
                            inv.getArgument(0, McpHandoff.class).run()));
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

        JBLabel label = getField(component, "mcpStatusLabel");
        assertEquals(shown("Cleanup failed"), label.getText());
    }

    // ===== openMcpJson() fallback =====

    @Test
    void openMcpJson_WhenAiAssistantSelected_FallsBackToConfigFileWhenSettingsPageUnavailable() throws Exception {
        // In this bare unit-test environment there is no live IntelliJ Application, so
        // DataManager.getInstance() inside openAgentMcpSettingsPage() throws and is caught,
        // returning false - openMcpJson() must then fall back to opening the raw config file
        // rather than leaving the user with nothing.
        setField(component, "aiAgentCombo", new ComboBox<>(new String[]{"JetBrains AI Assistant"}));
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");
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

        try (MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<FileEditorManager> femMock = mockStatic(FileEditorManager.class);
             MockedStatic<javax.swing.SwingUtilities> swingMock = mockStatic(javax.swing.SwingUtilities.class)) {

            pmMock.when(ProjectManager::getInstance).thenReturn(mockPm);
            swingMock.when(() -> javax.swing.SwingUtilities.getWindowAncestor(any())).thenReturn(null);
            mcpMock.when(McpSettingsInjector::getAiAssistantMcpJsonPath).thenReturn(mockPath);
            lfsMock.when(LocalFileSystem::getInstance).thenReturn(mockLfs);
            femMock.when(() -> FileEditorManager.getInstance(mockProject)).thenReturn(mockFem);

            assertDoesNotThrow(() -> invokePrivate(component, "openMcpJson", new Class[]{}));
        }

        // Fell all the way through to opening the AI Assistant's own raw config file.
        verify(mockFem).openFile(mockVf, true);
    }

    @Test
    void apply_SetsStateFlagsAndPublishesSettingsEvent() throws Exception {
        JBCheckBox ascaCheckbox = getField(component, "ascaCheckbox");
        JBCheckBox ossCheckbox = getField(component, "ossCheckbox");
        JBCheckBox secretsCheckbox = getField(component, "secretsCheckbox");
        JBCheckBox containersCheckbox = getField(component, "containersCheckbox");
        JBCheckBox iacCheckbox = getField(component, "iacCheckbox");
        ascaCheckbox.setSelected(true);
        ossCheckbox.setSelected(true);
        secretsCheckbox.setSelected(false);
        containersCheckbox.setSelected(false);
        iacCheckbox.setSelected(true);

        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        SettingsListener mockListener = mock(SettingsListener.class);
        when(mockBus.syncPublisher(any())).thenReturn(mockListener);
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        // executeOnPooledThread returns Future<?>, not void — use thenReturn instead of doNothing
        when(mockApp.executeOnPooledThread(any(Runnable.class))).thenReturn(null);

        try (MockedStatic<ApplicationManager> appManagerMock = mockStatic(ApplicationManager.class)) {
            appManagerMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            assertDoesNotThrow(() -> component.apply());
        }

        verify(mockState).setAscaRealtime(true);
        verify(mockState).setOssRealtime(true);
        verify(mockState).setSecretDetectionRealtime(false);
        verify(mockState).setContainersRealtime(false);
        verify(mockState).setIacRealtime(true);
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
        when(mockState.getContainersTool()).thenReturn("podman");
        // Authenticated + has license + MCP checked/enabled so updateUIWithMcpStatus sets checkboxes from state
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(true);
        when(mockState.getUserPreferencesSet()).thenReturn(false);

        component.reset();

        JBCheckBox ascaCheckbox = getField(component, "ascaCheckbox");
        JBCheckBox ossCheckbox = getField(component, "ossCheckbox");
        JBCheckBox containersCheckbox = getField(component, "containersCheckbox");

        assertTrue(ascaCheckbox.isSelected());
        assertTrue(ossCheckbox.isSelected());
        assertTrue(containersCheckbox.isSelected());
    }

    @Test
    void reset_WhenAscaLegacyFlagSet_CheckboxReflectsIt() throws Exception {
        // isAscaRealtime=false but isAsca=true (legacy flag). reset() reads the OR of both,
        // but updateUIWithMcpStatus subsequently overrides with isAscaRealtime only.
        // This test documents that post-reset the checkbox reflects the realtime flag, not legacy.
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isAsca()).thenReturn(true);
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
        when(mockState.getUserPreferencesSet()).thenReturn(false);

        component.reset();

        // updateUIWithMcpStatus sets ascaCheckbox from isAscaRealtime() which is false,
        // overriding the legacy isAsca() flag set in the initial lines of reset().
        JBCheckBox ascaCheckbox = getField(component, "ascaCheckbox");
        assertFalse(ascaCheckbox.isSelected());
    }

    // ===== getMainPanel() =====

    // ===== formatTitle() — static, via reflection =====

    private static String invokeFormatTitle(String raw) throws Exception {
        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("formatTitle", String.class);
        m.setAccessible(true);
        return (String) m.invoke(null, raw);
    }

    @Test
    void formatTitle_WithoutColon_WrapsEntireText() throws Exception {
        assertEquals("<html>SimpleTitle</html>", invokeFormatTitle("SimpleTitle"));
    }

    @Test
    void formatTitle_WithColonAndValue_BoldsTextAfterColon() throws Exception {
        String result = invokeFormatTitle("Scanner: ASCA");
        assertTrue(result.contains("<b>ASCA</b>"));
        assertTrue(result.startsWith("<html>"));
    }

    @Test
    void formatTitle_WithColonAtEnd_WrapsWithoutBold() throws Exception {
        assertEquals("<html>Heading:</html>", invokeFormatTitle("Heading:"));
    }

    // ===== ensureState() =====

    @Test
    void ensureState_RefreshesStateFromSingleton() throws Exception {
        GlobalSettingsState freshState = mock(GlobalSettingsState.class);
        mockedGlobalState.when(GlobalSettingsState::getInstance).thenReturn(freshState);

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("ensureState");
        m.setAccessible(true);
        m.invoke(component);

        assertSame(freshState, getField(component, "state"));
    }

    // ===== handleMcpResult() =====

    @Test
    void handleMcpResult_WhenThrowableNotNull_ShowsErrorStatus() throws Exception {
        JBLabel mcpStatusLabel = new JBLabel();
        setField(component, "mcpStatusLabel", mcpStatusLabel);

        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.MCP_INSTALL_ERROR)).thenReturn("Install failed");

            Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                    "handleMcpResult", Boolean.class, Throwable.class);
            m.setAccessible(true);
            m.invoke(component, null, new RuntimeException("test"));
        }

        assertEquals(shown("Install failed"), mcpStatusLabel.getText());
        assertFalse((boolean) getField(component, "mcpInstallInProgress"));
    }

    @Test
    void handleMcpResult_WhenChangedTrue_ShowsSuccessStatus() throws Exception {
        JBLabel mcpStatusLabel = new JBLabel();
        setField(component, "mcpStatusLabel", mcpStatusLabel);

        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.MCP_CONFIG_SAVED)).thenReturn("Config saved");

            Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                    "handleMcpResult", Boolean.class, Throwable.class);
            m.setAccessible(true);
            m.invoke(component, Boolean.TRUE, null);
        }

        assertEquals(shown("Config saved"), mcpStatusLabel.getText());
    }

    @Test
    void handleMcpResult_WhenChangedFalse_ShowsUpToDateStatus() throws Exception {
        JBLabel mcpStatusLabel = new JBLabel();
        setField(component, "mcpStatusLabel", mcpStatusLabel);

        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.MCP_CONFIG_UP_TO_DATE)).thenReturn("Up to date");

            Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                    "handleMcpResult", Boolean.class, Throwable.class);
            m.setAccessible(true);
            m.invoke(component, Boolean.FALSE, null);
        }

        assertEquals(shown("Up to date"), mcpStatusLabel.getText());
    }

    // ===== showContainerEngineStatus() =====

    @Test
    void showContainerEngineStatus_SetsLabelTextColorAndStartsTimer() throws Exception {
        JBLabel containerToolLabel = new JBLabel();
        setField(component, "containerToolLabel", containerToolLabel);

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "showContainerEngineStatus", String.class, Color.class);
        m.setAccessible(true);
        m.invoke(component, "Engine OK", JBColor.GREEN);

        assertEquals("Engine OK", containerToolLabel.getText());
        assertTrue(containerToolLabel.isVisible());
        assertNotNull(getField(component, "containerToolTimer"));
    }

    @Test
    void showContainerEngineStatus_StopsPreviousTimerBeforeStartingNew() throws Exception {
        JBLabel containerToolLabel = new JBLabel();
        setField(component, "containerToolLabel", containerToolLabel);
        Timer existingTimer = mock(Timer.class);
        setField(component, "containerToolTimer", existingTimer);

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "showContainerEngineStatus", String.class, Color.class);
        m.setAccessible(true);
        m.invoke(component, "msg", JBColor.RED);

        verify(existingTimer).stop();
    }

    // ===== setAscaInstallationMsg() =====

    @Test
    void setAscaInstallationMsg_SetsHtmlTextAndColor() throws Exception {
        JBLabel ascaInstallationMsg = new JBLabel();
        setField(component, "ascaInstallationMsg", ascaInstallationMsg);

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "setAscaInstallationMsg", String.class, JBColor.class);
        m.setAccessible(true);
        m.invoke(component, "ASCA started", JBColor.GREEN);

        assertEquals("<html>ASCA started</html>", ascaInstallationMsg.getText());
        assertEquals(JBColor.GREEN, ascaInstallationMsg.getForeground());
    }

    // ===== disableAssistUI() =====

    /** Stubs all scanner-state getters to return false so settingsChanged stays false (no ApplicationManager call). */
    private void stubScannersAllFalse() {
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isAsca()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
    }

    @Test
    void disableAssistUI_WithKeepVisibleFalse_HidesPanelAndMessage() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        stubScannersAllFalse();

        JPanel mainPanel = getField(component, "mainPanel");
        mainPanel.setVisible(true);

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "disableAssistUI", String.class, Color.class, boolean.class);
        m.setAccessible(true);
        m.invoke(component, "msg", JBColor.RED, false);

        assertFalse(mainPanel.isVisible());
        JBLabel assistMsg = getField(component, "assistMessageLabel");
        assertFalse(assistMsg.isVisible());
    }

    @Test
    void disableAssistUI_WithKeepVisibleTrue_ShowsMessageAndDisablesCheckboxes() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        stubScannersAllFalse();

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "disableAssistUI", String.class, Color.class, boolean.class);
        m.setAccessible(true);
        m.invoke(component, "No license", JBColor.RED, true);

        JBLabel assistMsg = getField(component, "assistMessageLabel");
        assertTrue(assistMsg.isVisible());
        assertEquals("No license", assistMsg.getText());

        JBCheckBox ascaCheckbox = getField(component, "ascaCheckbox");
        assertFalse(ascaCheckbox.isEnabled());
    }

    @Test
    void disableAssistUI_WhenPreferencesNotSet_SavesCurrentPreferences() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        stubScannersAllFalse();

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "disableAssistUI", String.class, Color.class, boolean.class);
        m.setAccessible(true);
        m.invoke(component, "msg", JBColor.RED, false);

        verify(mockState).saveCurrentSettingsAsUserPreferences();
    }

    // ===== updateUIWithMcpStatus() =====

    @Test
    void updateUIWithMcpStatus_WhenMcpDisabled_DisablesCheckboxesAndShowsMessage() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        stubScannersAllFalse();
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE))
                    .thenReturn("MCP disabled");

            Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                    "updateUIWithMcpStatus", boolean.class, boolean.class);
            m.setAccessible(true);
            m.invoke(component, false, true);
        }

        JBCheckBox ascaCheckbox = getField(component, "ascaCheckbox");
        assertFalse(ascaCheckbox.isEnabled());
        assertFalse(ascaCheckbox.isSelected());
        JBLabel assistMsg = getField(component, "assistMessageLabel");
        assertTrue(assistMsg.isVisible());
    }

    @Test
    void updateUIWithMcpStatus_WhenMcpEnabled_EnablesCheckboxesAndRestoresState() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(true);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(true);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "updateUIWithMcpStatus", boolean.class, boolean.class);
        m.setAccessible(true);
        m.invoke(component, true, true);

        JBCheckBox ascaCheckbox = getField(component, "ascaCheckbox");
        JBCheckBox ossCheckbox = getField(component, "ossCheckbox");
        assertTrue(ascaCheckbox.isEnabled());
        assertTrue(ossCheckbox.isEnabled());
        assertTrue(ascaCheckbox.isSelected());
        assertFalse(ossCheckbox.isSelected());
        JBLabel assistMsg = getField(component, "assistMessageLabel");
        assertFalse(assistMsg.isVisible());
    }

    @Test
    void updateUIWithMcpStatus_WhenMcpEnabledWithPreferences_AppliesPreferences() throws Exception {
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        when(mockState.applyUserPreferencesToRealtimeSettings()).thenReturn(false);
        when(mockState.isAscaRealtime()).thenReturn(false);
        when(mockState.isOssRealtime()).thenReturn(false);
        when(mockState.isSecretDetectionRealtime()).thenReturn(false);
        when(mockState.isContainersRealtime()).thenReturn(false);
        when(mockState.isIacRealtime()).thenReturn(false);
        when(mockState.getContainersTool()).thenReturn("docker");

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod(
                "updateUIWithMcpStatus", boolean.class, boolean.class);
        m.setAccessible(true);
        m.invoke(component, true, true);

        verify(mockState).applyUserPreferencesToRealtimeSettings();
    }

    // ===== updateAssistState() =====

    @Test
    void updateAssistState_WhenNoLicense_HidesPanel() throws Exception {
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(false);
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        stubScannersAllFalse();

        JPanel mainPanel = getField(component, "mainPanel");
        mainPanel.setVisible(true);

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("updateAssistState");
        m.setAccessible(true);
        m.invoke(component);

        assertFalse(mainPanel.isVisible());
    }

    @Test
    void updateAssistState_WhenAuthenticatedAndMcpEnabled_EnablesCheckboxes() throws Exception {
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(false);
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

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("updateAssistState");
        m.setAccessible(true);
        m.invoke(component);

        JBCheckBox ascaCheckbox = getField(component, "ascaCheckbox");
        assertTrue(ascaCheckbox.isEnabled());
        assertTrue(ascaCheckbox.isSelected());
    }

    @Test
    void updateAssistState_WhenAuthenticatedAndMcpDisabled_DisablesCheckboxes() throws Exception {
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isDevAssistLicenseEnabled()).thenReturn(false);
        when(mockState.isAuthenticated()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(false);
        when(mockState.getUserPreferencesSet()).thenReturn(true);
        stubScannersAllFalse();
        when(mockState.getContainersTool()).thenReturn("docker");

        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE)).thenReturn("MCP disabled");

            Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("updateAssistState");
            m.setAccessible(true);
            m.invoke(component);
        }

        JBCheckBox ascaCheckbox = getField(component, "ascaCheckbox");
        assertFalse(ascaCheckbox.isEnabled());
    }

    // ===== dispose() =====

    @Test
    void dispose_WhenConnectionNotNull_DisposesConnection() throws Exception {
        MessageBusConnection mockConnection = mock(MessageBusConnection.class);
        setField(component, "connection", mockConnection);

        assertDoesNotThrow(() -> component.dispose());
        verify(mockConnection).dispose();
    }

    // ===== installMcp() =====

    @Test
    void installMcp_WhenInstallInProgress_ReturnsImmediately() throws Exception {
        setField(component, "mcpInstallInProgress", true);

        Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("installMcp");
        m.setAccessible(true);
        m.invoke(component);

        verify(mockState, never()).isMcpEnabled();
    }

    @Test
    void installMcp_WhenMcpNotEnabled_ShowsErrorStatus() throws Exception {
        setField(component, "mcpInstallInProgress", false);
        JBLabel mcpStatusLabel = new JBLabel();
        setField(component, "mcpStatusLabel", mcpStatusLabel);
        when(mockState.isMcpEnabled()).thenReturn(false);

        try (MockedStatic<Bundle> bundleMock = mockStatic(Bundle.class)) {
            bundleMock.when(() -> Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE)).thenReturn("MCP disabled");

            Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("installMcp");
            m.setAccessible(true);
            m.invoke(component);
        }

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

        try (MockedStatic<GlobalSettingsSensitiveState> sensitiveMock = mockStatic(GlobalSettingsSensitiveState.class)) {
            sensitiveMock.when(GlobalSettingsSensitiveState::getInstance).thenReturn(mockSensitive);

            Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("installMcp");
            m.setAccessible(true);
            m.invoke(component);
        }

        assertFalse((boolean) getField(component, "mcpInstallInProgress"));
    }

    // ===== validateIACEngine() =====

    @Test
    void validateIACEngine_WhenEngineExists_ClearsLastNotificationEngine() throws Exception {
        setField(component, "lastNotificationEngine", "docker");
        when(mockState.getContainersTool()).thenReturn("docker");

        CxWrapper mockWrapper = mock(CxWrapper.class);

        try (MockedStatic<CxWrapperFactory> wfMock = mockStatic(CxWrapperFactory.class)) {
            wfMock.when(CxWrapperFactory::build).thenReturn(mockWrapper);

            Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("validateIACEngine");
            m.setAccessible(true);
            m.invoke(component);
        }

        assertEquals("", getField(component, "lastNotificationEngine"));
    }

    @Test
    void validateIACEngine_WhenEngineNotFoundAndSameAsPrevious_ReturnsEarlyWithoutNotification() throws Exception {
        setField(component, "lastNotificationEngine", "docker");
        when(mockState.getContainersTool()).thenReturn("docker");

        CxWrapper mockWrapper = mock(CxWrapper.class);
        doThrow(new RuntimeException("docker not found")).when(mockWrapper).checkEngineExist("docker");

        try (MockedStatic<CxWrapperFactory> wfMock = mockStatic(CxWrapperFactory.class)) {
            wfMock.when(CxWrapperFactory::build).thenReturn(mockWrapper);

            Method m = com.checkmarx.intellij.devassist.ui.settings.AssistSettingsComponent.class.getDeclaredMethod("validateIACEngine");
            m.setAccessible(true);
            m.invoke(component);
        }

        // Same engine — returns early, lastNotificationEngine stays "docker"
        assertEquals("docker", getField(component, "lastNotificationEngine"));
    }

    // ===== Review follow-ups: Edit MCP Settings never drops pending changes; a provisional mode is never saved =====

    @Test
    void openMcpJson_InSettings_KeepsTheDialogOpenAndOpensTheFileOnceItCloses() throws Exception {
        setField(component, "aiAgentCombo", new ComboBox<>(new String[]{"JetBrains AI Assistant"}));
        setField(component, "mainPanel", new JPanel());
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");
        ((JBCheckBox) getField(component, "ascaCheckbox")).setSelected(true); // not applied yet

        ProjectManager pm = mock(ProjectManager.class);
        Project project = mock(Project.class);
        when(pm.getOpenProjects()).thenReturn(new Project[]{project});
        LocalFileSystem lfs = mock(LocalFileSystem.class);
        VirtualFile vf = mock(VirtualFile.class);
        when(vf.exists()).thenReturn(true);
        when(vf.isValid()).thenReturn(true);
        when(lfs.refreshAndFindFileByNioFile(any())).thenReturn(vf);
        FileEditorManager fem = mock(FileEditorManager.class);
        com.intellij.openapi.Disposable closed = com.intellij.openapi.util.Disposer.newDisposable();
        com.intellij.openapi.ui.DialogWrapper settings = mock(com.intellij.openapi.ui.DialogWrapper.class);
        when(settings.getDisposable()).thenReturn(closed);
        Application app = mock(Application.class);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(app).invokeLater(any(Runnable.class));

        try (MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<FileEditorManager> femMock = mockStatic(FileEditorManager.class);
             MockedStatic<com.intellij.openapi.ui.DialogWrapper> dialogMock =
                     mockStatic(com.intellij.openapi.ui.DialogWrapper.class);
             MockedStatic<ApplicationManager> appMock = mockStatic(ApplicationManager.class)) {
            pmMock.when(ProjectManager::getInstance).thenReturn(pm);
            mcpMock.when(McpSettingsInjector::getAiAssistantMcpJsonPath).thenReturn(java.nio.file.Paths.get("ai-mcp.json"));
            lfsMock.when(LocalFileSystem::getInstance).thenReturn(lfs);
            femMock.when(() -> FileEditorManager.getInstance(project)).thenReturn(fem);
            dialogMock.when(() -> com.intellij.openapi.ui.DialogWrapper.findInstance(any())).thenReturn(settings);
            appMock.when(ApplicationManager::getApplication).thenReturn(app);

            invokePrivate(component, "openMcpJson", new Class[]{});

            verify(fem, never()).openFile(any(VirtualFile.class), anyBoolean());
            assertTrue(component.isModified(), "the unapplied change is still there for Apply or OK");
            com.intellij.openapi.util.Disposer.dispose(closed); // the user closes Settings
        }
        verify(fem).openFile(vf, true);
        verify(mockState, never()).setAscaRealtime(anyBoolean());
    }

    @Test
    void openMcpJson_InSettings_OpensTheFileAfterThePageWasDisposed() throws Exception {
        setField(component, "aiAgentCombo", new ComboBox<>(new String[]{"JetBrains AI Assistant"}));
        setField(component, "mainPanel", new JPanel());
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");
        ((JBCheckBox) getField(component, "ascaCheckbox")).setSelected(true); // not applied yet

        ProjectManager pm = mock(ProjectManager.class);
        Project project = mock(Project.class);
        when(pm.getOpenProjects()).thenReturn(new Project[]{project});
        LocalFileSystem lfs = mock(LocalFileSystem.class);
        VirtualFile vf = mock(VirtualFile.class);
        when(vf.exists()).thenReturn(true);
        when(vf.isValid()).thenReturn(true);
        when(lfs.refreshAndFindFileByNioFile(any())).thenReturn(vf);
        FileEditorManager fem = mock(FileEditorManager.class);
        com.intellij.openapi.Disposable closed = com.intellij.openapi.util.Disposer.newDisposable();
        com.intellij.openapi.ui.DialogWrapper settings = mock(com.intellij.openapi.ui.DialogWrapper.class);
        when(settings.getDisposable()).thenReturn(closed);
        Application app = mock(Application.class);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(app).invokeLater(any(Runnable.class));

        try (MockedStatic<ProjectManager> pmMock = mockStatic(ProjectManager.class);
             MockedStatic<McpSettingsInjector> mcpMock = mockStatic(McpSettingsInjector.class);
             MockedStatic<LocalFileSystem> lfsMock = mockStatic(LocalFileSystem.class);
             MockedStatic<FileEditorManager> femMock = mockStatic(FileEditorManager.class);
             MockedStatic<com.intellij.openapi.ui.DialogWrapper> dialogMock =
                     mockStatic(com.intellij.openapi.ui.DialogWrapper.class);
             MockedStatic<ApplicationManager> appMock = mockStatic(ApplicationManager.class)) {
            pmMock.when(ProjectManager::getInstance).thenReturn(pm);
            mcpMock.when(McpSettingsInjector::getAiAssistantMcpJsonPath).thenReturn(java.nio.file.Paths.get("ai-mcp.json"));
            lfsMock.when(LocalFileSystem::getInstance).thenReturn(lfs);
            femMock.when(() -> FileEditorManager.getInstance(project)).thenReturn(fem);
            dialogMock.when(() -> com.intellij.openapi.ui.DialogWrapper.findInstance(any())).thenReturn(settings);
            appMock.when(ApplicationManager::getApplication).thenReturn(app);

            invokePrivate(component, "openMcpJson", new Class[]{});

            verify(fem, never()).openFile(any(VirtualFile.class), anyBoolean());
            assertTrue(component.isModified(), "the unapplied change is still there for Apply or OK");
            // Settings disposes the page (disposeUIResources), then the dialog itself closes
            component.dispose();
            com.intellij.openapi.util.Disposer.dispose(closed); // the user closes Settings
        }
        verify(fem).openFile(vf, true);
        verify(mockState, never()).setAscaRealtime(anyBoolean());
    }

    @Test
    void provisionalAuthMode_ApplyKeepsAModeSavedInTheBackgroundMeanwhile() throws Exception {
        when(mockState.isAuthenticated()).thenReturn(false);
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn(null);
        setField(component, "aiAgentCombo", new ComboBox<>(new String[]{"GitHub Copilot"}));
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));
        setField(component, "mainPanel", new JPanel());
        Application app = mock(Application.class);
        MessageBus bus = mock(MessageBus.class);
        when(app.getMessageBus()).thenReturn(bus);
        when(bus.syncPublisher(any())).thenReturn(mock(SettingsListener.class));

        try (MockedStatic<ApplicationManager> appMock = mockStatic(ApplicationManager.class)) {
            appMock.when(ApplicationManager::getApplication).thenReturn(app);
            invokePrivate(component, "applyDetectedAuthMode",
                    new Class[]{long.class, McpInstallService.UnsetModeDecision.class},
                    0L, McpInstallService.UnsetModeDecision.provisional(
                            com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode.TOKEN));
            setField(component, "authModeUnsetWhenOpened", true); // as reset() records it
            when(mockState.getMcpAuthMode()).thenReturn("OAUTH"); // a background install saved OAuth since
            component.apply();
        }
        verify(mockState, never()).setMcpAuthMode(any());
    }

    @Test
    void provisionalAuthMode_IsShownButNeverSavedByApply() throws Exception {
        when(mockState.isAuthenticated()).thenReturn(false);
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getMcpAuthMode()).thenReturn(null); // an upgrade whose Copilot config can't be read
        setField(component, "aiAgentCombo", new ComboBox<>(new String[]{"GitHub Copilot"}));
        setField(component, "mcpAuthModeCombo", mockAuthModeCombo(1));
        setField(component, "mainPanel", new JPanel());
        Application app = mock(Application.class);
        MessageBus bus = mock(MessageBus.class);
        when(app.getMessageBus()).thenReturn(bus);
        when(bus.syncPublisher(any())).thenReturn(mock(SettingsListener.class));

        try (MockedStatic<ApplicationManager> appMock = mockStatic(ApplicationManager.class)) {
            appMock.when(ApplicationManager::getApplication).thenReturn(app);
            invokePrivate(component, "applyDetectedAuthMode",
                    new Class[]{long.class, McpInstallService.UnsetModeDecision.class},
                    0L, McpInstallService.UnsetModeDecision.provisional(
                            com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode.TOKEN));

            assertNull(getField(component, "savedAuthMode"), "the fallback is not treated as saved");
            assertFalse(component.isModified(), "showing the fallback is not a change");
            component.apply();
        }
        verify(mockState, never()).setMcpAuthMode(any());
    }

    @Test
    void handleSwitchResult_NewEntryFailed_ExplainsAndSaysTheOldEntryWasKept() throws Exception {
        setField(component, "mcpStatusLabel", new JBLabel());
        java.nio.file.Path path = java.nio.file.Path.of("ai-mcp.json");
        com.checkmarx.intellij.devassist.aiagents.McpInstallRequest install =
                com.checkmarx.intellij.devassist.aiagents.AiAgent.JETBRAINS_AI_ASSISTANT.newInstallRequest(
                        "cred", com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode.TOKEN);
        com.checkmarx.intellij.devassist.aiagents.McpSwitchResult result =
                mock(com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class);
        when(result.getInstallError()).thenReturn(new java.util.concurrent.CompletionException(
                new com.checkmarx.intellij.devassist.configuration.mcp.McpConfigUnreadableException(path, "is not valid JSON", null)));

        invokePrivate(component, "handleSwitchResult",
                new Class[]{McpHandoff.class, com.checkmarx.intellij.devassist.aiagents.McpSwitchResult.class, Throwable.class},
                McpHandoff.of(install, com.checkmarx.intellij.devassist.aiagents.AiAgent.GITHUB_COPILOT), result, (Throwable) null);

        JBLabel status = getField(component, "mcpStatusLabel");
        String text = status.getText();
        assertTrue(status.isVisible());
        assertTrue(text.contains("JetBrains AI Assistant") && text.contains("GitHub Copilot"), text);
        assertTrue(text.contains("was kept"), text);
        assertTrue(text.contains(path.toString()), "says which file to fix: " + text);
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

    private ComboBox<DevAssistSeverityThreshold> severityCombo() throws Exception {
        return getField(component, "severityThresholdCombo");
    }

    @Test
    void isModified_WhenSeverityThresholdDiffersFromState_ReturnsTrue() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getDevAssistSeverityThreshold()).thenReturn("HIGH");
        severityCombo().setSelectedItem(DevAssistSeverityThreshold.CRITICAL);

        assertTrue(component.isModified());
    }

    @Test
    void apply_PersistsSelectedSeverityThresholdName() throws Exception {
        severityCombo().setSelectedItem(DevAssistSeverityThreshold.LOW);
        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        when(mockBus.syncPublisher(any())).thenReturn(mock(SettingsListener.class));
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockApp.executeOnPooledThread(any(Runnable.class))).thenReturn(null);

        try (MockedStatic<ApplicationManager> appManagerMock = mockStatic(ApplicationManager.class)) {
            appManagerMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            assertDoesNotThrow(() -> component.apply());
        }

        verify(mockState).setDevAssistSeverityThreshold("LOW");
    }

    @Test
    void reset_SelectsSeverityThresholdFromStateAndShowsIncludedSeverities() throws Exception {
        when(mockState.getDevAssistSeverityThreshold()).thenReturn("CRITICAL");
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(true);

        component.reset();

        assertEquals(DevAssistSeverityThreshold.CRITICAL, severityCombo().getSelectedItem());
        JBLabel hint = getField(component, "severityThresholdHint");
        assertTrue(hint.getText().contains("Critical"), hint.getText());
    }

    @Test
    void reset_WhenSeverityThresholdMissing_SelectsHigh() throws Exception {
        severityCombo().setSelectedItem(DevAssistSeverityThreshold.LOW);
        when(mockState.getDevAssistSeverityThreshold()).thenReturn(null);
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(true);

        component.reset();

        assertEquals(DevAssistSeverityThreshold.HIGH, severityCombo().getSelectedItem());
    }

    // ===== Self-Healing (Claude Code and Codex in JetBrains): off by default, explicit opt-in =====

    private JBCheckBox selfHealingCheckbox() throws Exception {
        return getField(component, "selfHealingCheckbox");
    }

    private void applyPage() {
        Application mockApp = mock(Application.class);
        MessageBus mockBus = mock(MessageBus.class);
        when(mockBus.syncPublisher(any())).thenReturn(mock(SettingsListener.class));
        when(mockApp.getMessageBus()).thenReturn(mockBus);
        when(mockApp.executeOnPooledThread(any(Runnable.class))).thenReturn(null);

        try (MockedStatic<ApplicationManager> appManagerMock = mockStatic(ApplicationManager.class)) {
            appManagerMock.when(ApplicationManager::getApplication).thenReturn(mockApp);

            assertDoesNotThrow(() -> component.apply());
        }
    }

    private void stubStateForReset() {
        when(mockState.getDevAssistSeverityThreshold()).thenReturn("HIGH");
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.isOneAssistLicenseEnabled()).thenReturn(true);
        when(mockState.isMcpStatusChecked()).thenReturn(true);
        when(mockState.isMcpEnabled()).thenReturn(true);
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

        assertTrue(component.isModified());
    }

    @Test
    void isModified_WhenSelfHealingIsOnlyTurnedOff_ReturnsTrue() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getDevAssistSeverityThreshold()).thenReturn("HIGH");
        when(mockState.isSelfHealingEnabled()).thenReturn(true);
        selfHealingCheckbox().setSelected(false);

        assertTrue(component.isModified());
    }

    @Test
    void isModified_WhenSelfHealingMatchesState_ReturnsFalse() throws Exception {
        when(mockState.getContainersTool()).thenReturn("docker");
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");
        when(mockState.getDevAssistSeverityThreshold()).thenReturn("HIGH");
        when(mockState.isSelfHealingEnabled()).thenReturn(true);
        selfHealingCheckbox().setSelected(true);

        assertFalse(component.isModified());
    }

    @Test
    void apply_PersistsSelfHealingOptIn() throws Exception {
        selfHealingCheckbox().setSelected(true);

        applyPage();

        verify(mockState).setSelfHealingEnabled(true);
    }

    @Test
    void apply_PersistsSelfHealingStayingOff() {
        applyPage();

        verify(mockState).setSelfHealingEnabled(false);
        verify(mockState, never()).setSelfHealingEnabled(true);
    }

    @Test
    void reset_ShowsTheSavedSelfHealingChoice() throws Exception {
        stubStateForReset();
        when(mockState.isSelfHealingEnabled()).thenReturn(true);
        component.reset();
        assertTrue(selfHealingCheckbox().isSelected());

        when(mockState.isSelfHealingEnabled()).thenReturn(false);
        component.reset();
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
}
