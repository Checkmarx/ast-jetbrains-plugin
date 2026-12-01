package com.checkmarx.intellij.devassist.test.aiagents;

import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.aiagents.AiAgent;
import com.checkmarx.intellij.devassist.aiagents.AiAgentLoginResolver;
import com.checkmarx.intellij.devassist.aiagents.AiAgentResolution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link AiAgentLoginResolver}.
 * <p>
 * Tests the resolution logic that picks an AI agent on successful login, including:
 * - Handling when no agents are installed
 * - Handling when a configured agent is still installed
 * - Handling when the configured agent is no longer installed (fallback logic)
 */
@DisplayName("AiAgentLoginResolver unit tests")
class AiAgentLoginResolverTest {

    // ===== Scenario: No agents installed =====

    @Test
    @DisplayName("resolve_NoAgentsInstalled_UsesVersionBasedDefaultAndReturnNotice")
    void resolve_NoAgentsInstalled_UsesVersionBasedDefaultAndReturnNotice() {
        GlobalSettingsState mockState = mock(GlobalSettingsState.class);

        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {

            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(List.of());
            AiAgent defaultAgent = AiAgent.GITHUB_COPILOT;
            agentMock.when(AiAgent::computeVersionBasedDefault).thenReturn(defaultAgent);
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, mockState);

            assertNotNull(resolution);
            assertEquals(defaultAgent, resolution.getAgent());
            assertNotNull(resolution.getNoticeMessage());
            assertTrue(resolution.getNoticeMessage().contains("No supported AI Assistant"));
        }
    }

    @Test
    @DisplayName("resolve_NoAgentsInstalled_PersistsDefaultAgentToState")
    void resolve_NoAgentsInstalled_PersistsDefaultAgentToState() {
        GlobalSettingsState mockState = mock(GlobalSettingsState.class);

        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {

            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(List.of());
            AiAgent defaultAgent = AiAgent.JETBRAINS_AI_ASSISTANT;
            agentMock.when(AiAgent::computeVersionBasedDefault).thenReturn(defaultAgent);
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");

            AiAgentLoginResolver.resolve(null, mockState);

            // Verify the state was updated with the default agent
            org.mockito.Mockito.verify(mockState).setAiAgent(defaultAgent.name());
        }
    }

    // ===== Scenario: Configured agent is still installed =====

    @Test
    @DisplayName("resolve_ConfiguredAgentInstalled_UsesCopilot")
    void resolve_ConfiguredAgentInstalled_UsesCopilot() {
        GlobalSettingsState mockState = mock(GlobalSettingsState.class);
        when(mockState.getAiAgent()).thenReturn("GITHUB_COPILOT");

        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class)) {

            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(
                    List.of(AiAgent.GITHUB_COPILOT, AiAgent.JETBRAINS_AI_ASSISTANT));
            agentMock.when(() -> AiAgent.tryResolveConfigured("GITHUB_COPILOT"))
                    .thenReturn(Optional.of(AiAgent.GITHUB_COPILOT));

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, mockState);

            assertNotNull(resolution);
            assertEquals(AiAgent.GITHUB_COPILOT, resolution.getAgent());
            assertNull(resolution.getNoticeMessage(), "No notice should be shown when agent is still installed");
        }
    }

    @Test
    @DisplayName("resolve_ConfiguredAgentInstalled_UsesJetBrainsAiAssistant")
    void resolve_ConfiguredAgentInstalled_UsesJetBrainsAiAssistant() {
        GlobalSettingsState mockState = mock(GlobalSettingsState.class);
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");

        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class)) {

            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(
                    List.of(AiAgent.GITHUB_COPILOT, AiAgent.JETBRAINS_AI_ASSISTANT));
            agentMock.when(() -> AiAgent.tryResolveConfigured("JETBRAINS_AI_ASSISTANT"))
                    .thenReturn(Optional.of(AiAgent.JETBRAINS_AI_ASSISTANT));

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, mockState);

            assertNotNull(resolution);
            assertEquals(AiAgent.JETBRAINS_AI_ASSISTANT, resolution.getAgent());
            assertNull(resolution.getNoticeMessage());
        }
    }

    // ===== Scenario: Configured agent is not installed, fallback required =====

    @Test
    @DisplayName("resolve_ConfiguredAgentNotInstalled_FallsBackToHighestPreference")
    void resolve_ConfiguredAgentNotInstalled_FallsBackToHighestPreference() {
        GlobalSettingsState mockState = mock(GlobalSettingsState.class);
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");

        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {

            // Only Copilot is installed
            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(
                    List.of(AiAgent.GITHUB_COPILOT));
            agentMock.when(() -> AiAgent.tryResolveConfigured("JETBRAINS_AI_ASSISTANT"))
                    .thenReturn(Optional.of(AiAgent.JETBRAINS_AI_ASSISTANT));
            agentMock.when(() -> AiAgent.resolveBestInstalledAgent(List.of(AiAgent.GITHUB_COPILOT)))
                    .thenReturn(Optional.of(AiAgent.GITHUB_COPILOT));
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, mockState);

            assertNotNull(resolution);
            assertEquals(AiAgent.GITHUB_COPILOT, resolution.getAgent());
            assertNotNull(resolution.getNoticeMessage());
            assertTrue(resolution.getNoticeMessage().contains("was not found"));
            assertTrue(resolution.getNoticeMessage().contains("now using"));
            assertTrue(resolution.getNoticeMessage().contains("JetBrains"));
            assertEquals("AI Assistant switched.", resolution.getNoticeTitle());
        }
    }

    @Test
    @DisplayName("resolve_ConfiguredAgentNotInstalled_PersistsNewAgentToState")
    void resolve_ConfiguredAgentNotInstalled_PersistsNewAgentToState() {
        GlobalSettingsState mockState = mock(GlobalSettingsState.class);
        when(mockState.getAiAgent()).thenReturn("JETBRAINS_AI_ASSISTANT");

        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {

            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(
                    List.of(AiAgent.GITHUB_COPILOT));
            agentMock.when(() -> AiAgent.tryResolveConfigured("JETBRAINS_AI_ASSISTANT"))
                    .thenReturn(Optional.of(AiAgent.JETBRAINS_AI_ASSISTANT));
            agentMock.when(() -> AiAgent.resolveBestInstalledAgent(List.of(AiAgent.GITHUB_COPILOT)))
                    .thenReturn(Optional.of(AiAgent.GITHUB_COPILOT));
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");

            AiAgentLoginResolver.resolve(null, mockState);

            // Verify the state was updated with the fallback agent
            org.mockito.Mockito.verify(mockState).setAiAgent(AiAgent.GITHUB_COPILOT.name());
        }
    }

    @Test
    @DisplayName("resolve_ConfiguredAgentUnrecognized_DefaultsToCopilot")
    void resolve_ConfiguredAgentUnrecognized_DefaultsToCopilot() {
        GlobalSettingsState mockState = mock(GlobalSettingsState.class);
        when(mockState.getAiAgent()).thenReturn("FUTURE_AGENT");

        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {

            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(
                    List.of(AiAgent.GITHUB_COPILOT));
            agentMock.when(() -> AiAgent.tryResolveConfigured("FUTURE_AGENT"))
                    .thenReturn(Optional.empty());
            agentMock.when(AiAgent::computeVersionBasedDefault)
                    .thenReturn(AiAgent.GITHUB_COPILOT);
            agentMock.when(() -> AiAgent.resolveBestInstalledAgent(List.of(AiAgent.GITHUB_COPILOT)))
                    .thenReturn(Optional.of(AiAgent.GITHUB_COPILOT));
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, mockState);

            assertNotNull(resolution);
            assertEquals(AiAgent.GITHUB_COPILOT, resolution.getAgent());
        }
    }

    // ===== Edge cases =====

    @Test
    @DisplayName("resolve_NullAiAgentInState_UsesVersionBasedDefault")
    void resolve_NullAiAgentInState_UsesVersionBasedDefault() {
        GlobalSettingsState mockState = mock(GlobalSettingsState.class);
        when(mockState.getAiAgent()).thenReturn(null);

        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {

            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(
                    List.of(AiAgent.GITHUB_COPILOT));
            agentMock.when(() -> AiAgent.tryResolveConfigured(null))
                    .thenReturn(Optional.empty());
            agentMock.when(AiAgent::computeVersionBasedDefault)
                    .thenReturn(AiAgent.GITHUB_COPILOT);
            agentMock.when(() -> AiAgent.resolveBestInstalledAgent(List.of(AiAgent.GITHUB_COPILOT)))
                    .thenReturn(Optional.of(AiAgent.GITHUB_COPILOT));
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, mockState);

            assertNotNull(resolution);
            assertEquals(AiAgent.GITHUB_COPILOT, resolution.getAgent());
        }
    }

    @Test
    @DisplayName("resolve_BlankAiAgentInState_UsesVersionBasedDefault")
    void resolve_BlankAiAgentInState_UsesVersionBasedDefault() {
        GlobalSettingsState mockState = mock(GlobalSettingsState.class);
        when(mockState.getAiAgent()).thenReturn("");

        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {

            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(
                    List.of(AiAgent.GITHUB_COPILOT));
            agentMock.when(() -> AiAgent.tryResolveConfigured(""))
                    .thenReturn(Optional.empty());
            agentMock.when(AiAgent::computeVersionBasedDefault)
                    .thenReturn(AiAgent.GITHUB_COPILOT);
            agentMock.when(() -> AiAgent.resolveBestInstalledAgent(List.of(AiAgent.GITHUB_COPILOT)))
                    .thenReturn(Optional.of(AiAgent.GITHUB_COPILOT));
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, mockState);

            assertNotNull(resolution);
            assertEquals(AiAgent.GITHUB_COPILOT, resolution.getAgent());
        }
    }
    // ===== Scenario: assistant saved explicitly on the signed-out settings page =====

    /** Real settings with {@code agent} saved before login (and the explicit-choice flag set). */
    private static GlobalSettingsState chosenBeforeLogin(AiAgent agent) {
        GlobalSettingsState state = new GlobalSettingsState();
        state.setAiAgent(agent.name());
        state.setMcpAuthMode("TOKEN");
        state.setAiAgentChosenBeforeLogin(true);
        return state;
    }

    @Test
    @DisplayName("Chosen before login and installed -> kept even when another assistant ranks higher")
    void chosenBeforeLogin_Installed_IsKept() {
        GlobalSettingsState state = chosenBeforeLogin(AiAgent.GITHUB_COPILOT);
        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class, CALLS_REAL_METHODS)) {
            agentMock.when(() -> AiAgent.installedAgents(any()))
                    .thenReturn(List.of(AiAgent.GITHUB_COPILOT, AiAgent.JETBRAINS_AI_ASSISTANT));
            agentMock.when(AiAgent::preferenceOrder)
                    .thenReturn(List.of(AiAgent.JETBRAINS_AI_ASSISTANT, AiAgent.GITHUB_COPILOT));

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, state);

            assertEquals(AiAgent.GITHUB_COPILOT, resolution.getAgent());
            assertNull(resolution.getNoticeMessage());
            assertFalse(resolution.isMcpSetupSkipped());
        }
        assertEquals("GITHUB_COPILOT", state.getAiAgent());
        assertEquals("TOKEN", state.getMcpAuthMode(), "the saved auth mode is kept");
        assertFalse(state.isAiAgentChosenBeforeLogin(), "consumed by this sign-in");
    }

    @Test
    @DisplayName("Chosen before login, missing, the other assistant installed -> choice kept, install explained, MCP setup skipped")
    void chosenBeforeLogin_MissingOtherInstalled_KeptAndSkipped() {
        GlobalSettingsState state = chosenBeforeLogin(AiAgent.JETBRAINS_AI_ASSISTANT);
        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class, CALLS_REAL_METHODS);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(List.of(AiAgent.GITHUB_COPILOT));
            agentMock.when(AiAgent::preferenceOrder)
                    .thenReturn(List.of(AiAgent.JETBRAINS_AI_ASSISTANT, AiAgent.GITHUB_COPILOT));
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, state);

            assertEquals(AiAgent.JETBRAINS_AI_ASSISTANT, resolution.getAgent(), "not auto-switched to Copilot");
            assertTrue(resolution.isMcpSetupSkipped());
            assertTrue(resolution.getNoticeMessage().contains("JetBrains AI Assistant is selected"), resolution.getNoticeMessage());
            assertTrue(resolution.getNoticeMessage().contains("Settings > Plugins > Marketplace"), resolution.getNoticeMessage());
            assertTrue(resolution.getNoticeMessage().contains("left unchanged"), resolution.getNoticeMessage());
            assertNotNull(resolution.getNoticeTitle());
        }
        assertEquals("JETBRAINS_AI_ASSISTANT", state.getAiAgent(), "the saved choice is kept");
        assertEquals("TOKEN", state.getMcpAuthMode());
        assertFalse(state.isAiAgentChosenBeforeLogin());
    }

    @Test
    @DisplayName("Chosen before login, neither assistant installed -> choice kept (not the version default), MCP setup skipped")
    void chosenBeforeLogin_NeitherInstalled_KeptAndSkipped() {
        GlobalSettingsState state = chosenBeforeLogin(AiAgent.GITHUB_COPILOT);
        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class, CALLS_REAL_METHODS);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(List.of());
            agentMock.when(AiAgent::computeVersionBasedDefault).thenReturn(AiAgent.JETBRAINS_AI_ASSISTANT);
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, state);

            assertEquals(AiAgent.GITHUB_COPILOT, resolution.getAgent());
            assertTrue(resolution.isMcpSetupSkipped());
            assertTrue(resolution.getNoticeMessage().contains("GitHub Copilot is selected"), resolution.getNoticeMessage());
        }
        assertEquals("GITHUB_COPILOT", state.getAiAgent());
        assertFalse(state.isAiAgentChosenBeforeLogin());
    }

    @Test
    @DisplayName("No explicit choice -> automatic selection as before (missing agent replaced by the installed one)")
    void noExplicitChoice_AutoSelectionUnchanged() {
        GlobalSettingsState state = new GlobalSettingsState();
        state.setAiAgent("JETBRAINS_AI_ASSISTANT");
        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class, CALLS_REAL_METHODS);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(List.of(AiAgent.GITHUB_COPILOT));
            agentMock.when(AiAgent::preferenceOrder)
                    .thenReturn(List.of(AiAgent.JETBRAINS_AI_ASSISTANT, AiAgent.GITHUB_COPILOT));
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");

            AiAgentResolution resolution = AiAgentLoginResolver.resolve(null, state);

            assertEquals(AiAgent.GITHUB_COPILOT, resolution.getAgent());
            assertFalse(resolution.isMcpSetupSkipped());
        }
        assertEquals("GITHUB_COPILOT", state.getAiAgent());
    }

    @Test
    @DisplayName("A choice saved before sign-in is used by one sign-in; the next replaces a still-missing assistant")
    void chosenBeforeLogin_SecondLogin_ReplacesMissingAssistant() {
        GlobalSettingsState state = chosenBeforeLogin(AiAgent.JETBRAINS_AI_ASSISTANT);
        try (MockedStatic<AiAgent> agentMock = mockStatic(AiAgent.class, CALLS_REAL_METHODS);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
            agentMock.when(() -> AiAgent.installedAgents(any())).thenReturn(List.of(AiAgent.GITHUB_COPILOT));
            agentMock.when(AiAgent::preferenceOrder)
                    .thenReturn(List.of(AiAgent.JETBRAINS_AI_ASSISTANT, AiAgent.GITHUB_COPILOT));
            utilsMock.when(Utils::getPluginDisplayName).thenReturn("Test Plugin");
            assertTrue(AiAgentLoginResolver.resolve(null, state).isMcpSetupSkipped());

            AiAgentResolution second = AiAgentLoginResolver.resolve(null, state);
            assertEquals(AiAgent.GITHUB_COPILOT, second.getAgent());
            assertFalse(second.isMcpSetupSkipped(), "MCP is set up for the installed assistant");
        }
        assertEquals("GITHUB_COPILOT", state.getAiAgent());
        assertFalse(state.isAiAgentChosenBeforeLogin());
    }
}
