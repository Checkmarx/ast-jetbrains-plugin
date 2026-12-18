package com.checkmarx.intellij.devassist.ui.settings;

import com.checkmarx.intellij.common.commands.TenantSetting;
import com.checkmarx.intellij.common.components.CxLinkLabel;
import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.devassist.selfhealing.SelfHealingPluginManager;
import com.checkmarx.intellij.common.settings.DevAssistSeverityThreshold;
import com.checkmarx.intellij.common.settings.GlobalSettingsSensitiveState;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.settings.SettingsComponent;
import com.checkmarx.intellij.common.settings.SettingsListener;
import com.checkmarx.intellij.common.utils.Constants;
import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.common.wrapper.CxWrapperFactory;
import com.checkmarx.intellij.devassist.configuration.mcp.McpAgentTarget;
import com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode;
import com.checkmarx.intellij.devassist.configuration.mcp.McpConfigUnreadableException;
import com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService;
import com.checkmarx.intellij.devassist.configuration.mcp.McpOAuthTenantUnresolvedException;
import com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector;
import com.checkmarx.intellij.devassist.aiagents.AiAgent;
import com.checkmarx.intellij.devassist.aiagents.McpHandoff;
import com.checkmarx.intellij.devassist.aiagents.McpInstallRequest;
import com.checkmarx.intellij.devassist.aiagents.McpPendingCleanup;
import com.checkmarx.intellij.devassist.aiagents.McpSettingsSave;
import com.checkmarx.intellij.devassist.aiagents.McpSwitchResult;
import com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome;
import com.checkmarx.intellij.devassist.utils.DevAssistConstants;
import com.intellij.ide.DataManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ex.ApplicationManagerEx;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.ex.Settings;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.icons.AllIcons;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.messages.MessageBusConnection;
import com.intellij.openapi.util.text.StringUtil;
import net.miginfocom.swing.MigLayout;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.ItemEvent;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;


/**
 * The Assist settings page (realtime scanners, AI assistant and MCP), shared by the Checkmarx One
 * plugin ({@code CxOneAssistComponent}) and the Developer Assist plugin
 * ({@code RealtimeScannersSettingsComponent}). Each plugin supplies only its scanner titles and the
 * title of the popups this page shows.
 */
public abstract class AssistSettingsComponent implements SettingsComponent, Disposable {

    /** Logged under the plugin's own page class, as before the page was shared. */
    private Logger logger;

    private final JPanel mainPanel = new JPanel(new MigLayout("", "[][grow]"));
    private final JBLabel assistMessageLabel = new JBLabel();

    private final JBLabel ascaTitle;
    private final JBCheckBox ascaCheckbox = new JBCheckBox("Scan your file as you code");
    private final JBLabel ascaInstallationMsg = new JBLabel();

    private final JBLabel ossTitle;
    private final JBCheckBox ossCheckbox = new JBCheckBox(Bundle.message(Resource.OSS_REALTIME_CHECKBOX));

    private final JBLabel secretsTitle;
    private final JBCheckBox secretsCheckbox = new JBCheckBox(Bundle.message(Resource.SECRETS_REALTIME_CHECKBOX));

    private final JBLabel containersTitle;
    private final JBCheckBox containersCheckbox = new JBCheckBox(Bundle.message(Resource.CONTAINERS_REALTIME_CHECKBOX));

    private final JBLabel iacTitle;
    private final JBCheckBox iacCheckbox = new JBCheckBox(Bundle.message(Resource.IAC_REALTIME_CHECKBOX));

    private final ComboBox<String> containersToolCombo = new ComboBox<>(new String[]{"docker", "podman"});

    private final ComboBox<DevAssistSeverityThreshold> severityThresholdCombo = new ComboBox<>(DevAssistSeverityThreshold.values());
    private final JBLabel severityThresholdHint = new JBLabel();

    /** Checkmarx Self-Healing for Claude Code and Codex in JetBrains. Off by default; saved in {@link GlobalSettingsState}. */
    private final JBCheckBox selfHealingCheckbox = new JBCheckBox(Bundle.message(Resource.SELF_HEALING_CHECKBOX));
    /** Inline status under the Dev Assist install links (red = error, green = ok, amber = running). */
    private final InlineStatus devAssistStatus = new InlineStatus();
    private static final JBColor AMBER = new JBColor(new Color(0xB36B00), new Color(0xFFB000));
    private final CxLinkLabel installClaudePluginLink = new CxLinkLabel(
            Bundle.message(Resource.DEV_ASSIST_PLUGIN_INSTALL_LINK_CLAUDE), e -> installPlugin(SelfHealingPluginManager.Agent.CLAUDE));
    private final CxLinkLabel installCodexPluginLink = new CxLinkLabel(
            Bundle.message(Resource.DEV_ASSIST_PLUGIN_INSTALL_LINK_CODEX), e -> installPlugin(SelfHealingPluginManager.Agent.CODEX));
    /** Inline status under the Self-Healing checkbox: the result of the turn-on check. */
    private final InlineStatus selfHealingStatus = new InlineStatus();

    private final ComboBox<String> aiAgentCombo = new ComboBox<>(
            Arrays.stream(AiAgent.values()).map(AiAgent::getDropdownLabel).toArray(String[]::new));

    /** Dropdown item order for the MCP authentication mode combo. */
    private static final McpAuthMode[] AUTH_MODE_ITEMS = {McpAuthMode.OAUTH, McpAuthMode.TOKEN};
    private final ComboBox<String> mcpAuthModeCombo = new ComboBox<>(new String[]{
            Bundle.message(Resource.MCP_AUTH_MODE_OAUTH), Bundle.message(Resource.MCP_AUTH_MODE_TOKEN)});
    private final JBLabel mcpAuthModeHint = new JBLabel();
    private boolean mcpControlsEnabled;
    /** Mode last picked for an OAuth-capable agent, restored when switching back to one. */
    private McpAuthMode userAuthMode = McpAuthMode.DEFAULT;

    /**
     * Saved auth mode; for an unset one, what it resolves to once detected in the background (null
     * until then). Never read from Copilot's config on the UI thread.
     */
    private McpAuthMode savedAuthMode;
    /**
     * A fallback detection shown in the dropdown (e.g. Token Based while Copilot's config can't be
     * read), never saved: the mode stays undecided, so Apply doesn't persist the guess.
     */
    private McpAuthMode provisionalAuthMode;
    /**
     * No mode was saved when the page was last reset, so whatever it shows is a placeholder or a
     * detection, never a decision; a mode saved meanwhile (e.g. by a background install) is kept.
     */
    private boolean authModeUnsetWhenOpened;
    /** Increases on every reset, so a detection started by an earlier reset is ignored. */
    private long authModeGeneration;
    /** Whether the user picked an auth mode since the last reset; a late detection then leaves it alone. */
    private boolean authModeChangedByUser;
    /**
     * While an unset mode is being detected, the auth-mode dropdown and Install MCP are disabled, so
     * nothing installs the placeholder shown meanwhile (OAuth) over an upgrader's Token Based entry.
     */
    private boolean authModeDetectionPending;
    /** The config file to open once the Settings dialog closes; set while that is pending. */
    private VirtualFile fileToOpenAfterSettings;
    /** Set while the auth-mode dropdown is changed programmatically. */
    private boolean updatingAuthModeCombo;
    private AiAgent pendingInstallAgent;

    private static final int HELP_TEXT_WIDTH = 450;
    private static final int STATUS_INDENT_PX = 20;

    private GlobalSettingsState state;
    private final MessageBusConnection connection;

    private final JBLabel mcpStatusLabel = new JBLabel();
    private CxLinkLabel installMcpLink;
    private CxLinkLabel editMcpConfigLink;
    private boolean mcpInstallInProgress;
    private Timer mcpClearTimer;
    private String lastNotificationEngine;


    private final JBLabel containerToolLabel = new JBLabel();
    private Timer containerToolTimer;
    /** Hides the "ASCA started" message after a few seconds. */
    private Timer ascaMessageTimer;
    /** Runs the tenant MCP status check; null means the shared pool. Tests set it to hold the check. */
    private Executor tenantCheckExecutor;
    /** The plugin's label for the IaC container engine choice. */
    private final Resource iacScannerPrefix;
    /** Set once Settings closes; queued work then leaves this page alone (see {@link #dispose()}). */
    private boolean disposed;

    protected AssistSettingsComponent(@NotNull AssistPageTexts texts) {
        ascaTitle = new JBLabel(formatTitle(Bundle.message(texts.getAscaTitle())));
        ossTitle = new JBLabel(formatTitle(Bundle.message(texts.getOssTitle())));
        secretsTitle = new JBLabel(formatTitle(Bundle.message(texts.getSecretsTitle())));
        containersTitle = new JBLabel(formatTitle(Bundle.message(texts.getContainersTitle())));
        iacTitle = new JBLabel(formatTitle(Bundle.message(texts.getIacTitle())));
        iacScannerPrefix = texts.getIacScannerPrefix();
        buildUI();
        reset();
        addAscaCheckBoxListener();
        connection = ApplicationManager.getApplication().getMessageBus().connect();
        connection.subscribe(SettingsListener.SETTINGS_APPLIED, new SettingsListener() {
            @Override
            public void settingsApplied() {

                SwingUtilities.invokeLater(() -> {
                    if (disposed) {
                        return; // queued before Settings closed: the page is gone
                    }
                    log().debug("[CxOneAssist] Detected settings change, refreshing checkboxes.");
                    reset();
                });
            }
        });
    }

    /** Title of the popups this page shows (assistant not installed, restart required). */
    protected abstract String popupTitle();

    private Logger log() {
        if (logger == null) {
            logger = Utils.getLogger(getClass());
        }
        return logger;
    }

    /**
     * Called when Settings closes. Queued UI work then leaves the page alone; work already in progress
     * still saves its settings (tenant MCP status, scanner preferences, the installed auth mode), and a
     * config file waiting to open after Settings closes still opens.
     */
    @Override
    public void dispose() {
        disposed = true;
        authModeGeneration++; // a detection still running is ignored
        if (mcpClearTimer != null) {
            mcpClearTimer.stop();
        }
        if (containerToolTimer != null) {
            containerToolTimer.stop();
        }
        if (ascaMessageTimer != null) {
            ascaMessageTimer.stop();
        }
        if (connection != null) {
            try {
                connection.dispose();
            } catch (Exception ignore) {
                // ignore
            }
        }
    }

    private void buildUI() {
        assistMessageLabel.setForeground(JBColor.RED);
        assistMessageLabel.setHorizontalAlignment(SwingConstants.LEFT);
        assistMessageLabel.setVisible(false);
        mainPanel.add(assistMessageLabel, "hidemode 3, growx, alignx left, wrap, gapbottom 5");

        mainPanel.add(ascaTitle, "split 2, span");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(ascaCheckbox, "split 2, gapleft 15");
        ascaInstallationMsg.setVisible(false);
        mainPanel.add(ascaInstallationMsg, "hidemode 2, gapleft 5, wrap, gapbottom 10");

        mainPanel.add(ossTitle, "split 2, span");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(ossCheckbox, "wrap, gapbottom 10, gapleft 15");

        mainPanel.add(secretsTitle, "split 2, span");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(secretsCheckbox, "wrap, gapbottom 10, gapleft 15");

        mainPanel.add(containersTitle, "split 2, span");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(containersCheckbox, "wrap, gapbottom 10, gapleft 15");

        mainPanel.add(iacTitle, "split 2, span");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(iacCheckbox, "wrap, gapbottom 10, gapleft 15");

        JBLabel containersLabel = new JBLabel(formatTitle(Bundle.message(iacScannerPrefix)));
        mainPanel.add(containersLabel, "split 2, span, gaptop 10");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(new JBLabel(Bundle.message(Resource.CONTAINERS_TOOL_DESCRIPTION)), "wrap, gapleft 15");

        containersToolCombo.setPreferredSize(new Dimension(
                containersLabel.getPreferredSize().width,
                containersToolCombo.getPreferredSize().height
        ));
        mainPanel.add(containersToolCombo, "wrap, gapleft 15");

        mainPanel.add(new JBLabel(formatTitle(Bundle.message(Resource.SEVERITY_THRESHOLD_TITLE))), "split 2, span, gaptop 10");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(new JBLabel(Bundle.message(Resource.SEVERITY_THRESHOLD_DESCRIPTION)), "wrap, gapleft 15");
        severityThresholdCombo.setPreferredSize(new Dimension(
                containersToolCombo.getPreferredSize().width,
                severityThresholdCombo.getPreferredSize().height
        ));
        severityThresholdCombo.addItemListener(e -> updateSeverityThresholdHint());
        mainPanel.add(severityThresholdCombo, "wrap, gapleft 15");
        JBLabel severityThresholdIcon = new JBLabel(AllIcons.General.Information);
        mainPanel.add(severityThresholdIcon, "split 2, gapleft 15");
        mainPanel.add(severityThresholdHint, "wrap");

        mainPanel.add(new JBLabel(formatTitle(Bundle.message(Resource.SELF_HEALING_TITLE))), "split 2, span, gaptop 10");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(new JBLabel(wrapHelpText(Bundle.message(Resource.SELF_HEALING_DESCRIPTION))), "span, wrap, gapleft 15");
        mainPanel.add(selfHealingCheckbox, "wrap, gapleft 15");
        mainPanel.add(selfHealingStatus.label, "span, wrap, gapleft 15");
        // Only a user click counts: a checkbox set by reset() must not show the install messages again
        selfHealingCheckbox.addActionListener(e -> {
            if (selfHealingCheckbox.isSelected()) {
                SelfHealingPluginManager.onSelfHealingTurnedOn(status -> showInlineStatus(selfHealingStatus, status));
            }
        });

        mainPanel.add(new JBLabel(formatTitle(Bundle.message(Resource.DEV_ASSIST_PLUGIN_TITLE))), "split 2, span, gaptop 10");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(new JBLabel(wrapHelpText(Bundle.message(Resource.DEV_ASSIST_PLUGIN_DESCRIPTION))), "span, wrap, gapleft 15");
        mainPanel.add(installClaudePluginLink, "wrap, gapleft 15");
        mainPanel.add(installCodexPluginLink, "wrap, gapleft 15");
        mainPanel.add(devAssistStatus.label, "span, wrap, gapleft 15");

        // MCP sections follow VS Code's order and are shown signed in and signed out alike
        mainPanel.add(new JBLabel(formatTitle(Bundle.message(Resource.AI_AGENT_SECTION_TITLE))), "split 2, span, gaptop 10");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(new JBLabel(wrapHelpText(Bundle.message(Resource.AI_AGENT_DESCRIPTION))), "span, wrap, gapleft 15");
        aiAgentCombo.setPreferredSize(new Dimension(
                containersToolCombo.getPreferredSize().width,
                aiAgentCombo.getPreferredSize().height
        ));
        mainPanel.add(aiAgentCombo, "wrap, gapleft 15");
        aiAgentCombo.addActionListener(e -> {
            syncAuthModeWithAgent();
            updateMcpAuthModeControls();
        });

        mainPanel.add(new JBLabel(formatTitle(Bundle.message(Resource.MCP_SECTION_TITLE))), "split 2, span, gaptop 10");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(new JBLabel(wrapHelpText(Bundle.message(Resource.MCP_DESCRIPTION))), "span, wrap, gapleft 15");

        installMcpLink = new CxLinkLabel(Bundle.message(Resource.MCP_INSTALL_LINK), e -> installMcp());
        mcpStatusLabel.setVisible(false);
        mcpStatusLabel.setBorder(new EmptyBorder(0, 20, 0, 0));

        mainPanel.add(installMcpLink, "split 2, gapleft 15");
        mainPanel.add(mcpStatusLabel, "wrap, gapleft 15");

        editMcpConfigLink = new CxLinkLabel(Bundle.message(Resource.MCP_EDIT_JSON_LINK), e -> openMcpJson());
        mainPanel.add(editMcpConfigLink, "wrap, gapleft 15");

        mainPanel.add(new JBLabel(formatTitle(Bundle.message(Resource.MCP_AUTH_SECTION_TITLE))), "split 2, span, gaptop 10");
        mainPanel.add(new JSeparator(), "growx, wrap");
        mainPanel.add(new JBLabel(wrapHelpText(Bundle.message(Resource.MCP_AUTH_DESCRIPTION))), "span, wrap, gapleft 15");
        mcpAuthModeCombo.setPreferredSize(new Dimension(
                containersToolCombo.getPreferredSize().width,
                mcpAuthModeCombo.getPreferredSize().height
        ));
        mainPanel.add(mcpAuthModeCombo, "wrap, gapleft 15");
        mcpAuthModeHint.setForeground(JBColor.GRAY);
        mcpAuthModeHint.setVisible(false);
        mainPanel.add(mcpAuthModeHint, "hidemode 3, span, wrap, gapleft 15");
        mcpAuthModeCombo.addActionListener(e -> onAuthModeSelected());
    }

    /** The "Install Checkmarx Dev Assist Plugin" link of one agent. Both links stay disabled while an install runs. */
    private void installPlugin(SelfHealingPluginManager.Agent agent) {
        if (SelfHealingPluginManager.installFromSettings(agent, this::showInstallStatus)) {
            setInstallLinksEnabled(false);
        }
    }

    private void showInstallStatus(SelfHealingPluginManager.Status status) {
        showInlineStatus(devAssistStatus, status);
        if (status.getKind() != SelfHealingPluginManager.Kind.PROGRESS) {
            setInstallLinksEnabled(true);
        }
    }

    private void setInstallLinksEnabled(boolean enabled) {
        installClaudePluginLink.setEnabled(enabled);
        installCodexPluginLink.setEnabled(enabled);
    }

    /**
     * Shows a result inline under a setting, in the same way as {@link #showMcpStatus}: the same wrapping and
     * indent, green hides itself after 5 seconds, red stays until the next status. Called on the EDT.
     */
    private void showInlineStatus(InlineStatus inline, SelfHealingPluginManager.Status status) {
        if (disposed) {
            return; // no label or timer on a closed page
        }
        Color color;
        switch (status.getKind()) {
            case ERROR:
                color = JBColor.RED;
                break;
            case SUCCESS:
                color = JBColor.GREEN;
                break;
            default:
                color = AMBER;
                break;
        }
        inline.show(status.getText(), color, status.getKind() == SelfHealingPluginManager.Kind.SUCCESS);
    }

    /** One inline status line under a setting; the label and its auto-hide timer. */
    private static final class InlineStatus {
        final JBLabel label = new JBLabel();
        private Timer timer;

        InlineStatus() {
            label.setVisible(false);
            label.setBorder(new EmptyBorder(0, STATUS_INDENT_PX, 0, 0));
        }

        void show(String text, Color color, boolean autoHide) {
            // The 20px indent is added on top of the text width, so subtract it to keep the line inside the panel
            label.setText(wrapHelpText(text, HELP_TEXT_WIDTH - STATUS_INDENT_PX));
            label.setForeground(color);
            label.setVisible(true);

            if (timer != null) {
                timer.stop();
            }
            if (!autoHide) {
                return;
            }
            timer = new Timer(5000, e -> hide());
            timer.setRepeats(false);
            timer.start();
        }

        void hide() {
            if (timer != null) {
                timer.stop();
            }
            label.setVisible(false);
            label.setText("");
        }
    }

    private void installMcp() {
        if (mcpInstallInProgress || authModeDetectionPending) {
            return; // the link is disabled until the mode to install is known
        }
        ensureState();
        if (!state.isAuthenticated()) {
            showMcpStatus(Bundle.message(Resource.MCP_AUTH_REQUIRED_TO_INSTALL), JBColor.RED);
            return;
        }
        // Check if MCP is enabled at tenant level (this should not happen since button is disabled, but defensive check)
        if (!state.isMcpEnabled()) {
            showMcpStatus(Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE), JBColor.RED);
            return;
        }

        // At this point, user should be authenticated (button is disabled otherwise)
        String credential = readCredential(state);
        if (credential == null) {
            return;
        }

        log().debug("[CxOneAssist] Manual MCP install started.");
        // Use the current selection, not the persisted values - Apply may not have been clicked yet
        AiAgent selectedAgent = AiAgent.fromAgentName((String) aiAgentCombo.getSelectedItem());
        McpAuthMode authMode = selectedAgent.effectiveAuthMode(getSelectedAuthMode());
        if (authMode == McpAuthMode.OAUTH && !canBuildOAuthMcpUrl(credential)) {
            showMcpStatus(Bundle.message(Resource.MCP_OAUTH_TENANT_UNRESOLVED), JBColor.RED);
            return;
        }
        mcpInstallInProgress = true;
        pendingInstallAgent = selectedAgent;
        McpAuthMode selectedAuthMode = authModeToSave();
        McpInstallRequest request = selectedAgent.newInstallRequest(credential, authMode);
        // For the saved agent this also finishes an unfinished switch
        McpHandoff handoff = selectedAgent == AiAgent.fromSettingsValue(state.getAiAgent())
                ? McpHandoff.withPendingCleanup(request, McpPendingCleanup.current(state))
                : McpHandoff.of(request, null);

        McpInstallService.runHandoffAsync(handoff, state)
                .whenComplete((result, throwable) ->
                        SwingUtilities.invokeLater(() -> {
                            pendingInstallAgent = null;
                            if (isStale(handoff, result)) {
                                // Superseded: the newer request owns the config and the status message
                                mcpInstallInProgress = false;
                                return;
                            }
                            if (throwable == null && result != null && result.getInstallError() == null) {
                                persistInstalledAuthMode(selectedAgent, selectedAuthMode);
                            }
                            handleSwitchResult(handoff, result, throwable);
                        }));
    }

    private static Boolean outcomeToChanged(@Nullable McpWriteOutcome outcome) {
        return outcome == null ? null : outcome == McpWriteOutcome.CHANGED;
    }

    private static boolean isStale(McpHandoff handoff, @Nullable McpSwitchResult result) {
        return result != null && result.isSuperseded() || !handoff.getInstall().isLatest();
    }

    /**
     * Saves the mode Install MCP just wrote so startup auto-install doesn't overwrite it if the dialog
     * is closed without Apply; only for the persisted agent, since startup never touches other agents.
     */
    void persistInstalledAuthMode(AiAgent installedAgent, McpAuthMode selectedAuthMode) {
        ensureState();
        if (installedAgent == AiAgent.fromSettingsValue(state.getAiAgent())) {
            state.setMcpAuthMode(selectedAuthMode.name());
            savedAuthMode = selectedAuthMode;
        }
    }

    @Nullable
    private String applyCredential() {
        if (!state.isMcpEnabled() || !state.isAuthenticated()) {
            return null;
        }
        return readCredential(state);
    }

    /**
     * The current credential. The sensitive state keeps it in memory (loaded from the password store
     * once), so this is cheap on the UI thread and never stale.
     */
    @Nullable
    private static String readCredential(GlobalSettingsState settings) {
        GlobalSettingsSensitiveState sensitive = GlobalSettingsSensitiveState.getInstance();
        String credential = settings.isApiKeyEnabled() ? sensitive.getApiKey() : sensitive.getRefreshToken();
        return credential == null || credential.isBlank() ? null : credential;
    }

    private Executor tenantCheckExecutor() {
        return tenantCheckExecutor != null ? tenantCheckExecutor : ForkJoinPool.commonPool();
    }

    /** Seam so tests can run background reads inline. */
    Executor backgroundExecutor() {
        return AppExecutorUtil.getAppExecutorService();
    }

    /**
     * Apply with the mode still undecided: the saved assistant's MCP setup, deciding the mode and
     * finishing any pending switch, runs in the background, ordered as of this Apply.
     */
    private void runConfiguredSetupInBackground(String credential) {
        McpInstallService.configuredHandoffAsync(credential, state, AiAgent.currentMcpSession())
                .whenComplete((result, error) -> SwingUtilities.invokeLater(() -> {
                    if (error == null && (result == null || result.isSuperseded())) {
                        return; // a newer request or logout owns the config and its status
                    }
                    Throwable failure = error != null ? error
                            : result.getInstallError() != null ? result.getInstallError() : result.getCleanupError();
                    handleMcpResult(failure == null ? outcomeToChanged(result.getInstallOutcome()) : null, failure);
                }));
    }

    private void runHandoffInBackground(McpHandoff handoff) {
        McpInstallService.runHandoffAsync(handoff, state)
                .whenComplete((result, throwable) -> SwingUtilities.invokeLater(
                        () -> handleSwitchResult(handoff, result, throwable)));
    }

    private boolean hasPendingCleanup() {
        return McpPendingCleanup.isPending(state);
    }

    void handleSwitchResult(McpHandoff handoff, @Nullable McpSwitchResult result, @Nullable Throwable throwable) {
        // Also after Settings closed: the warnings below are still logged; the status updates they lead to
        // (showMcpStatus, handleMcpResult) leave a closed page alone
        if (isStale(handoff, result)) {
            return; // a later Apply, switch or logout owns the MCP config and the status message
        }
        mcpInstallInProgress = false;
        McpInstallRequest install = handoff.getInstall();
        AiAgent previousAgent = handoff.getPrevious();
        Throwable installError = result != null ? result.getInstallError()
                : throwable != null ? throwable : new IllegalStateException("MCP install returned no result");
        if (installError != null && previousAgent == null) {
            handleMcpResult(null, installError);
        } else if (installError != null) {
            log().warn("[CxOneAssist] Could not configure MCP for " + install.getAgent().getAgentName()
                    + "; kept the " + previousAgent.getAgentName() + " entry: " + installError.getMessage());
            showMcpStatus(Bundle.message(Resource.MCP_AGENT_SWITCH_FAILED,
                    install.getAgent().getAgentName(), previousAgent.getAgentName(), installErrorReason(installError)),
                    JBColor.RED);
        } else if (result.isCleanupFailed()) {
            log().warn("[CxOneAssist] Could not remove the " + previousAgent.getAgentName() + " MCP entry",
                    result.getCleanupError());
            showMcpStatus(Bundle.message(Resource.MCP_PREVIOUS_AGENT_CLEANUP_FAILED, previousAgent.getAgentName()),
                    JBColor.RED);
        } else {
            handleMcpResult(outcomeToChanged(result.getInstallOutcome()), null);
        }
    }

    private static String installErrorReason(Throwable error) {
        McpConfigUnreadableException unreadable = McpConfigUnreadableException.find(error);
        if (unreadable != null) {
            return Bundle.message(Resource.MCP_CONFIG_UNREADABLE, unreadable.getConfigPath());
        }
        if (McpOAuthTenantUnresolvedException.find(error) != null) {
            return Bundle.message(Resource.MCP_OAUTH_TENANT_UNRESOLVED);
        }
        return Bundle.message(Resource.MCP_INSTALL_RETRY);
    }

    /**
     * The first open project, or {@code null} if none is open (e.g. the Welcome screen). Used for
     * project-scoped "is this agent's plugin available" checks that also accept a global check.
     */
    @Nullable
    private Project currentProjectOrNull() {
        Project[] open = ProjectManager.getInstance().getOpenProjects();
        return open.length > 0 ? open[0] : null;
    }

    /**
     * Package-private seam around {@link AiAgent#isInstalled(Project)} so tests can stub it
     * without needing a real IDE plugin registry/tool-window manager, matching this class's other
     * unit tests, which run without a real IntelliJ Application/Project.
     */
    boolean isAgentInstalled(AiAgent agent) {
        return agent.isInstalled(currentProjectOrNull());
    }

    /**
     * Modal popup shown from {@link #apply()} when the user picks an agent whose plugin isn't
     * installed. Blocking (rather than a balloon notification) so the choice is acknowledged
     * before the Settings dialog closes; offers a direct jump to the plugin's Marketplace page.
     */
    private void showAgentNotInstalledPopup(AiAgent agent) {
        String message = Bundle.message(Resource.AI_AGENT_NOT_INSTALLED_MESSAGE, agent.getAgentName());
        String installLabel = Bundle.message(Resource.AI_AGENT_INSTALL_ACTION_LABEL);
        int result = Messages.showDialog(mainPanel, message, popupTitle(),
                new String[]{installLabel, Messages.getCancelButton()}, 0, Messages.getInformationIcon());
        if (result == 0) {
            ApplicationManager.getApplication().invokeLater(()
                    -> agent.openMarketplacePage(currentProjectOrNull()));
        }
    }

    /**
     * Modal popup shown from {@link #apply()} when the user switches to JetBrains AI Chat.
     * Offers to restart immediately rather than just informing the user.
     */
    private int showRestartIdePopup() {
        String message = Bundle.message(Resource.AI_AGENT_RESTART_REQUIRED_MESSAGE);
        String restartLabel = Bundle.message(Resource.AI_AGENT_RESTART_ACTION_LABEL);
        return Messages.showDialog(mainPanel, message, popupTitle(),
                new String[]{restartLabel, Messages.getCancelButton()}, 0, Messages.getInformationIcon());
    }

    private void handleMcpResult(Boolean changed, Throwable throwable) {
        if (disposed) {
            return;
        }
        mcpInstallInProgress = false;

        McpConfigUnreadableException unreadable = McpConfigUnreadableException.find(throwable);
        if (unreadable != null) {
            showMcpStatus(Bundle.message(Resource.MCP_CONFIG_UNREADABLE, unreadable.getConfigPath()), JBColor.RED);
        } else if (McpOAuthTenantUnresolvedException.find(throwable) != null) {
            showMcpStatus(Bundle.message(Resource.MCP_OAUTH_TENANT_UNRESOLVED), JBColor.RED);
        } else if (throwable != null || changed == null) {
            showMcpStatus(Bundle.message(Resource.MCP_INSTALL_ERROR), JBColor.RED);
        } else if (changed) {
            showMcpStatus(Bundle.message(Resource.MCP_CONFIG_SAVED), JBColor.GREEN);
        } else {
            showMcpStatus(Bundle.message(Resource.MCP_CONFIG_UP_TO_DATE), JBColor.GREEN);
        }
    }

    /** Wraps the message; errors stay until the next status or user action, since they say what to do. */
    private void showMcpStatus(String message, Color color) {
        if (disposed) {
            return; // no label or timer on a closed page
        }
        mcpStatusLabel.setText(wrapHelpText(message));
        mcpStatusLabel.setForeground(color);
        mcpStatusLabel.setVisible(true);

        if (mcpClearTimer != null) {
            mcpClearTimer.stop();
        }
        if (JBColor.RED.equals(color)) {
            return;
        }
        mcpClearTimer = new Timer(5000, e -> hideMcpStatus());
        mcpClearTimer.setRepeats(false);
        mcpClearTimer.start();
    }

    private void hideMcpStatus() {
        if (mcpClearTimer != null) {
            mcpClearTimer.stop();
        }
        if (StringUtil.isEmpty(mcpStatusLabel.getText())) {
            return; // nothing shown
        }
        mcpStatusLabel.setVisible(false);
        mcpStatusLabel.setText("");
    }

    private void showContainerEngineStatus(String message, Color color) {
        if (disposed) {
            return;
        }
        containerToolLabel.setText(message);
        containerToolLabel.setForeground(color);
        containerToolLabel.setVisible(true);

        if (containerToolTimer != null) {
            containerToolTimer.stop();
        }
        containerToolTimer = new Timer(5000, e -> {
            containerToolLabel.setVisible(false);
            containerToolLabel.setText("");
        });
        containerToolTimer.setRepeats(false);
        containerToolTimer.start();
    }

    /**
     * Opens the selected agent's MCP settings page in this dialog, or its config file once Settings
     * closes. Pending changes are never applied or discarded here; saving stays with Apply or OK.
     */
    private void openMcpJson() {
        AiAgent selectedAgent = selectedAgent();
        McpAgentTarget target = selectedAgent.mcpTarget();
        Optional<String> configurableId = target.getSettingsConfigurableId();
        boolean openedSettingsPage = configurableId.isPresent() && openAgentMcpSettingsPage(configurableId.get());
        if (!openedSettingsPage) {
            // No settings page for this agent, or opening it failed for any reason (plugin not
            // installed/enabled, configurable id renamed, unexpected exception, etc.) - fall back
            // to the raw config file so the user still has a way to inspect/edit the MCP entry.
            openMcpConfigFile(selectedAgent, target);
        }
    }

    /**
     * Navigates the currently-open Settings dialog to the given agent-owned MCP settings page.
     *
     * @return true if the page was found and selected; false if it couldn't be located or an
     * error occurred, in which case the caller falls back to opening the raw config file instead.
     */
    private boolean openAgentMcpSettingsPage(String configurableId) {
        try {
            DataContext context = DataManager.getInstance().getDataContext(mainPanel);
            Settings settings = context.getData(Settings.KEY);
            if (settings != null) {
                Configurable configurable = settings.find(configurableId);
                if (configurable != null) {
                    settings.select(configurable);
                    return true;
                }
            }
            log().warn("[CxOneAssist] Could not locate agent MCP settings page (id: " + configurableId
                    + "). Falling back to opening its MCP config file.");
            return false;
        } catch (Exception ex) {
            log().warn("[CxOneAssist] Failed opening agent MCP settings page (id: " + configurableId
                    + "). Falling back to opening its MCP config file.", ex);
            return false;
        }
    }

    /**
     * Opens the agent's MCP config file. Inside the Settings dialog it opens once the dialog closes
     * (OK, Apply then close, or Cancel): closing the dialog here would drop unapplied changes on
     * every Settings page, not just this one.
     */
    private void openMcpConfigFile(AiAgent agent, McpAgentTarget target) {
        java.nio.file.Path path;
        try {
            path = target.getConfigPath();
        } catch (Exception ex) {
            log().warn("[CxOneAssist] Failed resolving MCP config path", ex);
            return;
        }
        if (path == null) {
            log().warn("[CxOneAssist] MCP config path is null");
            return;
        }

        VirtualFile vf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
        if (vf == null || !vf.exists()) {
            log().warn("[CxOneAssist] mcp.json not found at: " + path);
            ensureState();
            showMcpStatus(state.isAuthenticated() ? Bundle.message(Resource.MCP_NOT_FOUND)
                    : Bundle.message(Resource.MCP_CONFIG_MISSING_SIGNED_OUT, agent.getAgentName()),
                    JBColor.RED);
            return;
        }

        DialogWrapper settings = settingsDialog();
        if (settings == null) {
            openInEditor(vf); // not inside a dialog, so nothing can be lost
            return;
        }
        if (fileToOpenAfterSettings == null) {
            Disposer.register(settings.getDisposable(),
                    () -> ApplicationManager.getApplication().invokeLater(this::openFileAfterSettings));
        }
        fileToOpenAfterSettings = vf; // the latest selection's file, if clicked again
        showMcpStatus(Bundle.message(Resource.MCP_CONFIG_OPENS_AFTER_SETTINGS, path), JBColor.GREEN);
    }

    /** The Settings dialog holding this page, or null. */
    @Nullable
    DialogWrapper settingsDialog() {
        return DialogWrapper.findInstance(mainPanel);
    }

    private void openFileAfterSettings() {
        VirtualFile vf = fileToOpenAfterSettings;
        fileToOpenAfterSettings = null;
        if (vf != null && vf.isValid()) {
            openInEditor(vf);
        }
    }

    private void openInEditor(VirtualFile vf) {
        Project[] open = ProjectManager.getInstance().getOpenProjects();
        Project project = (open.length > 0) ? open[0] : ProjectManager.getInstance().getDefaultProject();
        if (project == null || project.isDisposed()) {
            log().warn("[CxOneAssist] No project available to open mcp.json");
            return;
        }
        FileEditorManager.getInstance(project).openFile(vf, true);
    }

    @Override
    public JPanel getMainPanel() {
        return mainPanel;
    }

    @Override
    public boolean isModified() {
        ensureState();
        if (!state.isAuthenticated()) {
            // An unfinished switch is finished by the next sign-in, not by a signed-out Apply
            return !Objects.equals(aiAgentToSettingsValue((String) aiAgentCombo.getSelectedItem()),
                    AiAgent.fromSettingsValue(state.getAiAgent()).name())
                    || isAuthModeModified();
        }
        return ascaCheckbox.isSelected() != state.isAscaRealtime()
                || ossCheckbox.isSelected() != state.isOssRealtime()
                || secretsCheckbox.isSelected() != state.isSecretDetectionRealtime()
                || containersCheckbox.isSelected() != state.isContainersRealtime()
                || iacCheckbox.isSelected() != state.isIacRealtime()
                || !Objects.equals(containersToolCombo.getSelectedItem(), state.getContainersTool())
                || getSelectedSeverityThreshold() != DevAssistSeverityThreshold.fromValue(state.getDevAssistSeverityThreshold())
                || selfHealingCheckbox.isSelected() != state.isSelfHealingEnabled()
                || !Objects.equals(aiAgentToSettingsValue((String) aiAgentCombo.getSelectedItem()),
                        AiAgent.fromSettingsValue(state.getAiAgent()).name())
                || isAuthModeModified()
                // An unfinished agent switch: Apply retries it, which needs MCP enabled for the tenant
                || state.isMcpEnabled() && hasPendingCleanup();
    }

    /** Compares effective modes, so an agent forced to Token Based isn't modified by a saved OAuth preference. */
    private boolean isAuthModeModified() {
        McpAuthMode selected = getSelectedAuthMode();
        McpAuthMode saved = savedAuthMode();
        if (selected == saved) {
            return false;
        }
        AiAgent agent = AiAgent.fromAgentName((String) aiAgentCombo.getSelectedItem());
        return agent.effectiveAuthMode(selected) != agent.effectiveAuthMode(saved);
    }

    @Override
    public void apply() throws ConfigurationException {
        ensureState();
        hideMcpStatus(); // an earlier error no longer applies; this Apply reports its own result
        if (!state.isAuthenticated()) {
            applySignedOut();
            return;
        }

        boolean ascaSelected = ascaCheckbox.isSelected();
        boolean ossSelected = ossCheckbox.isSelected();
        boolean secretsSelected = secretsCheckbox.isSelected();
        boolean containersSelected = containersCheckbox.isSelected();
        boolean iacSelected = iacCheckbox.isSelected();

        state.setAscaRealtime(ascaSelected);
        // Sync legacy ASCA setting for compatibility with existing code
        state.setAsca(ascaSelected);
        state.setOssRealtime(ossSelected);
        state.setSecretDetectionRealtime(secretsSelected);
        state.setContainersRealtime(containersSelected);
        state.setIacRealtime(iacSelected);
        String selectedValue = (String) containersToolCombo.getSelectedItem();
        state.setContainersTool(selectedValue);
        state.setDevAssistSeverityThreshold(getSelectedSeverityThreshold().name());
        // Saved here, written to the JetBrains onboarding file once SETTINGS_APPLIED is published below
        state.setSelfHealingEnabled(selfHealingCheckbox.isSelected());

        AiAgent previousAgent = AiAgent.fromSettingsValue(state.getAiAgent());
        AiAgent newAgent = AiAgent.fromAgentName((String) aiAgentCombo.getSelectedItem());
        boolean agentChanged = previousAgent != newAgent;

        McpAuthMode previousAuthMode = savedAuthMode();
        // Null while still undecided: never save the placeholder shown during detection
        McpAuthMode newAuthMode = isAuthModeUndecided() ? null : authModeToSave();
        boolean effectiveAuthModeChanged = newAuthMode != null && previousAuthMode != newAuthMode
                && newAgent.effectiveAuthMode(previousAuthMode) != newAgent.effectiveAuthMode(newAuthMode);
        // A running manual install may use an older mode: re-install, superseding it so the latest Apply wins
        boolean pendingInstallForNewAgent = mcpInstallInProgress && pendingInstallAgent == newAgent;
        // Dialogs first, outside the coordination lock
        int restartResult = agentChanged ? confirmAgentChange(newAgent) : 1;
        boolean reinstall = effectiveAuthModeChanged || pendingInstallForNewAgent;
        String credential = agentChanged || reinstall || hasPendingCleanup() ? applyCredential() : null;
        // Saved in one step under the lock; the previous agent's entry is removed only after the new one is written
        McpHandoff handoff = McpSettingsSave.saveApplied(state, previousAgent, newAgent, newAuthMode,
                credential, reinstall);
        if (newAuthMode != null) {
            savedAuthMode = newAuthMode;
        }
        if (handoff != null) {
            runHandoffInBackground(handoff);
        } else if (newAuthMode == null && credential != null) {
            runConfiguredSetupInBackground(credential); // decides the mode off the UI thread
        }
        if (restartResult == 0) {
            ApplicationManagerEx.getApplicationEx().restart(true);
        }

        state.setUserPreferences(ascaSelected, ossSelected, secretsSelected, containersSelected, iacSelected);

        ApplicationManager.getApplication().getMessageBus()
                .syncPublisher(SettingsListener.SETTINGS_APPLIED)
                .settingsApplied();

        ApplicationManager.getApplication().executeOnPooledThread(this::validateIACEngine);
    }

    /**
     * Saves only the assistant and auth mode; no MCP file is written without a credential, so the old
     * assistant's entry is left as a pending cleanup for the next sign-in.
     */
    private void applySignedOut() {
        AiAgent previousAgent = AiAgent.fromSettingsValue(state.getAiAgent());
        AiAgent newAgent = selectedAgent();
        // Still undecided: left unset, so the first sign-in decides it
        McpAuthMode newAuthMode = isAuthModeUndecided() ? null : authModeToSave();
        int restartResult = previousAgent != newAgent ? confirmAgentChange(newAgent) : 1;
        McpSettingsSave.saveSignedOut(state, previousAgent, newAgent, newAuthMode);
        if (newAuthMode != null) {
            savedAuthMode = newAuthMode;
        }
        ApplicationManager.getApplication().getMessageBus()
                .syncPublisher(SettingsListener.SETTINGS_APPLIED)
                .settingsApplied();
        if (restartResult == 0) {
            ApplicationManagerEx.getApplicationEx().restart(true);
        }
    }

    /** Shown before anything is saved, never under a lock; returns 0 if the user chose to restart now. */
    private int confirmAgentChange(AiAgent newAgent) {
        if (!isAgentInstalled(newAgent)) {
            log().warn("[CxOneAssist] Selected AI agent plugin is not installed: " + newAgent.getAgentName());
            showAgentNotInstalledPopup(newAgent);
            return 1;
        }
        return newAgent == AiAgent.JETBRAINS_AI_ASSISTANT ? showRestartIdePopup() : 1;
    }

    /** The saved mode, else the provisional one shown, so showing a fallback doesn't mark the page modified. */
    private McpAuthMode savedAuthMode() {
        if (savedAuthMode != null) {
            return savedAuthMode;
        }
        return provisionalAuthMode != null ? provisionalAuthMode : McpAuthMode.fromSettingsValue(state.getMcpAuthMode());
    }

    /**
     * The page has no mode to save: none was saved when it opened, detection gave no final one, and
     * the user hasn't picked one. Apply then leaves the saved mode as it is, including one a
     * background install saved since, so a fallback shown here never overwrites it.
     */
    private boolean isAuthModeUndecided() {
        return savedAuthMode == null && !authModeChangedByUser
                && (authModeUnsetWhenOpened || StringUtil.isEmpty(state.getMcpAuthMode()));
    }

    /** The saved mode, or null if none is saved yet; reads no file. */
    McpAuthMode resolveSavedAuthMode() {
        return McpInstallService.savedAuthMode(state);
    }

    /** Seam over {@link McpInstallService#detectUnsetAuthMode}, which reads Copilot's config. */
    McpInstallService.UnsetModeDecision detectUnsetAuthMode() {
        return McpInstallService.detectUnsetAuthMode();
    }

    /**
     * Shows what an unset mode resolves to (Token Based if Copilot already has a Token Based entry)
     * without saving it; startup or the next Apply saves it.
     */
    private void detectUnsetAuthModeInBackground(long generation) {
        try {
            CompletableFuture.supplyAsync(this::detectUnsetAuthMode, backgroundExecutor())
                    .handle((decision, error) -> {
                        if (error != null) {
                            log().warn("[CxOneAssist] Could not detect the MCP authentication mode", error);
                        }
                        return decision;
                    })
                    .thenAccept(decision -> SwingUtilities.invokeLater(() -> applyDetectedAuthMode(generation, decision)));
        } catch (RuntimeException e) {
            log().warn("[CxOneAssist] Could not detect the MCP authentication mode", e);
            applyDetectedAuthMode(generation, null);
        }
    }

    /**
     * Ends detection. A final result becomes the mode the next Apply saves; a provisional one (e.g.
     * Copilot's config couldn't be read) is only shown, and like a failed detection (null) leaves the
     * mode undecided, so Apply doesn't persist it and the background setup decides it later.
     */
    void applyDetectedAuthMode(long generation, @Nullable McpInstallService.UnsetModeDecision detected) {
        if (generation != authModeGeneration) {
            return; // a later reset started its own detection
        }
        authModeDetectionPending = false;
        // Install MCP or Apply may already have set the mode
        if (detected != null && savedAuthMode == null) {
            McpAuthMode mode = detected.getMode();
            if (detected.isFinal()) {
                savedAuthMode = mode;
            } else {
                provisionalAuthMode = mode;
            }
            if (!authModeChangedByUser) {
                userAuthMode = mode;
                syncAuthModeWithAgent();
            }
        }
        updateMcpAuthModeControls();
    }

    @Override
    public void reset() {
        state = GlobalSettingsState.getInstance();

        // Initialize ASCA checkbox - use realtime setting or fallback to legacy setting for compatibility
        boolean ascaState = state.isAscaRealtime() || state.isAsca();
        ascaCheckbox.setSelected(ascaState);

        ossCheckbox.setSelected(state.isOssRealtime());
        secretsCheckbox.setSelected(state.isSecretDetectionRealtime());
        containersCheckbox.setSelected(state.isContainersRealtime());
        iacCheckbox.setSelected(state.isIacRealtime());
        containersToolCombo.setSelectedItem(state.getContainersTool());
        severityThresholdCombo.setSelectedItem(DevAssistSeverityThreshold.fromValue(state.getDevAssistSeverityThreshold()));
        updateSeverityThresholdHint();
        selfHealingCheckbox.setSelected(state.isSelfHealingEnabled());
        // Set before the agent dropdown, whose listener derives the displayed mode from it
        long generation = ++authModeGeneration;
        authModeChangedByUser = false;
        provisionalAuthMode = null;
        savedAuthMode = resolveSavedAuthMode();
        authModeUnsetWhenOpened = savedAuthMode == null;
        authModeDetectionPending = savedAuthMode == null;
        userAuthMode = savedAuthMode();
        aiAgentCombo.setSelectedItem(aiAgentToLabel(state.getAiAgent()));
        syncAuthModeWithAgent();

        updateAssistState();
        updateMcpAuthModeControls();
        if (authModeDetectionPending) {
            detectUnsetAuthModeInBackground(generation);
        }
    }

    McpAuthMode getSelectedAuthMode() {
        int index = mcpAuthModeCombo.getSelectedIndex();
        return index >= 0 && index < AUTH_MODE_ITEMS.length ? AUTH_MODE_ITEMS[index] : McpAuthMode.DEFAULT;
    }

    /** For agents without OAuth, keeps the remembered OAuth-capable choice so switching back restores it. */
    McpAuthMode authModeToSave() {
        if (selectedAgent().supportsMcpOAuth()) {
            return getSelectedAuthMode();
        }
        return userAuthMode != null ? userAuthMode : savedAuthMode();
    }

    private static int authModeToIndex(McpAuthMode mode) {
        for (int i = 0; i < AUTH_MODE_ITEMS.length; i++) {
            if (AUTH_MODE_ITEMS[i] == mode) {
                return i;
            }
        }
        return 0;
    }

    private void selectAuthMode(McpAuthMode mode) {
        int index = authModeToIndex(mode);
        if (mcpAuthModeCombo.getSelectedIndex() == index) {
            return;
        }
        updatingAuthModeCombo = true;
        try {
            mcpAuthModeCombo.setSelectedIndex(index);
        } finally {
            updatingAuthModeCombo = false;
        }
    }

    private void onAuthModeSelected() {
        if (updatingAuthModeCombo) {
            return;
        }
        if (selectedAgent().supportsMcpOAuth()) {
            userAuthMode = getSelectedAuthMode();
            authModeChangedByUser = true;
        }
        updateMcpAuthModeControls();
    }

    private void syncAuthModeWithAgent() {
        selectAuthMode(selectedAgent().supportsMcpOAuth() ? userAuthMode : McpAuthMode.TOKEN);
    }

    private AiAgent selectedAgent() {
        return AiAgent.fromAgentName((String) aiAgentCombo.getSelectedItem());
    }

    /** JetBrains AI Assistant's MCP client doesn't support OAuth, so it shows Token Based, disabled, with a note. */
    private void updateMcpAuthModeControls() {
        AiAgent agent = selectedAgent();
        boolean oauthSupported = agent.supportsMcpOAuth();
        boolean controlsReady = mcpControlsEnabled && !authModeDetectionPending;
        mcpAuthModeCombo.setEnabled(controlsReady && oauthSupported);
        String hint = null;
        if (!oauthSupported) {
            hint = Bundle.message(Resource.MCP_AUTH_MODE_OAUTH_UNSUPPORTED, agent.getAgentName());
        } else if (getSelectedAuthMode() == McpAuthMode.OAUTH) {
            hint = Bundle.message(Resource.MCP_AUTH_MODE_OAUTH_HINT);
        }
        mcpAuthModeHint.setForeground(JBColor.GRAY);
        mcpAuthModeHint.setText(hint == null ? "" : wrapHelpText(hint));
        mcpAuthModeHint.setVisible(hint != null);
        if (installMcpLink != null) {
            installMcpLink.setEnabled(controlsReady);
        }
    }

    /** Wraps help text so long descriptions don't widen the settings panel. */
    static String wrapHelpText(String text) {
        return wrapHelpText(text, HELP_TEXT_WIDTH);
    }

    static String wrapHelpText(String text, int widthPx) {
        return "<html><div style='width:" + widthPx + "px;'>"
                + StringUtil.escapeXmlEntities(text) + "</div></html>";
    }

    /** Checked up front so the user gets an actionable message instead of a generic install failure. */
    private boolean canBuildOAuthMcpUrl(String credential) {
        try {
            McpSettingsInjector.getOAuthMCPUrl(credential);
            return true;
        } catch (IllegalStateException e) {
            log().warn("[CxOneAssist] Cannot derive OAuth MCP URL from the stored credential", e);
            return false;
        }
    }

    private static String aiAgentToSettingsValue(String label) {
        return AiAgent.fromAgentName(label).name();
    }

    private static String aiAgentToLabel(String settingsValue) {
        return AiAgent.fromSettingsValue(settingsValue).getDropdownLabel();
    }

    private DevAssistSeverityThreshold getSelectedSeverityThreshold() {
        Object selected = severityThresholdCombo.getSelectedItem();
        return selected instanceof DevAssistSeverityThreshold
                ? (DevAssistSeverityThreshold) selected
                : DevAssistSeverityThreshold.DEFAULT;
    }

    private void updateSeverityThresholdHint() {
        DevAssistSeverityThreshold threshold = getSelectedSeverityThreshold();
        List<String> labels = threshold.getIncludedLabels();
        String included = labels.size() == 1
                ? labels.get(0)
                : String.join(", ", labels.subList(0, labels.size() - 1)) + " & " + labels.get(labels.size() - 1);
        severityThresholdHint.setText(Bundle.message(Resource.SEVERITY_THRESHOLD_HINT, threshold.getLabel(), included));
    }

    private void updateAssistState() {
        ensureState();
        boolean authenticated = state.isAuthenticated();
        boolean hasAssistLicense = state.isOneAssistLicenseEnabled() || state.isDevAssistLicenseEnabled();

        if (!authenticated) {
            // No license information before sign-in
            showSignedOutView();
            return;
        }
        aiAgentCombo.setEnabled(true);

        if (!hasAssistLicense) {
            // No Assist licenses: hide UI and hard-disable realtime scanners.
            disableAssistUI("CxOne Assist is unavailable without a One Assist or Dev Assist license.",
                    JBColor.RED,
                    false);
            return;
        }

        // License present and authenticated - show panel
        mainPanel.setVisible(true);

        // Check if MCP status hasn't been checked yet (upgrade scenario)
        if (!state.isMcpStatusChecked()) {
            checkAndUpdateMcpStatusAsync();
            return; // UI will be updated when async check completes
        }

        // If authenticated, use the cached MCP status (determined during authentication)
        boolean mcpEnabled = state.isMcpEnabled();
        boolean isAuthenticated = state.isAuthenticated();
        updateUIWithMcpStatus(mcpEnabled, isAuthenticated);
    }

    /**
     * Scanner controls are disabled and their flags left untouched, so the first login applies the tenant
     * defaults as if the page had never been opened.
     */
    private void showSignedOutView() {
        mainPanel.setVisible(true);
        setScannerControlsEnabled(false);
        ascaInstallationMsg.setVisible(false);
        assistMessageLabel.setText(Bundle.message(Resource.CXONE_ASSIST_SIGNED_OUT_MESSAGE));
        assistMessageLabel.setForeground(JBColor.GRAY);
        assistMessageLabel.setVisible(true);
        aiAgentCombo.setEnabled(true);
        mcpControlsEnabled = true;
        updateMcpAuthModeControls();
        mainPanel.revalidate();
        mainPanel.repaint();
    }

    private void setScannerControlsEnabled(boolean enabled) {
        ascaCheckbox.setEnabled(enabled);
        ossCheckbox.setEnabled(enabled);
        secretsCheckbox.setEnabled(enabled);
        containersCheckbox.setEnabled(enabled);
        iacCheckbox.setEnabled(enabled);
        containersToolCombo.setEnabled(enabled);
        severityThresholdCombo.setEnabled(enabled);
        // Disabled signed out or without MCP / a license; the saved choice is kept and comes back with them
        selfHealingCheckbox.setEnabled(enabled);
    }

    private void disableAssistUI(String message, Color color, boolean keepVisible) {
        ensureState();

        mainPanel.setVisible(keepVisible);

        setScannerControlsEnabled(false);
        aiAgentCombo.setEnabled(false);
        mcpControlsEnabled = false;
        updateMcpAuthModeControls();
        if (installMcpLink != null) {
            installMcpLink.setEnabled(false);
        }

        // Preserve user preferences once before clearing, so they can be restored when license becomes available
        if (!state.getUserPreferencesSet()) {
            state.saveCurrentSettingsAsUserPreferences();
        }

        // Uncheck all realtime scanners in UI and state
        ascaCheckbox.setSelected(false);
        ossCheckbox.setSelected(false);
        secretsCheckbox.setSelected(false);
        containersCheckbox.setSelected(false);
        iacCheckbox.setSelected(false);

        boolean settingsChanged = false;
        if (state.isAscaRealtime() || state.isAsca()) {
            state.setAscaRealtime(false);
            state.setAsca(false);
            settingsChanged = true;
        }
        if (state.isOssRealtime()) {
            state.setOssRealtime(false);
            settingsChanged = true;
        }
        if (state.isSecretDetectionRealtime()) {
            state.setSecretDetectionRealtime(false);
            settingsChanged = true;
        }
        if (state.isContainersRealtime()) {
            state.setContainersRealtime(false);
            settingsChanged = true;
        }
        if (state.isIacRealtime()) {
            state.setIacRealtime(false);
            settingsChanged = true;
        }

        if (settingsChanged) {
            GlobalSettingsState.getInstance().apply(state);
            ApplicationManager.getApplication().getMessageBus()
                    .syncPublisher(SettingsListener.SETTINGS_APPLIED)
                    .settingsApplied();
        }

        if (keepVisible && message != null && !message.isBlank()) {
            assistMessageLabel.setText(message);
            assistMessageLabel.setForeground(color);
            assistMessageLabel.setVisible(true);
        } else {
            assistMessageLabel.setVisible(false);
        }
    }


    /**
     * Saves what the tenant's MCP status means for the realtime scanner settings, then shows it. The
     * settings part also runs once Settings has closed, so a tenant check that was still running
     * isn't lost; the page is updated only while it is open.
     */
    private void updateUIWithMcpStatus(boolean mcpEnabled, boolean isAuthenticated) {
        applyMcpStatusToSettings(mcpEnabled);
        if (disposed) {
            return;
        }
        setScannerControlsEnabled(mcpEnabled && isAuthenticated);
        // Enable install MCP link only if MCP is enabled at tenant level AND user is authenticated
        installMcpLink.setEnabled(mcpEnabled && isAuthenticated);
        mcpControlsEnabled = mcpEnabled && isAuthenticated;
        updateMcpAuthModeControls();

        ensureState();
        if (!mcpEnabled) {
            // When MCP is disabled, uncheck all scanner checkboxes to prevent realtime scanning
            ascaCheckbox.setSelected(false);
            ossCheckbox.setSelected(false);
            secretsCheckbox.setSelected(false);
            containersCheckbox.setSelected(false);
            iacCheckbox.setSelected(false);
            containersToolCombo.setSelectedItem(state.getContainersTool());

            assistMessageLabel.setText(Bundle.message(Resource.CXONE_ASSIST_MCP_DISABLED_MESSAGE));
            assistMessageLabel.setForeground(JBColor.RED);
            assistMessageLabel.setVisible(true);
        } else {
            // Update UI to reflect current scanner state (including any restored preferences)
            ascaCheckbox.setSelected(state.isAscaRealtime());
            ossCheckbox.setSelected(state.isOssRealtime());
            secretsCheckbox.setSelected(state.isSecretDetectionRealtime());
            containersCheckbox.setSelected(state.isContainersRealtime());
            iacCheckbox.setSelected(state.isIacRealtime());
            containersToolCombo.setSelectedItem(state.getContainersTool());
            assistMessageLabel.setVisible(false);
            assistMessageLabel.setText(""); // Clear any previous message
        }
    }

    /**
     * MCP disabled for the tenant: keeps the scanner choices as user preferences and turns the realtime
     * scanners off. MCP enabled: restores the saved preferences. Changes only settings, never the page.
     */
    private void applyMcpStatusToSettings(boolean mcpEnabled) {
        ensureState();
        if (!mcpEnabled) {
            // Preserve current scanner settings as user preferences before disabling
            if (!state.getUserPreferencesSet()) {
                state.saveCurrentSettingsAsUserPreferences();
                log().debug("[CxOneAssist] Preserved scanner settings as user preferences (MCP disabled)");
            }

            boolean settingsChanged = false;
            if (state.isAscaRealtime()) {
                state.setAscaRealtime(false);
                settingsChanged = true;
            }
            if (state.isOssRealtime()) {
                state.setOssRealtime(false);
                settingsChanged = true;
            }
            if (state.isSecretDetectionRealtime()) {
                state.setSecretDetectionRealtime(false);
                settingsChanged = true;
            }

            if (state.isContainersRealtime()) {
                state.setContainersRealtime(false);
                settingsChanged = true;
            }
            if (state.isIacRealtime()) {
                state.setIacRealtime(false);
                settingsChanged = true;
            }

            if (settingsChanged) {
                GlobalSettingsState.getInstance().apply(state);
                ApplicationManager.getApplication().getMessageBus()
                        .syncPublisher(SettingsListener.SETTINGS_APPLIED)
                        .settingsApplied();
            }
        } else if (state.getUserPreferencesSet()) {
            // MCP is enabled - restore user preferences if available
            boolean preferencesApplied = state.applyUserPreferencesToRealtimeSettings();
            if (preferencesApplied) {
                log().debug("[CxOneAssist] Restored user preferences for realtime scanners");
                // Changes are automatically persisted since state is the singleton instance
                ApplicationManager.getApplication().getMessageBus()
                        .syncPublisher(SettingsListener.SETTINGS_APPLIED)
                        .settingsApplied();
            }
        }
    }

    /**
     * Asynchronously checks MCP status when it hasn't been checked before.
     * This handles the upgrade scenario where a user is already authenticated
     * but using a newer plugin version that includes MCP status checking.
     */
    private void checkAndUpdateMcpStatusAsync() {
        // Show loading message while checking
        assistMessageLabel.setText(Bundle.message(Resource.CHECKING_MCP_STATUS));
        assistMessageLabel.setForeground(JBColor.GRAY);
        assistMessageLabel.setVisible(true);

        // Disable controls while checking
        setScannerControlsEnabled(false);
        installMcpLink.setEnabled(false);
        mcpControlsEnabled = false;
        updateMcpAuthModeControls();

        // The result belongs to this sign-in session: after a logout or another sign-in (possibly to
        // another tenant) it would overwrite that session's MCP availability and scanner preferences
        long session = AiAgent.currentMcpSession();
        CompletableFuture.supplyAsync(() -> {
            try {
                GlobalSettingsState currentState = GlobalSettingsState.getInstance();
                GlobalSettingsSensitiveState currentSensitiveState = GlobalSettingsSensitiveState.getInstance();
                return TenantSetting.isAiMcpServerEnabled(currentState, currentSensitiveState);
            } catch (Exception ex) {
                log().warn("Failed to check MCP status during upgrade scenario", ex);
                return false; // Default to disabled on error
            }
        }, tenantCheckExecutor()).whenComplete((mcpEnabled, throwable) -> {
            SwingUtilities.invokeLater(() -> {
                if (session != AiAgent.currentMcpSession()) {
                    log().debug("[CxOneAssist] Ignored a tenant MCP status from an earlier sign-in session");
                    return;
                }
                ensureState();
                if (!state.isAuthenticated()) {
                    return;
                }

                // For future upgrade scenarios: preserve existing scanner configuration as user preferences
                // This prevents plugin updates from losing the user's current scanner settings
                if (!state.getUserPreferencesSet()) {
                    state.saveCurrentSettingsAsUserPreferences();
                    log().debug("[CxOneAssist] Preserved existing scanner configuration during upgrade");
                }

                // Update state with the determined MCP status
                state.setMcpEnabled(mcpEnabled);
                state.setMcpStatusChecked(true);
                // Changes are automatically persisted since state is the singleton instance

                // Update UI based on MCP availability (will restore preferences if MCP enabled)
                boolean isAuthenticated = state.isAuthenticated();
                updateUIWithMcpStatus(mcpEnabled, isAuthenticated);

                if (throwable != null) {
                    log().warn("Error during MCP status check", throwable);
                }
            });
        });
    }

    private void ensureState() {
        // Always get fresh state to ensure we have the latest MCP configuration
        state = GlobalSettingsState.getInstance();
    }

    private static String formatTitle(String raw) {
        if (raw == null) {
            return "<html></html>";
        }
        int idx = raw.indexOf(':');
        if (idx < 0 || idx == raw.length() - 1) {
            return String.format(Constants.HTML_WRAPPER_FORMAT, raw);
        }
        String before = raw.substring(0, idx + 1);
        String after = raw.substring(idx + 1).trim();
        String html = String.format("%s <b>%s</b>", before, after);
        return String.format(Constants.HTML_WRAPPER_FORMAT, html);
    }

    private void addAscaCheckBoxListener() {
        ascaCheckbox.addItemListener(e -> {
            if (e.getStateChange() == ItemEvent.SELECTED) {
                // Show success message when enabled
                setAscaInstallationMsg(Bundle.message(Resource.ASCA_STARTED_MSG), JBColor.GREEN);
                ascaInstallationMsg.setVisible(true);

                // Auto-hide message after 3 seconds; stopped with the other timers when Settings closes
                if (ascaMessageTimer != null) {
                    ascaMessageTimer.stop();
                }
                ascaMessageTimer = new Timer(3000, event -> ascaInstallationMsg.setVisible(false));
                ascaMessageTimer.setRepeats(false);
                ascaMessageTimer.start();
            } else {
                // Hide message when disabled
                ascaInstallationMsg.setVisible(false);
            }
        });
    }

    private void setAscaInstallationMsg(String message, JBColor color) {
        ascaInstallationMsg.setText(String.format("<html>%s</html>", message));
        ascaInstallationMsg.setForeground(color);
    }

    private void validateIACEngine() {
        String engineName = state.getContainersTool();
        try {
            CxWrapperFactory.build().checkEngineExist(engineName);
            lastNotificationEngine = "";
        } catch (Exception e) {
            if (engineName.equalsIgnoreCase(lastNotificationEngine)) {
                return;
            }
            lastNotificationEngine = engineName;
            ApplicationManager.getApplication().invokeLater(() -> {
                Utils.showAppLevelNotification(DevAssistConstants.IAC_ENGINE_VALIDATION_ERROR, String.format("%s %s", e.getMessage(), DevAssistConstants.IAC_PREREQUISITE),
                        NotificationType.WARNING,
                        true, Bundle.message(Resource.DEVASSIST_DOC_LINK));
            });
        }
    }
}
