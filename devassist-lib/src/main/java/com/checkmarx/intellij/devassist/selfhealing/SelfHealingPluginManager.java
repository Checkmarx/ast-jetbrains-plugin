package com.checkmarx.intellij.devassist.selfhealing;

import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.utils.Utils;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Installs the Checkmarx Dev Assist plugin ({@code cx-devassist}) for the AI agents of JetBrains Air (Claude Code
 * and Codex), with the same decisions and messages as the VS Code extension. Results are reported as an inline
 * status line in the settings page, not as balloons, so the user sees them where they clicked.
 * <p>
 * The agents in use are the ones whose CLI is installed or that already have the plugin. Nothing here runs on the
 * EDT; reports are delivered on the EDT.
 * <ul>
 *   <li>Turning Self-Healing on: plugin ready (success), or plugin not installed (error).</li>
 *   <li>Install link: already installed, CLI not installed, installed, or failed.</li>
 * </ul>
 */
public final class SelfHealingPluginManager {

    private static final Logger LOG = Utils.getLogger(SelfHealingPluginManager.class);

    private static final List<SelfHealingAssistant> ASSISTANTS =
            Collections.unmodifiableList(Arrays.asList(new ClaudeAssistant(), new CodexAssistant()));

    private static final long INSTALL_TIMEOUT_SECONDS = 180;
    private static final AtomicBoolean INSTALL_RUNNING = new AtomicBoolean();
    private static final Pattern ALREADY_INSTALLED = Pattern.compile("already installed", Pattern.CASE_INSENSITIVE);

    private SelfHealingPluginManager() {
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
                    install(onStatus, ASSISTANTS);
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
     * Called when the user turns Self-Healing ON: plugin ready (success), or plugin not installed for some agent
     * in use (error). {@code onStatus} is called on the EDT. Never throws.
     */
    public static void onSelfHealingTurnedOn(Consumer<Status> onStatus) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> checkPlugin(onStatus, ASSISTANTS));
    }

    static void checkPlugin(Consumer<Status> onStatus, List<SelfHealingAssistant> assistants) {
        try {
            List<SelfHealingAssistant> agents = agentsInUse(assistants);
            List<SelfHealingAssistant> missing = (agents.isEmpty() ? assistants : agents).stream()
                    .filter(agent -> !agent.isPluginInstalled())
                    .collect(Collectors.toList());
            if (missing.isEmpty()) {
                report(onStatus, Kind.SUCCESS, Bundle.message(Resource.DEV_ASSIST_PLUGIN_READY));
            } else {
                report(onStatus, Kind.ERROR, Bundle.message(Resource.DEV_ASSIST_PLUGIN_NEEDED, names(missing)));
            }
        } catch (RuntimeException e) {
            LOG.warn("Self-Healing turn-on check failed", e);
            report(onStatus, Kind.ERROR, Bundle.message(Resource.DEV_ASSIST_PLUGIN_INSTALL_FAILED, names(assistants)));
        }
    }

    /** Install for every agent in use. A failure for one agent does not stop the others. Runs off the EDT. */
    static void install(Consumer<Status> onStatus, List<SelfHealingAssistant> assistants) {
        List<SelfHealingAssistant> agents = agentsInUse(assistants);
        if (agents.isEmpty()) {
            LOG.info("No AI agent CLI is installed on this machine; the Checkmarx Dev Assist plugin was not installed");
            report(onStatus, Kind.ERROR, Bundle.message(Resource.DEV_ASSIST_PLUGIN_CLI_NOT_INSTALLED, names(assistants)));
            return;
        }
        boolean allInstalled = agents.stream().allMatch(SelfHealingAssistant::isPluginInstalled);
        List<Status> results = new ArrayList<>();
        for (SelfHealingAssistant agent : agents) {
            results.add(install(agent, onStatus));
        }
        Kind kind = results.stream().anyMatch(r -> r.getKind() == Kind.ERROR) ? Kind.ERROR : Kind.SUCCESS;
        String text = results.stream().map(Status::getText).collect(Collectors.joining(" "));
        report(onStatus, kind, allInstalled ? text + " " + selfHealingState() : text);
    }

    /** One agent: already installed, else CLI check, then the install commands. The result is not reported here. */
    private static Status install(SelfHealingAssistant agent, Consumer<Status> onStatus) {
        try {
            if (agent.isPluginInstalled()) {
                LOG.info("Checkmarx Dev Assist plugin is already installed for " + agent.getName());
                return new Status(Kind.SUCCESS, Bundle.message(Resource.DEV_ASSIST_PLUGIN_ALREADY_INSTALLED, agent.getName()));
            }
            report(onStatus, Kind.PROGRESS, Bundle.message(Resource.DEV_ASSIST_PLUGIN_INSTALLING, agent.getName()));
            List<List<String>> commands = agent.getInstallCommands();
            AssistantCli.Result last = null;
            for (int i = 0; i < commands.size(); i++) {
                last = AssistantCli.run(agent, INSTALL_TIMEOUT_SECONDS, commands.get(i));
                if (!last.ok && i < commands.size() - 1) {
                    LOG.info(agent.getName() + " " + String.join(" ", commands.get(i)) + " did not succeed; continuing");
                }
            }
            if (last != null && last.ok) {
                LOG.info("Installed the Checkmarx Dev Assist plugin for " + agent.getName());
                return new Status(Kind.SUCCESS, Bundle.message(agent.getInstalledMessage()));
            }
            if (last != null && isAlreadyInstalledOutput(last.output)) {
                return new Status(Kind.SUCCESS, Bundle.message(Resource.DEV_ASSIST_PLUGIN_ALREADY_INSTALLED, agent.getName()));
            }
            LOG.warn(last != null && last.timedOut
                    ? agent.getName() + " did not finish installing the Checkmarx Dev Assist plugin within "
                            + INSTALL_TIMEOUT_SECONDS + " seconds; it was stopped"
                    : "Could not install the Checkmarx Dev Assist plugin for " + agent.getName());
        } catch (IOException | RuntimeException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            LOG.warn("Checkmarx Dev Assist plugin install for " + agent.getName() + " failed", e);
        }
        return new Status(Kind.ERROR, Bundle.message(Resource.DEV_ASSIST_PLUGIN_INSTALL_FAILED, agent.getName()));
    }

    /** The agents whose CLI is installed or that already have the plugin. */
    private static List<SelfHealingAssistant> agentsInUse(List<SelfHealingAssistant> assistants) {
        return assistants.stream()
                .filter(agent -> AssistantCli.isAvailable(agent) || agent.isPluginInstalled())
                .collect(Collectors.toList());
    }

    private static String names(List<SelfHealingAssistant> agents) {
        return agents.stream().map(SelfHealingAssistant::getName).collect(Collectors.joining(", "));
    }

    /** Pure check on the output of a failed install: the CLI says the plugin is already there. */
    static boolean isAlreadyInstalledOutput(@Nullable String output) {
        return output != null && ALREADY_INSTALLED.matcher(output).find();
    }

    private static String selfHealingState() {
        return GlobalSettingsState.getInstance().isSelfHealingEnabled()
                ? Bundle.message(Resource.DEV_ASSIST_SELF_HEALING_ACTIVE)
                : Bundle.message(Resource.DEV_ASSIST_SELF_HEALING_OFF);
    }

    /** Delivers a status on the EDT. */
    private static void report(Consumer<Status> onStatus, Kind kind, String text) {
        if (onStatus == null) {
            return;
        }
        ApplicationManager.getApplication().invokeLater(() -> onStatus.accept(new Status(kind, text)));
    }
}
