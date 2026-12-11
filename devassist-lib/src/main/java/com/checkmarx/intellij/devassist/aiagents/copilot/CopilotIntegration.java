package com.checkmarx.intellij.devassist.aiagents.copilot;

import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.aiagents.ChatIntegrationResult;
import com.intellij.ide.DataManager;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.ui.EditorTextField;
import com.intellij.openapi.editor.actionSystem.EditorActionHandler;
import com.intellij.openapi.editor.actionSystem.EditorAction;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.ex.ActionUtil;
import com.intellij.openapi.actionSystem.impl.ActionButton;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Computable;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ui.content.Content;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;
import javax.swing.text.JTextComponent;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.awt.event.KeyEvent;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Utility class for integrating with GitHub Copilot Chat in IntelliJ IDEA.
 *
 * <p>
 * This class provides automated interaction with Copilot Chat to send fix
 * prompts.
 * Since GitHub Copilot does not expose a public API, this implementation uses
 * component-based UI automation with reflection to access Copilot's internal
 * components.
 * <p>
 * If automation fails, the prompt remains in the clipboard and the user is
 * notified to paste manually.
 *
 * @see <a href="https://github.com/orgs/community/discussions/172311">GitHub
 * Copilot API Discussion</a>
 */
public final class CopilotIntegration {

    private static final Logger LOGGER = Utils.getLogger(CopilotIntegration.class);

    // ==================== Configuration Constants ====================

    /**
     * Configuration for timing delays in UI automation.
     * These values are tuned for typical IDE response times.
     *
     * <p>All delays can be overridden via system properties for troubleshooting:
     * <ul>
     *   <li>{@code -Dcx.copilot.delay.open=1500} - Delay after opening Copilot</li>
     *   <li>{@code -Dcx.copilot.delay.mode=1000} - Delay for Agent mode UI to load</li>
     *   <li>{@code -Dcx.copilot.delay.popup.open=150} - Delay for popup to open</li>
     *   <li>{@code -Dcx.copilot.delay.popup.select=150} - Delay after selecting in popup</li>
     *   <li>{@code -Dcx.copilot.delay.popup.close=250} - Delay after closing popup</li>
     * </ul>
     */
    private static final class Timing {
        /**
         * Delay after opening Copilot to allow UI to fully render (default: 1200ms)
         */
        static final int COPILOT_OPEN_DELAY_MS = Integer.getInteger("cx.copilot.delay.open", 1200);

        /**
         * Maximum time to poll for the Agent mode UI (combo box items / recreated
         * panel) to become available after a mode switch (default: 800ms).
         * Copilot populates the mode list and chat panel asynchronously (backed by
         * coroutines talking to a separate agent process), so this is a poll
         * budget rather than a blind sleep.
         */
        static final int AGENT_MODE_DELAY_MS = Integer.getInteger("cx.copilot.delay.mode", 800);

        /**
         * Delay for dropdown popup to open (default: 100ms)
         */
        static final int POPUP_OPEN_DELAY_MS = Integer.getInteger("cx.copilot.delay.popup.open", 100);

        /**
         * Delay after selecting item in dropdown (default: 100ms)
         */
        static final int POPUP_SELECT_DELAY_MS = Integer.getInteger("cx.copilot.delay.popup.select", 100);

        /**
         * Delay after closing dropdown popup (default: 200ms)
         */
        static final int POPUP_CLOSE_DELAY_MS = Integer.getInteger("cx.copilot.delay.popup.close", 200);

        /**
         * Interval between polling attempts while waiting for asynchronous
         * Copilot UI state (mode list population, panel recreation, input field
         * creation, send control enablement) to settle (default: 150ms).
         */
        static final int POLL_INTERVAL_MS = Integer.getInteger("cx.copilot.delay.poll.interval", 150);

        /**
         * Maximum time to poll for the chat input field to appear after a mode
         * switch (default: 3000ms).
         */
        static final int INPUT_FIELD_MAX_WAIT_MS = Integer.getInteger("cx.copilot.delay.poll.input", 3000);

        /**
         * Maximum time to poll for the real send control (send button/action) to
         * appear and become enabled after the prompt text is set (default: 2000ms).
         * The same bounded budget is used separately for insertion and submission
         * acknowledgement. Polling returns as soon as the condition is met.
         * Copilot enables/creates its send control reactively in response to the
         * text change, on its own async dispatch, so it can legitimately not
         * exist yet in the same EDT frame as the {@code setText()} call.
         */
        static final int SEND_CONTROL_MAX_WAIT_MS = Integer.getInteger("cx.copilot.delay.poll.send", 2000);

        /**
         * Multiplier applied to {@link #COPILOT_OPEN_DELAY_MS}, {@link #AGENT_MODE_DELAY_MS},
         * {@link #INPUT_FIELD_MAX_WAIT_MS} and {@link #SEND_CONTROL_MAX_WAIT_MS} the very first
         * time the Copilot tool window is shown in this IDE session (default: 3x).
         */
        static final int COLD_START_MULTIPLIER = Integer.getInteger("cx.copilot.delay.coldStartMultiplier", 3);

        /**
         * Maximum time to poll for Copilot's "New Chat Session" control to appear
         */
        static final int NEW_CHAT_SESSION_MAX_WAIT_MS = Integer.getInteger("cx.copilot.delay.poll.newChat", 1500);

        /**
         * Maximum time to wait for Copilot's pending-edits confirmation dialog to appear after
         * clicking "New Chat Session" (default: 800ms).
         */
        static final int NEW_CHAT_CONFIRMATION_MAX_WAIT_MS = Integer.getInteger("cx.copilot.delay.poll.newChatConfirm", 800);
    }

    /**
     * Text Copilot uses on the "keep going" button of its pending-edits confirmation dialog
     * (shown when starting a new chat session would discard unapplied agent file edits).
     */
    private static final String DISCARD_PENDING_EDITS_BUTTON_TEXT = "Discard and Continue";

    /**
     * Known Copilot action IDs for opening the chat window
     */
    private static final String[] COPILOT_CHAT_ACTION_IDS = {
            "copilot.chat.show",
            "GitHub.Copilot.Chat.Show",
            "copilot.openChat",
            "copilot.chat.openChat"
    };

    /**
     * Known Copilot tool window IDs
     */
    private static final String[] COPILOT_TOOL_WINDOW_IDS = {
            "GitHub Copilot Chat",
            "Copilot Chat",
            "GitHub Copilot"
    };

    // ==================== Copilot UI Component Constants ====================

    /**
     * Copilot chat mode names
     */
    private static final class ChatMode {
        static final String AGENT = "agent";
        static final String ASK = "ask";
        static final String EDIT = "edit";
        static final String PLAN = "plan";
        /**
         * Pattern to identify Agent mode by ID in combo box items
         */
        static final String AGENT_ID_PATTERN = "id=agent";
    }

    /**
     * Copilot UI component class name patterns
     */
    private static final class CopilotUIComponents {
        static final String CHAT_MODE_COMBO_BOX = "ChatMode";
        static final String MODE_COMBO = "ModeCombo";
        static final String CHAT_MODE_ITEM = "ChatModeItem";
        static final String MODE = "Mode";
    }

    // ==================== Result Types ====================

    /**
     * Result of a Copilot integration operation.
     */
    private CopilotIntegration() {
        // Prevent instantiation
    }

    // ==================== Public API ====================

    /**
     * Opens Copilot chat, switches to agent mode, pastes the prompt, and sends it
     * automatically.
     * This provides a fully automated one-click fix experience.
     *
     * <p>
     * The operation follows these steps:
     * <ol>
     * <li>Copy prompt to clipboard (always done first as fallback)</li>
     * <li>Attempt to open Copilot chat tool window</li>
     * <li>Wait for Copilot to gain focus</li>
     * <li>Switch to Agent mode using dropdown navigation</li>
     * <li>Paste the prompt from clipboard</li>
     * <li>Send the message</li>
     * </ol>
     *
     * @param prompt  The fix prompt to send to Copilot
     * @param project The current project context
     * @return true if the operation was initiated successfully, false otherwise
     */
    public static boolean openCopilotWithPrompt(@NotNull String prompt, @NotNull Project project) {
        ChatIntegrationResult result = openCopilotWithPromptDetailed(prompt, project, null);
        return result.isSuccess();
    }

    /**
     * Opens Copilot with prompt and provides detailed result via callback.
     *
     * <p>
     * Returns a preliminary result immediately, then performs automated paste/send
     * asynchronously. If a completion callback is provided, it will be invoked with
     * the actual final result after automation completes.
     *
     * @param prompt   The fix prompt to send to Copilot
     * @param project  The current project context
     * @param callback Optional callback to receive the final result after automation completes
     * @return Immediate result indicating if operation was initiated
     */
    public static ChatIntegrationResult openCopilotWithPromptDetailed(
            @NotNull String prompt,
            @NotNull Project project,
            @Nullable Consumer<ChatIntegrationResult> callback) {

        LOGGER.debug("CxFix: Starting Copilot integration workflow");

        // Step 1: Always copy to clipboard first (guaranteed fallback)
        if (!copyToClipboard(prompt)) {
            ChatIntegrationResult result = ChatIntegrationResult.notAvailable(
                    "Failed to copy prompt to clipboard");
            notifyCallback(callback, result);
            return result;
        }
        LOGGER.debug("CxFix: Prompt copied to clipboard");

        // Step 2: Check if Copilot is available
        if (!isCopilotAvailable(project)) {
            LOGGER.debug("CxFix: Copilot not available, prompt copied to clipboard");
            ChatIntegrationResult result = ChatIntegrationResult.notAvailable(
                    "GitHub Copilot is not installed or available. The fix prompt has been copied to your clipboard.");
            notifyCallback(callback, result);
            return result;
        }

        // Step 3: Detect whether Copilot's chat panel has never been shown yet in this IDE
        // session - its first-ever render is slower than the steady-state automation budgets
        // assume, so that case needs extended timing (see Timing.COLD_START_MULTIPLIER).
        //
        // Wrapped in try/catch because isColdStart queries UI state (toolWindow.isVisible()),
        // which requires EDT access on some platform versions. If the query fails, default to
        // true (assume cold start) - this is the safer assumption as it gives more time for UI init.
        boolean coldStart;
        try {
            coldStart = ApplicationManager.getApplication().runReadAction(
                    (Computable<Boolean>) () -> isColdStart(project));
        } catch (Exception e) {
            LOGGER.debug("CxFix: Failed to detect cold start, defaulting to true for safer timing", e);
            coldStart = true; // Safe default: assume cold start, give more time for UI init
        }

        // Step 4: Try to open Copilot chat
        boolean opened = ApplicationManager.getApplication().runReadAction(
                (Computable<Boolean>) () -> tryOpenCopilotChat(project));

        if (!opened) {
            LOGGER.warn("CxFix: Failed to open Copilot chat window");
            ChatIntegrationResult result = ChatIntegrationResult.notAvailable(
                    "Could not open Copilot chat. The fix prompt has been copied to your clipboard.");
            notifyCallback(callback, result);
            return result;
        }

        LOGGER.debug("CxFix: Copilot chat opened" + (coldStart ? " (cold start)" : "") + ", starting automation sequence");

        // Step 5: Schedule the automation sequence
        scheduleAutomatedPromptEntry(project, prompt, callback, coldStart);

        return ChatIntegrationResult.success("Copilot chat opened, automation in progress...");
    }

    /**
     * Checks if GitHub Copilot is available in the current IDE.
     *
     * @param project The project context (can be null for global check)
     * @return true if Copilot is available, false otherwise
     */
    public static boolean isCopilotAvailable(@Nullable Project project) {
        // Check for tool window
        if (project != null) {
            ToolWindowManager toolWindowManager = ToolWindowManager.getInstance(project);
            for (String toolWindowId : COPILOT_TOOL_WINDOW_IDS) {
                if (toolWindowManager.getToolWindow(toolWindowId) != null) {
                    return true;
                }
            }
        }

        // Check for actions
        ActionManager actionManager = ActionManager.getInstance();
        for (String actionId : COPILOT_CHAT_ACTION_IDS) {
            if (actionManager.getAction(actionId) != null) {
                return true;
            }
        }

        return false;
    }

    // ==================== Automation Implementation ====================

    /**
     * Returns {@code true} if Copilot's chat tool window has not yet been shown in this IDE
     * session (never registered, or registered but never made visible). Copilot only builds its
     * chat panel's Swing components the first time the window is actually shown, so this first
     * activation needs a wider automation timing budget than steady-state clicks.
     */
    private static boolean isColdStart(@Nullable Project project) {
        if (project == null) {
            return true;
        }
        ToolWindow toolWindow = findCopilotToolWindow(project);
        return toolWindow == null || !toolWindow.isVisible();
    }

    /**
     * Schedules the automated prompt entry sequence.
     *
     * <p>
     * This method runs asynchronously to avoid blocking the EDT. It performs:
     * <ol>
     * <li>Wait for Copilot UI to fully initialize</li>
     * <li>Switch to Agent mode via component automation</li>
     * <li>Paste prompt and send message</li>
     * </ol>
     *
     * <p>
     * If automation fails, the prompt remains in clipboard for manual paste.
     *
     * @param project   The current project context
     * @param prompt    The fix prompt to send
     * @param callback  Optional callback for result notification
     * @param coldStart Whether this is the first time Copilot's chat panel is being shown in
     *                  this IDE session (see {@link Timing#COLD_START_MULTIPLIER})
     */
    private static void scheduleAutomatedPromptEntry(
            @NotNull Project project,
            @NotNull String prompt,
            @Nullable Consumer<ChatIntegrationResult> callback,
            boolean coldStart) {

        CompletableFuture.runAsync(() -> {
            ChatIntegrationResult result;
            try {
                // Wait for Copilot to open and UI to stabilize
                int openDelay = coldStart
                        ? Timing.COPILOT_OPEN_DELAY_MS * Timing.COLD_START_MULTIPLIER
                        : Timing.COPILOT_OPEN_DELAY_MS;
                LOGGER.debug("CxFix: Waiting for Copilot chat to initialize" + (coldStart ? " (cold start)" : "") + "...");
                TimeUnit.MILLISECONDS.sleep(openDelay);

                // Attempt component-based automation (direct UI interaction)
                result = submissionResult(tryComponentBasedAutomation(project, prompt, coldStart));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                LOGGER.warn("CxFix: Automation interrupted", e);
                result = ChatIntegrationResult.notAvailable(
                        "Operation was interrupted. The fix prompt is in your clipboard - please paste manually.");
            } catch (Exception e) {
                LOGGER.warn("CxFix: Automation error: " + e.getMessage());
                result = ChatIntegrationResult.notAvailable(
                        "Automation encountered an error. The fix prompt is in your clipboard - please paste manually.");
            }

            notifyCallback(callback, result);
        });
    }

    /**
     * Performs component-based automation by directly interacting with Copilot's UI
     * components.
     *
     * <p>
     * This approach uses Swing component traversal and reflection to:
     * <ol>
     * <li>Find and interact with the ChatModeComboBox to switch to Agent mode</li>
     * <li>Wait for the Agent mode UI panel to load</li>
     * <li>Preserve existing drafts and pair each input with its own Send control</li>
     * <li>Prefer native editor composers and confirm prompt insertion</li>
     * <li>Dispatch once through the scoped Send control or eligible Enter fallback</li>
     * <li>Confirm that the same input clears; otherwise return recovery guidance</li>
     * </ol>
     *
     * @param project   The current project context
     * @param prompt    The fix prompt to send
     * @param coldStart Whether this is the first time Copilot's chat panel is being shown in
     *                  this IDE session - widens startup poll budgets (see
     *                  {@link Timing#COLD_START_MULTIPLIER})
     * @return the insertion/submission state used for accurate manual guidance
     */
    private static SubmissionOutcome tryComponentBasedAutomation(@NotNull Project project, @NotNull String prompt, boolean coldStart) {
        int agentModeDelayMs = coldStart
                ? Timing.AGENT_MODE_DELAY_MS * Timing.COLD_START_MULTIPLIER
                : Timing.AGENT_MODE_DELAY_MS;
        int inputFieldMaxWaitMs = coldStart
                ? Timing.INPUT_FIELD_MAX_WAIT_MS * Timing.COLD_START_MULTIPLIER
                : Timing.INPUT_FIELD_MAX_WAIT_MS;
        int sendControlMaxWaitMs = coldStart
                ? Timing.SEND_CONTROL_MAX_WAIT_MS * Timing.COLD_START_MULTIPLIER
                : Timing.SEND_CONTROL_MAX_WAIT_MS;
        int newChatSessionMaxWaitMs = coldStart
                ? Timing.NEW_CHAT_SESSION_MAX_WAIT_MS * Timing.COLD_START_MULTIPLIER
                : Timing.NEW_CHAT_SESSION_MAX_WAIT_MS;
        int newChatConfirmationMaxWaitMs = coldStart
                ? Timing.NEW_CHAT_CONFIRMATION_MAX_WAIT_MS * Timing.COLD_START_MULTIPLIER
                : Timing.NEW_CHAT_CONFIRMATION_MAX_WAIT_MS;

        // Preserve drafts before starting a new chat or switching modes.
        AtomicBoolean existingDraft = new AtomicBoolean(false);
        ApplicationManager.getApplication().invokeAndWait(() ->
                existingDraft.set(hasExistingDraft(findCopilotToolWindow(project))));
        if (existingDraft.get()) {
            return SubmissionOutcome.EXISTING_DRAFT;
        }

        // Phase 0: Attempt to start a brand-new chat session, but with optimizations:
        // - Skip on cold start (fresh window has no prior session to discard)
        // - Short-circuit if the "New Chat Session" button doesn't exist (will never appear)
        // - Fall back to current session if pending edits are detected
        //
        // This phase wastes 1.5-4.5s on every invocation if skipped, so optimize aggressively.
        try {
            ToolWindow copilotWindow = findCopilotToolWindow(project);
            if (copilotWindow == null) {
                LOGGER.debug("CxFix: Copilot window not found, skipping new chat session");
            } else if (coldStart) {
                // On cold start (first time Copilot chat is shown in this session), there's no
                // prior conversation with pending edits to discard. Skip the entire phase to
                // improve perceived responsiveness - go straight to Agent mode switch.
                LOGGER.debug("CxFix: Cold start detected, skipping new chat session (nothing to discard on fresh window)");
            } else {
                // Not cold start - there might be a prior conversation. Check if the button
                // exists and can be clicked. If the button doesn't exist or is permanently
                // disabled, short-circuit instead of wasting the full timeout budget.
                ActionButton actionButton = findNewChatSessionActionButton(copilotWindow);
                AbstractButton legacyButton = actionButton == null ? findNewChatSessionLegacyButton(copilotWindow) : null;

                if (actionButton == null && legacyButton == null) {
                    LOGGER.debug("CxFix: New Chat Session button not found in this Copilot version - continuing with current session");
                } else if ((actionButton != null && actionButton.isEnabled()) || (legacyButton != null && legacyButton.isEnabled())) {
                    // Button exists and is enabled - attempt to click it with retry budget
                    boolean newChatStarted = pollUntilTrue(newChatSessionMaxWaitMs, () ->
                            tryStartNewChatSession(copilotWindow));

                    if (newChatStarted) {
                        LOGGER.debug("CxFix: Started a new Copilot chat session");
                        boolean pendingEditsDialogPresent = checkForPendingEditsDialog(newChatConfirmationMaxWaitMs);
                        if (pendingEditsDialogPresent) {
                            // Pending edits dialog appeared - preserve user work by canceling new chat
                            LOGGER.warn("CxFix: New Chat Session triggered pending-edits dialog; falling back to current session to preserve user work");
                            tryStartNewChatSession(copilotWindow); // Toggle off the new chat
                        }
                    }
                } else {
                    LOGGER.debug("CxFix: New Chat Session button is disabled - continuing with current session");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return SubmissionOutcome.NOT_INSERTED;
        }

        // Phase 1: Switch to Agent mode (must run on EDT).
        // Copilot populates the ChatModeComboBox asynchronously (coroutines backed
        // by a separate agent process), so a single fixed-delay attempt can race
        // an empty combo box. Poll instead of sleeping-then-trying-once.
        boolean modeSwitchSuccess;
        try {
            modeSwitchSuccess = pollUntilTrue(agentModeDelayMs, () -> {
                ToolWindow copilotWindow = findCopilotToolWindow(project);
                if (copilotWindow == null) {
                    LOGGER.warn("CxFix: Copilot tool window not found");
                    return false;
                }

                // Debug: Log component hierarchy for troubleshooting
                logAllComponents(copilotWindow);

                // Switch to Agent mode using the ChatModeComboBox
                LOGGER.debug("CxFix: Switching to Agent mode...");
                boolean agentModeSet = trySetAgentModeFromDropdown(copilotWindow);
                if (agentModeSet) {
                    LOGGER.debug("CxFix: Agent mode activated successfully");
                } else {
                    LOGGER.warn("CxFix: Agent mode not ready yet, will retry");
                }
                return agentModeSet;
            });
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return SubmissionOutcome.NOT_INSERTED;
        }

        if (!modeSwitchSuccess) {
            LOGGER.warn("CxFix: Failed to switch to Agent mode");
            return SubmissionOutcome.NOT_INSERTED;
        }

        try {
            List<Composer> composers = pollForResult(inputFieldMaxWaitMs, () -> {
                ToolWindow window = findCopilotToolWindow(project);
                if (window == null) return null;
                List<Composer> found = findCopilotComposers(window);
                return found.isEmpty() ? null : found;
            });
            return composers == null ? SubmissionOutcome.NOT_INSERTED
                    : submitPrompt(composers, prompt.replace("\r\n", "\n").replace('\r', '\n'), sendControlMaxWaitMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return SubmissionOutcome.UNCONFIRMED;
        }
    }

    private enum SubmissionOutcome {
        SENT, PROMPT_READY, EXISTING_DRAFT, NOT_INSERTED, UNCONFIRMED
    }

    private static ChatIntegrationResult submissionResult(SubmissionOutcome outcome) {
        switch (outcome) {
            case SENT:
                return ChatIntegrationResult.success("Fix prompt sent to Copilot Agent successfully!");
            case PROMPT_READY:
                return ChatIntegrationResult.notAvailable(
                        "The fix prompt is in Copilot Chat. Review it and press Send to submit it.");
            case EXISTING_DRAFT:
                return ChatIntegrationResult.notAvailable(
                        "Copilot Chat already contains a draft. Send it, or save and clear it, " +
                                "then retry Fix with Checkmarx. The draft was not changed.");
            case NOT_INSERTED:
                return ChatIntegrationResult.notAvailable(
                        "The fix prompt could not be inserted safely. " +
                                "The fix prompt is in your clipboard; paste it into the intended Copilot chat.");
            default:
                return ChatIntegrationResult.notAvailable(
                        "Copilot submission could not be confirmed. Check the conversation and draft before retrying.");
        }
    }

    /** An input and the smallest unambiguous panel containing its Send control. */
    private static final class Composer {
        final JTextComponent input;
        final Container panel;

        Composer(JTextComponent input, Container panel) {
            this.input = input;
            this.panel = panel;
        }

        boolean isCurrent() {
            List<JTextComponent> inputs = new ArrayList<>();
            collectComposerInputs(panel, inputs);
            return panel.isShowing() && SwingUtilities.isDescendingFrom(input, panel)
                    && inputs.size() == 1 && inputs.get(0) == input;
        }
    }

    /** All component reads/writes below run on the EDT; waits run in the background. */
    private static SubmissionOutcome submitPrompt(List<Composer> composers, String prompt, int maxWaitMs)
            throws InterruptedException {
        for (int index = 0; index < composers.size(); index++) {
            Composer composer = composers.get(index);
            AtomicBoolean attempted = new AtomicBoolean(false);
            AtomicBoolean inserted = new AtomicBoolean(false);
            ApplicationManager.getApplication().invokeAndWait(() -> {
                if (composer.isCurrent() && composer.input.isEnabled() && composer.input.getText().isEmpty()) {
                    attempted.set(true);
                    setComposerText(composer.input, prompt);
                    inserted.set(prompt.equals(composer.input.getText()));
                    composer.input.requestFocusInWindow();
                    LOGGER.debug("CxFix: Selected composer input=" + composer.input.getClass().getName()
                            + " panel=" + composer.panel.getClass().getName());
                }
            });
            if (!attempted.get()) {
                continue;
            }
            if (!inserted.get()) {
                // A setter may defer its mutation. Do not abandon this composer
                // and leave a late prompt behind while submitting to another one.
                AtomicBoolean changedDuringInsertion = new AtomicBoolean(false);
                boolean settled = pollUntilTrue(maxWaitMs, () -> {
                    if (!composer.isCurrent()) {
                        changedDuringInsertion.set(true);
                        return true;
                    }
                    String text = composer.input.getText();
                    if (prompt.equals(text)) return true;
                    if (!text.isEmpty()) {
                        changedDuringInsertion.set(true);
                        return true;
                    }
                    return false;
                });
                if (!settled || changedDuringInsertion.get()) {
                    return SubmissionOutcome.UNCONFIRMED;
                }
            }

            AtomicBoolean dispatched = new AtomicBoolean(false);
            AtomicBoolean changed = new AtomicBoolean(false);
            pollUntilTrue(maxWaitMs, () -> {
                if (!composer.isCurrent() || !prompt.equals(composer.input.getText())) {
                    changed.set(true);
                    return true;
                }
                Component send = findSendControl(composer.panel, true);
                if (send == null) {
                    return false;
                }
                // Mark before dispatch: an exception cannot justify sending to a second composer.
                dispatched.set(true);
                if (send instanceof ActionButton) {
                    ((ActionButton) send).click();
                } else {
                    ((AbstractButton) send).doClick();
                }
                return true;
            });
            if (changed.get()) {
                return SubmissionOutcome.UNCONFIRMED;
            }

            if (!dispatched.get()) {
                ApplicationManager.getApplication().invokeAndWait(() -> {
                    // A disabled Send is not permission to bypass it with Enter.
                    // Retain Enter only when this composer's control has disappeared.
                    if (composer.isCurrent() && prompt.equals(composer.input.getText())
                            && findSendControl(composer.panel, false) == null) {
                        dispatched.set(true);
                        simulateEnterKey(composer.input);
                    }
                });
            }
            if (dispatched.get()) {
                // Never re-discover another input, retry Enter, or advance to another
                // composer after dispatch, even when acknowledgement is delayed.
                boolean cleared = pollUntilTrue(maxWaitMs, () -> composer.input.isShowing()
                        && SwingUtilities.isDescendingFrom(composer.input, composer.panel)
                        && composer.input.getText().isEmpty());
                if (cleared) {
                    return SubmissionOutcome.SENT;
                }
                return remainingPromptOutcome(composer, prompt);
            }

            if (index + 1 == composers.size()) {
                return remainingPromptOutcome(composer, prompt);
            }
            // No action was dispatched. Clear only our unchanged insertion before
            // trying the next candidate; never erase a user edit or an existing draft.
            AtomicBoolean removed = new AtomicBoolean(false);
            ApplicationManager.getApplication().invokeAndWait(() -> {
                if (composer.isCurrent() && prompt.equals(composer.input.getText())) {
                    setComposerText(composer.input, "");
                    removed.set(composer.input.getText().isEmpty());
                }
            });
            if (!removed.get()) {
                return SubmissionOutcome.UNCONFIRMED;
            }
        }
        return SubmissionOutcome.NOT_INSERTED;
    }

    /** Use the native document synchronously; EditorComponentImpl.setText may defer. */
    private static void setComposerText(JTextComponent input, String text) {
        EditorTextField field = (EditorTextField) SwingUtilities.getAncestorOfClass(EditorTextField.class, input);
        if (field == null) {
            input.setText(text);
            return;
        }
        Editor editor = field.getEditor();
        if (editor == null || editor.isDisposed() || editor.getContentComponent() != input) {
            return;
        }
        WriteCommandAction.runWriteCommandAction(editor.getProject(), "Update Copilot prompt", null,
                () -> editor.getDocument().setText(text));
    }

    private static void prioritizeNativeComposers(List<Composer> composers) {
        // Stable sort preserves traversal order among candidates of the same type.
        composers.sort(java.util.Comparator.comparing(composer ->
                SwingUtilities.getAncestorOfClass(EditorTextField.class, composer.input) == null));
    }

    private static SubmissionOutcome remainingPromptOutcome(Composer composer, String prompt) {
        AtomicBoolean remains = new AtomicBoolean(false);
        ApplicationManager.getApplication().invokeAndWait(() -> remains.set(
                composer.isCurrent() && prompt.equals(composer.input.getText())));
        return remains.get() ? SubmissionOutcome.PROMPT_READY : SubmissionOutcome.UNCONFIRMED;
    }

    /**
     * Repeatedly runs {@code attempt} on the EDT until it returns {@code true} or
     * {@code maxWaitMs} elapses. Sleeps between attempts happen on the calling
     * (background) thread, never on the EDT.
     */
    private static boolean pollUntilTrue(int maxWaitMs, @NotNull BooleanSupplier attempt) throws InterruptedException {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        AtomicBoolean result = new AtomicBoolean(false);
        do {
            ApplicationManager.getApplication().invokeAndWait(() -> result.set(attempt.getAsBoolean()));
            if (result.get()) {
                return true;
            }
            TimeUnit.MILLISECONDS.sleep(Timing.POLL_INTERVAL_MS);
        } while (System.currentTimeMillis() < deadline);
        return false;
    }

    /**
     * Repeatedly runs {@code attempt} on the EDT until it returns a non-null
     * result or {@code maxWaitMs} elapses. Sleeps between attempts happen on the
     * calling (background) thread, never on the EDT.
     */
    private static <T> @Nullable T pollForResult(int maxWaitMs, @NotNull Supplier<T> attempt) throws InterruptedException {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        AtomicReference<T> result = new AtomicReference<>();
        do {
            ApplicationManager.getApplication().invokeAndWait(() -> result.set(attempt.get()));
            if (result.get() != null) {
                return result.get();
            }
            TimeUnit.MILLISECONDS.sleep(Timing.POLL_INTERVAL_MS);
        } while (System.currentTimeMillis() < deadline);
        return result.get();
    }

    /**
     * Tries to find and click Copilot's "New Chat Session" control so the fix prompt starts a
     * fresh conversation every time, rather than being appended to whatever the user was
     * previously discussing with Copilot.
     *
     * @param toolWindow The Copilot tool window
     * @return true if the New Chat Session control was found, enabled, and clicked
     */
    private static boolean tryStartNewChatSession(@NotNull ToolWindow toolWindow) {
        ActionButton actionButton = findNewChatSessionActionButton(toolWindow);
        if (actionButton != null && actionButton.isEnabled()) {
            if (!actionButton.isShowing()) {
                LOGGER.debug("CxFix: New Chat Session button found but not showing yet, will retry");
                return false;
            }
            LOGGER.debug("CxFix: Clicking New Chat Session button: " + actionButton.getAction().getClass().getSimpleName());
            actionButton.click();
            return true;
        }

        AbstractButton legacyButton = findNewChatSessionLegacyButton(toolWindow);
        if (legacyButton != null && legacyButton.isEnabled()) {
            if (!legacyButton.isShowing()) {
                LOGGER.debug("CxFix: New Chat Session button (legacy) found but not showing yet, will retry");
                return false;
            }
            LOGGER.debug("CxFix: Clicking New Chat Session button (legacy)");
            legacyButton.doClick();
            return true;
        }

        return false;
    }

    /**
     * Finds Copilot's action-system-based "New Chat Session" control ({@code ActionButton})
     * for the given tool window.
     */
    private static @Nullable ActionButton findNewChatSessionActionButton(@NotNull ToolWindow toolWindow) {
        for (Component root : newChatSessionSearchRoots(toolWindow)) {
            ActionButton button = findNewChatSessionActionButtonRecursively(root);
            if (button != null) {
                return button;
            }
        }
        return null;
    }

    /**
     * Roots to search for Copilot's "New Chat Session" control..
     */
    private static List<Component> newChatSessionSearchRoots(@NotNull ToolWindow toolWindow) {
        List<Component> roots = new ArrayList<>();
        JComponent toolWindowComponent = toolWindow.getComponent();
        if (toolWindowComponent != null) {
            // Prefer the tool window's own decorator (header + content) so the search stays
            // scoped to this tool window rather than the whole IDE frame - both for
            // performance and to avoid ever matching an unrelated control elsewhere in the IDE.
            Component decorator = findToolWindowDecoratorAncestor(toolWindowComponent);
            if (decorator != null) {
                roots.add(decorator);
                return roots;
            }

            Window window = SwingUtilities.getWindowAncestor(toolWindowComponent);
            if (window != null) {
                roots.add(window);
                return roots;
            }
            roots.add(toolWindowComponent);
        }
        for (Content content : toolWindow.getContentManager().getContents()) {
            JComponent component = content.getComponent();
            if (component != null) {
                roots.add(component);
            }
        }
        return roots;
    }

    /**
     * Walks up from the tool window's content component looking for the nearest ancestor that
     * represents the tool window's own header/decoration, identified by class name since the
     * concrete decorator type is internal/undocumented IntelliJ Platform UI, not something this
     * plugin can depend on directly. Returns {@code null} if no such ancestor is found (e.g. a
     * platform version where the class name differs), in which case the caller falls back to
     * searching the whole top-level window instead.
     */
    private static @Nullable Component findToolWindowDecoratorAncestor(@NotNull Component component) {
        Component current = component;
        while (current != null) {
            String className = current.getClass().getSimpleName();
            if (className.contains("InternalDecorator") || className.contains("ToolWindowDecorator")
                    || className.contains("ToolWindowContentUi")) {
                return current;
            }
            current = current.getParent();
        }
        return null;
    }

    /**
     * Recursively searches for an {@code ActionButton} whose bound action or tooltip identifies
     * it as Copilot's "New Chat Session" control.
     */
    private static @Nullable ActionButton findNewChatSessionActionButtonRecursively(@NotNull Component component) {
        if (component instanceof ActionButton) {
            ActionButton button = (ActionButton) component;
            if (isNewChatSessionAction(button)) {
                LOGGER.debug("CxFix: Found New Chat Session ActionButton bound to: " + button.getAction().getClass().getName());
                return button;
            }
        }

        if (component instanceof Container) {
            Container container = (Container) component;
            for (Component child : container.getComponents()) {
                ActionButton found = findNewChatSessionActionButtonRecursively(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Determines whether an {@code ActionButton} represents Copilot's "New Chat Session"
     * action, checking the bound action's class name and tooltip.
     */
    private static boolean isNewChatSessionAction(@NotNull ActionButton button) {
        AnAction action = button.getAction();
        if (action == null) {
            return false;
        }

        String actionClassName = action.getClass().getName().toLowerCase(java.util.Locale.ROOT);
        if (actionClassName.contains("newchatsession") || actionClassName.contains("newsession")) {
            return true;
        }

        return matchesNewChatSessionLabel(button.getToolTipText());
    }

    /**
     * Fallback search for a legacy Swing {@code AbstractButton} identified as Copilot's
     * "New Chat Session" control by its displayed text or tooltip.
     */
    private static @Nullable AbstractButton findNewChatSessionLegacyButton(@NotNull ToolWindow toolWindow) {
        for (Component root : newChatSessionSearchRoots(toolWindow)) {
            AbstractButton button = findNewChatSessionLegacyButtonRecursively(root);
            if (button != null) {
                return button;
            }
        }
        return null;
    }

    private static @Nullable AbstractButton findNewChatSessionLegacyButtonRecursively(@NotNull Component component) {
        if (component instanceof AbstractButton && !(component instanceof ActionButton)) {
            AbstractButton button = (AbstractButton) component;
            if (matchesNewChatSessionLabel(button.getText()) || matchesNewChatSessionLabel(button.getToolTipText())) {
                LOGGER.debug("CxFix: Found New Chat Session button (legacy) - text: '" + button.getText()
                        + "', tooltip: '" + button.getToolTipText() + "'");
                return button;
            }
        }

        if (component instanceof Container) {
            Container container = (Container) component;
            for (Component child : container.getComponents()) {
                AbstractButton found = findNewChatSessionLegacyButtonRecursively(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Matches Copilot's known "New Chat Session" labels/tooltips (see
     * {@code copilot.agent.session.action.new.conversation}{@code /.description} and
     * {@code copilot.chat.session.action.new.conversation}{@code /.description} in Copilot's
     * bundle) so this keeps working regardless of which of Copilot's chat surfaces (agent vs.
     * ask mode) renders the control.
     */
    private static boolean matchesNewChatSessionLabel(@Nullable String label) {
        if (label == null) {
            return false;
        }
        String lower = label.toLowerCase();
        return lower.contains("new chat session") || lower.contains("new conversation")
                || lower.equals("new chat") || lower.contains("create a new chat session")
                || lower.contains("create a new conversation");
    }

    /**
     * Checks if a pending-edits confirmation dialog is currently visible, without dismissing it.
     * This dialog appears when starting a new chat session in a session that had unapplied
     * agent file edits - clicking it would silently discard the user's unrelated work.
     *
     * <p>
     * By detecting but not auto-dismissing this dialog, we preserve user work and fall back
     * to the current session instead of destroying pending edits without consent.
     *
     * @param timeoutMs maximum time to wait for the dialog to appear
     * @return true if the pending-edits dialog was found visible
     */
    private static boolean checkForPendingEditsDialog(int timeoutMs) {
        long startTime = System.currentTimeMillis();
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            for (Window window : Window.getWindows()) {
                if (!window.isVisible()) {
                    continue;
                }
                AbstractButton discardButton = findButtonWithText(window, DISCARD_PENDING_EDITS_BUTTON_TEXT);
                if (discardButton != null && discardButton.isEnabled() && discardButton.isShowing()) {
                    LOGGER.warn("CxFix: Detected pending-edits confirmation dialog (user edits in progress)");
                    return true;
                }
            }
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    /** Search only the retained composer panel, never the whole tool window. */
    private static Component findSendControl(Component component, boolean readyOnly) {
        if (component.isShowing() && (!readyOnly || component.isEnabled())) {
            if (component instanceof ActionButton && isSendAction((ActionButton) component)) {
                return component;
            }
            if (component instanceof AbstractButton) {
                AbstractButton button = (AbstractButton) component;
                if (isSendLabel(button.getText()) || isSendLabel(button.getToolTipText())) {
                    return button;
                }
            }
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                Component found = findSendControl(child, readyOnly);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean isSendLabel(String label) {
        if (label == null) return false;
        String text = label.trim().toLowerCase(java.util.Locale.ROOT);
        return text.equals("send") || text.equals("submit") || text.startsWith("send ")
                || text.startsWith("submit ");
    }

    private static boolean isSendAction(ActionButton button) {
        AnAction action = button.getAction();
        if (action == null) return false;
        // Match the named chat action, not arbitrary enclosing/package names
        // such as BackgroundAgentSendButton$action$1.
        String name = action.getClass().getSimpleName();
        return name.equals("SendMessageAction") || name.equals("SubmitMessageAction")
                || isSendLabel(button.getToolTipText());
    }

    /**
     * Simulates pressing Enter key in the input field to send the message.
     */
    private static boolean simulateEnterKey(@NotNull JTextComponent inputField) {
        try {
            // Copilot 1.22 uses an IntelliJ editor instead of a Swing JTextPane.
            // Its Enter handler is installed in the editor action system; raw
            // Swing key dispatch bypasses that handler. Never target an editor
            // inherited from the surrounding project rather than this composer.
            DataContext context = DataManager.getInstance().getDataContext(inputField);
            Editor editor = CommonDataKeys.EDITOR.getData(context);
            if (editor != null && editor.getContentComponent() == inputField) {
                AnAction enter = ActionManager.getInstance().getAction(IdeActions.ACTION_EDITOR_ENTER);
                if (!(enter instanceof EditorAction)) return false;
                EditorAction action = (EditorAction) enter;
                EditorActionHandler handler = action.getHandler();
                if (!handler.isEnabled(editor, editor.getCaretModel().getCurrentCaret(), context)) {
                    return false;
                }
                action.actionPerformed(editor, context);
                return true;
            }
            // Legacy Copilot JTextPane handles Swing Enter events.
            // Create and dispatch a key event for Enter
            KeyEvent enterPressed = new KeyEvent(
                    inputField,
                    KeyEvent.KEY_PRESSED,
                    System.currentTimeMillis(),
                    0,
                    KeyEvent.VK_ENTER,
                    '\n');
            KeyEvent enterReleased = new KeyEvent(
                    inputField,
                    KeyEvent.KEY_RELEASED,
                    System.currentTimeMillis(),
                    0,
                    KeyEvent.VK_ENTER,
                    '\n');

            inputField.dispatchEvent(enterPressed);
            inputField.dispatchEvent(enterReleased);

            LOGGER.debug("CxFix: Enter key event dispatched");
            return true;
        } catch (Exception e) {
            LOGGER.warn("CxFix: Failed to simulate Enter key", e);
            return false;
        }
    }

    /**
     * Logs all UI components in the Copilot tool window for debugging purposes.
     * This is useful when Copilot's internal UI structure changes and automation
     * needs updating.
     */
    private static void logAllComponents(@NotNull ToolWindow toolWindow) {
        if (!LOGGER.isDebugEnabled()) {
            return; // Skip expensive component traversal if debug logging is disabled
        }

        LOGGER.debug("CxFix: === Starting component hierarchy dump ===");
        Content[] contents = toolWindow.getContentManager().getContents();
        for (int i = 0; i < contents.length; i++) {
            Content content = contents[i];
            JComponent component = content.getComponent();
            if (component != null) {
                LOGGER.debug("CxFix: Content[" + i + "] displayName: " + content.getDisplayName());
                logComponentHierarchy(component, 0);
            }
        }
        LOGGER.debug("CxFix: === End component hierarchy dump ===");
    }

    /**
     * Recursively logs component hierarchy with indentation for debugging.
     * Only logs when debug level is enabled to avoid performance impact.
     */
    private static void logComponentHierarchy(@NotNull Component component, int depth) {
        String indent = "  ".repeat(depth);
        String componentInfo = String.format("%s- %s [name=%s, visible=%s, enabled=%s, bounds=%s]",
                indent,
                component.getClass().getSimpleName(),
                component.getName(),
                component.isVisible(),
                component.isEnabled(),
                component.getBounds());

        // Add extra info for specific component types of interest
        if (component instanceof JComboBox) {
            JComboBox<?> combo = (JComboBox<?>) component;
            StringBuilder items = new StringBuilder();
            for (int i = 0; i < combo.getItemCount(); i++) {
                if (i > 0)
                    items.append(", ");
                Object item = combo.getItemAt(i);
                String displayName = extractModeDisplayName(item);
                items.append("[").append(i).append("]=").append(displayName);
            }
            String selectedDisplay = extractModeDisplayName(combo.getSelectedItem());
            componentInfo += " ComboBox items: {" + items + "}, selected: " + selectedDisplay;
            LOGGER.debug("CxFix: FOUND COMBOBOX: " + componentInfo);
        } else if (component instanceof AbstractButton) {
            AbstractButton button = (AbstractButton) component;
            componentInfo += " Button text: '" + button.getText() + "'";
            componentInfo += ", tooltip: '" + button.getToolTipText() + "'";
            componentInfo += ", hasIcon: " + (button.getIcon() != null);
            componentInfo += ", enabled: " + button.isEnabled();
            LOGGER.debug("CxFix: Button: " + componentInfo);
        } else if (component instanceof JTextComponent) {
            JTextComponent text = (JTextComponent) component;
            componentInfo += " Editable: " + text.isEditable() + ", Text length: " +
                    (text.getText() != null ? text.getText().length() : 0);
            LOGGER.debug("CxFix: TextComponent: " + componentInfo);
        } else if (component instanceof ActionButton) {
            ActionButton actionButton = (ActionButton) component;
            AnAction action = actionButton.getAction();
            componentInfo += " Action: " + (action != null ? action.getClass().getName() : "null");
            componentInfo += ", tooltip: '" + actionButton.getToolTipText() + "'";
            componentInfo += ", enabled: " + actionButton.isEnabled();
            LOGGER.debug("CxFix: ActionButton: " + componentInfo);
        }

        // Log components that might be mode selectors (useful for troubleshooting)
        String className = component.getClass().getName().toLowerCase();
        if (className.contains("dropdown") || className.contains("combo") ||
                className.contains("mode") || className.contains("picker")) {
            LOGGER.debug("CxFix: POTENTIAL MODE SELECTOR: " + componentInfo);
        }

        // Recurse into children
        if (component instanceof Container) {
            Container container = (Container) component;
            for (Component child : container.getComponents()) {
                logComponentHierarchy(child, depth + 1);
            }
        }
    }

    /**
     * Attempts to switch to Agent mode by finding and interacting with the mode
     * dropdown.
     *
     * <p>
     * Searches the tool window contents for:
     * <ol>
     * <li>ChatModeComboBox (primary) - the standard mode dropdown</li>
     * <li>Mode button (fallback) - for alternative UI layouts</li>
     * </ol>
     *
     * @param toolWindow The Copilot tool window
     * @return true if Agent mode was successfully activated, false otherwise
     */
    private static boolean trySetAgentModeFromDropdown(@NotNull ToolWindow toolWindow) {
        Content[] contents = toolWindow.getContentManager().getContents();
        for (Content content : contents) {
            JComponent component = content.getComponent();
            if (component != null) {
                // Primary: Find ChatModeComboBox
                JComboBox<?> comboBox = findChatModeComboBox(component);
                if (comboBox != null) {
                    return selectAgentInComboBox(comboBox);
                }

                // Fallback: Find mode button (for alternative UI layouts)
                AbstractButton modeButton = findModeButton(component);
                if (modeButton != null) {
                    return clickAgentModeButton(modeButton, component);
                }
            }
        }
        return false;
    }

    /**
     * Finds the index of the Agent mode in the combo box.
     *
     * <p>
     * Looks for the exact "Agent" mode (id=Agent) rather than other modes
     * that might have kind=Agent (like "Plan").
     *
     * @param comboBox The ChatModeComboBox
     * @return The index of Agent mode, or -1 if not found
     */
    private static int findAgentModeIndex(@NotNull JComboBox<?> comboBox) {
        for (int i = 0; i < comboBox.getItemCount(); i++) {
            Object item = comboBox.getItemAt(i);
            String displayName = extractModeDisplayName(item);
            // Look for exact "Agent" mode (id=Agent, not Plan which has kind=Agent)
            if (displayName.toLowerCase().contains(ChatMode.AGENT_ID_PATTERN)) {
                return i;
            }
        }
        // Fallback to index 2 if not found (typical position in Copilot's dropdown)
        if (comboBox.getItemCount() >= 3) {
            return 2;
        }
        return -1;
    }

    /**
     * Recursively searches for the ChatModeComboBox component.
     *
     * <p>
     * Identifies the combo box by:
     * <ol>
     * <li>Class name containing "ChatMode" or "ModeCombo"</li>
     * <li>Item types containing "ChatModeItem" or "Mode"</li>
     * </ol>
     *
     * @param component The root component to search from
     * @return The ChatModeComboBox if found, null otherwise
     */
    private static @Nullable JComboBox<?> findChatModeComboBox(@NotNull Component component) {
        if (component instanceof JComboBox) {
            JComboBox<?> combo = (JComboBox<?>) component;
            String className = combo.getClass().getSimpleName();

            // Check by class name
            if (className.contains(CopilotUIComponents.CHAT_MODE_COMBO_BOX) || className.contains(CopilotUIComponents.MODE_COMBO)) {
                LOGGER.debug("CxFix: Found ChatModeComboBox: " + className);
                logComboBoxItems(combo);
                return combo;
            }

            // Check by item type
            if (combo.getItemCount() > 0) {
                Object firstItem = combo.getItemAt(0);
                if (firstItem != null) {
                    String itemClassName = firstItem.getClass().getName();
                    if (itemClassName.contains(CopilotUIComponents.CHAT_MODE_ITEM) || itemClassName.contains(CopilotUIComponents.MODE)) {
                        LOGGER.debug("CxFix: Found mode ComboBox by item type: " + itemClassName);
                        logComboBoxItems(combo);
                        return combo;
                    }
                }
            }
        }

        // Recurse into children
        if (component instanceof Container) {
            Container container = (Container) component;
            for (Component child : container.getComponents()) {
                JComboBox<?> found = findChatModeComboBox(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Logs all items in a combo box for debugging purposes.
     */
    private static void logComboBoxItems(@NotNull JComboBox<?> comboBox) {
        if (!LOGGER.isDebugEnabled()) {
            return;
        }
        LOGGER.debug("CxFix: ComboBox has " + comboBox.getItemCount() + " items:");
        for (int i = 0; i < comboBox.getItemCount(); i++) {
            Object item = comboBox.getItemAt(i);
            String displayName = extractModeDisplayName(item);
            LOGGER.debug("CxFix:   [" + i + "] " + displayName + " (class: " +
                    (item != null ? item.getClass().getSimpleName() : "null") + ")");
        }
        Object selected = comboBox.getSelectedItem();
        LOGGER.debug("CxFix:   Currently selected: " + extractModeDisplayName(selected));
    }

    /**
     * Extracts the display name from a ChatModeItem object using reflection.
     * Tries multiple common property names and methods.
     */
    private static @NotNull String extractModeDisplayName(@Nullable Object item) {
        if (item == null) {
            return "null";
        }

        // Try common method names first
        String[] methodNames = {"getName", "getDisplayName", "getText", "getLabel", "getTitle", "name",
                "displayName"};
        for (String methodName : methodNames) {
            try {
                Method method = item.getClass().getMethod(methodName);
                Object result = method.invoke(item);
                if (result != null) {
                    String value = result.toString();
                    LOGGER.debug("CxFix: Extracted '" + value + "' using method " + methodName);
                    return value;
                }
            } catch (Exception ignored) {
                // Try next method
            }
        }

        // Try common field names
        String[] fieldNames = {"name", "displayName", "text", "label", "title", "mode", "value"};
        for (String fieldName : fieldNames) {
            try {
                Field field = item.getClass().getDeclaredField(fieldName);
                field.setAccessible(true);
                Object result = field.get(item);
                if (result != null) {
                    String value = result.toString();
                    LOGGER.debug("CxFix: Extracted '" + value + "' using field " + fieldName);
                    return value;
                }
            } catch (Exception ignored) {
                // Try next field
            }
        }

        // Try getting all declared fields and methods for debugging
        LOGGER.debug("CxFix: Could not extract name, dumping class info for: " + item.getClass().getName());
        try {
            // Log all methods
            for (Method m : item.getClass().getMethods()) {
                if (m.getParameterCount() == 0 && m.getReturnType() != void.class) {
                    String mName = m.getName();
                    if (!mName.equals("getClass") && !mName.equals("hashCode") && !mName.equals("toString")) {
                        try {
                            Object result = m.invoke(item);
                            LOGGER.debug("CxFix:   Method " + mName + "() = " + result);
                        } catch (Exception ignored) {
                            LOGGER.warn("CxFix:   Method " + mName + "() threw an exception", ignored);
                        }
                    }
                }
            }
            // Log all declared fields
            for (Field f : item.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                try {
                    Object result = f.get(item);
                    LOGGER.debug("CxFix:   Field " + f.getName() + " = " + result);
                } catch (Exception ignored) {
                    LOGGER.warn("CxFix:   Field " + f.getName() + " threw an exception", ignored);
                }
            }
        } catch (Exception e) {
            LOGGER.debug("CxFix: Error dumping class info", e);
        }

        // Fallback to toString
        return item.toString();
    }

    /**
     * Selects "Agent" mode in the given combo box by simulating popup interaction.
     * This properly initializes Copilot's Agent mode which requires the full
     * popup open/select/close sequence to trigger internal handlers.
     */
    private static boolean selectAgentInComboBox(@NotNull JComboBox<?> comboBox) {
        int agentIndex = findAgentModeIndex(comboBox);
        Object agentItem = agentIndex >= 0 ? comboBox.getItemAt(agentIndex) : null;

        if (agentIndex == -1 || agentItem == null) {
            LOGGER.warn("CxFix: Could not find Agent mode in combo box");
            return false;
        }

        LOGGER.debug("CxFix: Agent mode found at index " + agentIndex);

        // Primary strategy: Simulate popup interaction
        // This properly initializes Copilot's Agent mode internal handlers
        if (selectAgentViaPopupSimulation(comboBox, agentItem)) {
            return true;
        }

        // Fallback: Direct selection (may not fully initialize Agent mode)
        LOGGER.warn("CxFix: Popup simulation failed, trying direct selection");
        comboBox.setSelectedIndex(agentIndex);
        return true;
    }

    /**
     * Selects Agent mode by simulating the full popup interaction sequence.
     *
     * <p>
     * This approach is necessary because Copilot's {@code ChatModeService} only
     * fully
     * initializes Agent mode when the complete popup lifecycle is executed:
     * <ol>
     * <li>Opening the popup prepares internal state in ChatModeService</li>
     * <li>Selecting while popup is visible triggers proper ItemListener
     * callbacks</li>
     * <li>Closing the popup completes the initialization and activates Agent
     * features</li>
     * </ol>
     *
     * <p>
     * Simply calling {@code setSelectedItem()} without the popup sequence does not
     * trigger the internal handlers, resulting in the UI showing "Agent" but the
     * backend still operating in "Ask" mode.
     *
     * <p>
     * <b>Note:</b> This method runs on the EDT and must not block. The popup
     * operations
     * are executed synchronously but quickly. The caller handles any necessary
     * waiting
     * via background threading.
     *
     * @param comboBox  The ChatModeComboBox component
     * @param agentItem The Agent mode item to select
     * @return true if Agent mode was successfully activated, false otherwise
     */
    @SuppressWarnings("unchecked")
    private static boolean selectAgentViaPopupSimulation(@NotNull JComboBox<?> comboBox, @NotNull Object agentItem) {
        try {
            LOGGER.debug("CxFix: Starting popup simulation for Agent mode");

            // Step 1: Open popup - prepares internal ChatModeService state
            comboBox.setPopupVisible(true);

            // Step 2: Select Agent item while popup is visible - triggers ItemListeners
            // Using invokeLater to let the popup fully render before selection
            ((JComboBox<Object>) comboBox).setSelectedItem(agentItem);

            // Step 3: Close popup - triggers final initialization
            comboBox.setPopupVisible(false);

            LOGGER.debug("CxFix: Popup simulation completed");
            return true;

        } catch (Exception e) {
            LOGGER.warn("CxFix: Agent mode switch error: " + e.getMessage());
            return false;
        }
    }

    /**
     * Finds a button that represents the mode selector (fallback for non-combobox
     * UI).
     * Looks for buttons showing current mode text like "Ask", "Agent", etc.
     */
    private static @Nullable AbstractButton findModeButton(@NotNull Component component) {
        if (component instanceof AbstractButton) {
            AbstractButton button = (AbstractButton) component;
            String text = button.getText();
            if (text != null) {
                String lowerText = text.toLowerCase();
                if (lowerText.equals(ChatMode.ASK) || lowerText.equals(ChatMode.EDIT) ||
                        lowerText.equals(ChatMode.AGENT) || lowerText.equals(ChatMode.PLAN)) {
                    LOGGER.debug("CxFix: Found mode button: '" + text + "'");
                    return button;
                }
            }
            String tooltip = button.getToolTipText();
            if (tooltip != null && tooltip.toLowerCase().contains("mode")) {
                LOGGER.debug("CxFix: Found mode button by tooltip: '" + tooltip + "'");
                return button;
            }
        }

        if (component instanceof Container) {
            Container container = (Container) component;
            for (Component child : container.getComponents()) {
                AbstractButton found = findModeButton(child);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Clicks a mode button to open dropdown and selects Agent (fallback method).
     * Used when ChatModeComboBox is not found but a mode button exists.
     */
    private static boolean clickAgentModeButton(@NotNull AbstractButton modeButton, @NotNull Component rootComponent) {
        String currentMode = modeButton.getText();
        LOGGER.debug("CxFix: Mode button text: '" + currentMode + "'");

        if (currentMode != null && currentMode.toLowerCase().contains(ChatMode.AGENT)) {
            LOGGER.debug("CxFix: Already in Agent mode");
            return true;
        }

        // Click the button to open the dropdown
        LOGGER.debug("CxFix: Opening mode dropdown via button click");
        modeButton.doClick();
        // Note: No sleep here - popup should be visible immediately after doClick
        // Any necessary delays are handled by the caller in background thread

        // Search for Agent option in popup windows
        Window[] windows = Window.getWindows();
        for (Window window : windows) {
            if (window.isVisible() && window instanceof JWindow) {
                AbstractButton agentButton = findButtonWithText(window, ChatMode.AGENT);
                if (agentButton != null) {
                    LOGGER.debug("CxFix: Selecting Agent from popup");
                    agentButton.doClick();
                    return true;
                }
                JMenuItem agentMenuItem = findMenuItemWithText(window, ChatMode.AGENT);
                if (agentMenuItem != null) {
                    LOGGER.debug("CxFix: Selecting Agent from menu");
                    agentMenuItem.doClick();
                    return true;
                }
            }
        }

        // Check popup menu via MenuSelectionManager
        MenuSelectionManager msm = MenuSelectionManager.defaultManager();
        MenuElement[] selectedPath = msm.getSelectedPath();
        if (selectedPath.length > 0) {
            for (MenuElement element : selectedPath) {
                if (element instanceof JPopupMenu) {
                    JPopupMenu popup = (JPopupMenu) element;
                    for (Component menuComp : popup.getComponents()) {
                        if (menuComp instanceof JMenuItem) {
                            JMenuItem item = (JMenuItem) menuComp;
                            if (item.getText() != null && item.getText().toLowerCase().contains(ChatMode.AGENT)) {
                                LOGGER.debug("CxFix: Selecting Agent from popup menu");
                                item.doClick();
                                return true;
                            }
                        }
                    }
                }
            }
        }

        LOGGER.warn("CxFix: Could not find Agent option in mode dropdown");
        return false;
    }

    /**
     * Finds a button with specific text (case-insensitive) in component hierarchy.
     */
    private static @Nullable AbstractButton findButtonWithText(@NotNull Component component,
                                                               @NotNull String textToFind) {
        if (component instanceof AbstractButton) {
            AbstractButton button = (AbstractButton) component;
            if (button.getText() != null && button.getText().toLowerCase().contains(textToFind.toLowerCase())) {
                return button;
            }
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                AbstractButton found = findButtonWithText(child, textToFind);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Finds a menu item with specific text (case-insensitive) in component
     * hierarchy.
     */
    private static @Nullable JMenuItem findMenuItemWithText(@NotNull Component component, @NotNull String textToFind) {
        if (component instanceof JMenuItem) {
            JMenuItem item = (JMenuItem) component;
            if (item.getText() != null && item.getText().toLowerCase().contains(textToFind.toLowerCase())) {
                return item;
            }
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                JMenuItem found = findMenuItemWithText(child, textToFind);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static List<Composer> findCopilotComposers(ToolWindow window) {
        List<Composer> composers = new ArrayList<>();
        for (Content content : window.getContentManager().getContents()) {
            JComponent root = content.getComponent();
            if (root == null) continue;
            List<JTextComponent> inputs = new ArrayList<>();
            collectComposerInputs(root, inputs);
            for (JTextComponent input : inputs) {
                if (input == root) continue;
                for (Container panel = input.getParent(); panel != null; panel = panel.getParent()) {
                    List<JTextComponent> siblings = new ArrayList<>();
                    collectComposerInputs(panel, siblings);
                    // Do not climb into a common ancestor containing another composer.
                    if (siblings.size() != 1) break;
                    if (findSendControl(panel, false) != null) {
                        composers.add(new Composer(input, panel));
                        break;
                    }
                    if (panel == root) break;
                }
            }
        }
        prioritizeNativeComposers(composers);
        return composers;
    }

    private static void collectComposerInputs(Component component, List<JTextComponent> inputs) {
        if (component instanceof JTextComponent) {
            JTextComponent input = (JTextComponent) component;
            // Include disabled composers in ownership checks: disabled does not
            // mean a sibling input's Send belongs to us.
            if (input.isEditable() && input.isShowing() && input.getWidth() > 100) {
                inputs.add(input);
            }
        }
        if (component instanceof Container) {
            for (Component child : ((Container) component).getComponents()) {
                collectComposerInputs(child, inputs);
            }
        }
    }

    private static boolean hasExistingDraft(ToolWindow window) {
        if (window == null) return false;
        for (Content content : window.getContentManager().getContents()) {
            if (content.getComponent() == null) continue;
            List<JTextComponent> inputs = new ArrayList<>();
            collectComposerInputs(content.getComponent(), inputs);
            for (JTextComponent input : inputs) {
                if (!input.getText().isEmpty()) return true;
            }
        }
        return false;
    }

    // ==================== Tool Window Helpers ====================

    /**
     * Attempts to open GitHub Copilot chat using various methods.
     */
    private static boolean tryOpenCopilotChat(@NotNull Project project) {
        // Try tool window first (preferred)
        if (tryOpenCopilotToolWindow(project)) {
            return true;
        }
        // Fall back to action invocation
        return tryInvokeCopilotAction(project);
    }

    /**
     * Finds and returns the Copilot tool window if available.
     */
    private static @Nullable ToolWindow findCopilotToolWindow(@NotNull Project project) {
        ToolWindowManager toolWindowManager = ToolWindowManager.getInstance(project);
        for (String toolWindowId : COPILOT_TOOL_WINDOW_IDS) {
            ToolWindow toolWindow = toolWindowManager.getToolWindow(toolWindowId);
            if (toolWindow != null) {
                return toolWindow;
            }
        }
        return null;
    }

    /**
     * Attempts to open Copilot chat via tool window.
     */
    private static boolean tryOpenCopilotToolWindow(@NotNull Project project) {
        ToolWindow toolWindow = findCopilotToolWindow(project);
        if (toolWindow != null) {
            ApplicationManager.getApplication().invokeLater(() -> {
                toolWindow.show(() -> {
                    // Request focus on the tool window content
                    toolWindow.activate(() -> {
                        LOGGER.debug("CxFix: Copilot tool window activated");
                    });
                });
            });
            return true;
        }
        return false;
    }

    /**
     * Attempts to invoke Copilot chat action.
     */
    private static boolean tryInvokeCopilotAction(@NotNull Project project) {
        ActionManager actionManager = ActionManager.getInstance();

        for (String actionId : COPILOT_CHAT_ACTION_IDS) {
            AnAction action = actionManager.getAction(actionId);
            if (action != null) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    DataContext dataContext = dataId -> {
                        if (com.intellij.openapi.actionSystem.CommonDataKeys.PROJECT.is(dataId)) {
                            return project;
                        }
                        return null;
                    };
                    AnActionEvent event = AnActionEvent.createFromDataContext(
                            "CxOneAssist.FixWithAI", null, dataContext);
                    ActionUtil.performActionDumbAwareWithCallbacks(action, event);
                });
                LOGGER.debug("CxFix: Invoked Copilot action: " + actionId);
                return true;
            }
        }
        return false;
    }

    // ==================== Clipboard Helpers ====================

    /**
     * Copies text to the system clipboard.
     * Must run on EDT to avoid "System clipboard is unavailable" issues.
     *
     * @return true if successful, false otherwise
     */
    private static boolean copyToClipboard(@NotNull String text) {
        try {
            // Clipboard access must happen on EDT
            if (ApplicationManager.getApplication().isDispatchThread()) {
                CopyPasteManager.getInstance().setContents(new StringSelection(text));
            } else {
                ApplicationManager.getApplication()
                        .invokeAndWait(() -> CopyPasteManager.getInstance().setContents(new StringSelection(text)));
            }
            return true;
        } catch (Exception e) {
            LOGGER.warn("CxFix: Failed to copy to clipboard", e);
            return false;
        }
    }

    // ==================== Callback Helpers ====================

    /**
     * Safely notifies the callback on the EDT.
     */
    private static void notifyCallback(@Nullable Consumer<ChatIntegrationResult> callback, ChatIntegrationResult result) {
        if (callback != null) {
            ApplicationManager.getApplication().invokeLater(() -> callback.accept(result));
        }
    }
}
