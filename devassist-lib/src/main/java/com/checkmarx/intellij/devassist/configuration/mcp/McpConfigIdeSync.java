package com.checkmarx.intellij.devassist.configuration.mcp;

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
