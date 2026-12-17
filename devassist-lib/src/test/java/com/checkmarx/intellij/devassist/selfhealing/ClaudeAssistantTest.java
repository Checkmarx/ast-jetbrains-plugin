package com.checkmarx.intellij.devassist.selfhealing;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClaudeAssistantTest {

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
        assertTrue(ClaudeAssistant.isPluginRecorded(
                installed("cx-devassist@cx-devassist-marketplace", INSTALL_PATH), null, ClaudeAssistantTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_TrueForAnyMarketplace")
    void isPluginRecorded_TrueForAnyMarketplace() {
        assertTrue(ClaudeAssistant.isPluginRecorded(
                installed("CX-DEVASSIST@other-marketplace", INSTALL_PATH), null, ClaudeAssistantTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseWhenInstallPathIsMissing")
    void isPluginRecorded_FalseWhenInstallPathIsMissing() {
        assertFalse(ClaudeAssistant.isPluginRecorded(
                installed("cx-devassist@cx-devassist-marketplace", "C:\\gone"), null, ClaudeAssistantTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseWhenSwitchedOffInSettings")
    void isPluginRecorded_FalseWhenSwitchedOffInSettings() {
        String settings = "{\"enabledPlugins\":{\"cx-devassist@cx-devassist-marketplace\":false}}";
        assertFalse(ClaudeAssistant.isPluginRecorded(
                installed("cx-devassist@cx-devassist-marketplace", INSTALL_PATH), settings, ClaudeAssistantTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseWhenOnlyOtherPluginsOrSyncedCopy")
    void isPluginRecorded_FalseWhenOnlyOtherPluginsOrSyncedCopy() {
        assertFalse(ClaudeAssistant.isPluginRecorded(
                installed("postman@claude-plugins-official", INSTALL_PATH), null, ClaudeAssistantTest::exists));
        assertFalse(ClaudeAssistant.isPluginRecorded(
                installed("cx-devassist@synced", INSTALL_PATH), null, p -> false));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseForEmptyOrBadInput")
    void isPluginRecorded_FalseForEmptyOrBadInput() {
        assertFalse(ClaudeAssistant.isPluginRecorded("not json", null, ClaudeAssistantTest::exists));
        assertFalse(ClaudeAssistant.isPluginRecorded("", null, ClaudeAssistantTest::exists));
        assertFalse(ClaudeAssistant.isPluginRecorded(null, null, ClaudeAssistantTest::exists));
    }
}
