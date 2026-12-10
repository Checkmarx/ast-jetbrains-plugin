package com.checkmarx.intellij.devassist.inspection;

import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.basescanner.ScannerService;
import com.checkmarx.intellij.devassist.problems.ProblemDecorator;
import com.checkmarx.intellij.devassist.problems.ProblemHelper;
import com.checkmarx.intellij.devassist.problems.ProblemHolderService;
import com.checkmarx.intellij.devassist.utils.DevAssistUtils;
import com.checkmarx.intellij.devassist.utils.ScanEngine;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static com.checkmarx.intellij.devassist.utils.DevAssistConstants.Keys.THEME_KEY;
import static java.lang.String.format;

/**
 * Rescans the files open in editor tabs that are not currently visible.
 * <p>
 * The IDE only inspects visible editors, so after a forced restart (e.g. a severity threshold change)
 * background tabs would otherwise stay stale until they are selected. Scans go through
 * {@link DevAssistScanScheduler}, so debouncing is preserved.
 */
public final class OpenFilesRescanner {

    private static final Logger LOGGER = Utils.getLogger(OpenFilesRescanner.class);

    private OpenFilesRescanner() {
    }

    /**
     * Schedules a background scan for every open, non-visible file supported by an enabled scanner.
     * Visible files are left to the daemon restart, and manifest-only files to the OSS scanner start-up scan.
     *
     * @param project the project whose open files are rescanned
     */
    public static void scheduleBackgroundTabs(@NotNull Project project) {
        try {
            if (project.isDisposed() || !Utils.isUserAuthenticated() || !DevAssistUtils.isAnyScannerEnabled()) {
                return;
            }
            ProblemHolderService holderService = ProblemHolderService.getInstance(project);
            DevAssistScanStateHolder stateHolder = DevAssistScanStateHolder.getInstance(project);
            if (Objects.isNull(holderService) || Objects.isNull(stateHolder)) {
                LOGGER.warn(format("RTS: Problem holder or state holder not found for project: %s.", project.getName()));
                return;
            }
            FileEditorManager editorManager = FileEditorManager.getInstance(project);
            Set<VirtualFile> visibleFiles = new HashSet<>(Arrays.asList(editorManager.getSelectedFiles()));
            DevAssistScanScheduler scheduler = DevAssistScanScheduler.getInstance(project);
            DevAssistInspectionMgr inspectionMgr = new DevAssistInspectionMgr();
            ProblemDecorator decorator = new ProblemDecorator();

            for (VirtualFile virtualFile : editorManager.getOpenFiles()) {
                if (visibleFiles.contains(virtualFile)) {
                    continue;
                }
                ProblemHelper helper = ReadAction.compute(() ->
                        prepareHelper(project, virtualFile, holderService, stateHolder, inspectionMgr, decorator));
                if (Objects.nonNull(helper)) {
                    LOGGER.info(format("RTS: Scheduling background rescan for open file: %s", helper.getFilePath()));
                    scheduler.scheduleScan(helper.getFilePath(), helper, ScanEngine.ALL);
                }
            }
        } catch (Exception e) {
            LOGGER.warn("RTS: Failed to rescan open files in background tabs.", e);
        }
    }

    @Nullable
    private static ProblemHelper prepareHelper(Project project, VirtualFile virtualFile, ProblemHolderService holderService,
                                               DevAssistScanStateHolder stateHolder, DevAssistInspectionMgr inspectionMgr,
                                               ProblemDecorator decorator) {
        if (!virtualFile.isValid() || virtualFile.isDirectory()) {
            return null;
        }
        String filePath = virtualFile.getPath();
        if (DevAssistUtils.isAIAgentEvent(filePath)) {
            return null;
        }
        PsiFile psiFile = PsiManager.getInstance(project).findFile(virtualFile);
        if (Objects.isNull(psiFile)) {
            return null;
        }
        Document document = PsiDocumentManager.getInstance(project).getDocument(psiFile);
        if (Objects.isNull(document)) {
            return null;
        }
        List<ScannerService<?>> scanners = inspectionMgr.getSupportedScanner(filePath, psiFile);
        if (scanners.stream().allMatch(OpenFilesRescanner::isOssScanner)) {
            return null;
        }
        // Same stamp the inspection sets, so selecting the tab later shows these results instead of rescanning.
        stateHolder.updateTimeStamp(filePath, DevAssistInspection.getCompositeTimeStamp(psiFile, virtualFile, document));
        psiFile.putUserData(THEME_KEY, DevAssistUtils.isDarkTheme());
        return ProblemHelper.builder(psiFile, project)
                .manager(InspectionManager.getInstance(project))
                .isOnTheFly(true)
                .document(document)
                .supportedScanners(scanners)
                .filePath(filePath)
                .problemHolderService(holderService)
                .problemDecorator(decorator)
                .build();
    }

    private static boolean isOssScanner(ScannerService<?> scanner) {
        return ScanEngine.OSS.name().equalsIgnoreCase(scanner.getConfig().getEngineName());
    }
}
