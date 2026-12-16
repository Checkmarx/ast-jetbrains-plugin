package com.checkmarx.intellij.devassist.test.aiagents;

import com.checkmarx.intellij.common.resources.Bundle;
import com.checkmarx.intellij.common.resources.Resource;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.aiagents.AiAgentLoginResolver;
import com.checkmarx.intellij.devassist.aiagents.AiAgentResolution;
import com.checkmarx.intellij.devassist.aiagents.McpSignInSetup;
import com.checkmarx.intellij.devassist.aiagents.McpSignInSetup.McpSignInResult;
import com.checkmarx.intellij.devassist.aiagents.McpSignInSetup.Outcome;
import com.checkmarx.intellij.devassist.aiagents.McpSwitchResult;
import com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome;
import com.checkmarx.intellij.devassist.configuration.mcp.McpConfigUnreadableException;
import com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService;
import com.checkmarx.intellij.devassist.configuration.mcp.McpOAuthTenantUnresolvedException;
import com.intellij.notification.NotificationType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import javax.swing.SwingUtilities;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

/**
 * The MCP part of signing in, shared by the Checkmarx One and Developer Assist sign-in pages: agent
 * resolution, scheduling the install, and which results reach the page's notification.
 */
@DisplayName("Shared MCP sign-in setup")
class McpSignInSetupTest {

    private final GlobalSettingsState state = mock(GlobalSettingsState.class);
    private final List<McpSignInResult> delivered = new ArrayList<>();
    private MockedStatic<McpInstallService> install;
    private MockedStatic<SwingUtilities> swing;

    @BeforeEach
    void setUp() {
        install = mockStatic(McpInstallService.class);
        swing = mockStatic(SwingUtilities.class);
        // The UI thread's queue, run at once
        swing.when(() -> SwingUtilities.invokeLater(any())).thenAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        });
    }

    @AfterEach
    void tearDown() {
        swing.close();
        install.close();
    }

    private void installReturns(CompletableFuture<McpSwitchResult> result) {
        install.when(() -> McpInstallService.configuredHandoffAsync(anyString(), any(), anyLong())).thenReturn(result);
    }

    private void installFinishing(CompletableFuture<McpSwitchResult> result) {
        installReturns(result);
        McpSignInSetup.install("credential", state, 7L, delivered::add);
    }

    private static McpSwitchResult switchResult(McpWriteOutcome outcome, Throwable installError, Throwable cleanupError) {
        McpSwitchResult result = mock(McpSwitchResult.class);
        when(result.getInstallOutcome()).thenReturn(outcome);
        when(result.isSuperseded()).thenReturn(outcome == McpWriteOutcome.SUPERSEDED);
        when(result.getInstallError()).thenReturn(installError);
        when(result.getCleanupError()).thenReturn(cleanupError);
        return result;
    }

    private static AiAgentResolution resolution(boolean skipped) {
        AiAgentResolution resolution = mock(AiAgentResolution.class);
        when(resolution.isMcpSetupSkipped()).thenReturn(skipped);
        return resolution;
    }

    // ===== resolveAndInstall =====

    @Test
    @DisplayName("Resolves the assistant and schedules its install with the page's session, returning the resolution")
    void resolveAndInstall_SchedulesWithTheGivenSession() {
        AiAgentResolution resolution = resolution(false);
        installReturns(new CompletableFuture<>());
        try (MockedStatic<AiAgentLoginResolver> resolver = mockStatic(AiAgentLoginResolver.class)) {
            resolver.when(() -> AiAgentLoginResolver.resolve(isNull(), eq(state))).thenReturn(resolution);

            assertSame(resolution, McpSignInSetup.resolveAndInstall(null, state, "credential", 42L, delivered::add));
        }
        install.verify(() -> McpInstallService.configuredHandoffAsync("credential", state, 42L));
    }

    @Test
    @DisplayName("Setup skipped by the resolution: nothing is scheduled")
    void resolveAndInstall_Skipped_SchedulesNothing() {
        AiAgentResolution skipped = resolution(true);
        try (MockedStatic<AiAgentLoginResolver> resolver = mockStatic(AiAgentLoginResolver.class)) {
            resolver.when(() -> AiAgentLoginResolver.resolve(any(), any())).thenReturn(skipped);

            McpSignInSetup.resolveAndInstall(null, state, "credential", 42L, delivered::add);
        }
        install.verifyNoInteractions();
    }

    @Test
    @DisplayName("Blank or missing credential: nothing is scheduled")
    void install_BlankCredential_SchedulesNothing() {
        McpSignInSetup.install(null, state, 1L, delivered::add);
        McpSignInSetup.install("  ", state, 1L, delivered::add);
        install.verifyNoInteractions();
        assertTrue(delivered.isEmpty());
    }

    // ===== which results reach the page =====

    @Test
    @DisplayName("The session ended before the install was reserved (logout): no result")
    void install_SessionEnded_NoResult() {
        installFinishing(CompletableFuture.completedFuture(null));
        assertTrue(delivered.isEmpty());
    }

    @Test
    @DisplayName("A newer Apply, switch or Install MCP superseded the install: no result")
    void install_Superseded_NoResult() {
        installFinishing(CompletableFuture.completedFuture(switchResult(McpWriteOutcome.SUPERSEDED, null, null)));
        assertTrue(delivered.isEmpty());
    }

    @Test
    @DisplayName("Config written: CHANGED")
    void install_Changed() {
        installFinishing(CompletableFuture.completedFuture(switchResult(McpWriteOutcome.CHANGED, null, null)));
        assertEquals(1, delivered.size());
        assertEquals(Outcome.CHANGED, delivered.get(0).getOutcome());
        assertNull(delivered.get(0).getError());
    }

    @Test
    @DisplayName("Config already up to date: UNCHANGED")
    void install_Unchanged() {
        installFinishing(CompletableFuture.completedFuture(switchResult(McpWriteOutcome.UNCHANGED, null, null)));
        assertEquals(Outcome.UNCHANGED, delivered.get(0).getOutcome());
    }

    @Test
    @DisplayName("Install error: FAILED with that error")
    void install_InstallError_Failed() {
        RuntimeException error = new RuntimeException("install failed");
        installFinishing(CompletableFuture.completedFuture(switchResult(null, error, null)));
        assertEquals(Outcome.FAILED, delivered.get(0).getOutcome());
        assertSame(error, delivered.get(0).getError());
    }

    @Test
    @DisplayName("Previous entry's cleanup failed: FAILED with the cleanup error")
    void install_CleanupError_Failed() {
        RuntimeException cleanup = new RuntimeException("cleanup failed");
        installFinishing(CompletableFuture.completedFuture(switchResult(McpWriteOutcome.CHANGED, null, cleanup)));
        assertEquals(Outcome.FAILED, delivered.get(0).getOutcome());
        assertSame(cleanup, delivered.get(0).getError());
    }

    @Test
    @DisplayName("The handoff itself failed: FAILED with that error")
    void install_HandoffFailed_Failed() {
        RuntimeException error = new RuntimeException("handoff failed");
        installFinishing(CompletableFuture.failedFuture(error));
        assertEquals(Outcome.FAILED, delivered.get(0).getOutcome());
        assertSame(error, delivered.get(0).getError());
    }

    // ===== notifyResult =====

    private void assertNotified(McpSignInResult result, Resource message, NotificationType type) {
        // Every message is its resource key, so the test can tell which one was shown
        try (MockedStatic<Utils> utils = mockStatic(Utils.class, CALLS_REAL_METHODS);
             MockedStatic<Bundle> bundle = mockStatic(Bundle.class, inv -> inv.getArgument(0).toString())) {
            utils.when(() -> Utils.showNotification(any(), any(), any(), any(), anyBoolean(), any())).thenAnswer(inv -> null);
            McpSignInSetup.notifyResult(null, result);
            utils.verify(() -> Utils.showNotification(eq(Resource.MCP_NOTIFICATION_TITLE.toString()),
                    eq(message.toString()), eq(type), isNull(), eq(false), eq("")));
        }
    }

    @Test
    @DisplayName("Notifications: saved, up to date, unreadable config, unresolved tenant, other errors")
    void notifyResult_MessagesForEachOutcome() {
        assertNotified(McpSignInResult.changed(true), Resource.MCP_CONFIG_SAVED, NotificationType.INFORMATION);
        assertNotified(McpSignInResult.changed(false), Resource.MCP_CONFIG_UP_TO_DATE, NotificationType.INFORMATION);
        assertNotified(McpSignInResult.failed(new RuntimeException(
                        new McpConfigUnreadableException(Paths.get("mcp.json"), "is not valid JSON", null))),
                Resource.MCP_CONFIG_UNREADABLE, NotificationType.ERROR);
        assertNotified(McpSignInResult.failed(new McpOAuthTenantUnresolvedException()),
                Resource.MCP_OAUTH_TENANT_UNRESOLVED, NotificationType.ERROR);
        assertNotified(McpSignInResult.failed(new RuntimeException("boom")), Resource.MCP_INSTALL_ERROR,
                NotificationType.ERROR);
    }
}
