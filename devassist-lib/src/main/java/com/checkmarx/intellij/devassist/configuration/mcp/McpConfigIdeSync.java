package com.checkmarx.intellij.devassist.configuration.mcp;

import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.utils.Constants;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.ControlFlowException;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Set;

/**
 * Keeps IntelliJ's in-memory copy of an MCP config file in step with the plugin's writes.
 * <p>
 * IntelliJ doesn't reload a document with unsaved changes after an external write, so its next save
 * would undo the plugin's change. The plugin therefore edits the unsaved text instead of the file on
 * disk, then reloads the document from the new file. Outside the IDE both steps do nothing.
 */
final class McpConfigIdeSync {

    private static final Logger LOG = Logger.getInstance(McpConfigIdeSync.class);

    private McpConfigIdeSync() {
    }

    /** The IDE's unsaved text for {@code path}, or null if there is none. */
    static @Nullable String unsavedText(@NotNull Path path) {
        if (ApplicationManager.getApplication() == null) {
            return null;
        }
        try {
            return ReadAction.compute(() -> {
                VirtualFile file = LocalFileSystem.getInstance().findFileByNioFile(path);
                if (file == null) {
                    return null;
                }
                FileDocumentManager documents = FileDocumentManager.getInstance();
                Document document = documents.getCachedDocument(file);
                return document != null && documents.isDocumentUnsaved(document) ? document.getText() : null;
            });
        } catch (RuntimeException e) {
            if (e instanceof ControlFlowException) {
                throw e;
            }
            LOG.warn("Could not check the IDE for unsaved changes to " + path + "; using the file on disk", e);
            return null;
        }
    }

    /**
     * Tells the IDE that {@code path} was just written; {@code mergedUnsavedText} is the unsaved
     * text the write was based on, or null if it was based on the file on disk.
     */
    static void afterWrite(@NotNull Path path, @Nullable String mergedUnsavedText) {
        Application app = ApplicationManager.getApplication();
        if (app == null) {
            return;
        }
        try {
            if (mergedUnsavedText == null) {
                // An open document without unsaved changes is reloaded by IntelliJ once it sees the new file.
                VfsUtil.markDirtyAndRefresh(true, false, false, path.toFile());
                return;
            }
            Runnable reload = () -> reloadDocument(path, mergedUnsavedText);
            if (app.isDispatchThread()) {
                reload.run();
            } else {
                app.invokeLater(reload);
            }
        } catch (RuntimeException e) {
            if (e instanceof ControlFlowException) {
                throw e;
            }
            LOG.warn("Could not refresh the IDE's copy of " + path + "; reopen the file if the editor shows old content", e);
        }
    }

    /**
     * Warns that the IDE's unsaved text for {@code path}, which isn't valid JSON, may still hold a
     * credential being removed from the file on disk. Called before that write, so the warning is
     * queued ahead of the File Cache Conflict dialog the write triggers, and so before a save or
     * Keep Memory Changes writes the credential back. The edits are kept unless the user discards them;
     * Discard acts only while the editor still holds {@code editorText}, never on newer edits.
     *
     * @param editorText       the unsaved text the warning is about
     * @param credentialValues the removed credential values, to recognize them in later edits even
     *                         if their header name changed; kept in memory only, never shown or logged
     * @return withdraws the warning, for when the write fails
     */
    static @NotNull Runnable warnCredentialLeftInEditor(@NotNull Path path, @NotNull String editorText,
                                                        @NotNull Set<String> credentialValues) {
        return showCredentialWarning(path, editorText, Set.copyOf(credentialValues),
                Bundle.message(Resource.MCP_CREDENTIAL_LEFT_IN_EDITOR, path));
    }

    /**
     * Shows the warning with a Discard action for {@code editorText} (none if null). The warning is
     * dismissed only once Discard succeeds or the credential is confirmed gone; never shows credential values.
     */
    private static @NotNull Runnable showCredentialWarning(@NotNull Path path, @Nullable String editorText,
                                                           @NotNull Set<String> credentialValues,
                                                           @NotNull String content) {
        if (ApplicationManager.getApplication() == null) {
            return () -> {
            };
        }
        try {
            Notification notification = NotificationGroupManager.getInstance()
                    .getNotificationGroup(Constants.NOTIFICATION_GROUP_ID)
                    .createNotification(Bundle.message(Resource.MCP_CREDENTIAL_LEFT_IN_EDITOR_TITLE), content,
                            NotificationType.WARNING);
            if (editorText != null) {
                Notification[] shown = {notification};
                notification.addAction(NotificationAction.createSimple(Bundle.message(Resource.MCP_DISCARD_UNSAVED_CHANGES),
                        () -> onDiscardClicked(path, editorText, credentialValues, shown[0])));
            }
            notification.notify(null);
            return notification::expire;
        } catch (RuntimeException e) {
            if (e instanceof ControlFlowException) {
                throw e;
            }
            LOG.warn("Could not warn that the unsaved copy of " + path + " may still hold a Checkmarx credential", e);
            return () -> {
            };
        }
    }

    /**
     * Discard from the warning. Dismisses it once the edits it is about are discarded, or once the
     * credential is confirmed gone: no Authorization header and none of {@code credentialValues}. If
     * the editor changed and that can't be confirmed, the newer edits are kept and a warning stays,
     * saying nothing was discarded.
     */
    static void onDiscardClicked(@NotNull Path path, @NotNull String editorText,
                                 @NotNull Set<String> credentialValues, @NotNull Notification warning) {
        if (discardUnsavedChanges(path, editorText)) {
            // Dismissed only once the editor is confirmed free of the removed credential; otherwise the
            // warning stays, and a later click checks again
            String now = documentText(path);
            if (now != null && !containsAny(now, credentialValues)) {
                warning.expire();
            } else {
                LOG.warn("Discarded the unsaved copy of " + path + ", but the editor still shows the removed credential");
            }
            return;
        }
        String unsaved = unsavedText(path);
        if (!mayStillHoldCredential(path, unsaved, credentialValues)) {
            LOG.info("The copy of " + path + " no longer holds a Checkmarx credential; dismissing the warning");
            warning.expire();
            return;
        }
        // Replaced by a warning about the current edits, so its Discard acts on what the editor holds now
        warning.expire();
        showCredentialWarning(path, unsaved, credentialValues,
                Bundle.message(Resource.MCP_CREDENTIAL_EDITOR_CHANGED, path));
    }

    /**
     * Checks the unsaved text if there is one, else the file on disk; a file that can't be read counts
     * as holding a credential, since its removal can't be confirmed.
     */
    private static boolean mayStillHoldCredential(@NotNull Path path, @Nullable String unsaved,
                                                  @NotNull Set<String> credentialValues) {
        String text = unsaved;
        if (text == null) {
            try {
                text = java.nio.file.Files.exists(path) ? java.nio.file.Files.readString(path) : "";
            } catch (java.io.IOException | RuntimeException e) {
                LOG.warn("Could not read " + path + " to check for a Checkmarx credential");
                return true;
            }
        }
        return McpSettingsInjector.mayHoldCredentialValues(text, credentialValues);
    }

    private static boolean containsAny(@NotNull String text, @NotNull Set<String> values) {
        for (String value : values) {
            if (text.contains(value)) {
                return true;
            }
        }
        return false;
    }

    /** The IDE's current text for {@code path} (saved or not), or null if no document is loaded. */
    private static @Nullable String documentText(@NotNull Path path) {
        VirtualFile file = LocalFileSystem.getInstance().findFileByNioFile(path);
        Document document = file == null ? null : FileDocumentManager.getInstance().getCachedDocument(file);
        return document == null ? null : document.getText();
    }

    /**
     * Replaces the IDE's unsaved text for {@code path} with the file on disk, but only while it is
     * still {@code editorText}: edits made after the warning are never discarded. Call on the EDT.
     *
     * @return true if the unsaved text was discarded
     */
    static boolean discardUnsavedChanges(@NotNull Path path, @NotNull String editorText) {
        VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
        if (file == null) {
            return false;
        }
        FileDocumentManager documents = FileDocumentManager.getInstance();
        Document document = documents.getCachedDocument(file);
        if (document == null || !documents.isDocumentUnsaved(document) || !editorText.equals(document.getText())) {
            LOG.info("Not discarding the unsaved copy of " + path + ": it changed since the warning, or was saved");
            return false;
        }
        // Dropping the edits first means the refresh below is no memory-disk conflict: IntelliJ then
        // reloads the document from the file as just written, even if it hadn't noticed that write yet
        documents.reloadFromDisk(document);
        file.refresh(false, false);
        return true;
    }

    /**
     * Reloads the document from the new file, unless it was edited again since the write; then it is
     * left to IntelliJ's conflict handling so those edits aren't discarded.
     */
    private static void reloadDocument(@NotNull Path path, @NotNull String mergedUnsavedText) {
        VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
        if (file == null) {
            return;
        }
        file.refresh(false, false);
        FileDocumentManager documents = FileDocumentManager.getInstance();
        Document document = documents.getCachedDocument(file);
        if (document != null && documents.isDocumentUnsaved(document) && mergedUnsavedText.equals(document.getText())) {
            documents.reloadFromDisk(document);
        }
    }
}
