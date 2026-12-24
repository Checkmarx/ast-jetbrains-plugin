package com.checkmarx.intellij.devassist.selfhealing;

import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.utils.Utils;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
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
 * The settings page has one install link per agent. Nothing here runs on the EDT; reports are delivered on the EDT.
 * <ul>
 *   <li>Turning Self-Healing on: plugin ready (success), or plugin not installed (error) for the agents in use,
 *   which are the ones whose CLI is installed or that already have the plugin.</li>
 *   <li>Install link of one agent: already installed (with the Self-Healing state), CLI not installed, installed,
 *   or failed.</li>
 * </ul>
 */
public final class SelfHealingPluginManager {

    private static final Logger LOG = Utils.getLogger(SelfHealingPluginManager.class);

    /** The agents that have an install link in the settings page. */
    public enum Agent {
        CLAUDE(new ClaudeAssistant(), "Claude"),
        CODEX(new CodexAssistant(), "Codex");

        private final SelfHealingAssistant assistant;
        private final String label;

        Agent(SelfHealingAssistant assistant, String label) {
            this.assistant = assistant;
            this.label = label;
        }
    }

    private static final List<SelfHealingAssistant> ASSISTANTS = Collections.unmodifiableList(
            Arrays.stream(Agent.values()).map(agent -> agent.assistant).collect(Collectors.toList()));

    private static final long INSTALL_TIMEOUT_SECONDS = 180;
    private static final AtomicBoolean INSTALL_RUNNING = new AtomicBoolean();
    private static final Pattern ALREADY_INSTALLED = Pattern.compile("already installed", Pattern.CASE_INSENSITIVE);

    private SelfHealingPluginManager() {
    }

    /** How a status line is shown: progress (amber), success (green) or error (red). */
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

    /** The "Install Checkmarx Dev Assist Plugin" link of one agent. {@code onStatus} is called on the EDT. */
    public static boolean installFromSettings(Agent agent, Consumer<Status> onStatus) {
        if (!INSTALL_RUNNING.compareAndSet(false, true)) {
            LOG.info("Checkmarx Dev Assist plugin install is already running; ignoring the request");
            return false;
        }
        try {
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                try {
                    install(onStatus, agent.assistant);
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
    public static void onSelfHealingTurnedOn(Agent agent, Consumer<Status> onStatus) {
        ApplicationManager.getApplication().executeOnPooledThread(() -> checkAgent(agent, onStatus));
    }

    static void checkAgent(Agent agent, Consumer<Status> onStatus) {
        try {
            if (agent.assistant.isPluginInstalled()) {
                report(onStatus, Kind.SUCCESS, Bundle.message(Resource.DEV_ASSIST_PLUGIN_READY, agent.label));
            } else {
                report(onStatus, Kind.ERROR, Bundle.message(Resource.DEV_ASSIST_PLUGIN_NEEDED, agent.assistant.getName()));
            }
        } catch (RuntimeException e) {
            LOG.warn("Self-Healing turn-on check failed", e);
            report(onStatus, Kind.ERROR, Bundle.message(Resource.DEV_ASSIST_PLUGIN_INSTALL_FAILED, agent.assistant.getName()));
        }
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

    /**
     * Install for one agent: already installed (with the Self-Healing state), else CLI check, then the install
     * commands. Runs off the EDT.
     */
    static void install(Consumer<Status> onStatus, SelfHealingAssistant agent) {
        report(onStatus, install(agent, onStatus));
    }

    private static Status install(SelfHealingAssistant agent, Consumer<Status> onStatus) {
        try {
            if (agent.isPluginInstalled()) {
                return alreadyInstalled(agent);
            }
            if (!AssistantCli.isAvailable(agent)) {
                LOG.info(agent.getName() + " CLI is not installed on this machine; the Checkmarx Dev Assist plugin was not installed");
                return new Status(Kind.ERROR, Bundle.message(Resource.DEV_ASSIST_PLUGIN_CLI_NOT_INSTALLED, agent.getName()));
            }
            report(onStatus, new Status(Kind.PROGRESS, Bundle.message(Resource.DEV_ASSIST_PLUGIN_INSTALLING, agent.getName())));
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
                return alreadyInstalled(agent);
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

    private static Status alreadyInstalled(SelfHealingAssistant agent) {
        LOG.info("Checkmarx Dev Assist plugin is already installed for " + agent.getName());
        return new Status(Kind.SUCCESS, Bundle.message(Resource.DEV_ASSIST_PLUGIN_ALREADY_INSTALLED, agent.getName())
                + " " + selfHealingState(agent));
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

    private static String selfHealingState(SelfHealingAssistant agent) {
        return GlobalSettingsState.getInstance().isSelfHealingEnabled()
                ? Bundle.message(Resource.DEV_ASSIST_SELF_HEALING_ACTIVE, agent.getName())
                : Bundle.message(Resource.DEV_ASSIST_SELF_HEALING_OFF, agent.getName());
    }

    private static void report(Consumer<Status> onStatus, Kind kind, String text) {
        report(onStatus, new Status(kind, text));
    }

    /** Delivers a status on the EDT. */
    private static void report(Consumer<Status> onStatus, Status status) {
        if (onStatus == null) {
            return;
        }
        ApplicationManager.getApplication().invokeLater(() -> onStatus.accept(status), ModalityState.any());
    }
}
