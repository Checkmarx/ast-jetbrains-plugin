package com.checkmarx.intellij.devassist.configuration;

import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.inspection.DevAssistInspectionMgr;
import com.checkmarx.intellij.devassist.inspection.DevAssistScanStateHolder;
import com.checkmarx.intellij.devassist.inspection.OpenFilesRescanner;
import com.checkmarx.intellij.devassist.registry.ScannerRegistry;
import com.checkmarx.intellij.devassist.utils.ScanEngine;
import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import lombok.Getter;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * ScannerLifeCycleManager is a Project level service i.e., it is distinct for each project
 * Manages the Lifecycle of Scanner for the project
 * Triggers the Start and Stop of the Scanner for Project based on global settings
 */

@Getter
@Service(Service.Level.PROJECT)
public final class ScannerLifeCycleManager implements Disposable {

    private static final Logger LOGGER = Utils.getLogger(ScannerLifeCycleManager.class);

    private final Project project;


    /**
     * Stores the owning project so scanners can be registered/deregistered against it.
     *
     * @param project IntelliJ project that this lifecycle manager serves
     */
    public ScannerLifeCycleManager(@NotNull Project project) {
        this.project = project;
    }


    /**
     * Retrieves the project-scoped {@link ScannerRegistry} used to manage scanner commands.
     *
     * @return scanner registry for the current project
     */
    @Nullable
    private ScannerRegistry scannerRegistry() {
        return this.project.getService(ScannerRegistry.class);
    }


    /**
     * Synchronizes every scanner’s state with the latest global settings. For each engine,
     * starts it when globally enabled and stops it otherwise.
     *
     * @param controller global controller supplying enablement flags
     */
    public synchronized void updateFromGlobal(@NotNull GlobalScannerController controller) {
        updateFromGlobal(controller, false);
    }

    public synchronized void updateFromGlobal(@NotNull GlobalScannerController controller, boolean forceRestart) {
        if (forceRestart) {
            DevAssistScanStateHolder scanStateHolder = DevAssistScanStateHolder.getInstance(project);
            if (scanStateHolder != null) {
                scanStateHolder.clear();
            }
        }
        boolean scannerNewlyStarted = false;
        for (ScanEngine type : ScanEngine.values()) {
            boolean isEnabled = controller.isScannerGloballyEnabled(type);
            if (isEnabled) {
                if (forceRestart) stop(type);
                boolean wasRegistered = controller.isRegistered(project, type);
                start(type);
                scannerNewlyStarted |= !wasRegistered && controller.isRegistered(project, type);
            } else {
                stop(type);
            }
        }
        if (forceRestart) {
            restartDaemon();
        } else {
            startInspection();
        }
        if (forceRestart || scannerNewlyStarted) {
            OpenFilesRescanner.scheduleBackgroundTabs(project);
        }
    }

    /**
     * Starts the specified scanner type by registering it with the project’s registry.
     *
     * @param scannerType scanner engine to start
     */
    public void start(ScanEngine scannerType) {
        ScannerRegistry registry = scannerRegistry();
        if (registry == null) {
            LOGGER.warn("ScannerRegistry is unavailable, skipping start for: " + scannerType);
            return;
        }
        registry.registerScanner(scannerType.name());
    }

    /**
     * Stops (de-registers) the specified scanner type for this project.
     *
     * @param scannerType scanner engine to stop
     */
    public void stop(ScanEngine scannerType) {
        ScannerRegistry registry = scannerRegistry();
        if (registry == null) {
            LOGGER.warn("ScannerRegistry is unavailable, skipping stop for: " + scannerType);
            return;
        }
        registry.deregisterScanner(scannerType.name());
    }

    private void restartDaemon() {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!project.isDisposed()) {
                DaemonCodeAnalyzer.getInstance(project).restart();
            }
        }, ModalityState.NON_MODAL);
    }

    /**
     * Stops all scanner types for this project, regardless of their previous state.
     */
    public void stopAll() {
        for (ScanEngine type : ScanEngine.values()) {
            stop(type);
        }
        startInspection();
    }

    @Override
    public void dispose() {
        stopAll();
    }

    /**
     * Initiates the inspection process for the project by triggering an inspection
     * through the CxOneAssistInspectionMgr service.
     * <p>
     * This method acts as a utility to start a project-wide inspection
     * and is invoked during lifecycle changes such as starting or stopping
     * scanners to ensure the latest state is reflected in inspection results.
     * <p>
     * The inspection manager operates at the project scope and is
     * dependent on the current project's context.
     */
    private void startInspection() {
        if (project.isDisposed()) {
            return;
        }
        new DevAssistInspectionMgr().triggerInspection(project);
    }
}