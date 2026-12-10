package com.checkmarx.intellij.devassist.claude;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

}
