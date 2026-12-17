package com.checkmarx.intellij.devassist.selfhealing;

import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.stubbing.Answer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class SelfHealingPluginManagerTest {

    private static final List<String> MARKETPLACE_ADD = Arrays.asList("plugin", "marketplace", "add", "x");
    private static final List<String> INSTALL = Arrays.asList("plugin", "install", "x");

    private static final class FakeAssistant implements SelfHealingAssistant {
        private final String name;
        private final boolean installed;
        private final boolean cli;

        FakeAssistant(String name, boolean installed, boolean cli) {
            this.name = name;
            this.installed = installed;
            this.cli = cli;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public List<String> getExecutables(boolean windows) {
            return Collections.singletonList(name);
        }

        @Override
        public Resource getInstalledMessage() {
            return Resource.CLAUDE_PLUGIN_INSTALLED;
        }

        @Override
        public boolean isPluginInstalled() {
            return installed;
        }

        @Override
        public List<List<String>> getInstallCommands() {
            return Arrays.asList(MARKETPLACE_ADD, INSTALL);
        }
    }

    /** A status as "KIND:text"; the mocked bundle renders a message as "KEY|param|param". */
    private static String describe(SelfHealingPluginManager.Status status) {
        return status.getKind() + ":" + status.getText();
    }

    private static List<String> run(List<SelfHealingAssistant> assistants, boolean install, Answer<AssistantCli.Result> cliRun,
                                    List<List<String>> executed) {
        Application application = mock(Application.class);
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(application).invokeLater(any(Runnable.class));
        GlobalSettingsState settings = mock(GlobalSettingsState.class);
        when(settings.isSelfHealingEnabled()).thenReturn(true);

        try (MockedStatic<ApplicationManager> applicationManager = mockStatic(ApplicationManager.class);
             MockedStatic<GlobalSettingsState> state = mockStatic(GlobalSettingsState.class);
             MockedStatic<Bundle> bundle = mockStatic(Bundle.class, invocation -> Arrays.stream(invocation.getArguments())
                     .map(String::valueOf).collect(Collectors.joining("|")));
             MockedStatic<AssistantCli> cli = mockStatic(AssistantCli.class)) {
            applicationManager.when(ApplicationManager::getApplication).thenReturn(application);
            state.when(GlobalSettingsState::getInstance).thenReturn(settings);
            cli.when(() -> AssistantCli.isAvailable(any())).thenAnswer(invocation ->
                    ((FakeAssistant) invocation.getArgument(0)).cli);
            cli.when(() -> AssistantCli.run(any(), anyLong(), anyList())).thenAnswer(invocation -> {
                executed.add(invocation.getArgument(2));
                return cliRun.answer(invocation);
            });

            List<String> statuses = new ArrayList<>();
            Consumer<SelfHealingPluginManager.Status> collect = status -> statuses.add(describe(status));
            if (install) {
                SelfHealingPluginManager.install(collect, assistants);
            } else {
                SelfHealingPluginManager.checkPlugin(collect, assistants);
            }
            return statuses;
        }
    }

    private static final Answer<AssistantCli.Result> OK = invocation -> new AssistantCli.Result(true, false, "");

    private static List<String> install(List<SelfHealingAssistant> assistants, Answer<AssistantCli.Result> cliRun) {
        return run(assistants, true, cliRun, new ArrayList<>());
    }

    @Test
    @DisplayName("install_ReportsProgressThenSuccessAndRunsEachCommandWithTheTimeout")
    void install_ReportsProgressThenSuccessAndRunsEachCommandWithTheTimeout() {
        List<List<String>> executed = new ArrayList<>();
        List<Long> timeouts = new ArrayList<>();

        List<String> statuses = run(Collections.singletonList(new FakeAssistant("Codex", false, true)), true, invocation -> {
            timeouts.add(invocation.getArgument(1));
            return new AssistantCli.Result(true, false, "");
        }, executed);

        assertEquals(Arrays.asList(MARKETPLACE_ADD, INSTALL), executed);
        assertTrue(timeouts.stream().allMatch(timeout -> timeout == 180L), timeouts.toString());
        assertEquals(Arrays.asList("PROGRESS:DEV_ASSIST_PLUGIN_INSTALLING|Codex", "SUCCESS:CLAUDE_PLUGIN_INSTALLED"), statuses);
    }

    @Test
    @DisplayName("install_ReportsAnErrorWhenTheCliFailsTimesOutOrCannotBeRun")
    void install_ReportsAnErrorWhenTheCliFailsTimesOutOrCannotBeRun() {
        List<SelfHealingAssistant> codex = Collections.singletonList(new FakeAssistant("Codex", false, true));
        List<String> failed = Arrays.asList("PROGRESS:DEV_ASSIST_PLUGIN_INSTALLING|Codex",
                "ERROR:DEV_ASSIST_PLUGIN_INSTALL_FAILED|Codex");

        assertEquals(failed, install(codex, invocation -> new AssistantCli.Result(false, false, "something went wrong")));
        assertEquals(failed, install(codex, invocation -> new AssistantCli.Result(false, true, "")));
        assertEquals(failed, install(codex, invocation -> {
            throw new IOException("cannot start");
        }));
    }

    @Test
    @DisplayName("install_ContinuesWhenOnlyTheMarketplaceStepFails")
    void install_ContinuesWhenOnlyTheMarketplaceStepFails() {
        List<String> statuses = install(Collections.singletonList(new FakeAssistant("Codex", false, true)),
                invocation -> new AssistantCli.Result(!MARKETPLACE_ADD.equals(invocation.getArgument(2)), false, ""));

        assertEquals("SUCCESS:CLAUDE_PLUGIN_INSTALLED", statuses.get(1));
    }

    @Test
    @DisplayName("install_TreatsAnAlreadyInstalledOutputAsSuccess")
    void install_TreatsAnAlreadyInstalledOutputAsSuccess() {
        List<String> statuses = install(Collections.singletonList(new FakeAssistant("Codex", false, true)),
                invocation -> new AssistantCli.Result(false, false, "Error: plugin is ALREADY INSTALLED"));

        assertEquals("SUCCESS:DEV_ASSIST_PLUGIN_ALREADY_INSTALLED|Codex", statuses.get(1));
    }

    @Test
    @DisplayName("install_InstallsOnlyForTheAgentsInUseAndDoesNotRunTheCliForInstalledOnes")
    void install_InstallsOnlyForTheAgentsInUseAndDoesNotRunTheCliForInstalledOnes() {
        List<List<String>> executed = new ArrayList<>();

        List<String> statuses = run(Arrays.asList(new FakeAssistant("Claude Code", true, true),
                new FakeAssistant("Codex", false, true), new FakeAssistant("Gemini", false, false)), true, OK, executed);

        assertEquals(2, executed.size());
        assertEquals(Arrays.asList("PROGRESS:DEV_ASSIST_PLUGIN_INSTALLING|Codex",
                "SUCCESS:DEV_ASSIST_PLUGIN_ALREADY_INSTALLED|Claude Code CLAUDE_PLUGIN_INSTALLED"), statuses);
    }

    @Test
    @DisplayName("install_OneAgentFailingDoesNotStopTheOthers")
    void install_OneAgentFailingDoesNotStopTheOthers() {
        List<List<String>> executed = new ArrayList<>();
        int[] calls = {0};

        List<String> statuses = run(Arrays.asList(new FakeAssistant("Claude Code", false, true),
                new FakeAssistant("Codex", false, true)), true,
                invocation -> new AssistantCli.Result(calls[0]++ >= 2, false, ""), executed);

        assertEquals(4, executed.size());
        assertEquals(Arrays.asList("PROGRESS:DEV_ASSIST_PLUGIN_INSTALLING|Claude Code",
                "PROGRESS:DEV_ASSIST_PLUGIN_INSTALLING|Codex",
                "ERROR:DEV_ASSIST_PLUGIN_INSTALL_FAILED|Claude Code CLAUDE_PLUGIN_INSTALLED"), statuses);
    }

    @Test
    @DisplayName("install_AddsTheSelfHealingStateWhenEveryAgentAlreadyHasThePlugin")
    void install_AddsTheSelfHealingStateWhenEveryAgentAlreadyHasThePlugin() {
        List<String> statuses = install(Arrays.asList(new FakeAssistant("Claude Code", true, false),
                new FakeAssistant("Codex", true, true)), OK);

        assertEquals(Collections.singletonList("SUCCESS:DEV_ASSIST_PLUGIN_ALREADY_INSTALLED|Claude Code "
                + "DEV_ASSIST_PLUGIN_ALREADY_INSTALLED|Codex DEV_ASSIST_SELF_HEALING_ACTIVE"), statuses);
    }

    @Test
    @DisplayName("install_ReportsNoCliWhenNoAgentIsInUse")
    void install_ReportsNoCliWhenNoAgentIsInUse() {
        List<List<String>> executed = new ArrayList<>();

        List<String> statuses = run(Arrays.asList(new FakeAssistant("Claude Code", false, false),
                new FakeAssistant("Codex", false, false)), true, OK, executed);

        assertTrue(executed.isEmpty());
        assertEquals(Collections.singletonList("ERROR:DEV_ASSIST_PLUGIN_CLI_NOT_INSTALLED|Claude Code, Codex"), statuses);
    }

    @Test
    @DisplayName("checkPlugin_IsReadyWhenEveryAgentInUseHasThePlugin")
    void checkPlugin_IsReadyWhenEveryAgentInUseHasThePlugin() {
        List<String> statuses = run(Arrays.asList(new FakeAssistant("Claude Code", true, true),
                new FakeAssistant("Codex", false, false)), false, OK, new ArrayList<>());

        assertEquals(Collections.singletonList("SUCCESS:DEV_ASSIST_PLUGIN_READY"), statuses);
    }

    @Test
    @DisplayName("checkPlugin_NamesTheAgentsInUseThatLackThePlugin")
    void checkPlugin_NamesTheAgentsInUseThatLackThePlugin() {
        List<String> statuses = run(Arrays.asList(new FakeAssistant("Claude Code", true, true),
                new FakeAssistant("Codex", false, true)), false, OK, new ArrayList<>());

        assertEquals(Collections.singletonList("ERROR:DEV_ASSIST_PLUGIN_NEEDED|Codex"), statuses);
    }

    @Test
    @DisplayName("checkPlugin_NamesEveryAgentWhenNoneIsInUse")
    void checkPlugin_NamesEveryAgentWhenNoneIsInUse() {
        List<String> statuses = run(Arrays.asList(new FakeAssistant("Claude Code", false, false),
                new FakeAssistant("Codex", false, false)), false, OK, new ArrayList<>());

        assertEquals(Collections.singletonList("ERROR:DEV_ASSIST_PLUGIN_NEEDED|Claude Code, Codex"), statuses);
    }

    @Test
    @DisplayName("installFromSettings_RejectsASecondInstallWhileOneIsRunning")
    void installFromSettings_RejectsASecondInstallWhileOneIsRunning() {
        List<Runnable> queued = new ArrayList<>();
        Application application = mock(Application.class);
        when(application.executeOnPooledThread(any(Runnable.class))).thenAnswer(invocation -> {
            queued.add(invocation.getArgument(0));
            return null;
        });

        try (MockedStatic<ApplicationManager> applicationManager = mockStatic(ApplicationManager.class);
             MockedStatic<SelfHealingPluginManager> manager = mockStatic(SelfHealingPluginManager.class,
                     invocation -> invocation.getMethod().getName().equals("install") ? null : invocation.callRealMethod())) {
            applicationManager.when(ApplicationManager::getApplication).thenReturn(application);

            assertTrue(SelfHealingPluginManager.installFromSettings(ignored -> { }));
            assertFalse(SelfHealingPluginManager.installFromSettings(ignored -> fail("a second install must not start")));
            assertEquals(1, queued.size());

            queued.get(0).run();

            assertTrue(SelfHealingPluginManager.installFromSettings(ignored -> { }));
        }
    }

    @Test
    @DisplayName("isAlreadyInstalledOutput_MatchesCliWording")
    void isAlreadyInstalledOutput_MatchesCliWording() {
        assertTrue(SelfHealingPluginManager.isAlreadyInstalledOutput("Error: plugin is ALREADY INSTALLED"));
        assertFalse(SelfHealingPluginManager.isAlreadyInstalledOutput("network timeout"));
        assertFalse(SelfHealingPluginManager.isAlreadyInstalledOutput(null));
    }
}
