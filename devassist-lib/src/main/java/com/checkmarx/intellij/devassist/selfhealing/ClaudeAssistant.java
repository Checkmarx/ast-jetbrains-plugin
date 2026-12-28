package com.checkmarx.intellij.devassist.selfhealing;

import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.utils.Utils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Claude Code. The plugin is recorded in {@code ~/.claude/plugins/installed_plugins.json}, as in the VS Code extension. */
final class ClaudeAssistant implements SelfHealingAssistant {

    private static final Logger LOG = Utils.getLogger(ClaudeAssistant.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public String getName() {
        return "Claude Code";
    }

    @Override
    public List<String> getExecutables(boolean windows) {
        return Collections.singletonList(windows ? "claude.exe" : "claude");
    }

    @Override
    public Resource getInstalledMessage() {
        return Resource.CLAUDE_PLUGIN_INSTALLED;
    }

    /**
     * Reads {@code ~/.claude/plugins/installed_plugins.json}: a "cx-devassist@…" entry (any marketplace) whose
     * installPath exists and that is not switched off in {@code ~/.claude/settings.json}.
     */
    @Override
    public boolean isPluginInstalled() {
        try {
            Path claudeDir = claudeConfigDir();
            return isPluginRecorded(readIfExists(claudeDir.resolve("plugins").resolve("installed_plugins.json")),
                    readIfExists(claudeDir.resolve("settings.json")),
                    path -> Files.exists(Paths.get(path)));
        } catch (IOException | RuntimeException e) {
            LOG.debug("Could not read the Claude Code plugin files: " + e.getMessage());
            return false;
        }
    }

    /** The Claude Code config directory: CLAUDE_CONFIG_DIR when set, otherwise ~/.claude. */
    static Path claudeConfigDir() {
        String override = System.getenv("CLAUDE_CONFIG_DIR");
        if (override != null && !override.isBlank()) {
            return Paths.get(override);
        }
        return Paths.get(System.getProperty("user.home"), ".claude");
    }

    static @Nullable String readIfExists(Path file) throws IOException {
        return Files.isRegularFile(file) ? new String(Files.readAllBytes(file), StandardCharsets.UTF_8) : null;
    }

    /**
     * Pure check, testable without a file system: {@code pathExists} tells whether an installPath is on disk.
     * A cx-devassist entry counts only if some install's installPath exists and the plugin is not set to
     * {@code false} in settings.json's enabledPlugins.
     */
    static boolean isPluginRecorded(@Nullable String installedPluginsJson, @Nullable String settingsJson,
                                    Predicate<String> pathExists) {
        if (installedPluginsJson == null || installedPluginsJson.isBlank()) {
            return false;
        }
        try {
            Set<String> disabled = disabledPlugins(settingsJson);
            Iterator<Map.Entry<String, JsonNode>> plugins = JSON.readTree(installedPluginsJson).path("plugins").fields();
            while (plugins.hasNext()) {
                Map.Entry<String, JsonNode> plugin = plugins.next();
                if (!plugin.getKey().toLowerCase(Locale.ROOT).startsWith(PLUGIN_KEY_PREFIX)
                        || disabled.contains(plugin.getKey())) {
                    continue;
                }
                JsonNode value = plugin.getValue();
                Iterable<JsonNode> installs = value.isArray() ? value : Collections.singletonList(value);
                for (JsonNode install : installs) {
                    String installPath = install.path("installPath").asText("");
                    if (!installPath.isEmpty() && pathExists.test(installPath)) {
                        return true;
                    }
                }
            }
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    /** The keys of settings.json enabledPlugins that are set to false. Unreadable settings disable nothing. */
    private static Set<String> disabledPlugins(@Nullable String settingsJson) {
        Set<String> disabled = new HashSet<>();
        if (settingsJson == null || settingsJson.isBlank()) {
            return disabled;
        }
        try {
            Iterator<Map.Entry<String, JsonNode>> enabled = JSON.readTree(settingsJson).path("enabledPlugins").fields();
            while (enabled.hasNext()) {
                Map.Entry<String, JsonNode> entry = enabled.next();
                if (entry.getValue().isBoolean() && !entry.getValue().booleanValue()) {
                    disabled.add(entry.getKey());
                }
            }
        } catch (IOException e) {
            // unreadable settings: nothing is known to be disabled
        }
        return disabled;
    }
}
