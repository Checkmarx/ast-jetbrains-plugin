package com.checkmarx.intellij.devassist.claude;

import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.utils.Utils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.openapi.application.ApplicationManager;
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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Installs the Checkmarx Dev Assist plugin ({@code cx-devassist}) for Claude Code, with the same decisions and
 * messages as the VS Code extension (PR 1587). Results are reported as an inline status line in the settings
 * page, not as balloons, so the user sees them where they clicked.
 * <ul>
 *   <li>Turning Self-Healing on: plugin ready (success), or plugin not installed (error).</li>
 *   <li>Install link: already installed, CLI not installed, installed, or failed.</li>
 * </ul>
 * Nothing here runs on the EDT; reports are delivered on the EDT.
 */
public final class ClaudeDevAssistPluginManager {

    private static final Logger LOG = Utils.getLogger(ClaudeDevAssistPluginManager.class);

    /** The marketplace and plugin, as published in Checkmarx/cx-agentic-ai (.claude-plugin/marketplace.json). */
    static final String MARKETPLACE_SOURCE = "Checkmarx/cx-agentic-ai";
    static final String PLUGIN_REF = "cx-devassist@cx-devassist-marketplace";
    static final String PLUGIN_KEY_PREFIX = "cx-devassist@";

    private static final long INSTALL_TIMEOUT_SECONDS = 180;
    private static final AtomicBoolean INSTALL_RUNNING = new AtomicBoolean();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern ALREADY_INSTALLED = Pattern.compile("already installed", Pattern.CASE_INSENSITIVE);

    private ClaudeDevAssistPluginManager() {
    }

    /** How a status line is shown: progress (gray), success (green) or error (red). */
    public enum Kind { PROGRESS, SUCCESS, ERROR }

    /** One inline status line for the settings page. */
    public static final class Status {
        private final Kind kind;
        private final String text;

        Status(Kind kind, String text) {
            this.kind = kind;
            this.text = text;
        }

        public Kind getKind() {
            return kind;
        }

        public String getText() {
            return text;
        }
    }

    /** The "Install Checkmarx Dev Assist Plugin" link. {@code onStatus} is called on the EDT. */
    public static boolean installFromSettings(Consumer<Status> onStatus) {
        if (!INSTALL_RUNNING.compareAndSet(false, true)) {
            LOG.info("Checkmarx Dev Assist plugin install is already running; ignoring the request");
            return false;
        }
        try {
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                try {
                    install(onStatus);
                } finally {
                    INSTALL_RUNNING.set(false);
                }
            });
        } catch (RuntimeException e) {
            INSTALL_RUNNING.set(false);
            throw e;
        }
        return true;
    }

    /**
     * Called when the user turns Self-Healing ON: plugin ready (success), or plugin not installed (error).
     * {@code onStatus} is called on the EDT. Never throws.
     */
    public static void onSelfHealingTurnedOn(Consumer<Status> onStatus) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                if (isPluginInstalled()) {
                    report(onStatus, Kind.SUCCESS, Bundle.message(Resource.CLAUDE_PLUGIN_READY));
                } else {
                    report(onStatus, Kind.ERROR, Bundle.message(Resource.CLAUDE_PLUGIN_NEEDED));
                }
            } catch (RuntimeException e) {
                LOG.warn("Self-Healing turn-on check for Claude Code failed", e);
                report(onStatus, Kind.ERROR, Bundle.message(Resource.CLAUDE_PLUGIN_INSTALL_FAILED));
            }
        });
    }

    /** Install: already installed, else CLI check, then marketplace add and install. Runs off the EDT. */
    static void install(Consumer<Status> onStatus) {
        try {
            // 1. Already installed: say so, with the Self-Healing state
            if (isPluginInstalled()) {
                LOG.info("Checkmarx Dev Assist plugin is already installed for Claude Code");
                reportAlreadyInstalled(onStatus);
                return;
            }
            // 2. Not installed: the Claude Code CLI is needed to install it
            if (!ClaudeCodeCli.isAvailable()) {
                LOG.info("Claude Code CLI not installed on this machine; the Checkmarx Dev Assist plugin was not installed");
                report(onStatus, Kind.ERROR, Bundle.message(Resource.CLAUDE_CLI_NOT_INSTALLED));
                return;
            }
            // 3. CLI found: install the plugin with it
            report(onStatus, Kind.PROGRESS, Bundle.message(Resource.CLAUDE_PLUGIN_INSTALLING));
            // Usually the marketplace is already added; the install below reports any real problem.
            // Same arguments as the VS Code extension's cxDevAssistClaudePluginCliInstallArgs.
            ClaudeCodeCli.Result added = ClaudeCodeCli.run(INSTALL_TIMEOUT_SECONDS,
                    "plugin", "marketplace", "add", MARKETPLACE_SOURCE);
            if (!added.ok) {
                LOG.info("claude plugin marketplace add " + (added.timedOut ? "timed out" : "did not succeed")
                        + "; continuing with the install");
            }
            ClaudeCodeCli.Result installed = ClaudeCodeCli.run(INSTALL_TIMEOUT_SECONDS, "plugin", "install", PLUGIN_REF);
            if (installed.ok) {
                LOG.info("Installed the Checkmarx Dev Assist plugin for Claude Code");
                report(onStatus, Kind.SUCCESS, Bundle.message(Resource.CLAUDE_PLUGIN_INSTALLED));
            } else if (isAlreadyInstalledOutput(installed.output)) {
                reportAlreadyInstalled(onStatus);
            } else {
                LOG.warn(installed.timedOut
                        ? "Claude Code did not finish installing the Checkmarx Dev Assist plugin within "
                                + INSTALL_TIMEOUT_SECONDS + " seconds; it was stopped"
                        : "Could not install the Checkmarx Dev Assist plugin for Claude Code");
                report(onStatus, Kind.ERROR, Bundle.message(Resource.CLAUDE_PLUGIN_INSTALL_FAILED));
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOG.warn("Checkmarx Dev Assist plugin install for Claude Code failed", e);
            report(onStatus, Kind.ERROR, Bundle.message(Resource.CLAUDE_PLUGIN_INSTALL_FAILED));
        }
    }

    /**
     * True when Claude Code has an enabled cx-devassist plugin installed, decided the way the VS Code PR does:
     * read {@code ~/.claude/plugins/installed_plugins.json}; a "cx-devassist@…" entry (any marketplace) whose
     * installPath exists and that is not switched off in {@code ~/.claude/settings.json}. Never throws.
     */
    static boolean isPluginInstalled() {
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

    private static @Nullable String readIfExists(Path file) throws IOException {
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

    /** Pure check on the output of a failed install: the CLI says the plugin is already there. */
    static boolean isAlreadyInstalledOutput(@Nullable String output) {
        return output != null && ALREADY_INSTALLED.matcher(output).find();
    }

    /** "Already installed" plus the Self-Healing state, as the VS Code message does. */
    private static void reportAlreadyInstalled(Consumer<Status> onStatus) {
        String state = GlobalSettingsState.getInstance().isSelfHealingEnabled()
                ? Bundle.message(Resource.CLAUDE_SELF_HEALING_ACTIVE)
                : Bundle.message(Resource.CLAUDE_SELF_HEALING_OFF);
        report(onStatus, Kind.SUCCESS, Bundle.message(Resource.CLAUDE_PLUGIN_ALREADY_INSTALLED) + " " + state);
    }

    /** Delivers a status on the EDT. */
    private static void report(Consumer<Status> onStatus, Kind kind, String text) {
        if (onStatus == null) {
            return;
        }
        ApplicationManager.getApplication().invokeLater(() -> onStatus.accept(new Status(kind, text)));
    }
}
