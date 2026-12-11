package com.checkmarx.intellij.devassist.test.mcp;

import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.aiagents.AiAgent;
import com.checkmarx.intellij.devassist.configuration.mcp.McpAuthMode;
import com.checkmarx.intellij.devassist.configuration.mcp.McpConfigUnreadableException;
import com.checkmarx.intellij.devassist.configuration.mcp.McpInstallService;
import com.checkmarx.intellij.devassist.configuration.mcp.McpSettingsInjector;
import com.intellij.ide.plugins.PluginManager;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.extensions.PluginDescriptor;
import com.intellij.openapi.extensions.PluginId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.nio.charset.StandardCharsets;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * Unit tests for OAuth-based MCP authentication: auth-mode parsing, per-agent routing and fallback
 * in {@link AiAgent}, request ordering, and unreadable configs. The OAuth URL, the entry shapes and
 * real-file behaviour are covered by {@code McpReviewRegressionTest} and {@code McpConfigFileTest}.
 */
@DisplayName("MCP OAuth unit tests")
class McpOAuthTest {

    private static String tokenWithIssuer(String issuer) {
        String payload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"iss\":\"" + issuer + "\"}").getBytes(StandardCharsets.UTF_8));
        return "header." + payload + ".sig";
    }

    // ===== McpAuthMode =====

    @Test
    @DisplayName("fromSettingsValue: exact names resolve; null, blank or unknown default to OAuth")
    void fromSettingsValue_ResolvesOrDefaultsToOAuth() {
        // Matches the VS Code extension: "MCP Authentication" defaults to OAuth
        assertEquals(McpAuthMode.OAUTH, McpAuthMode.DEFAULT);
        assertEquals(McpAuthMode.OAUTH, McpAuthMode.fromSettingsValue("OAUTH"));
        assertEquals(McpAuthMode.TOKEN, McpAuthMode.fromSettingsValue("TOKEN"));
        assertEquals(McpAuthMode.OAUTH, McpAuthMode.fromSettingsValue(null));
        assertEquals(McpAuthMode.OAUTH, McpAuthMode.fromSettingsValue(""));
        assertEquals(McpAuthMode.OAUTH, McpAuthMode.fromSettingsValue("oauth"));
        assertEquals(McpAuthMode.OAUTH, McpAuthMode.fromSettingsValue("SOMETHING"));
    }

    // ===== AiAgent routing =====

    @Test
    @DisplayName("effectiveAuthMode_OAuthFallsBackToTokenForAiAssistant")
    void effectiveAuthMode_OAuthFallsBackToTokenForAiAssistant() {
        assertEquals(McpAuthMode.OAUTH, AiAgent.GITHUB_COPILOT.effectiveAuthMode(McpAuthMode.OAUTH));
        assertEquals(McpAuthMode.TOKEN, AiAgent.GITHUB_COPILOT.effectiveAuthMode(McpAuthMode.TOKEN));
        assertEquals(McpAuthMode.TOKEN, AiAgent.GITHUB_COPILOT.effectiveAuthMode(null));
        assertEquals(McpAuthMode.TOKEN, AiAgent.JETBRAINS_AI_ASSISTANT.effectiveAuthMode(McpAuthMode.OAUTH));
    }

    @Test
    @DisplayName("installMcp routes Copilot OAuth and Token Based to their installers; AI Assistant and the single-arg call use Token Based")
    void installMcp_RoutesToTheInstallerForTheEffectiveMode() throws Exception {
        try (MockedStatic<McpSettingsInjector> injector = mockStatic(McpSettingsInjector.class)) {
            injector.when(() -> McpSettingsInjector.installForCopilotOAuth(anyString())).thenReturn(true);
            injector.when(() -> McpSettingsInjector.installForCopilot(anyString())).thenReturn(true);
            injector.when(() -> McpSettingsInjector.installForAiAssistant(anyString())).thenReturn(true);

            assertTrue(AiAgent.GITHUB_COPILOT.installMcp("oauth-cred", McpAuthMode.OAUTH));
            assertTrue(AiAgent.GITHUB_COPILOT.installMcp("token-cred", McpAuthMode.TOKEN));
            assertTrue(AiAgent.GITHUB_COPILOT.installMcp("single-arg-cred"));
            assertTrue(AiAgent.JETBRAINS_AI_ASSISTANT.installMcp("ai-cred", McpAuthMode.OAUTH));

            injector.verify(() -> McpSettingsInjector.installForCopilotOAuth("oauth-cred"));
            injector.verify(() -> McpSettingsInjector.installForCopilotOAuth(anyString()), times(1));
            injector.verify(() -> McpSettingsInjector.installForCopilot("token-cred"));
            injector.verify(() -> McpSettingsInjector.installForCopilot("single-arg-cred"));
            injector.verify(() -> McpSettingsInjector.installForAiAssistant("ai-cred"));
        }
    }

    @Test
    @DisplayName("Copilot supports OAuth in both the Checkmarx and the standalone Developer Assist plugin; AI Assistant never does")
    void supportsMcpOAuth_CopilotOnly_InBothPlugins() {
        for (String pluginId : new String[]{"com.checkmarx.checkmarx-ast-jetbrains-plugin", "com.checkmarx.devassist-jetbrains-plugin"}) {
            PluginDescriptor owner = mock(PluginDescriptor.class);
            when(owner.getPluginId()).thenReturn(PluginId.getId(pluginId));
            try (MockedStatic<PluginManager> pm = mockStatic(PluginManager.class)) {
                pm.when(() -> PluginManager.getPluginByClass(any())).thenReturn(owner);

                assertTrue(AiAgent.GITHUB_COPILOT.supportsMcpOAuth(), pluginId);
                assertEquals(McpAuthMode.OAUTH, AiAgent.GITHUB_COPILOT.effectiveAuthMode(McpAuthMode.OAUTH), pluginId);
                assertFalse(AiAgent.JETBRAINS_AI_ASSISTANT.supportsMcpOAuth(), pluginId);
            }
        }
    }

    // ===== Latest request wins =====

    @Test
    @DisplayName("installMcp_SupersededRequest_WritesNothing")
    void installMcp_SupersededRequest_WritesNothing() throws Exception {
        try (MockedStatic<McpSettingsInjector> injector = mockStatic(McpSettingsInjector.class)) {
            injector.when(() -> McpSettingsInjector.installForCopilot(anyString())).thenReturn(true);
            injector.when(() -> McpSettingsInjector.installForCopilotOAuth(anyString())).thenReturn(true);

            long earlierOAuthInstall = AiAgent.GITHUB_COPILOT.newMcpRequest();
            long laterTokenApply = AiAgent.GITHUB_COPILOT.newMcpRequest();

            // The later request runs first; the earlier one then finishes late and must not write
            assertTrue(AiAgent.GITHUB_COPILOT.installMcp("cred", McpAuthMode.TOKEN, laterTokenApply));
            assertFalse(AiAgent.GITHUB_COPILOT.installMcp("cred", McpAuthMode.OAUTH, earlierOAuthInstall));

            assertFalse(AiAgent.GITHUB_COPILOT.isLatestMcpRequest(earlierOAuthInstall));
            assertTrue(AiAgent.GITHUB_COPILOT.isLatestMcpRequest(laterTokenApply));
            injector.verify(() -> McpSettingsInjector.installForCopilot("cred"));
            injector.verify(() -> McpSettingsInjector.installForCopilotOAuth(anyString()), never());
        }
    }

    @Test
    @DisplayName("uninstallMcpInBackground_SupersedesEarlierInstall")
    void uninstallMcpInBackground_SupersedesEarlierInstall() throws Exception {
        Application app = mock(Application.class); // pooled task never runs here
        try (MockedStatic<ApplicationManager> appManager = mockStatic(ApplicationManager.class);
             MockedStatic<McpSettingsInjector> injector = mockStatic(McpSettingsInjector.class)) {
            appManager.when(ApplicationManager::getApplication).thenReturn(app);

            long earlierInstall = AiAgent.GITHUB_COPILOT.newMcpRequest();
            AiAgent.GITHUB_COPILOT.uninstallMcpInBackground(mock(Logger.class), "in test", null);

            assertFalse(AiAgent.GITHUB_COPILOT.isLatestMcpRequest(earlierInstall));
            assertFalse(AiAgent.GITHUB_COPILOT.installMcp("cred", McpAuthMode.TOKEN, earlierInstall));
            injector.verify(() -> McpSettingsInjector.installForCopilot(anyString()), never());
        }
    }

    // ===== Unreadable mcp.json is never overwritten =====

    private static void stubExistingConfig(MockedStatic<Files> filesMock, MockedStatic<Utils> utilsMock, String content) {
        filesMock.when(() -> Files.exists(any(Path.class))).thenReturn(true);
        filesMock.when(() -> Files.readString(any(Path.class))).thenReturn(content);
        filesMock.when(() -> Files.createDirectories(any(Path.class))).thenReturn(mock(Path.class));
        filesMock.when(() -> Files.writeString(any(Path.class), any(CharSequence.class))).thenReturn(mock(Path.class));
        filesMock.when(() -> Files.move(any(Path.class), any(Path.class), any(CopyOption[].class))).thenAnswer(inv -> inv.getArgument(1));
        utilsMock.when(Utils::getPluginDisplayName).thenReturn("TestPlugin");
    }

    @Test
    @DisplayName("install_InvalidJson_ThrowsAndLeavesFileUntouched")
    void install_InvalidJson_ThrowsAndLeavesFileUntouched() {
        String token = tokenWithIssuer("https://iam.checkmarx.net/auth/realms/acme");
        try (MockedStatic<Files> filesMock = mockStatic(Files.class, CALLS_REAL_METHODS);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
            // Truncated file holding another server's secret
            stubExistingConfig(filesMock, utilsMock,
                    "{\"servers\":{\"other\":{\"requestInit\":{\"headers\":{\"Authorization\":\"other-secret\"");

            McpConfigUnreadableException oauth = assertThrows(McpConfigUnreadableException.class,
                    () -> McpSettingsInjector.installForCopilotOAuth(token));
            McpConfigUnreadableException tokenMode = assertThrows(McpConfigUnreadableException.class,
                    () -> McpSettingsInjector.installForCopilot(token));
            assertThrows(McpConfigUnreadableException.class, McpSettingsInjector::uninstallFromCopilot);

            filesMock.verify(() -> Files.writeString(any(Path.class), any(CharSequence.class)), never());
            assertNotNull(oauth.getConfigPath());
            assertFalse(oauth.getMessage().contains("other-secret"), "file content must not leak into errors/logs");
            assertFalse(tokenMode.getMessage().contains("other-secret"));
        }
    }

    @Test
    @DisplayName("install_FileCannotBeRead_ThrowsWithCauseAndLeavesFileUntouched")
    void install_FileCannotBeRead_ThrowsWithCauseAndLeavesFileUntouched() {
        try (MockedStatic<Files> filesMock = mockStatic(Files.class, CALLS_REAL_METHODS);
             MockedStatic<Utils> utilsMock = mockStatic(Utils.class, CALLS_REAL_METHODS)) {
            stubExistingConfig(filesMock, utilsMock, "");
            filesMock.when(() -> Files.readString(any(Path.class))).thenThrow(new java.nio.file.AccessDeniedException("mcp.json"));

            McpConfigUnreadableException ex = assertThrows(McpConfigUnreadableException.class,
                    () -> McpSettingsInjector.installForCopilotOAuth(tokenWithIssuer("https://iam.checkmarx.net/auth/realms/acme")));
            assertInstanceOf(java.nio.file.AccessDeniedException.class, ex.getCause());
            filesMock.verify(() -> Files.writeString(any(Path.class), any(CharSequence.class)), never());
        }
    }

    @Test
    @DisplayName("installSilentlyAsync_UnreadableConfig_CompletesExceptionally")
    void installSilentlyAsync_UnreadableConfig_CompletesExceptionally() {
        McpConfigUnreadableException unreadable =
                new McpConfigUnreadableException(Path.of("mcp.json"), "is not valid JSON", null);
        java.util.concurrent.ExecutorService direct = mock(java.util.concurrent.ExecutorService.class);
        doAnswer(inv -> {
            ((Runnable) inv.getArgument(0)).run();
            return null;
        }).when(direct).execute(any(Runnable.class));
        try (MockedStatic<McpSettingsInjector> injector = mockStatic(McpSettingsInjector.class);
             MockedStatic<com.intellij.util.concurrency.AppExecutorUtil> exec =
                     mockStatic(com.intellij.util.concurrency.AppExecutorUtil.class)) {
            exec.when(com.intellij.util.concurrency.AppExecutorUtil::getAppExecutorService).thenReturn(direct);
            injector.when(() -> McpSettingsInjector.installForCopilot(anyString())).thenThrow(unreadable);

            java.util.concurrent.CompletableFuture<Boolean> future = McpInstallService.installSilentlyAsync(
                    "cred", AiAgent.GITHUB_COPILOT, McpAuthMode.TOKEN, AiAgent.GITHUB_COPILOT.newMcpRequest());
            java.util.concurrent.ExecutionException ex = assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> future.get(5, java.util.concurrent.TimeUnit.SECONDS));
            assertSame(unreadable, McpConfigUnreadableException.find(ex));
        }
    }
}
