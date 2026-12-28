package com.checkmarx.intellij.devassist.selfhealing;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodexAssistantTest {

    private static final Path CACHE = Paths.get("codex", "plugins", "cache");
    private static final Path FOLDER = CACHE.resolve("cx-devassist-marketplace").resolve("cx-devassist");

    private static boolean exists(Path folder) {
        return FOLDER.equals(folder);
    }

    @Test
    @DisplayName("isPluginRecorded_TrueWhenTheEnabledPluginFolderExists")
    void isPluginRecorded_TrueWhenTheEnabledPluginFolderExists() {
        String toml = "model = \"gpt-5\"\n\n[plugins.\"cx-devassist@cx-devassist-marketplace\"]\nenabled = true\n";
        assertTrue(CodexAssistant.isPluginRecorded(toml, CACHE, CodexAssistantTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_TrueWithoutAnEnabledKeyWithSingleQuotesAndCrLf")
    void isPluginRecorded_TrueWithoutAnEnabledKeyWithSingleQuotesAndCrLf() {
        String toml = "\uFEFF[plugins.'CX-DEVASSIST@cx-devassist-marketplace']\r\n";
        assertTrue(CodexAssistant.isPluginRecorded(toml, CACHE, p -> p.equals(
                CACHE.resolve("cx-devassist-marketplace").resolve("CX-DEVASSIST"))));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseWhenDisabled")
    void isPluginRecorded_FalseWhenDisabled() {
        String toml = "[plugins.\"cx-devassist@cx-devassist-marketplace\"]\nenabled = false\n";
        assertFalse(CodexAssistant.isPluginRecorded(toml, CACHE, CodexAssistantTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_DisabledStateDoesNotLeakIntoTheNextPluginTable")
    void isPluginRecorded_DisabledStateDoesNotLeakIntoTheNextPluginTable() {
        String toml = "[plugins.\"other@market\"]\nenabled = false\n\n"
                + "[plugins.\"cx-devassist@cx-devassist-marketplace\"]\nenabled = true\n";
        assertTrue(CodexAssistant.isPluginRecorded(toml, CACHE, CodexAssistantTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseWhenTheFolderIsMissingOrOnlyOtherPluginsAreListed")
    void isPluginRecorded_FalseWhenTheFolderIsMissingOrOnlyOtherPluginsAreListed() {
        String toml = "[plugins.\"cx-devassist@cx-devassist-marketplace\"]\nenabled = true\n";
        assertFalse(CodexAssistant.isPluginRecorded(toml, CACHE, p -> false));
        assertFalse(CodexAssistant.isPluginRecorded(
                "[plugins.\"postman@openai-curated\"]\nenabled = true\n", CACHE, CodexAssistantTest::exists));
        assertFalse(CodexAssistant.isPluginRecorded(
                "[plugins.\"cx-devassist@cx-devassist-marketplace\".settings]\nenabled = true\n", CACHE, CodexAssistantTest::exists));
    }

    @Test
    @DisplayName("isPluginRecorded_FalseForMissingOrEmptyConfig")
    void isPluginRecorded_FalseForMissingOrEmptyConfig() {
        assertFalse(CodexAssistant.isPluginRecorded(null, CACHE, CodexAssistantTest::exists));
        assertFalse(CodexAssistant.isPluginRecorded("", CACHE, CodexAssistantTest::exists));
    }

    @Test
    @DisplayName("installCommands_AddTheMarketplaceThenAddThePlugin")
    void installCommands_AddTheMarketplaceThenAddThePlugin() {
        assertEquals(Arrays.asList(
                Arrays.asList("plugin", "marketplace", "add", "Checkmarx/cx-agentic-ai"),
                Arrays.asList("plugin", "add", "cx-devassist@cx-devassist-marketplace")),
                new CodexAssistant().getInstallCommands());
    }

    @Test
    @DisplayName("executables_PreferTheNativeBinaryOnWindows")
    void executables_PreferTheNativeBinaryOnWindows() {
        assertEquals(Arrays.asList("codex.exe", "codex.cmd"), new CodexAssistant().getExecutables(true));
        assertEquals(Collections.singletonList("codex"), new CodexAssistant().getExecutables(false));
    }
}
