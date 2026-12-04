package com.checkmarx.intellij.devassist.test.configuration;

import com.checkmarx.intellij.devassist.configuration.GlobalScannerController;
import com.checkmarx.intellij.devassist.configuration.ScannerLifeCycleManager;
import com.checkmarx.intellij.devassist.inspection.DevAssistInspectionMgr;
import com.checkmarx.intellij.devassist.inspection.DevAssistScanStateHolder;
import com.checkmarx.intellij.devassist.inspection.OpenFilesRescanner;
import com.checkmarx.intellij.devassist.registry.ScannerRegistry;
import com.checkmarx.intellij.devassist.utils.ScanEngine;
import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ScannerLifeCycleManagerTest {

    @Mock
    private Project mockProject;

    @Mock
    private ScannerRegistry mockRegistry;

    @Mock
    private GlobalScannerController mockController;

    private ScannerLifeCycleManager manager;

    @BeforeEach
    void setUp() {
        when(mockProject.getService(ScannerRegistry.class)).thenReturn(mockRegistry);
        manager = new ScannerLifeCycleManager(mockProject);
    }

    @Test
    void getProject_returnsInjectedProject() {
        assertSame(mockProject, manager.getProject());
    }

    @Test
    void start_registersScanner() {
        try (MockedConstruction<DevAssistInspectionMgr> ignored =
                     mockConstruction(DevAssistInspectionMgr.class)) {
            manager.start(ScanEngine.ASCA);
            verify(mockRegistry).registerScanner(ScanEngine.ASCA.name());
        }
    }

    @Test
    void stop_deregistersScanner() {
        try (MockedConstruction<DevAssistInspectionMgr> ignored =
                     mockConstruction(DevAssistInspectionMgr.class)) {
            manager.stop(ScanEngine.ASCA);
            verify(mockRegistry).deregisterScanner(ScanEngine.ASCA.name());
        }
    }

    @Test
    void stopAll_deregistersAllScanEngines() {
        try (MockedConstruction<DevAssistInspectionMgr> ignored =
                     mockConstruction(DevAssistInspectionMgr.class)) {
            manager.stopAll();
            for (ScanEngine engine : ScanEngine.values()) {
                verify(mockRegistry).deregisterScanner(engine.name());
            }
        }
    }

    @Test
    void stopAll_triggersInspection() {
        try (MockedConstruction<DevAssistInspectionMgr> constr =
                     mockConstruction(DevAssistInspectionMgr.class)) {
            manager.stopAll();
            assertFalse(constr.constructed().isEmpty());
            verify(constr.constructed().get(0)).triggerInspection(mockProject);
        }
    }

    @Test
    void dispose_deregistersAllScanEngines() {
        try (MockedConstruction<DevAssistInspectionMgr> ignored =
                     mockConstruction(DevAssistInspectionMgr.class)) {
            manager.dispose();
            for (ScanEngine engine : ScanEngine.values()) {
                verify(mockRegistry).deregisterScanner(engine.name());
            }
        }
    }

    @Test
    void updateFromGlobal_allEnabled_registersAll() {
        when(mockController.isScannerGloballyEnabled(any(ScanEngine.class))).thenReturn(true);
        try (MockedConstruction<DevAssistInspectionMgr> ignored =
                     mockConstruction(DevAssistInspectionMgr.class)) {
            manager.updateFromGlobal(mockController);
            for (ScanEngine engine : ScanEngine.values()) {
                verify(mockRegistry).registerScanner(engine.name());
            }
            verify(mockRegistry, never()).deregisterScanner(anyString());
        }
    }

    @Test
    void updateFromGlobal_allDisabled_deregistersAll() {
        when(mockController.isScannerGloballyEnabled(any(ScanEngine.class))).thenReturn(false);
        try (MockedConstruction<DevAssistInspectionMgr> ignored =
                     mockConstruction(DevAssistInspectionMgr.class)) {
            manager.updateFromGlobal(mockController);
            for (ScanEngine engine : ScanEngine.values()) {
                verify(mockRegistry).deregisterScanner(engine.name());
            }
            verify(mockRegistry, never()).registerScanner(anyString());
        }
    }

    @Test
    void updateFromGlobal_triggersInspection() {
        when(mockController.isScannerGloballyEnabled(any(ScanEngine.class))).thenReturn(false);
        try (MockedConstruction<DevAssistInspectionMgr> constr =
                     mockConstruction(DevAssistInspectionMgr.class)) {
            manager.updateFromGlobal(mockController);
            assertFalse(constr.constructed().isEmpty());
            verify(constr.constructed().get(0)).triggerInspection(mockProject);
        }
    }

    @Test
    void updateFromGlobal_someEnabled_registersEnabledDeregistersDisabled() {
        when(mockController.isScannerGloballyEnabled(ScanEngine.ASCA)).thenReturn(true);
        when(mockController.isScannerGloballyEnabled(ScanEngine.OSS)).thenReturn(false);
        when(mockController.isScannerGloballyEnabled(ScanEngine.SECRETS)).thenReturn(false);
        when(mockController.isScannerGloballyEnabled(ScanEngine.CONTAINERS)).thenReturn(false);
        when(mockController.isScannerGloballyEnabled(ScanEngine.IAC)).thenReturn(false);
        try (MockedConstruction<DevAssistInspectionMgr> ignored =
                     mockConstruction(DevAssistInspectionMgr.class)) {
            manager.updateFromGlobal(mockController);
            verify(mockRegistry).registerScanner(ScanEngine.ASCA.name());
            verify(mockRegistry).deregisterScanner(ScanEngine.OSS.name());
            verify(mockRegistry).deregisterScanner(ScanEngine.SECRETS.name());
            verify(mockRegistry).deregisterScanner(ScanEngine.CONTAINERS.name());
            verify(mockRegistry).deregisterScanner(ScanEngine.IAC.name());
        }
    }

    @Test
    void updateFromGlobal_forceRestart_restartsEnabledScannersClearsTimestampsAndRestartsHighlighting() {
        for (ScanEngine engine : ScanEngine.values()) {
            when(mockController.isScannerGloballyEnabled(engine))
                    .thenReturn(engine == ScanEngine.OSS || engine == ScanEngine.IAC);
        }
        DevAssistScanStateHolder scanStateHolder = new DevAssistScanStateHolder();
        scanStateHolder.updateTimeStamp("/project/package.json", 42L);
        when(mockProject.getService(DevAssistScanStateHolder.class)).thenReturn(scanStateHolder);
        Application app = mock(Application.class);
        DaemonCodeAnalyzer daemon = mock(DaemonCodeAnalyzer.class);

        try (MockedStatic<ApplicationManager> appMgr = mockStatic(ApplicationManager.class);
             MockedStatic<DaemonCodeAnalyzer> daemonStatic = mockStatic(DaemonCodeAnalyzer.class);
             MockedStatic<OpenFilesRescanner> openFiles = mockStatic(OpenFilesRescanner.class)) {
            appMgr.when(ApplicationManager::getApplication).thenReturn(app);
            doAnswer(inv -> {
                ((Runnable) inv.getArgument(0)).run();
                return null;
            }).when(app).invokeLater(any(Runnable.class), any(ModalityState.class));
            daemonStatic.when(() -> DaemonCodeAnalyzer.getInstance(mockProject)).thenReturn(daemon);

            manager.updateFromGlobal(mockController, true);

            InOrder order = inOrder(mockRegistry);
            order.verify(mockRegistry).deregisterScanner(ScanEngine.OSS.name());
            order.verify(mockRegistry).registerScanner(ScanEngine.OSS.name());
            order.verify(mockRegistry).deregisterScanner(ScanEngine.IAC.name());
            order.verify(mockRegistry).registerScanner(ScanEngine.IAC.name());
            verify(mockRegistry).deregisterScanner(ScanEngine.ASCA.name());
            verify(mockRegistry, never()).registerScanner(ScanEngine.ASCA.name());
            assertNull(scanStateHolder.getTimeStamp("/project/package.json"));
            verify(daemon).restart();
            openFiles.verify(() -> OpenFilesRescanner.scheduleBackgroundTabs(mockProject));
        }
    }

    @Test
    void updateFromGlobal_scannerNewlyRegistered_rescansBackgroundTabs() {
        for (ScanEngine engine : ScanEngine.values()) {
            when(mockController.isScannerGloballyEnabled(engine)).thenReturn(engine == ScanEngine.SECRETS);
        }
        when(mockController.isRegistered(mockProject, ScanEngine.SECRETS)).thenReturn(false, true);

        try (MockedConstruction<DevAssistInspectionMgr> ignored = mockConstruction(DevAssistInspectionMgr.class);
             MockedStatic<OpenFilesRescanner> openFiles = mockStatic(OpenFilesRescanner.class)) {
            manager.updateFromGlobal(mockController, false);

            openFiles.verify(() -> OpenFilesRescanner.scheduleBackgroundTabs(mockProject));
        }
    }

    @Test
    void updateFromGlobal_scannerAlreadyRegistered_doesNotRescanBackgroundTabs() {
        when(mockController.isScannerGloballyEnabled(any(ScanEngine.class))).thenReturn(true);
        when(mockController.isRegistered(any(Project.class), any(ScanEngine.class))).thenReturn(true);

        try (MockedConstruction<DevAssistInspectionMgr> ignored = mockConstruction(DevAssistInspectionMgr.class);
             MockedStatic<OpenFilesRescanner> openFiles = mockStatic(OpenFilesRescanner.class)) {
            manager.updateFromGlobal(mockController, false);

            openFiles.verifyNoInteractions();
        }
    }

    @Test
    void updateFromGlobal_withoutForceRestart_keepsTimestampsAndDoesNotRestartHighlighting() {
        when(mockController.isScannerGloballyEnabled(any(ScanEngine.class))).thenReturn(true);
        DevAssistScanStateHolder scanStateHolder = new DevAssistScanStateHolder();
        scanStateHolder.updateTimeStamp("/project/package.json", 42L);
        when(mockProject.getService(DevAssistScanStateHolder.class)).thenReturn(scanStateHolder);

        try (MockedConstruction<DevAssistInspectionMgr> ignored =
                     mockConstruction(DevAssistInspectionMgr.class)) {
            manager.updateFromGlobal(mockController, false);

            assertEquals(42L, scanStateHolder.getTimeStamp("/project/package.json"));
            verify(mockRegistry, never()).deregisterScanner(anyString());
        }
    }
}
