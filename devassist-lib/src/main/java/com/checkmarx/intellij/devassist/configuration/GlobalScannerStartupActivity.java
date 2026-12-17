package com.checkmarx.intellij.devassist.configuration;

import com.checkmarx.intellij.devassist.cxcli.CxCliLoginSyncService;
import com.checkmarx.intellij.devassist.listeners.DevAssistFileListener;
import com.checkmarx.intellij.devassist.selfhealing.SelfHealingSyncService;
import com.checkmarx.intellij.devassist.telemetry.TelemetryService;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.StartupActivity;
import org.jetbrains.annotations.NotNull;

/**
 * Creates and wires the GlobalScannerController after project startup.
 */
public class GlobalScannerStartupActivity implements StartupActivity.DumbAware {
    @Override
    public void runActivity(@NotNull Project project) {
        ApplicationManager.getApplication().getService(GlobalScannerController.class);
        // Creates the service (it listens for applied settings) and writes the JetBrains onboarding file once
        SelfHealingSyncService.getInstance().syncAsync();
        // Gives the cx CLI the login at startup, as VS Code does, when it has no working login of its own
        CxCliLoginSyncService.getInstance().syncAsync();
        DevAssistFileListener.register(project);
        TelemetryService.startInstallTracking();
    }
}

