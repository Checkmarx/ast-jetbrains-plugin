package com.checkmarx.intellij.devassist.selfhealing;

import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.utils.Utils;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Codex. The plugin is enabled in {@code ~/.codex/config.toml} ({@code [plugins."cx-devassist@…"]}) and cached
 * under {@code ~/.codex/plugins/cache}, as in the VS Code extension. The terminal, Air and the other Codex hosts
 * share that folder.
 */
final class CodexAssistant implements SelfHealingAssistant {

    private static final Logger LOG = Utils.getLogger(CodexAssistant.class);
    private static final Pattern PLUGIN_TABLE = Pattern.compile("^\\[\\s*plugins\\s*\\.\\s*(?:\"([^\"]+)\"|'([^']+)')\\s*]$");
    private static final Pattern DISABLED = Pattern.compile("^enabled\\s*=\\s*false\\b.*");

    @Override
    public String getName() {
        return "Codex";
    }

    @Override
    public List<String> getExecutables(boolean windows) {
        return windows ? Arrays.asList("codex.exe", "codex.cmd") : Arrays.asList("codex");
    }

    @Override
    public Resource getInstalledMessage() {
        return Resource.CODEX_PLUGIN_INSTALLED;
    }

    @Override
    public List<List<String>> getInstallCommands() {
        return Arrays.asList(
                Arrays.asList("plugin", "marketplace", "add", MARKETPLACE_SOURCE),
                Arrays.asList("plugin", "add", PLUGIN_REF));
    }

    @Override
    public boolean isPluginInstalled() {
        try {
            Path home = codexHome();
            Path config = home.resolve("config.toml");
            return isPluginRecorded(Files.isRegularFile(config) ? Files.readString(config) : null,
                    home.resolve("plugins").resolve("cache"), Files::isDirectory);
        } catch (IOException | RuntimeException e) {
            LOG.debug("Could not read the Codex plugin files: " + e.getMessage());
            return false;
        }
    }

    /** The Codex home directory: CODEX_HOME when set, otherwise ~/.codex. */
    static Path codexHome() {
        String override = System.getenv("CODEX_HOME");
        if (override != null && !override.isBlank()) {
            return Paths.get(override);
        }
        return Paths.get(System.getProperty("user.home"), ".codex");
    }

    /**
     * Pure check, testable without a file system: a cx-devassist plugin table (any marketplace) of config.toml
     * that is not {@code enabled = false} and whose folder {@code <cacheDir>/<marketplace>/<plugin>} exists.
     */
    static boolean isPluginRecorded(@Nullable String configToml, Path cacheDir, Predicate<Path> folderExists) {
        if (configToml == null) {
            return false;
        }
        Set<String> enabled = new LinkedHashSet<>();
        String current = null;
        for (String raw : configToml.split("\\r?\\n")) {
            String line = raw.replace("\uFEFF", "").trim();
            if (line.startsWith("[")) {
                Matcher table = PLUGIN_TABLE.matcher(line);
                String name = table.matches() ? (table.group(1) != null ? table.group(1) : table.group(2)) : null;
                current = name != null && name.toLowerCase(Locale.ROOT).startsWith(PLUGIN_KEY_PREFIX) ? name : null;
                if (current != null) {
                    enabled.add(current);
                }
            } else if (current != null && DISABLED.matcher(line).matches()) {
                enabled.remove(current);
            }
        }
        return enabled.stream().anyMatch(key -> folderExists.test(pluginFolder(cacheDir, key)));
    }

    private static Path pluginFolder(Path cacheDir, String key) {
        int at = key.indexOf('@');
        return cacheDir.resolve(key.substring(at + 1)).resolve(key.substring(0, at));
    }
}
