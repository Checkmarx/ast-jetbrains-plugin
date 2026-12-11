package com.intellij.openapi.fileEditor.impl;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Answers IntelliJ's File Cache Conflict dialog in platform tests, which otherwise fail on any
 * memory-disk conflict. In this package only because the platform's test hook is package-private.
 */
public final class FileCacheConflictForTests {

    private FileCacheConflictForTests() {
    }

    /**
     * Until {@code disposable} is disposed, every conflict is answered with Load File System Changes
     * ({@code loadFileSystemChanges}) or Keep Memory Changes, and recorded in {@code events}.
     */
    public static void answer(@NotNull Disposable disposable, boolean loadFileSystemChanges, @NotNull List<String> events) {
        ((FileDocumentManagerImpl) FileDocumentManager.getInstance()).setAskReloadFromDisk(disposable,
                new MemoryDiskConflictResolver() {
                    @Override
                    boolean askReloadFromDisk(VirtualFile file, Document document) {
                        events.add(loadFileSystemChanges ? "Load File System Changes" : "Keep Memory Changes");
                        return loadFileSystemChanges;
                    }
                });
    }
}
