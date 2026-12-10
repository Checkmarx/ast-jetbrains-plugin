package com.checkmarx.intellij.devassist.test.inspection;

import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.basescanner.ScannerService;
import com.checkmarx.intellij.devassist.configuration.ScannerConfig;
import com.checkmarx.intellij.devassist.inspection.DevAssistInspectionMgr;
import com.checkmarx.intellij.devassist.inspection.DevAssistScanScheduler;
import com.checkmarx.intellij.devassist.inspection.DevAssistScanStateHolder;
import com.checkmarx.intellij.devassist.inspection.OpenFilesRescanner;
import com.checkmarx.intellij.devassist.problems.ProblemDecorator;
import com.checkmarx.intellij.devassist.problems.ProblemHelper;
import com.checkmarx.intellij.devassist.problems.ProblemHolderService;
import com.checkmarx.intellij.devassist.utils.DevAssistUtils;
import com.checkmarx.intellij.devassist.utils.ScanEngine;
import com.intellij.codeInspection.InspectionManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ThrowableComputable;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OpenFilesRescannerTest {

    private static final String BACKGROUND_PATH = "/project/src/App.java";

    private Project project;
    private FileEditorManager editorManager;
    private DevAssistScanScheduler scheduler;
    private DevAssistScanStateHolder stateHolder;
    private VirtualFile visibleFile;
    private VirtualFile backgroundFile;
    private PsiFile backgroundPsi;

    @BeforeAll
    static void initClass() throws ClassNotFoundException {
        Class.forName(OpenFilesRescanner.class.getName());
    }

    @BeforeEach
    void setUp() {
        project = mock(Project.class);
        editorManager = mock(FileEditorManager.class);
        scheduler = mock(DevAssistScanScheduler.class);
        stateHolder = new DevAssistScanStateHolder();
        when(project.getService(DevAssistScanStateHolder.class)).thenReturn(stateHolder);

        visibleFile = openFile("/project/src/Visible.java");
        backgroundFile = openFile(BACKGROUND_PATH);
        backgroundPsi = mock(PsiFile.class);
        when(editorManager.getSelectedFiles()).thenReturn(new VirtualFile[]{visibleFile});
        when(editorManager.getOpenFiles()).thenReturn(new VirtualFile[]{visibleFile, backgroundFile});
    }

    @Test
    void schedulesBackgroundTabOnlyAndStampsItAsScanned() throws Exception {
        List<ScannerService<?>> scanners = List.of(scanner("SECRETS"), scanner("ASCA"));

        run(scanners, true, () -> {
            OpenFilesRescanner.scheduleBackgroundTabs(project);

            ArgumentCaptor<ProblemHelper> helper = ArgumentCaptor.forClass(ProblemHelper.class);
            verify(scheduler).scheduleScan(eq(BACKGROUND_PATH), helper.capture(), eq(ScanEngine.ALL));
            verify(scheduler, never()).scheduleScan(eq("/project/src/Visible.java"), any(), any());
            assertNotNull(stateHolder.getTimeStamp(BACKGROUND_PATH));
            assertNull(stateHolder.getTimeStamp("/project/src/Visible.java"));
        });
    }

    @Test
    void skipsFilesSupportedOnlyByOss() throws Exception {
        run(List.of(scanner("OSS")), true, () -> {
            OpenFilesRescanner.scheduleBackgroundTabs(project);

            verify(scheduler, never()).scheduleScan(anyString(), any(), any());
            assertNull(stateHolder.getTimeStamp(BACKGROUND_PATH));
        });
    }

    @Test
    void skipsFilesWithNoSupportedScanner() throws Exception {
        run(List.of(), true, () -> {
            OpenFilesRescanner.scheduleBackgroundTabs(project);

            verify(scheduler, never()).scheduleScan(anyString(), any(), any());
        });
    }

    @Test
    void doesNothingWhenNotAuthenticated() throws Exception {
        run(List.of(scanner("SECRETS")), false, () -> {
            OpenFilesRescanner.scheduleBackgroundTabs(project);

            verify(scheduler, never()).scheduleScan(anyString(), any(), any());
        });
    }

    private interface Body {
        void run() throws Exception;
    }

    @SuppressWarnings("unchecked")
    private void run(List<ScannerService<?>> scanners, boolean authenticated, Body body) throws Exception {
        PsiManager psiManager = mock(PsiManager.class);
        when(psiManager.findFile(backgroundFile)).thenReturn(backgroundPsi);
        PsiDocumentManager documentManager = mock(PsiDocumentManager.class);
        when(documentManager.getDocument(backgroundPsi)).thenReturn(mock(Document.class));

        try (MockedStatic<Utils> utils = mockStatic(Utils.class);
             MockedStatic<DevAssistUtils> devAssistUtils = mockStatic(DevAssistUtils.class);
             MockedStatic<ProblemHolderService> holder = mockStatic(ProblemHolderService.class);
             MockedStatic<FileEditorManager> editors = mockStatic(FileEditorManager.class);
             MockedStatic<DevAssistScanScheduler> schedulers = mockStatic(DevAssistScanScheduler.class);
             MockedStatic<ReadAction> readAction = mockStatic(ReadAction.class);
             MockedStatic<PsiManager> psi = mockStatic(PsiManager.class);
             MockedStatic<PsiDocumentManager> docs = mockStatic(PsiDocumentManager.class);
             MockedStatic<InspectionManager> inspections = mockStatic(InspectionManager.class);
             MockedConstruction<ProblemDecorator> ignoredDecorator = mockConstruction(ProblemDecorator.class);
             MockedConstruction<DevAssistInspectionMgr> ignoredMgr = mockConstruction(DevAssistInspectionMgr.class,
                     (mgr, ctx) -> when(mgr.getSupportedScanner(anyString(), any(PsiFile.class))).thenReturn(scanners))) {
            utils.when(Utils::isUserAuthenticated).thenReturn(authenticated);
            devAssistUtils.when(DevAssistUtils::isAnyScannerEnabled).thenReturn(true);
            devAssistUtils.when(() -> DevAssistUtils.isAIAgentEvent(anyString())).thenReturn(false);
            devAssistUtils.when(DevAssistUtils::isDarkTheme).thenReturn(false);
            holder.when(() -> ProblemHolderService.getInstance(project)).thenReturn(mock(ProblemHolderService.class));
            editors.when(() -> FileEditorManager.getInstance(project)).thenReturn(editorManager);
            schedulers.when(() -> DevAssistScanScheduler.getInstance(project)).thenReturn(scheduler);
            readAction.when(() -> ReadAction.compute(any())).thenAnswer(inv ->
                    ((ThrowableComputable<Object, Throwable>) inv.getArgument(0)).compute());
            psi.when(() -> PsiManager.getInstance(project)).thenReturn(psiManager);
            docs.when(() -> PsiDocumentManager.getInstance(project)).thenReturn(documentManager);
            inspections.when(() -> InspectionManager.getInstance(project)).thenReturn(mock(InspectionManager.class));

            body.run();
        }
    }

    private static VirtualFile openFile(String path) {
        VirtualFile file = mock(VirtualFile.class);
        when(file.getPath()).thenReturn(path);
        when(file.isValid()).thenReturn(true);
        when(file.isDirectory()).thenReturn(false);
        return file;
    }

    private static ScannerService<?> scanner(String engineName) {
        ScannerService<?> scanner = mock(ScannerService.class);
        when(scanner.getConfig()).thenReturn(ScannerConfig.builder().engineName(engineName).build());
        return scanner;
    }
}
