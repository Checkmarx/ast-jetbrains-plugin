package com.checkmarx.intellij.devassist.claude;

import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.stubbing.Answer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class ClaudeDevAssistPluginManagerTest {

    private static final String INSTALL_PATH = "C:\\Users\\me\\.claude\\plugins\\cache\\cx-devassist-marketplace\\cx-devassist\\1.0.4";

    private static boolean exists(String path) {
        return INSTALL_PATH.equals(path);
    }

    private static String installed(String key, String installPath) {
        return "{\"version\":2,\"plugins\":{\"" + key + "\":[{\"scope\":\"user\",\"installPath\":\"" + installPath.replace("\\", "\\\\") + "\"}]}}";
    }

    @Test
    @DisplayName("isPluginRecorded_TrueWhenCxDevAssistInstallPathExists")
    void isPluginRecorded_TrueWhenCxDevAssistInstallPathExists() {
        assertTrue(ClaudeDevAssistPluginManager.isPluginRecorded(
                installed("cx-devassist@cx-devassist-marketplace", INSTALL_PATH), null, ClaudeDevAssistPluginManagerTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_TrueForAnyMarketplace")
    void isPluginRecorded_TrueForAnyMarketplace() {
        assertTrue(ClaudeDevAssistPluginManager.isPluginRecorded(
                installed("CX-DEVASSIST@other-marketplace", INSTALL_PATH), null, ClaudeDevAssistPluginManagerTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseWhenInstallPathIsMissing")
    void isPluginRecorded_FalseWhenInstallPathIsMissing() {
        assertFalse(ClaudeDevAssistPluginManager.isPluginRecorded(
                installed("cx-devassist@cx-devassist-marketplace", "C:\\gone"), null, ClaudeDevAssistPluginManagerTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseWhenSwitchedOffInSettings")
    void isPluginRecorded_FalseWhenSwitchedOffInSettings() {
        String settings = "{\"enabledPlugins\":{\"cx-devassist@cx-devassist-marketplace\":false}}";
        assertFalse(ClaudeDevAssistPluginManager.isPluginRecorded(
                installed("cx-devassist@cx-devassist-marketplace", INSTALL_PATH), settings, ClaudeDevAssistPluginManagerTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseWhenOnlyOtherPluginsOrSyncedCopy")
    void isPluginRecorded_FalseWhenOnlyOtherPluginsOrSyncedCopy() {
        assertFalse(ClaudeDevAssistPluginManager.isPluginRecorded(
                installed("postman@claude-plugins-official", INSTALL_PATH), null, ClaudeDevAssistPluginManagerTest::exists));
        assertFalse(ClaudeDevAssistPluginManager.isPluginRecorded(
                installed("cx-devassist@synced", INSTALL_PATH), null, p -> false));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseForEmptyOrBadInput")
    void isPluginRecorded_FalseForEmptyOrBadInput() {
        assertFalse(ClaudeDevAssistPluginManager.isPluginRecorded("not json", null, ClaudeDevAssistPluginManagerTest::exists));
        assertFalse(ClaudeDevAssistPluginManager.isPluginRecorded("", null, ClaudeDevAssistPluginManagerTest::exists));
        assertFalse(ClaudeDevAssistPluginManager.isPluginRecorded(null, null, ClaudeDevAssistPluginManagerTest::exists));
    }

    @Test
    @DisplayName("isAlreadyInstalledOutput_MatchesCliWording")
    void isAlreadyInstalledOutput_MatchesCliWording() {
        assertTrue(ClaudeDevAssistPluginManager.isAlreadyInstalledOutput("Error: plugin is ALREADY INSTALLED"));
        assertFalse(ClaudeDevAssistPluginManager.isAlreadyInstalledOutput("network timeout"));
        assertFalse(ClaudeDevAssistPluginManager.isAlreadyInstalledOutput(null));
    }

    @Test
    @DisplayName("findIn_FindsClaudeOnPathOrInLocalBin")
    void findIn_FindsClaudeOnPathOrInLocalBin(@TempDir Path tmp) throws IOException {
        Path onPath = Files.createDirectories(tmp.resolve("path"));
        Path home = tmp.resolve("home");
        Path localBin = Files.createDirectories(home.resolve(".local").resolve("bin"));
        Files.createFile(localBin.resolve("claude"));
        Files.createFile(onPath.resolve("claude.exe"));

        assertEquals(onPath.resolve("claude.exe").toString(),
                ClaudeCodeCli.findIn(onPath.toString(), home.toString(), true));
        // not on PATH: the native install folder is still found
        assertEquals(localBin.resolve("claude").toString(),
                ClaudeCodeCli.findIn(tmp.resolve("empty").toString(), home.toString(), false));
        assertNull(ClaudeCodeCli.findIn(tmp.resolve("empty").toString(), tmp.resolve("nohome").toString(), false));
    }

    private static List<ClaudeDevAssistPluginManager.Kind> kinds(List<ClaudeDevAssistPluginManager.Status> statuses) {
        return statuses.stream().map(ClaudeDevAssistPluginManager.Status::getKind).collect(Collectors.toList());
    }

    private static List<ClaudeDevAssistPluginManager.Status> install(Answer<ClaudeCodeCli.Result> cliRun) throws Exception {
        List<Runnable> queued = new ArrayList<>();
        Application application = mock(Application.class);
        when(application.executeOnPooledThread(any(Runnable.class))).thenAnswer(invocation -> {
            queued.add(invocation.getArgument(0));
            return null;
        });
        doAnswer(invocation -> {
            ((Runnable) invocation.getArgument(0)).run();
            return null;
        }).when(application).invokeLater(any(Runnable.class));

        try (MockedStatic<ApplicationManager> applicationManager = mockStatic(ApplicationManager.class);
             MockedStatic<Bundle> bundle = mockStatic(Bundle.class);
             MockedStatic<ClaudeCodeCli> cli = mockStatic(ClaudeCodeCli.class);
             MockedStatic<ClaudeDevAssistPluginManager> manager =
                     mockStatic(ClaudeDevAssistPluginManager.class, CALLS_REAL_METHODS)) {
            applicationManager.when(ApplicationManager::getApplication).thenReturn(application);
            bundle.when(() -> Bundle.message(any(Resource.class))).thenAnswer(invocation -> invocation.<Resource>getArgument(0).name());
            manager.when(ClaudeDevAssistPluginManager::isPluginInstalled).thenReturn(false);
            cli.when(ClaudeCodeCli::isAvailable).thenReturn(true);
            cli.when(() -> ClaudeCodeCli.run(anyLong(), any(String[].class))).thenAnswer(cliRun);

            List<ClaudeDevAssistPluginManager.Status> statuses = new ArrayList<>();
            assertTrue(ClaudeDevAssistPluginManager.installFromSettings(statuses::add));
            assertFalse(ClaudeDevAssistPluginManager.installFromSettings(ignored -> fail("a second install must not start")));
            assertEquals(1, queued.size());

            queued.get(0).run();

            assertTrue(ClaudeDevAssistPluginManager.installFromSettings(ignored -> { }));
            queued.get(1).run();
            return statuses;
        }
    }

    @Test
    @DisplayName("installFromSettings_ReportsProgressThenSuccessAndRunsEachCliCommandWithTheTimeout")
    void installFromSettings_ReportsProgressThenSuccessAndRunsEachCliCommandWithTheTimeout() throws Exception {
        List<Long> timeouts = new ArrayList<>();

        List<ClaudeDevAssistPluginManager.Status> statuses = install(invocation -> {
            timeouts.add(invocation.getArgument(0));
            return new ClaudeCodeCli.Result(true, false, "");
        });

        assertEquals(Arrays.asList(ClaudeDevAssistPluginManager.Kind.PROGRESS, ClaudeDevAssistPluginManager.Kind.SUCCESS), kinds(statuses));
        assertFalse(timeouts.isEmpty());
        assertTrue(timeouts.stream().allMatch(timeout -> timeout == 180L), timeouts.toString());
    }

    @Test
    @DisplayName("installFromSettings_ReportsAnErrorAndAllowsANewInstallWhenTheCliFails")
    void installFromSettings_ReportsAnErrorAndAllowsANewInstallWhenTheCliFails() throws Exception {
        List<ClaudeDevAssistPluginManager.Status> statuses =
                install(invocation -> new ClaudeCodeCli.Result(false, false, "something went wrong"));

        assertEquals(Arrays.asList(ClaudeDevAssistPluginManager.Kind.PROGRESS, ClaudeDevAssistPluginManager.Kind.ERROR), kinds(statuses));
    }

    @Test
    @DisplayName("installFromSettings_ReportsAnErrorAndAllowsANewInstallWhenTheCliTimesOut")
    void installFromSettings_ReportsAnErrorAndAllowsANewInstallWhenTheCliTimesOut() throws Exception {
        List<ClaudeDevAssistPluginManager.Status> statuses =
                install(invocation -> new ClaudeCodeCli.Result(false, true, ""));

        assertEquals(Arrays.asList(ClaudeDevAssistPluginManager.Kind.PROGRESS, ClaudeDevAssistPluginManager.Kind.ERROR), kinds(statuses));
    }

    @Test
    @DisplayName("installFromSettings_ReportsAnErrorAndAllowsANewInstallWhenTheCliCannotBeRun")
    void installFromSettings_ReportsAnErrorAndAllowsANewInstallWhenTheCliCannotBeRun() throws Exception {
        List<ClaudeDevAssistPluginManager.Status> statuses = install(invocation -> {
            throw new IOException("cannot start");
        });

        assertEquals(Arrays.asList(ClaudeDevAssistPluginManager.Kind.PROGRESS, ClaudeDevAssistPluginManager.Kind.ERROR), kinds(statuses));
    }

}
