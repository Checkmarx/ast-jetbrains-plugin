package com.checkmarx.intellij.devassist.aiagents.air;

import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.aiagents.ChatIntegrationResult;
import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.datatransfer.StringSelection;
import java.util.function.Consumer;

/**
 * Sends a prompt to a new session in JetBrains Air ({@code com.intellij.air}) through Air's launcher service. If the
 * launch can't be made, the prompt stays on the clipboard and the caller is told.
 */
public final class AirChatIntegration {

    private static final Logger LOGGER = Utils.getLogger(AirChatIntegration.class);

    private static final PluginId AIR_PLUGIN_ID = PluginId.getId("com.intellij.air");

    private AirChatIntegration() {
    }

    /** True when the Air plugin is installed and enabled. Never throws. */
    public static boolean isAirAvailable() {
        try {
            IdeaPluginDescriptor plugin = PluginManagerCore.getPlugin(AIR_PLUGIN_ID);
            return plugin != null && plugin.isEnabled();
        } catch (RuntimeException e) {
            LOGGER.debug("CxFix: could not check whether Air is installed", e);
            return false;
        }
    }

    /**
     * Starts delivering {@code prompt} to Air. {@code onFinalResult} is called exactly once with the outcome; the
     * prompt is always copied to the clipboard first.
     */
    public static @NotNull ChatIntegrationResult openAirWithPrompt(@NotNull String prompt, @NotNull Project project,
                                                                  @Nullable Consumer<ChatIntegrationResult> onFinalResult) {
        if (!copyToClipboard(prompt)) {
            return finish(onFinalResult, ChatIntegrationResult.notAvailable("Failed to copy prompt to clipboard."));
        }
        boolean launching = AirSessionLauncher.launch(project, prompt, launched -> finish(onFinalResult, launched
                ? ChatIntegrationResult.success("Prompt sent to Air chat")
                : launchFailure()));
        if (launching) {
            return ChatIntegrationResult.success("Sending the prompt to Air chat.");
        }
        return finish(onFinalResult, launchFailure());
    }

    private static ChatIntegrationResult launchFailure() {
        return ChatIntegrationResult.notAvailable("Could not send the prompt to Air chat. The fix prompt has been copied to your clipboard.");
    }

    private static ChatIntegrationResult finish(@Nullable Consumer<ChatIntegrationResult> callback, ChatIntegrationResult result) {
        if (callback != null) {
            callback.accept(result);
        }
        return result;
    }

    private static boolean copyToClipboard(String text) {
        try {
            Runnable copy = () -> CopyPasteManager.getInstance().setContents(new StringSelection(text));
            if (ApplicationManager.getApplication().isDispatchThread()) {
                copy.run();
            } else {
                ApplicationManager.getApplication().invokeAndWait(copy);
            }
            return true;
        } catch (RuntimeException e) {
            LOGGER.warn("CxFix: failed to copy to clipboard", e);
            return false;
        }
    }
}
