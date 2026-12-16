package com.checkmarx.intellij.devassist.configuration.mcp;

import com.checkmarx.intellij.common.settings.GlobalSettingsSensitiveState;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.aiagents.AiAgent;
import com.checkmarx.intellij.devassist.aiagents.McpHandoff;
import com.checkmarx.intellij.devassist.aiagents.McpInstallRequest;
import com.checkmarx.intellij.devassist.aiagents.McpPendingCleanup;
import com.checkmarx.intellij.devassist.aiagents.McpSettingsSave;
import com.checkmarx.intellij.devassist.aiagents.McpSwitchResult;
import com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.openapi.diagnostic.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.mockito.MockedStatic;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Regression tests for the AST-160268 review findings: upgrade vs fresh install, request ordering
 * of installs and removals, agent switches that must keep the old entry when the new one can't be
 * written, and OAuth issuer validation.
 * <p>
 * Everything runs against real files in a JUnit {@link TempDir} (never the user's config), and
 * background work goes through {@link QueuedExecutor}, so each test chooses the exact order in
 * which "concurrent" requests run.
 */
@DisplayName("MCP review regressions (real temp files, deterministic ordering)")
class McpReviewRegressionTest {

    private static final String KEY = "TestPlugin";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String OTHER_COPILOT = "{\"servers\":{\"other\":{\"url\":\"https://example.com/mcp\"}}}";
    private static final String OTHER_AI = "{\"mcpServers\":{\"other\":{\"url\":\"https://example.com/mcp\"}}}";

    @TempDir
    Path tempDir;
    private Path copilot;
    private Path aiAssistant;
    private MockedStatic<Utils> utils;

    @BeforeEach
    void setUp() {
        copilot = tempDir.resolve("github-copilot").resolve("intellij").resolve("mcp.json");
        aiAssistant = tempDir.resolve(".ai").resolve("mcp").resolve("mcp.json");
        McpSettingsInjector.overrideConfigPathsForTests(copilot, aiAssistant);
        utils = mockStatic(Utils.class, CALLS_REAL_METHODS);
        utils.when(Utils::getPluginDisplayName).thenReturn(KEY);
    }

    @AfterEach
    void tearDown() {
        utils.close();
        McpSettingsInjector.overrideConfigPathsForTests(null, null);
    }

    // ---------------------------------------------------------------- helpers

    /** Unsigned JWT whose payload carries only the given issuer; never a real credential. */
    private static String token(String issuer) {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        String payload = issuer == null ? "{}" : "{\"iss\":\"" + issuer + "\"}";
        return enc.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + enc.encodeToString(payload.getBytes(StandardCharsets.UTF_8)) + ".sig";
    }

    private static final String GOOD = token("https://iam.checkmarx.net/auth/realms/acme");

    private static void write(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> servers(Path file, String rootKey) throws Exception {
        if (!Files.exists(file)) return Map.of();
        Map<String, Object> root = JSON.readValue(Files.readString(file), new TypeReference<Map<String, Object>>() {
        });
        Object s = root.get(rootKey);
        return s == null ? Map.of() : (Map<String, Object>) s;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> copilotEntry() throws Exception {
        return (Map<String, Object>) servers(copilot, "servers").get(KEY);
    }

    private Object aiEntry() throws Exception {
        return servers(aiAssistant, "mcpServers").get(KEY);
    }

    private static GlobalSettingsState state(String savedMode) {
        GlobalSettingsState s = mock(GlobalSettingsState.class);
        when(s.getMcpAuthMode()).thenReturn(savedMode);
        when(s.getAiAgent()).thenReturn("GITHUB_COPILOT");
        return s;
    }

    /** Runs submitted background tasks only when the test says so, in the order it chooses. */
    private static final class QueuedExecutor implements Executor {
        private final Deque<Runnable> tasks = new ArrayDeque<>();

        @Override
        public synchronized void execute(Runnable task) {
            tasks.add(task);
        }

        private synchronized Runnable takeOldest() {
            return tasks.removeFirst();
        }

        private synchronized Runnable takeNewest() {
            return tasks.removeLast();
        }

        synchronized boolean isEmpty() {
            return tasks.isEmpty();
        }

        /** Runs outside the lock, so a task may queue more work. */
        void runOldest() {
            takeOldest().run();
        }

        void runNewest() {
            takeNewest().run();
        }

        void runAll() {
            while (!isEmpty()) runOldest();
        }
    }

    /** Installs a Copilot Token Based entry the way older plugin versions did. */
    private void installLegacyCopilotTokenEntry() throws Exception {
        write(copilot, OTHER_COPILOT);
        assertTrue(McpSettingsInjector.installForCopilot(GOOD));
    }

    // ---------------------------------------------------------------- 1. upgrade vs fresh install

    @Nested
    @DisplayName("1. Upgrade keeps Token Based; fresh setup gets OAuth")
    class UpgradeVsFresh {

        @Test
        @DisplayName("No saved mode + existing Copilot Token Based entry -> Token Based kept and saved")
        void upgrade_ExistingTokenEntry_KeepsAndSavesToken() throws Exception {
            installLegacyCopilotTokenEntry();
            byte[] before = Files.readAllBytes(copilot);
            GlobalSettingsState s = state("");

            assertEquals(McpAuthMode.TOKEN, McpInstallService.resolveAuthMode(s));

            verify(s).setMcpAuthMode("TOKEN");
            assertArrayEquals(before, Files.readAllBytes(copilot), "resolving the mode must not change the file");
        }

        @Test
        @DisplayName("Startup/post-login capture of an upgraded install writes Token Based, never OAuth")
        void upgrade_ConfiguredInstallRequest_StaysTokenBased() throws Exception {
            installLegacyCopilotTokenEntry();

            McpInstallRequest request = McpInstallService.newConfiguredInstallRequest(GOOD, state(null));
            assertEquals(McpAuthMode.TOKEN, request.getAuthMode());
            assertEquals(McpWriteOutcome.UNCHANGED, AiAgent.GITHUB_COPILOT.install(request));

            assertFalse(copilotEntry().containsKey("oauth"));
            assertTrue(copilotEntry().containsKey("requestInit"), "the Token Based entry is still there");
            assertTrue(servers(copilot, "servers").containsKey("other"));
        }

        @Test
        @DisplayName("No saved mode + no config file -> OAuth (fresh Copilot setup)")
        void fresh_NoFile_DefaultsToOAuth() {
            GlobalSettingsState s = state("");
            assertEquals(McpAuthMode.OAUTH, McpInstallService.resolveAuthMode(s));
            verify(s).setMcpAuthMode("OAUTH");
            assertFalse(Files.exists(copilot), "resolving the mode must not create the file");
        }

        @Test
        @DisplayName("No saved mode + only other servers -> OAuth, and the install writes the predefined template")
        void fresh_OtherServersOnly_InstallsOAuthTemplate() throws Exception {
            write(copilot, OTHER_COPILOT);

            McpInstallRequest request = McpInstallService.newConfiguredInstallRequest(GOOD, state(null));
            assertEquals(McpAuthMode.OAUTH, request.getAuthMode());
            assertEquals(McpWriteOutcome.CHANGED, AiAgent.GITHUB_COPILOT.install(request));

            assertEquals(Map.of("type", "http",
                            "url", "https://ast.checkmarx.net/api/security-mcp/mcp/acme",
                            "oauth", Map.of("clientId", "cx-mcp-client")),
                    copilotEntry());
            String json = Files.readString(copilot);
            assertFalse(json.contains("Authorization"));
            assertFalse(json.contains(GOOD), "the credential is never written in OAuth mode");
            assertTrue(servers(copilot, "servers").containsKey("other"));
        }

        @TestFactory
        @DisplayName("An explicitly saved mode is honoured over the existing Token Based entry")
        Stream<DynamicTest> explicitSavedMode_IsHonoured() {
            return Stream.of("OAUTH", "TOKEN").map(saved -> DynamicTest.dynamicTest("saved " + saved, () -> {
                installLegacyCopilotTokenEntry();
                GlobalSettingsState s = state(saved);

                assertEquals(McpAuthMode.valueOf(saved), McpInstallService.resolveAuthMode(s));
                verify(s, never()).setMcpAuthMode(any());
            }));
        }

        @Test
        @DisplayName("No saved mode + unreadable Copilot config -> Token Based for now, nothing saved, file untouched")
        void unreadableConfig_LeftIntactAndNotDecided() throws Exception {
            write(copilot, "{\"servers\":{\"Checkmarx\": ");
            byte[] before = Files.readAllBytes(copilot);
            GlobalSettingsState s = state("");

            assertEquals(McpAuthMode.TOKEN, McpInstallService.resolveAuthMode(s));
            verify(s, never()).setMcpAuthMode(any());

            McpInstallRequest request = McpInstallService.newConfiguredInstallRequest(GOOD, s);
            assertThrows(McpConfigUnreadableException.class, () -> AiAgent.GITHUB_COPILOT.install(request));
            assertArrayEquals(before, Files.readAllBytes(copilot));
        }

        // ---- Finding 2: a legacy Token Based entry is recognised by its Authorization header only

        private static final String TOKEN_URL = "https://ast.checkmarx.net/api/security-mcp/mcp";
        private static final String OAUTH_URL = "https://ast.checkmarx.net/api/security-mcp/mcp/acme";
        private static final String OTHER = "\"other\":{\"url\":\"https://example.com/mcp\"}";

        private void writeCopilotEntry(String checkmarxEntryJson) throws Exception {
            write(copilot, "{\"servers\":{\"" + KEY + "\":" + checkmarxEntryJson + "," + OTHER + "}}");
        }

        @TestFactory
        @DisplayName("No saved mode: the installed entry decides - an Authorization value means Token Based, anything else OAuth")
        Stream<DynamicTest> installedEntryShape_DecidesTheMode() {
            Map<String, String[]> cases = new java.util.LinkedHashMap<>();
            cases.put("requestInit.headers.Authorization", new String[]{"TOKEN", "{\"url\":\"" + TOKEN_URL
                    + "\",\"requestInit\":{\"headers\":{\"cx-origin\":\"JetBrains\",\"Authorization\":\"legacy-value\"}}}"});
            cases.put("flat lower-case headers.authorization", new String[]{"TOKEN",
                    "{\"url\":\"" + TOKEN_URL + "\",\"headers\":{\"authorization\":\"legacy-value\"}}"});
            cases.put("URL only", new String[]{"OAUTH", "{\"url\":\"" + OAUTH_URL + "\"}"});
            cases.put("only a cx-origin header", new String[]{"OAUTH",
                    "{\"url\":\"" + OAUTH_URL + "\",\"requestInit\":{\"headers\":{\"cx-origin\":\"JetBrains\"}}}"});
            cases.put("blank Authorization value", new String[]{"OAUTH",
                    "{\"url\":\"" + TOKEN_URL + "\",\"requestInit\":{\"headers\":{\"Authorization\":\"  \"}}}"});
            cases.put("predefined OAuth template", new String[]{"OAUTH",
                    "{\"type\":\"http\",\"url\":\"" + OAUTH_URL + "\",\"oauth\":{\"clientId\":\"cx-mcp-client\"}}"});
            return cases.entrySet().stream().map(c -> DynamicTest.dynamicTest(c.getKey(), () -> {
                writeCopilotEntry(c.getValue()[1]);
                GlobalSettingsState s = state("");

                assertEquals(McpAuthMode.valueOf(c.getValue()[0]), McpInstallService.resolveAuthMode(s));
                verify(s).setMcpAuthMode(c.getValue()[0]);
            }));
        }
    }

    // ---------------------------------------------------------------- 2. request ordering

    @Nested
    @DisplayName("2. Installs and removals are ordered by when they were scheduled")
    class Ordering {

        @Test
        @DisplayName("A stale install that runs after logout's cleanup does not recreate the entry")
        void staleInstall_RunsAfterLogout_DoesNotRecreate() throws Exception {
            write(copilot, OTHER_COPILOT);
            QueuedExecutor ex = new QueuedExecutor();
            CompletableFuture<McpWriteOutcome> install =
                    McpInstallService.installAsync(AiAgent.GITHUB_COPILOT.newInstallRequest(GOOD, McpAuthMode.TOKEN), ex);
            AiAgent.uninstallFromAllAgentsInBackground(mock(Logger.class), "on logout", ex); // user logs out

            ex.runNewest(); // logout cleanup first
            ex.runOldest(); // then the stale install

            assertEquals(McpWriteOutcome.SUPERSEDED, install.get());
            assertNull(copilotEntry());
            assertTrue(servers(copilot, "servers").containsKey("other"));
        }

        @Test
        @DisplayName("A stale install that runs before logout's cleanup is still removed by it")
        void staleInstall_RunsBeforeLogout_IsRemoved() throws Exception {
            write(copilot, OTHER_COPILOT);
            QueuedExecutor ex = new QueuedExecutor();
            CompletableFuture<McpWriteOutcome> install =
                    McpInstallService.installAsync(AiAgent.GITHUB_COPILOT.newInstallRequest(GOOD, McpAuthMode.TOKEN), ex);
            AiAgent.uninstallFromAllAgentsInBackground(mock(Logger.class), "on logout", ex);

            ex.runAll(); // install, then cleanup

            assertEquals(McpWriteOutcome.SUPERSEDED, install.get(), "issued before logout, so it no longer writes");
            assertNull(copilotEntry());
        }

        @Test
        @DisplayName("A stale logout cleanup never removes the entry a later sign-in installed")
        void staleCleanup_AfterNewSignIn_KeepsNewEntry() throws Exception {
            write(copilot, OTHER_COPILOT);
            QueuedExecutor ex = new QueuedExecutor();
            CompletableFuture<Void> logout =
                    AiAgent.uninstallFromAllAgentsInBackground(mock(Logger.class), "on logout", ex);
            CompletableFuture<McpWriteOutcome> signIn = McpInstallService.installAsync(
                    McpInstallService.newConfiguredInstallRequest(GOOD, state("OAUTH")), ex);

            ex.runNewest(); // the sign-in install
            ex.runAll();    // then the slow logout cleanup

            logout.get();
            assertEquals(McpWriteOutcome.CHANGED, signIn.get());
            assertEquals(Map.of("clientId", "cx-mcp-client"), copilotEntry().get("oauth"));
        }

        @Test
        @DisplayName("A slow earlier install never overwrites a newer choice (OAuth then Token Based)")
        void staleInstall_NeverOverwritesNewerChoice() throws Exception {
            write(copilot, OTHER_COPILOT);
            QueuedExecutor ex = new QueuedExecutor();
            CompletableFuture<McpWriteOutcome> oauth =
                    McpInstallService.installAsync(AiAgent.GITHUB_COPILOT.newInstallRequest(GOOD, McpAuthMode.OAUTH), ex);
            CompletableFuture<McpWriteOutcome> token =
                    McpInstallService.installAsync(AiAgent.GITHUB_COPILOT.newInstallRequest(GOOD, McpAuthMode.TOKEN), ex);

            ex.runNewest(); // the newer Token Based choice
            ex.runAll();    // then the older OAuth install

            assertEquals(McpWriteOutcome.CHANGED, token.get());
            assertEquals(McpWriteOutcome.SUPERSEDED, oauth.get());
            assertFalse(copilotEntry().containsKey("oauth"));
        }

        @Test
        @DisplayName("The request captures agent, mode and credential when scheduled")
        void request_CapturesAtScheduleTime() {
            McpInstallRequest r = AiAgent.JETBRAINS_AI_ASSISTANT.newInstallRequest(GOOD, McpAuthMode.OAUTH);
            assertEquals(AiAgent.JETBRAINS_AI_ASSISTANT, r.getAgent());
            assertEquals(McpAuthMode.TOKEN, r.getAuthMode(), "AI Assistant can't use OAuth");
            assertEquals(GOOD, r.getCredential());
            assertFalse(r.toString().contains(GOOD), "toString never includes the credential");
        }
    }

    // ---------------------------------------------------------------- 3. agent switch handoff

    @Nested
    @DisplayName("3. Switching agents writes the new entry before removing the old one")
    class Handoff {

        private CompletableFuture<McpSwitchResult> switchTo(AiAgent to, AiAgent from, McpAuthMode mode,
                                                            String credential, Executor ex) {
            return McpInstallService.runHandoffAsync(
                    McpHandoff.of(to.newInstallRequest(credential, mode), from), new GlobalSettingsState(), ex);
        }

        @Test
        @DisplayName("Copilot -> AI Assistant: new entry written, then the Copilot entry removed")
        void switch_Succeeds_RemovesOldEntry() throws Exception {
            installLegacyCopilotTokenEntry();
            write(aiAssistant, OTHER_AI);
            QueuedExecutor ex = new QueuedExecutor();

            CompletableFuture<McpSwitchResult> f =
                    switchTo(AiAgent.JETBRAINS_AI_ASSISTANT, AiAgent.GITHUB_COPILOT, McpAuthMode.TOKEN, GOOD, ex);
            ex.runAll();

            McpSwitchResult r = f.get();
            assertEquals(McpWriteOutcome.CHANGED, r.getInstallOutcome());
            assertEquals(McpWriteOutcome.CHANGED, r.getCleanupOutcome());
            assertNotNull(aiEntry());
            assertNull(copilotEntry());
            assertTrue(servers(copilot, "servers").containsKey("other"));
            assertTrue(servers(aiAssistant, "mcpServers").containsKey("other"));
        }

        @Test
        @DisplayName("An already-correct destination entry counts as success")
        void switch_DestinationAlreadyCorrect_StillCleansUp() throws Exception {
            installLegacyCopilotTokenEntry();
            write(aiAssistant, OTHER_AI);
            assertTrue(McpSettingsInjector.installForAiAssistant(GOOD));
            QueuedExecutor ex = new QueuedExecutor();

            CompletableFuture<McpSwitchResult> f =
                    switchTo(AiAgent.JETBRAINS_AI_ASSISTANT, AiAgent.GITHUB_COPILOT, McpAuthMode.TOKEN, GOOD, ex);
            ex.runAll();

            assertEquals(McpWriteOutcome.UNCHANGED, f.get().getInstallOutcome());
            assertNull(copilotEntry());
        }

        @Test
        @DisplayName("Unreadable destination config -> switch fails, old entry and both files kept")
        void switch_DestinationUnreadable_KeepsOldEntry() throws Exception {
            installLegacyCopilotTokenEntry();
            byte[] copilotBefore = Files.readAllBytes(copilot);
            write(aiAssistant, "{\"mcpServers\": [1, 2]}");
            byte[] aiBefore = Files.readAllBytes(aiAssistant);
            QueuedExecutor ex = new QueuedExecutor();

            CompletableFuture<McpSwitchResult> f =
                    switchTo(AiAgent.JETBRAINS_AI_ASSISTANT, AiAgent.GITHUB_COPILOT, McpAuthMode.TOKEN, GOOD, ex);
            ex.runAll();

            McpSwitchResult r = f.get();
            assertTrue(r.isInstallFailed());
            assertNotNull(McpConfigUnreadableException.find(r.getInstallError()));
            assertNull(r.getCleanupOutcome(), "cleanup must not run");
            assertArrayEquals(copilotBefore, Files.readAllBytes(copilot), "the working Copilot entry is kept");
            assertArrayEquals(aiBefore, Files.readAllBytes(aiAssistant));
        }

        @Test
        @DisplayName("AI Assistant -> Copilot OAuth with an unresolvable tenant -> switch fails, AI Assistant entry kept")
        void switch_OAuthTenantUnresolved_KeepsOldEntry() throws Exception {
            write(aiAssistant, OTHER_AI);
            assertTrue(McpSettingsInjector.installForAiAssistant(GOOD));
            byte[] aiBefore = Files.readAllBytes(aiAssistant);
            write(copilot, OTHER_COPILOT);
            byte[] copilotBefore = Files.readAllBytes(copilot);
            QueuedExecutor ex = new QueuedExecutor();

            CompletableFuture<McpSwitchResult> f = switchTo(AiAgent.GITHUB_COPILOT, AiAgent.JETBRAINS_AI_ASSISTANT,
                    McpAuthMode.OAUTH, token("/auth/realms/acme"), ex);
            ex.runAll();

            McpSwitchResult r = f.get();
            assertTrue(r.isInstallFailed());
            assertNotNull(McpOAuthTenantUnresolvedException.find(r.getInstallError()));
            assertArrayEquals(aiBefore, Files.readAllBytes(aiAssistant));
            assertArrayEquals(copilotBefore, Files.readAllBytes(copilot));
        }

        @Test
        @DisplayName("Rapid switch back, both handoffs queued, run in order -> the latest choice (Copilot) remains")
        void rapidSwitchBack_InOrder_LatestWins() throws Exception {
            installLegacyCopilotTokenEntry();
            write(aiAssistant, OTHER_AI);
            QueuedExecutor ex = new QueuedExecutor();

            CompletableFuture<McpSwitchResult> away =
                    switchTo(AiAgent.JETBRAINS_AI_ASSISTANT, AiAgent.GITHUB_COPILOT, McpAuthMode.TOKEN, GOOD, ex);
            CompletableFuture<McpSwitchResult> back =
                    switchTo(AiAgent.GITHUB_COPILOT, AiAgent.JETBRAINS_AI_ASSISTANT, McpAuthMode.TOKEN, GOOD, ex);
            ex.runAll();

            assertTrue(away.get().isSuperseded());
            assertFalse(back.get().isSuperseded());
            assertNotNull(copilotEntry());
            assertNull(aiEntry());
        }

        @Test
        @DisplayName("Rapid switch back, the later handoff runs first -> the stale one changes nothing")
        void rapidSwitchBack_OutOfOrder_LatestWins() throws Exception {
            installLegacyCopilotTokenEntry();
            write(aiAssistant, OTHER_AI);
            QueuedExecutor ex = new QueuedExecutor();

            CompletableFuture<McpSwitchResult> away =
                    switchTo(AiAgent.JETBRAINS_AI_ASSISTANT, AiAgent.GITHUB_COPILOT, McpAuthMode.TOKEN, GOOD, ex);
            CompletableFuture<McpSwitchResult> back =
                    switchTo(AiAgent.GITHUB_COPILOT, AiAgent.JETBRAINS_AI_ASSISTANT, McpAuthMode.TOKEN, GOOD, ex);
            ex.runNewest(); // switch back first
            ex.runNewest(); // then the stale switch away

            assertEquals(McpWriteOutcome.SUPERSEDED, away.get().getInstallOutcome());
            assertNull(away.get().getCleanupOutcome(), "the stale switch must not remove the Copilot entry");
            assertFalse(back.get().isInstallFailed());
            assertNotNull(copilotEntry());
            assertNull(aiEntry());
        }
    }

    // ---------------------------------------------------------------- 4. OAuth issuer validation

    @Nested
    @DisplayName("4. OAuth needs an absolute issuer with a valid host and a tenant")
    class IssuerValidation {

        @TestFactory
        @DisplayName("Rejects issuers without an absolute http(s) URL, a valid host or a tenant")
        Stream<DynamicTest> invalidIssuer_Rejected_ConfigUntouched() {
            return Stream.of(
                "/auth/realms/acme",                       // relative: no scheme, no host
                "iam.checkmarx.net/auth/realms/acme",      // no scheme
                "https:///auth/realms/acme",               // no host
                "ftp://iam.checkmarx.net/auth/realms/acme",// not http(s)
                "https://bad_host/auth/realms/acme",       // not a valid host name
                "https://iam.checkmarx.net/auth/realms/",  // empty tenant
                "https://iam.checkmarx.net/auth/",         // no realm at all
                "https://iam.checkmarx.net/",              // no path at all
                "https://iam.checkmarx.net/auth/realms/a%20b", // tenant with characters a realm can't have
                "https://iam.checkmarx.net/auth/realms/.",     // "." would be a relative URL path segment
                "https://iam.checkmarx.net/auth/realms/..",    // ".." would point the URL at the parent path
                "https://iam.checkmarx.net/auth/realms/../"
            ).map(issuer -> DynamicTest.dynamicTest(issuer, () -> {
                write(copilot, OTHER_COPILOT);
                byte[] before = Files.readAllBytes(copilot);
                String credential = token(issuer);

                assertThrows(McpOAuthTenantUnresolvedException.class, () -> McpSettingsInjector.getOAuthMCPUrl(credential));
                assertThrows(McpOAuthTenantUnresolvedException.class, () -> McpSettingsInjector.installForCopilotOAuth(credential));
                assertArrayEquals(before, Files.readAllBytes(copilot));
                assertFalse(Files.readString(copilot).contains("dev.cxast.net"), "never the development AST host");
            }));
        }

        @Test
        @DisplayName("Missing issuer or malformed token -> tenant-resolution error, never the dev host")
        void missingIssuer_Rejected() {
            assertThrows(McpOAuthTenantUnresolvedException.class, () -> McpSettingsInjector.getOAuthMCPUrl(token(null)));
            assertThrows(McpOAuthTenantUnresolvedException.class, () -> McpSettingsInjector.getOAuthMCPUrl("not-a-jwt"));
        }

        @Test
        @DisplayName("The async install surfaces the tenant-resolution error")
        void asyncInstall_SurfacesTenantError() throws Exception {
            write(copilot, OTHER_COPILOT);
            QueuedExecutor ex = new QueuedExecutor();
            CompletableFuture<McpWriteOutcome> f = McpInstallService.installAsync(
                    AiAgent.GITHUB_COPILOT.newInstallRequest(token("/auth/realms/acme"), McpAuthMode.OAUTH), ex);
            ex.runAll();

            ExecutionException e = assertThrows(ExecutionException.class, f::get);
            assertNotNull(McpOAuthTenantUnresolvedException.find(e));
            assertNull(copilotEntry());
        }

        @TestFactory
        @DisplayName("Accepts valid issuers and builds the tenant URL on the issuer's AST host")
        Stream<DynamicTest> validIssuer_BuildsTenantUrlOnTheIssuersAstHost() {
            return Stream.of(
                    "https://iam.checkmarx.net/auth/realms/acme",
                    "https://eu.iam.checkmarx.net/auth/realms/acme",
                    "https://eu.iam.checkmarx.net/realms/acme",    // regional issuer without the /auth prefix
                    "https://iam.checkmarx.net/auth/realms/acme/"
            ).map(issuer -> DynamicTest.dynamicTest(issuer, () -> {
                String url = McpSettingsInjector.getOAuthMCPUrl(token(issuer));
                assertTrue(url.matches("https://(eu\\.)?ast\\.checkmarx\\.net/api/security-mcp/mcp/acme"), url);
            }));
        }

        @TestFactory
        @DisplayName("Tenant names with dots, dashes and underscores still work; only all-dot names are rejected")
        Stream<DynamicTest> validTenantNames_WithDotsStillWork() {
            return Stream.of("acme.eu", ".acme", "acme..", "a-b_c.1").map(tenant -> DynamicTest.dynamicTest(tenant, () ->
                    assertEquals("https://ast.checkmarx.net/api/security-mcp/mcp/" + tenant,
                            McpSettingsInjector.getOAuthMCPUrl(token("https://iam.checkmarx.net/auth/realms/" + tenant)))));
        }

        @Test
        @DisplayName("Token Based URL behaviour is unchanged, including its fallback host")
        void tokenBased_UrlBehaviourPreserved() throws Exception {
            write(copilot, OTHER_COPILOT);
            assertTrue(McpSettingsInjector.installForCopilot(GOOD));
            assertEquals("https://ast.checkmarx.net/api/security-mcp/mcp", copilotEntry().get("url"));

            assertTrue(McpSettingsInjector.installForCopilot(token("/auth/realms/acme")));
            assertEquals("https://ast-master-components.dev.cxast.net/api/security-mcp/mcp", copilotEntry().get("url"),
                    "Token Based keeps its existing fallback");
        }
    }

    // ---------------------------------------------------------------- 5. startup bound to its login session

    @Nested
    @DisplayName("5. Startup work is bound to the login session it began in")
    class StartupSession {

        private static final long WAIT_SECONDS = 5;

        private GlobalSettingsState savedState(String mode) {
            GlobalSettingsState s = new GlobalSettingsState();
            s.setApiKeyEnabled(true);
            s.setAiAgent("GITHUB_COPILOT");
            s.setMcpAuthMode(mode); // explicit, so the startup thread never reads a config file
            return s;
        }

        /**
         * Starts IDE-startup auto-install on a worker thread and holds it right after it has read the
         * credential, before it creates the install request. The returned handle releases it.
         */
        private final class PausedStartup {
            private final CountDownLatch readCredential = new CountDownLatch(1);
            private final CountDownLatch resume = new CountDownLatch(1);
            private final AtomicReference<CompletableFuture<McpSwitchResult>> scheduled = new AtomicReference<>();
            private final AtomicReference<Throwable> failure = new AtomicReference<>();
            private final Thread worker;

            PausedStartup(GlobalSettingsState state, QueuedExecutor ex) {
                GlobalSettingsSensitiveState sensitive = mock(GlobalSettingsSensitiveState.class);
                when(sensitive.getApiKey()).thenAnswer(inv -> {
                    readCredential.countDown();
                    assertTrue(resume.await(WAIT_SECONDS, TimeUnit.SECONDS), "startup was never resumed");
                    return GOOD;
                });
                worker = new Thread(() -> {
                    try {
                        long session = AiAgent.currentMcpSession(); // as runActivity captures it first
                        scheduled.set(McpInstallService.startupInstall(session, state, sensitive, ex));
                    } catch (Throwable t) {
                        failure.set(t);
                    }
                }, "paused-startup");
            }

            void startAndWaitUntilCredentialRead() throws InterruptedException {
                worker.start();
                assertTrue(readCredential.await(WAIT_SECONDS, TimeUnit.SECONDS), "startup never read the credential");
            }

            CompletableFuture<McpSwitchResult> resumeAndJoin() throws InterruptedException {
                resume.countDown();
                worker.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
                assertFalse(worker.isAlive(), "startup did not finish");
                assertNull(failure.get(), () -> "startup failed: " + failure.get());
                return scheduled.get();
            }
        }

        @Test
        @DisplayName("Logout while startup is between reading the credential and scheduling -> nothing recreated")
        void logoutDuringStartupGap_DoesNotRecreateEntry() throws Exception {
            installLegacyCopilotTokenEntry(); // the previous session's entry
            QueuedExecutor ex = new QueuedExecutor();
            PausedStartup startup = new PausedStartup(savedState("TOKEN"), ex);

            startup.startAndWaitUntilCredentialRead();
            AiAgent.uninstallFromAllAgentsInBackground(mock(Logger.class), "on logout", ex);
            assertNull(startup.resumeAndJoin(), "the old startup must not schedule an install");

            ex.runAll();
            // Every key, not just KEY: the startup thread doesn't see this test's thread-local Utils mock
            assertEquals(Set.of("other"), servers(copilot, "servers").keySet(),
                    "logout removed the entry and nothing recreated it under any name");
        }

        @Test
        @DisplayName("Logout then a new sign-in during the startup gap -> the old startup can't overwrite the new config")
        void logoutAndNewSignInDuringStartupGap_KeepsTheNewSignInsEntry() throws Exception {
            installLegacyCopilotTokenEntry();
            QueuedExecutor ex = new QueuedExecutor();
            PausedStartup startup = new PausedStartup(savedState("TOKEN"), ex);

            startup.startAndWaitUntilCredentialRead();
            AiAgent.uninstallFromAllAgentsInBackground(mock(Logger.class), "on logout", ex);
            long signInSession = AiAgent.beginMcpSession();
            GlobalSettingsState signedIn = savedState("OAUTH");
            McpHandoff signIn = McpInstallService.newConfiguredHandoff(GOOD, signedIn, signInSession);
            assertNotNull(signIn);
            CompletableFuture<McpSwitchResult> signInResult = McpInstallService.runHandoffAsync(signIn, signedIn, ex);

            assertNull(startup.resumeAndJoin(), "the old startup must not schedule an install");
            ex.runAll();

            assertTrue(signInResult.get().isComplete());
            assertEquals(Map.of("type", "http",
                            "url", "https://ast.checkmarx.net/api/security-mcp/mcp/acme",
                            "oauth", Map.of("clientId", "cx-mcp-client")),
                    copilotEntry());
            assertFalse(Files.readString(copilot).contains("Authorization"));
            assertEquals(Set.of(KEY, "other"), servers(copilot, "servers").keySet());
        }

        @Test
        @DisplayName("Control: an uninterrupted startup schedules and writes its install")
        void uninterruptedStartup_Installs() throws Exception {
            write(copilot, OTHER_COPILOT);
            QueuedExecutor ex = new QueuedExecutor();
            PausedStartup startup = new PausedStartup(savedState("TOKEN"), ex);

            startup.startAndWaitUntilCredentialRead();
            CompletableFuture<McpSwitchResult> scheduled = startup.resumeAndJoin();
            assertNotNull(scheduled);
            ex.runAll();

            assertEquals(McpWriteOutcome.CHANGED, scheduled.get().getInstallOutcome());
            assertTrue(copilotEntry().containsKey("requestInit"));
            assertEquals(Set.of(KEY, "other"), servers(copilot, "servers").keySet(),
                    "written under the plugin's server name");
        }
    }

    // ---------------------------------------------------------------- 6. a failed agent switch can be retried

    @Nested
    @DisplayName("6. A failed agent switch keeps the old entry and can be retried")
    class RetryFailedSwitch {

        private static final String MALFORMED_AI = "{\"mcpServers\": [1, 2]}";

        private GlobalSettingsState settings;
        private QueuedExecutor ex;

        /** Copilot works (legacy Token Based); Apply switched to AI Assistant, whose config is malformed. */
        private McpSwitchResult failedSwitchToAiAssistant() throws Exception {
            installLegacyCopilotTokenEntry();
            write(aiAssistant, MALFORMED_AI);
            byte[] copilotBefore = Files.readAllBytes(copilot);
            byte[] aiBefore = Files.readAllBytes(aiAssistant);
            settings = new GlobalSettingsState();
            settings.setMcpAuthMode("TOKEN");
            // What Apply saves for a switch: the new agent, and the old one as still to be removed
            settings.setAiAgent("JETBRAINS_AI_ASSISTANT");
            McpPendingCleanup.Marker marker = McpPendingCleanup.mark(settings, AiAgent.GITHUB_COPILOT);
            ex = new QueuedExecutor();

            CompletableFuture<McpSwitchResult> f = McpInstallService.runHandoffAsync(McpHandoff.withPendingCleanup(
                    AiAgent.JETBRAINS_AI_ASSISTANT.newInstallRequest(GOOD, McpAuthMode.TOKEN), marker),
                    settings, ex);
            ex.runAll();

            McpSwitchResult result = f.get();
            assertTrue(result.isInstallFailed());
            assertArrayEquals(copilotBefore, Files.readAllBytes(copilot), "the working Copilot entry is kept");
            assertArrayEquals(aiBefore, Files.readAllBytes(aiAssistant), "the malformed file is left as it was");
            assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent(), "the switch is still unfinished");
            return result;
        }

        @Test
        @DisplayName("Malformed destination, then fixed and retried -> handoff completes, settings and files agree")
        void malformedDestination_ThenRetry_CompletesHandoff() throws Exception {
            failedSwitchToAiAssistant();
            write(aiAssistant, OTHER_AI); // the user fixes the file

            // Install MCP / Apply for the saved agent retries with the pending cleanup
            McpHandoff retry = McpInstallService.newHandoff(
                    AiAgent.JETBRAINS_AI_ASSISTANT.newInstallRequest(GOOD, McpAuthMode.TOKEN), settings);
            assertEquals(AiAgent.GITHUB_COPILOT, retry.getPrevious());
            CompletableFuture<McpSwitchResult> f = McpInstallService.runHandoffAsync(retry, settings, ex);
            ex.runAll();

            assertTrue(f.get().isComplete());
            assertEquals("", settings.getMcpPendingCleanupAgent());
            assertEquals("JETBRAINS_AI_ASSISTANT", settings.getAiAgent());
            assertNotNull(aiEntry(), "the saved agent has the entry");
            assertNull(copilotEntry(), "the previous agent's entry is removed only now");
            assertTrue(servers(copilot, "servers").containsKey("other"));
            assertTrue(servers(aiAssistant, "mcpServers").containsKey("other"));
        }

        /**
         * After a failed switch and a fixed file, the retry and a quick switch back to Copilot are both
         * scheduled before either runs; the latest choice (Copilot) must win in either run order.
         */
        private void retryRacingSwitchBack(boolean retryRunsFirst) throws Exception {
            failedSwitchToAiAssistant();
            write(aiAssistant, OTHER_AI);

            CompletableFuture<McpSwitchResult> retry = McpInstallService.runHandoffAsync(McpInstallService.newHandoff(
                    AiAgent.JETBRAINS_AI_ASSISTANT.newInstallRequest(GOOD, McpAuthMode.TOKEN), settings), settings, ex);
            // The user switches back to Copilot and applies
            settings.setAiAgent("GITHUB_COPILOT");
            McpPendingCleanup.Marker backMarker = McpPendingCleanup.mark(settings, AiAgent.JETBRAINS_AI_ASSISTANT);
            CompletableFuture<McpSwitchResult> back = McpInstallService.runHandoffAsync(McpHandoff.withPendingCleanup(
                    AiAgent.GITHUB_COPILOT.newInstallRequest(GOOD, McpAuthMode.TOKEN), backMarker),
                    settings, ex);

            if (retryRunsFirst) {
                ex.runOldest();
                ex.runOldest();
            } else {
                ex.runNewest();
                ex.runNewest();
            }

            assertTrue(retry.get().isSuperseded(), "the retry is superseded by the switch back");
            assertTrue(back.get().isComplete());
            assertNotNull(copilotEntry(), "Copilot, the latest choice, keeps its entry");
            assertTrue(copilotEntry().containsKey("requestInit"));
            assertNull(aiEntry(), "AI Assistant has no Checkmarx entry");
            assertTrue(servers(copilot, "servers").containsKey("other"));
            assertTrue(servers(aiAssistant, "mcpServers").containsKey("other"));
            assertEquals("", settings.getMcpPendingCleanupAgent());
            assertEquals("GITHUB_COPILOT", settings.getAiAgent());
        }

        @Test
        @DisplayName("Rapid switch back racing the retry, retry runs first -> Copilot remains")
        void rapidSwitchBack_RetryRunsFirst_LatestChoiceWins() throws Exception {
            retryRacingSwitchBack(true);
        }

        @Test
        @DisplayName("Rapid switch back racing the retry, switch back runs first -> Copilot remains")
        void rapidSwitchBack_SwitchBackRunsFirst_LatestChoiceWins() throws Exception {
            retryRacingSwitchBack(false);
        }
    }

    // ---------------------------------------------------------------- 7. handoff races

    @Nested
    @DisplayName("7. Handoff races: id reservation vs logout, and pending-cleanup ownership")
    class HandoffRaces {

        /** Copilot (saved) and AI Assistant both have a Checkmarx entry, next to unrelated servers. */
        private void bothAgentsInstalled() throws Exception {
            installLegacyCopilotTokenEntry();
            write(aiAssistant, OTHER_AI);
            assertTrue(McpSettingsInjector.installForAiAssistant(GOOD));
        }

        /** Saved Copilot, Token Based, with a pending switch that still has to remove AI Assistant's entry. */
        private GlobalSettingsState pendingSwitchFromAiAssistant() {
            GlobalSettingsState s = new GlobalSettingsState();
            s.setApiKeyEnabled(true);
            s.setAiAgent("GITHUB_COPILOT");
            s.setMcpAuthMode("TOKEN");
            McpPendingCleanup.mark(s, AiAgent.JETBRAINS_AI_ASSISTANT);
            return s;
        }

        private GlobalSettingsSensitiveState credential() {
            GlobalSettingsSensitiveState sensitive = mock(GlobalSettingsSensitiveState.class);
            when(sensitive.getApiKey()).thenReturn(GOOD);
            return sensitive;
        }

        private void assertLogoutRemovedBothEntries() throws Exception {
            assertNull(copilotEntry(), "logout removed the Copilot entry");
            assertNull(aiEntry(), "logout removed the AI Assistant entry");
            assertTrue(servers(copilot, "servers").containsKey("other"));
            assertTrue(servers(aiAssistant, "mcpServers").containsKey("other"));
        }

        @Test
        @DisplayName("Logout lands while startup is capturing a pending handoff -> nothing reserved, both entries removed")
        void logoutAtReservationBoundary_RemovesBothEntries() throws Exception {
            bothAgentsInstalled();
            QueuedExecutor ex = new QueuedExecutor();
            GlobalSettingsState settings = spy(pendingSwitchFromAiAssistant());
            // Logout lands exactly where startup reads the pending cleanup - the point that used to sit
            // between reserving the Copilot install id and reserving the AI Assistant cleanup id
            AtomicBoolean loggedOut = new AtomicBoolean();
            doAnswer(inv -> {
                if (loggedOut.compareAndSet(false, true)) {
                    AiAgent.uninstallFromAllAgentsInBackground(mock(Logger.class), "on logout", ex);
                }
                return inv.callRealMethod();
            }).when(settings).getMcpPendingCleanupAgent();

            long session = AiAgent.currentMcpSession(); // as runActivity captures it first
            CompletableFuture<McpSwitchResult> startup =
                    McpInstallService.startupInstall(session, settings, credential(), ex);

            assertTrue(loggedOut.get(), "the logout was injected");
            assertNull(startup, "work from the ended session reserves nothing");
            ex.runAll();
            assertLogoutRemovedBothEntries();
        }

        @TestFactory
        @DisplayName("Logout right after startup reserved its pending handoff -> both entries removed, in either run order")
        Stream<DynamicTest> logoutAfterReservation_RemovesBothEntries() {
            return Stream.of(true, false).map(handoffRunsFirst -> DynamicTest.dynamicTest(
                    handoffRunsFirst ? "stale handoff runs first" : "logout runs first", () -> {
                        bothAgentsInstalled();
                        QueuedExecutor ex = new QueuedExecutor();
                        GlobalSettingsState settings = pendingSwitchFromAiAssistant();

                        CompletableFuture<McpSwitchResult> startup = McpInstallService.startupInstall(
                                AiAgent.currentMcpSession(), settings, credential(), ex);
                        assertNotNull(startup);
                        AiAgent.uninstallFromAllAgentsInBackground(mock(Logger.class), "on logout", ex);

                        if (handoffRunsFirst) {
                            ex.runAll();
                        } else {
                            ex.runNewest();
                            ex.runAll();
                        }

                        assertTrue(startup.get().isSuperseded(), "the stale handoff writes and removes nothing");
                        assertLogoutRemovedBothEntries();
                    }));
        }

        @Test
        @DisplayName("Earlier handoff resumes after a newer switch failed -> newer marker survives, retry finishes it")
        void earlierHandoffResumingLate_KeepsTheNewerMarker() throws Exception {
            installLegacyCopilotTokenEntry();
            write(aiAssistant, OTHER_AI);
            GlobalSettingsState settings = new GlobalSettingsState();
            settings.setMcpAuthMode("TOKEN");

            // 1. Copilot -> AI Assistant: its file writes finish, then it pauses before clearing its marker
            settings.setAiAgent("JETBRAINS_AI_ASSISTANT");
            McpPendingCleanup.Marker toAiAssistant = McpPendingCleanup.mark(settings, AiAgent.GITHUB_COPILOT);
            McpHandoff earlier = McpHandoff.withPendingCleanup(
                    AiAgent.JETBRAINS_AI_ASSISTANT.newInstallRequest(GOOD, McpAuthMode.TOKEN), toAiAssistant);
            McpSwitchResult earlierResult = earlier.run();
            assertTrue(earlierResult.isComplete());
            assertNotNull(aiEntry());
            assertNull(copilotEntry());

            // 2. The user switches back to Copilot, and writing Copilot's entry fails
            settings.setAiAgent("GITHUB_COPILOT");
            McpPendingCleanup.Marker backToCopilot = McpPendingCleanup.mark(settings, AiAgent.JETBRAINS_AI_ASSISTANT);
            write(copilot, "{\"servers\": \"not an object\"}");
            McpHandoff back = McpHandoff.withPendingCleanup(
                    AiAgent.GITHUB_COPILOT.newInstallRequest(GOOD, McpAuthMode.TOKEN), backToCopilot);
            assertTrue(McpInstallService.finishHandoff(settings, back, back.run()).isInstallFailed());
            assertNotNull(aiEntry(), "the AI Assistant entry is kept while Copilot can't be written");

            // 3. The earlier handoff resumes and tries to clear its marker
            McpInstallService.finishHandoff(settings, earlier, earlierResult);
            assertEquals("JETBRAINS_AI_ASSISTANT", settings.getMcpPendingCleanupAgent(), "the newer marker survives");
            assertEquals(backToCopilot.getId(), settings.getMcpPendingCleanupId());

            // 4. The user fixes Copilot's config and retries: the handoff finishes and removes AI Assistant's entry
            write(copilot, OTHER_COPILOT);
            QueuedExecutor ex = new QueuedExecutor();
            McpHandoff retry = McpInstallService.newHandoff(
                    AiAgent.GITHUB_COPILOT.newInstallRequest(GOOD, McpAuthMode.TOKEN), settings);
            assertEquals(AiAgent.JETBRAINS_AI_ASSISTANT, retry.getPrevious());
            CompletableFuture<McpSwitchResult> retried = McpInstallService.runHandoffAsync(retry, settings, ex);
            ex.runAll();

            assertTrue(retried.get().isComplete());
            assertNotNull(copilotEntry(), "the saved agent (Copilot) has its entry");
            assertNull(aiEntry(), "the previous AI Assistant entry is removed");
            assertTrue(servers(copilot, "servers").containsKey("other"));
            assertTrue(servers(aiAssistant, "mcpServers").containsKey("other"));
            assertEquals("", settings.getMcpPendingCleanupAgent());
            assertEquals("", settings.getMcpPendingCleanupId());
        }

        @Test
        @DisplayName("Switch to AI Assistant lands after startup read Copilot as destination -> stale startup reserves nothing")
        void switchAfterStartupReadDestination_StaleStartupCannotSupersedeCleanup() throws Exception {
            installLegacyCopilotTokenEntry(); // Copilot is configured and saved
            write(aiAssistant, OTHER_AI);
            QueuedExecutor ex = new QueuedExecutor();
            GlobalSettingsState real = new GlobalSettingsState();
            real.setApiKeyEnabled(true);
            real.setAiAgent("GITHUB_COPILOT");
            real.setMcpAuthMode("TOKEN");
            GlobalSettingsState settings = spy(real);

            // Startup reads Copilot as its destination; right then the user's switch to AI Assistant is
            // applied (agent + marker saved, the switch's install and Copilot cleanup reserved); then
            // startup resumes with what it read
            AtomicReference<McpHandoff> applied = new AtomicReference<>();
            AtomicReference<McpPendingCleanup.Marker> appliedMarker = new AtomicReference<>();
            doAnswer(inv -> {
                Object destination = inv.callRealMethod();
                if (applied.get() == null && "GITHUB_COPILOT".equals(destination)) {
                    McpPendingCleanup.Marker marker = McpPendingCleanup.markSwitch(
                            settings, AiAgent.JETBRAINS_AI_ASSISTANT, AiAgent.GITHUB_COPILOT);
                    appliedMarker.set(marker);
                    applied.set(McpHandoff.withPendingCleanup(
                            AiAgent.JETBRAINS_AI_ASSISTANT.newInstallRequest(GOOD, McpAuthMode.TOKEN), marker));
                }
                return destination;
            }).when(settings).getAiAgent();

            CompletableFuture<McpSwitchResult> startup = McpInstallService.startupInstall(
                    AiAgent.currentMcpSession(), settings, credential(), ex);

            McpHandoff switchHandoff = applied.get();
            assertNotNull(switchHandoff, "the switch was applied while startup was capturing");
            assertNull(startup, "stale startup work reserves nothing");
            // It left the request ids and the switch's marker alone
            assertTrue(switchHandoff.getInstall().isLatest(), "the switch's AI Assistant install is still the latest");
            assertTrue(AiAgent.GITHUB_COPILOT.isLatestMcpRequest(switchHandoff.getCleanupId()),
                    "the switch's Copilot cleanup is still the latest Copilot request");
            assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent());
            assertEquals(appliedMarker.get().getId(), settings.getMcpPendingCleanupId());

            CompletableFuture<McpSwitchResult> switched = McpInstallService.runHandoffAsync(switchHandoff, settings, ex);
            ex.runAll();

            assertTrue(switched.get().isComplete());
            assertNotNull(aiEntry(), "only JetBrains AI Assistant keeps a Checkmarx entry");
            assertNull(copilotEntry(), "the switch's cleanup removed Copilot's entry");
            assertTrue(servers(copilot, "servers").containsKey("other"));
            assertTrue(servers(aiAssistant, "mcpServers").containsKey("other"));
            assertEquals("", settings.getMcpPendingCleanupAgent());
            assertEquals("JETBRAINS_AI_ASSISTANT", settings.getAiAgent());
        }

        @Test
        @DisplayName("A handoff that owns no marker never clears one")
        void handoffWithoutMarker_NeverClears() {
            GlobalSettingsState settings = new GlobalSettingsState();
            McpPendingCleanup.Marker marker = McpPendingCleanup.mark(settings, AiAgent.GITHUB_COPILOT);
            assertFalse(McpPendingCleanup.clearIfOwned(settings, null));
            assertEquals(marker.getId(), settings.getMcpPendingCleanupId());
            assertTrue(McpPendingCleanup.clearIfOwned(settings, marker));
            assertEquals("", settings.getMcpPendingCleanupAgent());
        }
    }

    // ---------------------------------------------------------------- 8. VS Code logout

    private static GlobalSettingsState savedSettings(String agent, String mode) {
        GlobalSettingsState s = new GlobalSettingsState();
        s.setApiKeyEnabled(true);
        s.setAiAgent(agent);
        s.setMcpAuthMode(mode);
        return s;
    }

    /** Logout as the settings pages run it; {@code settings} is unused by the cleanup, kept for readability. */
    private static CompletableFuture<Void> logout(GlobalSettingsState settings, Executor ex) {
        return AiAgent.logoutFromAllAgentsInBackground(mock(Logger.class), "on logout", ex);
    }

    /** Copilot has the predefined OAuth entry and AI Assistant a Token Based one, next to unrelated servers. */
    private void copilotOAuthAndAiAssistantTokenInstalled() throws Exception {
        write(copilot, OTHER_COPILOT);
        assertTrue(McpSettingsInjector.installForCopilotOAuth(GOOD));
        write(aiAssistant, OTHER_AI);
        assertTrue(McpSettingsInjector.installForAiAssistant(GOOD));
    }

    private void assertNoTokenAnywhere() throws Exception {
        assertFalse(Files.readString(copilot).contains(GOOD), "no credential left in Copilot's config");
        if (Files.exists(aiAssistant)) {
            assertFalse(Files.readString(aiAssistant).contains(GOOD), "no credential left in AI Assistant's config");
        }
        assertTrue(servers(copilot, "servers").containsKey("other"));
    }

    @Nested
    @DisplayName("8. Logout keeps OAuth entries and removes Token Based ones (decided from the installed entry)")
    class VsCodeLogout {

        @Test
        @DisplayName("Installed OAuth entry is kept byte for byte, even with Token Based selected; AI Assistant's token entry is removed")
        void oauthEntryKept_TokenEntryRemoved() throws Exception {
            copilotOAuthAndAiAssistantTokenInstalled();
            byte[] copilotBefore = Files.readAllBytes(copilot);
            QueuedExecutor ex = new QueuedExecutor();

            // The installed entry decides, not the selected (possibly unapplied) mode
            logout(savedSettings("GITHUB_COPILOT", "TOKEN"), ex);
            ex.runAll();

            assertArrayEquals(copilotBefore, Files.readAllBytes(copilot), "the OAuth entry and other servers are untouched");
            assertEquals(Map.of("clientId", "cx-mcp-client"), copilotEntry().get("oauth"));
            assertNull(aiEntry(), "AI Assistant only has Token Based entries, so it is removed");
            assertTrue(servers(aiAssistant, "mcpServers").containsKey("other"));
            assertNoTokenAnywhere();
        }

        @TestFactory
        @DisplayName("Any Copilot entry that carries or may carry an Authorization header is removed")
        Stream<DynamicTest> tokenShapes_Removed() {
            Map<String, String> shapes = Map.of(
                    "requestInit.headers Authorization", "{\"url\":\"https://x/mcp\",\"requestInit\":{\"headers\":{\"Authorization\":\"T\"}}}",
                    "flat headers Authorization", "{\"url\":\"https://x/mcp\",\"headers\":{\"Authorization\":\"T\"}}",
                    "lower-case authorization", "{\"url\":\"https://x/mcp\",\"headers\":{\"authorization\":\"T\"}}",
                    "blank Authorization value", "{\"url\":\"https://x/mcp\",\"requestInit\":{\"headers\":{\"Authorization\":\"\"}}}",
                    "headers not an object", "{\"url\":\"https://x/mcp\",\"headers\":\"Authorization: T\"}",
                    "no URL", "{\"headers\":{}}");
            return shapes.entrySet().stream().map(shape -> DynamicTest.dynamicTest(shape.getKey(), () -> {
                write(copilot, "{\"servers\":{\"other\":{\"url\":\"https://example.com/mcp\"},\"" + KEY + "\":"
                        + shape.getValue() + "}}");
                QueuedExecutor ex = new QueuedExecutor();
                logout(savedSettings("GITHUB_COPILOT", "OAUTH"), ex);
                ex.runAll();
                assertNull(copilotEntry(), shape.getKey() + " is removed");
                assertTrue(servers(copilot, "servers").containsKey("other"));
            }));
        }

        @Test
        @DisplayName("URL-only entry with only a cx-origin header holds no credential, so it is kept")
        void urlOnlyEntryWithOriginHeader_Kept() throws Exception {
            write(copilot, "{\"servers\":{\"" + KEY + "\":{\"url\":\"https://x/mcp\",\"headers\":{\"cx-origin\":\"JetBrains\"}}}}");
            QueuedExecutor ex = new QueuedExecutor();
            logout(savedSettings("GITHUB_COPILOT", "TOKEN"), ex);
            ex.runAll();
            assertNotNull(copilotEntry());
        }

        @Test
        @DisplayName("OAuth was saved but its install failed, leaving the token entry -> token entry removed")
        void failedOAuthInstall_LeavesToken_Removed() throws Exception {
            installLegacyCopilotTokenEntry();
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
            QueuedExecutor ex = new QueuedExecutor();
            CompletableFuture<McpWriteOutcome> failed = McpInstallService.installAsync(
                    AiAgent.GITHUB_COPILOT.newInstallRequest(token("not a url"), McpAuthMode.OAUTH), ex);
            ex.runAll();
            assertThrows(ExecutionException.class, failed::get, "the OAuth install failed");
            assertTrue(copilotEntry().containsKey("requestInit"), "the token entry is still there");

            logout(settings, ex);
            ex.runAll();
            assertNull(copilotEntry());
            assertNoTokenAnywhere();
        }

        @Test
        @DisplayName("Unreadable Copilot config is left unchanged, and AI Assistant is still cleaned up")
        void unreadableConfig_LeftUnchanged() throws Exception {
            write(copilot, "{not json");
            write(aiAssistant, OTHER_AI);
            assertTrue(McpSettingsInjector.installForAiAssistant(GOOD));
            QueuedExecutor ex = new QueuedExecutor();
            logout(savedSettings("GITHUB_COPILOT", "OAUTH"), ex);
            ex.runAll();
            assertEquals("{not json", Files.readString(copilot));
            assertNull(aiEntry());
        }

        @TestFactory
        @DisplayName("A token install scheduled before logout can't recreate a token entry, in either run order")
        Stream<DynamicTest> staleTokenInstall_CannotRecreateTokenEntry() {
            return Stream.of(true, false).map(logoutFirst -> DynamicTest.dynamicTest(
                    logoutFirst ? "logout runs first" : "stale install runs first", () -> {
                        copilotOAuthAndAiAssistantTokenInstalled();
                        QueuedExecutor ex = new QueuedExecutor();
                        // e.g. Apply switched Copilot to Token Based, then the user logged out
                        CompletableFuture<McpWriteOutcome> stale = McpInstallService.installAsync(
                                AiAgent.GITHUB_COPILOT.newInstallRequest(GOOD, McpAuthMode.TOKEN), ex);
                        CompletableFuture<McpWriteOutcome> staleAi = McpInstallService.installAsync(
                                AiAgent.JETBRAINS_AI_ASSISTANT.newInstallRequest(GOOD, McpAuthMode.TOKEN), ex);
                        logout(savedSettings("GITHUB_COPILOT", "TOKEN"), ex);

                        if (logoutFirst) {
                            ex.runNewest();
                        }
                        ex.runAll();

                        assertEquals(McpWriteOutcome.SUPERSEDED, stale.get());
                        assertEquals(McpWriteOutcome.SUPERSEDED, staleAi.get());
                        assertEquals(Map.of("clientId", "cx-mcp-client"), copilotEntry().get("oauth"),
                                "the installed OAuth entry is kept and never becomes Token Based");
                        assertNull(aiEntry());
                        assertNoTokenAnywhere();
                    }));
        }

        @TestFactory
        @DisplayName("Logout during a pending switch away from Copilot keeps its OAuth entry; the next successful handoff removes it")
        Stream<DynamicTest> logoutDuringPendingSwitch_KeepsOAuth_UntilHandoffSucceeds() {
            return Stream.of(true, false).map(handoffFirst -> DynamicTest.dynamicTest(
                    handoffFirst ? "switch handoff runs first" : "logout runs first", () -> {
                        write(copilot, OTHER_COPILOT);
                        assertTrue(McpSettingsInjector.installForCopilotOAuth(GOOD));
                        byte[] oauthEntry = Files.readAllBytes(copilot);
                        write(aiAssistant, OTHER_AI);
                        QueuedExecutor ex = new QueuedExecutor();
                        GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");

                        // Apply: Copilot -> AI Assistant (saved and reserved in one step)
                        McpHandoff handoff = McpSettingsSave.saveApplied(settings, AiAgent.GITHUB_COPILOT,
                                AiAgent.JETBRAINS_AI_ASSISTANT, McpAuthMode.OAUTH, GOOD, false);
                        CompletableFuture<McpSwitchResult> switched =
                                McpInstallService.runHandoffAsync(handoff, settings, ex);
                        logout(settings, ex);

                        if (!handoffFirst) {
                            ex.runNewest();
                        }
                        ex.runAll();

                        assertTrue(switched.get().isSuperseded(), "the stale switch writes nothing");
                        assertArrayEquals(oauthEntry, Files.readAllBytes(copilot),
                                "Copilot's OAuth entry (and the other server) is kept while the switch is unfinished");
                        assertNull(aiEntry(), "no token entry is recreated for AI Assistant");
                        assertTrue(servers(aiAssistant, "mcpServers").containsKey("other"));
                        assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent(),
                                "the marker stays for the next handoff");
                        assertEquals("OAUTH", settings.getMcpAuthMode(), "saved preferences are kept");

                        // Next sign-in: AI Assistant is installed first, then Copilot's OAuth entry is removed
                        McpHandoff signIn = McpInstallService.newConfiguredHandoff(
                                GOOD, settings, AiAgent.beginMcpSession());
                        assertNotNull(signIn);
                        CompletableFuture<McpSwitchResult> finished = McpInstallService.runHandoffAsync(signIn, settings, ex);
                        ex.runAll();
                        assertTrue(finished.get().isComplete());
                        assertNotNull(aiEntry());
                        assertNull(copilotEntry());
                        assertTrue(servers(copilot, "servers").containsKey("other"));
                        assertEquals("", settings.getMcpPendingCleanupAgent());
                    }));
        }

        @Test
        @DisplayName("Replacement install failed, then logout -> OAuth entry kept; it goes only once a retry succeeds")
        void failedReplacementThenLogout_KeepsOAuthUntilRetrySucceeds() throws Exception {
            write(copilot, OTHER_COPILOT);
            assertTrue(McpSettingsInjector.installForCopilotOAuth(GOOD));
            byte[] oauthEntry = Files.readAllBytes(copilot);
            write(aiAssistant, "{\"mcpServers\": [1, 2]}"); // AI Assistant's config can't be written
            QueuedExecutor ex = new QueuedExecutor();
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");

            McpHandoff handoff = McpSettingsSave.saveApplied(settings, AiAgent.GITHUB_COPILOT,
                    AiAgent.JETBRAINS_AI_ASSISTANT, McpAuthMode.OAUTH, GOOD, false);
            CompletableFuture<McpSwitchResult> switched = McpInstallService.runHandoffAsync(handoff, settings, ex);
            ex.runAll();
            assertTrue(switched.get().isInstallFailed());
            assertArrayEquals(oauthEntry, Files.readAllBytes(copilot), "the working entry is kept");

            logout(settings, ex);
            ex.runAll();
            assertArrayEquals(oauthEntry, Files.readAllBytes(copilot), "logout keeps the OAuth entry too");
            assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent());

            // Fixed and retried on the next sign-in: the replacement is written, then the OAuth entry removed
            write(aiAssistant, OTHER_AI);
            McpHandoff signIn = McpInstallService.newConfiguredHandoff(GOOD, settings, AiAgent.beginMcpSession());
            CompletableFuture<McpSwitchResult> finished = McpInstallService.runHandoffAsync(signIn, settings, ex);
            ex.runAll();
            assertTrue(finished.get().isComplete());
            assertNotNull(aiEntry());
            assertNull(copilotEntry());
            assertTrue(servers(copilot, "servers").containsKey("other"));
            assertEquals("", settings.getMcpPendingCleanupAgent());
        }

        @Test
        @DisplayName("A marker naming the saved agent doesn't make logout remove that agent's OAuth entry")
        void markerForSavedAgent_OAuthEntryKept() throws Exception {
            copilotOAuthAndAiAssistantTokenInstalled();
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
            McpPendingCleanup.mark(settings, AiAgent.GITHUB_COPILOT);
            QueuedExecutor ex = new QueuedExecutor();
            logout(settings, ex);
            ex.runAll();
            assertNotNull(copilotEntry());
            assertNull(aiEntry());
        }
    }

    // ---------------------------------------------------------------- 9. signed-out settings

    @Nested
    @DisplayName("10. Signed-in Apply saves and reserves in one step")
    class ApplySave {

        @Test
        @DisplayName("Agent switch: agent, mode, marker and both ids saved together; cleanup only after the replacement")
        void switch_SavesAndReservesTogether() throws Exception {
            copilotOAuthAndAiAssistantTokenInstalled();
            write(aiAssistant, OTHER_AI);
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
            McpHandoff handoff = McpSettingsSave.saveApplied(settings, AiAgent.GITHUB_COPILOT,
                    AiAgent.JETBRAINS_AI_ASSISTANT, McpAuthMode.TOKEN, GOOD, false);

            assertNotNull(handoff);
            assertEquals("JETBRAINS_AI_ASSISTANT", settings.getAiAgent());
            assertEquals("TOKEN", settings.getMcpAuthMode());
            assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent());
            assertEquals(handoff.getMarker().getId(), settings.getMcpPendingCleanupId(), "the handoff owns the marker");
            assertTrue(handoff.getInstall().isLatest());
            assertTrue(AiAgent.GITHUB_COPILOT.isLatestMcpRequest(handoff.getCleanupId()));

            QueuedExecutor ex = new QueuedExecutor();
            CompletableFuture<McpSwitchResult> f = McpInstallService.runHandoffAsync(handoff, settings, ex);
            ex.runAll();
            assertTrue(f.get().isComplete());
            assertNotNull(aiEntry());
            assertNull(copilotEntry());
            assertEquals("", settings.getMcpPendingCleanupAgent());
        }

        @Test
        @DisplayName("Switch without a credential keeps the working entry until a replacement is available")
        void switch_NoCredential_DefersCleanup() throws Exception {
            copilotOAuthAndAiAssistantTokenInstalled();
            byte[] workingConfig = Files.readAllBytes(copilot);
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
            assertNull(McpSettingsSave.saveApplied(settings, AiAgent.GITHUB_COPILOT,
                    AiAgent.JETBRAINS_AI_ASSISTANT, McpAuthMode.OAUTH, null, false));
            assertArrayEquals(workingConfig, Files.readAllBytes(copilot));
            assertEquals("JETBRAINS_AI_ASSISTANT", settings.getAiAgent());
            assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent());

            McpHandoff retry = McpSettingsSave.saveApplied(settings, AiAgent.JETBRAINS_AI_ASSISTANT,
                    AiAgent.JETBRAINS_AI_ASSISTANT, McpAuthMode.OAUTH, GOOD, false);
            assertNotNull(retry);
            assertTrue(McpInstallService.runHandoffAsync(retry, settings, Runnable::run).get().isComplete());
            assertNull(copilotEntry());
            assertNotNull(aiEntry());
            assertTrue(servers(copilot, "servers").containsKey("other"));
        }

        @Test
        @DisplayName("Same agent: reinstall reserved for a mode change or a pending switch, otherwise nothing")
        void sameAgent_ReservesOnlyWhenNeeded() {
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
            assertNull(McpSettingsSave.saveApplied(settings, AiAgent.GITHUB_COPILOT, AiAgent.GITHUB_COPILOT,
                    McpAuthMode.OAUTH, GOOD, false), "nothing changed");
            McpHandoff modeChange = McpSettingsSave.saveApplied(settings, AiAgent.GITHUB_COPILOT, AiAgent.GITHUB_COPILOT,
                    McpAuthMode.TOKEN, GOOD, true);
            assertNotNull(modeChange);
            assertEquals(McpAuthMode.TOKEN, modeChange.getInstall().getAuthMode());
            assertEquals("TOKEN", settings.getMcpAuthMode());

            McpPendingCleanup.mark(settings, AiAgent.JETBRAINS_AI_ASSISTANT);
            McpHandoff retry = McpSettingsSave.saveApplied(settings, AiAgent.GITHUB_COPILOT, AiAgent.GITHUB_COPILOT,
                    McpAuthMode.TOKEN, GOOD, false);
            assertNotNull(retry, "a pending switch is finished by Apply");
            assertEquals(AiAgent.JETBRAINS_AI_ASSISTANT, retry.getPrevious());
        }

        @Test
        @DisplayName("A signed-in Apply replaces a choice saved before sign-in, so later startups don't skip MCP")
        void signedInApply_ClearsChoiceSavedBeforeSignIn() {
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
            settings.setAiAgentChosenBeforeLogin(true);

            McpSettingsSave.saveApplied(settings, AiAgent.GITHUB_COPILOT, AiAgent.GITHUB_COPILOT,
                    McpAuthMode.OAUTH, GOOD, false);

            assertFalse(settings.isAiAgentChosenBeforeLogin());
        }

        @Test
        @DisplayName("Whole-settings Apply keeps MCP fields a handoff changed after the copy was taken")
        void wholeStateApply_KeepsMcpFieldsChangedSinceTheCopy() {
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
            McpPendingCleanup.Marker marker = McpPendingCleanup.mark(settings, AiAgent.JETBRAINS_AI_ASSISTANT);
            GlobalSettingsState copy = new GlobalSettingsState();
            copy.loadState(settings); // what a settings page copies before Apply
            copy.setAdditionalParameters("--debug");

            McpPendingCleanup.clearIfOwned(settings, marker); // a handoff finishes in between
            McpSettingsSave.applyWholeState(settings, copy);

            assertEquals("", settings.getMcpPendingCleanupAgent(), "the finished cleanup is not brought back");
            assertEquals("OAUTH", settings.getMcpAuthMode());
            assertEquals("--debug", settings.getAdditionalParameters(), "the page's own fields are applied");
        }

        @Test
        @DisplayName("Sign-in setup built in the background writes nothing once its session has ended")
        void configuredHandoffAsync_EndedSession_WritesNothing() throws Exception {
            write(copilot, OTHER_COPILOT);
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
            long ended = AiAgent.beginMcpSession();
            AiAgent.beginMcpSession(); // a logout or newer sign-in

            assertNull(McpInstallService.configuredHandoffAsync(GOOD, settings, ended, Runnable::run).get());
            assertEquals(Set.of("other"), servers(copilot, "servers").keySet());

            McpSwitchResult current = McpInstallService.configuredHandoffAsync(GOOD, settings,
                    AiAgent.currentMcpSession(), Runnable::run).get();
            assertTrue(current.isComplete());
            assertEquals(Set.of(KEY, "other"), servers(copilot, "servers").keySet());
        }

        @Test
        @DisplayName("Install MCP clicked while the sign-in setup is still queued wins; the older setup writes nothing")
        void configuredHandoffAsync_NewerManualInstall_Wins() throws Exception {
            write(copilot, OTHER_COPILOT);
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
            QueuedExecutor ex = new QueuedExecutor();
            CompletableFuture<McpSwitchResult> signIn = McpInstallService.configuredHandoffAsync(
                    GOOD, settings, AiAgent.currentMcpSession(), ex);

            // The user then picks Token Based and clicks Install MCP, before the queued setup runs
            McpInstallRequest manual = AiAgent.GITHUB_COPILOT.newInstallRequest(GOOD, McpAuthMode.TOKEN);
            ex.runAll();

            assertNull(signIn.get(), "the sign-in setup took no newer place in the order");
            assertTrue(manual.isLatest());
            assertEquals(McpWriteOutcome.CHANGED, AiAgent.GITHUB_COPILOT.install(manual));
            assertTrue(copilotEntry().containsKey("requestInit"), "the user's Token Based entry");
            assertEquals("OAUTH", settings.getMcpAuthMode(), "and settings are left as they were");
        }

        @Test
        @DisplayName("Startup skips a missing assistant and keeps a pending switch, so the working entry stays")
        void startup_MissingAssistant_KeepsWorkingEntryAndPendingSwitch() throws Exception {
            copilotOAuthAndAiAssistantTokenInstalled();
            byte[] copilotBefore = Files.readAllBytes(copilot);
            byte[] aiBefore = Files.readAllBytes(aiAssistant);
            // Switched to AI Assistant before sign-in; the first sign-in skipped setup since it is missing
            GlobalSettingsState settings = savedSettings("JETBRAINS_AI_ASSISTANT", "OAUTH");
            McpPendingCleanup.mark(settings, AiAgent.GITHUB_COPILOT);
            settings.setAiAgentChosenBeforeLogin(false); // cleared by that sign-in
            GlobalSettingsSensitiveState sensitive = mock(GlobalSettingsSensitiveState.class);
            when(sensitive.getApiKey()).thenReturn(GOOD);

            try (MockedStatic<com.checkmarx.intellij.devassist.aiagents.aiassistant.AiAssistantIntegration> ai =
                         mockStatic(com.checkmarx.intellij.devassist.aiagents.aiassistant.AiAssistantIntegration.class,
                                 CALLS_REAL_METHODS)) {
                ai.when(() -> com.checkmarx.intellij.devassist.aiagents.aiassistant.AiAssistantIntegration
                        .isAiAssistantAvailable(any())).thenReturn(false);
                assertNull(McpInstallService.startupInstall(AiAgent.currentMcpSession(), settings, sensitive, Runnable::run));
            }

            assertArrayEquals(copilotBefore, Files.readAllBytes(copilot), "Copilot's working entry is kept");
            assertArrayEquals(aiBefore, Files.readAllBytes(aiAssistant), "nothing written for the missing assistant");
            assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent(), "finished once the assistant is installed");
        }
    }

    @Nested
    @DisplayName("9. Saving while signed out never touches MCP config; the first sign-in uses what was saved")
    class SignedOut {

        @TestFactory
        @DisplayName("Signed-out agent switch saves agent and marker only, in both directions")
        Stream<DynamicTest> signedOutSwitch_LeavesConfigUntouched() {
            return Stream.of(AiAgent.GITHUB_COPILOT, AiAgent.JETBRAINS_AI_ASSISTANT).map(from -> DynamicTest.dynamicTest(
                    "from " + from.getAgentName(), () -> {
                        copilotOAuthAndAiAssistantTokenInstalled();
                        byte[] copilotBefore = Files.readAllBytes(copilot);
                        byte[] aiBefore = Files.readAllBytes(aiAssistant);
                        AiAgent to = from == AiAgent.GITHUB_COPILOT ? AiAgent.JETBRAINS_AI_ASSISTANT : AiAgent.GITHUB_COPILOT;
                        GlobalSettingsState settings = savedSettings(from.name(), "OAUTH");

                        McpSettingsSave.saveSignedOut(settings, from, to, McpAuthMode.TOKEN);
                        assertEquals(to.name(), settings.getAiAgent());
                        assertEquals("TOKEN", settings.getMcpAuthMode());
                        assertTrue(settings.isAiAgentChosenBeforeLogin(), "the first login keeps this choice");
                        assertEquals(from.name(), settings.getMcpPendingCleanupAgent());
                        // ...and back again: the agent being left may have an entry too, so it is now the one to clean up
                        McpSettingsSave.saveSignedOut(settings, to, from, McpAuthMode.OAUTH);
                        assertEquals(from.name(), settings.getAiAgent());
                        assertEquals(to.name(), settings.getMcpPendingCleanupAgent());

                        assertArrayEquals(copilotBefore, Files.readAllBytes(copilot));
                        assertArrayEquals(aiBefore, Files.readAllBytes(aiAssistant));
                    }));
        }

        @TestFactory
        @DisplayName("First install after sign-in uses the assistant and mode saved while signed out")
        Stream<DynamicTest> firstSignIn_UsesSavedChoice() {
            return Stream.of("GITHUB_COPILOT/OAUTH", "GITHUB_COPILOT/TOKEN", "JETBRAINS_AI_ASSISTANT/OAUTH")
                    .map(choice -> DynamicTest.dynamicTest(choice, () -> {
                        String agent = choice.split("/")[0];
                        String mode = choice.split("/")[1];
                        write(copilot, OTHER_COPILOT);
                        write(aiAssistant, OTHER_AI);
                        GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
                        settings.setAuthenticated(false);
                        if (!agent.equals("GITHUB_COPILOT")) {
                            McpPendingCleanup.saveSignedOutSwitch(settings, AiAgent.valueOf(agent), AiAgent.GITHUB_COPILOT);
                        }
                        settings.setMcpAuthMode(mode);

                        QueuedExecutor ex = new QueuedExecutor();
                        McpHandoff signIn = McpInstallService.newConfiguredHandoff(GOOD, settings, AiAgent.beginMcpSession());
                        assertNotNull(signIn);
                        assertEquals(AiAgent.valueOf(agent), signIn.getInstall().getAgent());
                        CompletableFuture<McpSwitchResult> f = McpInstallService.runHandoffAsync(signIn, settings, ex);
                        ex.runAll();
                        assertTrue(f.get().isComplete());

                        if (agent.equals("GITHUB_COPILOT")) {
                            assertNull(aiEntry());
                            if (mode.equals("OAUTH")) {
                                assertEquals(Map.of("clientId", "cx-mcp-client"), copilotEntry().get("oauth"));
                                assertEquals("http", copilotEntry().get("type"));
                                assertEquals("https://ast.checkmarx.net/api/security-mcp/mcp/acme", copilotEntry().get("url"));
                                assertFalse(Files.readString(copilot).contains(GOOD));
                            } else {
                                assertTrue(copilotEntry().containsKey("requestInit"));
                            }
                        } else {
                            assertNotNull(aiEntry(), "AI Assistant gets its Token Based entry");
                            assertNull(copilotEntry());
                            assertEquals("", settings.getMcpPendingCleanupAgent());
                        }
                        assertTrue(servers(copilot, "servers").containsKey("other"));
                        assertTrue(servers(aiAssistant, "mcpServers").containsKey("other"));
                    }));
        }

        /**
         * AI Assistant awaits cleanup after a signed-in switch to Copilot whose cleanup failed, so both
         * have entries. Switching back to AI Assistant while signed out must not orphan Copilot's entry.
         */
        private GlobalSettingsState switchBackToPendingAgentWhileSignedOut() throws Exception {
            copilotOAuthAndAiAssistantTokenInstalled();
            GlobalSettingsState settings = savedSettings("GITHUB_COPILOT", "OAUTH");
            settings.setAuthenticated(false);
            McpPendingCleanup.mark(settings, AiAgent.JETBRAINS_AI_ASSISTANT);
            byte[] copilotBefore = Files.readAllBytes(copilot);
            byte[] aiBefore = Files.readAllBytes(aiAssistant);

            McpSettingsSave.saveSignedOut(settings, AiAgent.GITHUB_COPILOT, AiAgent.JETBRAINS_AI_ASSISTANT, McpAuthMode.OAUTH);

            assertEquals("JETBRAINS_AI_ASSISTANT", settings.getAiAgent());
            assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent(), "the agent being left is cleaned up later");
            assertArrayEquals(copilotBefore, Files.readAllBytes(copilot), "signed-out Apply writes no config");
            assertArrayEquals(aiBefore, Files.readAllBytes(aiAssistant), "signed-out Apply writes no config");
            return settings;
        }

        private McpSwitchResult signIn(GlobalSettingsState settings) throws Exception {
            McpHandoff signIn = McpInstallService.newConfiguredHandoff(GOOD, settings, AiAgent.beginMcpSession());
            assertNotNull(signIn);
            assertEquals(AiAgent.JETBRAINS_AI_ASSISTANT, signIn.getInstall().getAgent());
            QueuedExecutor ex = new QueuedExecutor();
            CompletableFuture<McpSwitchResult> f = McpInstallService.runHandoffAsync(signIn, settings, ex);
            ex.runAll();
            return f.get();
        }

        @Test
        @DisplayName("Switching back to the agent awaiting cleanup: the entry left behind is removed after the next sign-in installs")
        void signedOutSwitchBackToPendingAgent_RemovesTheLeftEntryAfterSignIn() throws Exception {
            GlobalSettingsState settings = switchBackToPendingAgentWhileSignedOut();

            assertTrue(signIn(settings).isComplete());

            assertNotNull(aiEntry(), "the selected assistant is installed");
            assertNull(copilotEntry(), "the entry of the assistant left while signed out is removed");
            assertEquals("", settings.getMcpPendingCleanupAgent());
            assertTrue(servers(copilot, "servers").containsKey("other"));
        }

        @Test
        @DisplayName("Switching back to the agent awaiting cleanup: a failed install keeps the entry left behind and the cleanup")
        void signedOutSwitchBackToPendingAgent_FailedInstallKeepsTheLeftEntry() throws Exception {
            GlobalSettingsState settings = switchBackToPendingAgentWhileSignedOut();
            byte[] copilotBefore = Files.readAllBytes(copilot);
            write(aiAssistant, "{not json");

            assertFalse(signIn(settings).isComplete());

            assertArrayEquals(copilotBefore, Files.readAllBytes(copilot), "the only working entry is kept");
            assertEquals("{not json", Files.readString(aiAssistant));
            assertEquals("GITHUB_COPILOT", settings.getMcpPendingCleanupAgent(), "retried on the next install");
        }
    }

    // ---------------------------------------------------------------- 11. standalone Developer Assist server name

    @Nested
    @DisplayName("11. Standalone Developer Assist uses its own server name from startup, before the tool window exists")
    class StandaloneServerName {

        private static final String DEVASSIST = McpSettingsInjector.DEVASSIST_SERVER_KEY;
        private static final String CHECKMARX_ENTRY =
                "{\"url\":\"https://ast.checkmarx.net/api/security-mcp/mcp\",\"requestInit\":{\"headers\":{\"Authorization\":\"checkmarx-plugin-token\"}}}";
        private MockedStatic<com.intellij.ide.plugins.PluginManager> pluginManager;

        @BeforeEach
        void ownedByStandaloneDevAssist() {
            com.intellij.openapi.extensions.PluginDescriptor owner = mock(com.intellij.openapi.extensions.PluginDescriptor.class);
            when(owner.getPluginId()).thenReturn(
                    com.intellij.openapi.extensions.PluginId.getId(McpSettingsInjector.DEVASSIST_PLUGIN_ID));
            pluginManager = mockStatic(com.intellij.ide.plugins.PluginManager.class);
            pluginManager.when(() -> com.intellij.ide.plugins.PluginManager.getPluginByClass(any())).thenReturn(owner);
            utils.when(Utils::getPluginDisplayName).thenReturn(null); // tool window not initialized yet
        }

        @AfterEach
        void closePluginManager() {
            pluginManager.close();
        }

        private GlobalSettingsState noSavedMode() {
            GlobalSettingsState s = new GlobalSettingsState();
            s.setApiKeyEnabled(true);
            s.setAiAgent("GITHUB_COPILOT");
            return s;
        }

        private GlobalSettingsSensitiveState credential() {
            GlobalSettingsSensitiveState sensitive = mock(GlobalSettingsSensitiveState.class);
            when(sensitive.getApiKey()).thenReturn(GOOD);
            return sensitive;
        }

        @Test
        @DisplayName("Startup with an existing Developer Assist Token Based entry saves Token Based and keeps one entry")
        void startup_ExistingTokenEntry_SavesTokenAndKeepsOneEntry() throws Exception {
            write(copilot, "{\"servers\":{\"" + DEVASSIST + "\":{\"url\":\"https://ast.checkmarx.net/api/security-mcp/mcp\","
                    + "\"requestInit\":{\"headers\":{\"Authorization\":\"old-token\"}}},"
                    + "\"Checkmarx\":" + CHECKMARX_ENTRY + ",\"other\":{\"url\":\"https://example.com/mcp\"}}}");
            GlobalSettingsState settings = noSavedMode();
            QueuedExecutor ex = new QueuedExecutor();

            CompletableFuture<McpSwitchResult> startup =
                    McpInstallService.startupInstall(AiAgent.currentMcpSession(), settings, credential(), ex);
            assertNotNull(startup);
            ex.runAll();

            assertTrue(startup.get().isComplete());
            assertEquals("TOKEN", settings.getMcpAuthMode());
            Map<String, Object> servers = servers(copilot, "servers");
            assertEquals(java.util.Set.of(DEVASSIST, "Checkmarx", "other"), servers.keySet(),
                    "one Developer Assist entry; the Checkmarx plugin's entry and other servers are kept");
            assertTrue(((Map<?, ?>) servers.get(DEVASSIST)).containsKey("requestInit"));
            assertEquals(JSON.readValue(CHECKMARX_ENTRY, Map.class), servers.get("Checkmarx"));
        }

        @Test
        @DisplayName("Fresh standalone Copilot setup writes the OAuth template under the Developer Assist name")
        void fresh_WritesOAuthUnderDevAssistName() throws Exception {
            write(copilot, OTHER_COPILOT);
            GlobalSettingsState settings = noSavedMode();
            QueuedExecutor ex = new QueuedExecutor();

            CompletableFuture<McpSwitchResult> startup =
                    McpInstallService.startupInstall(AiAgent.currentMcpSession(), settings, credential(), ex);
            ex.runAll();

            assertTrue(startup.get().isComplete());
            assertEquals("OAUTH", settings.getMcpAuthMode());
            Map<String, Object> servers = servers(copilot, "servers");
            assertEquals(java.util.Set.of(DEVASSIST, "other"), servers.keySet());
            assertEquals(Map.of("type", "http", "url", "https://ast.checkmarx.net/api/security-mcp/mcp/acme",
                    "oauth", Map.of("clientId", "cx-mcp-client")), servers.get(DEVASSIST));
        }

        @Test
        @DisplayName("Logout removes the Developer Assist Token Based entry, keeps its OAuth entry, and never touches the Checkmarx plugin's entry")
        void logout_RemovesOwnTokenEntry_KeepsOwnOAuthAndOtherPluginEntry() throws Exception {
            String other = ",\"Checkmarx\":" + CHECKMARX_ENTRY + ",\"other\":{\"url\":\"https://example.com/mcp\"}}}";
            write(copilot, "{\"servers\":{\"" + DEVASSIST + "\":{\"url\":\"https://x/mcp\","
                    + "\"requestInit\":{\"headers\":{\"Authorization\":\"old-token\"}}}" + other);
            QueuedExecutor ex = new QueuedExecutor();
            AiAgent.logoutFromAllAgentsInBackground(mock(Logger.class), "on logout", ex);
            ex.runAll();
            assertEquals(java.util.Set.of("Checkmarx", "other"), servers(copilot, "servers").keySet());
            assertFalse(Files.readString(copilot).contains("old-token"));

            write(copilot, "{\"servers\":{\"" + DEVASSIST + "\":{\"type\":\"http\",\"url\":\"https://x/mcp\","
                    + "\"oauth\":{\"clientId\":\"cx-mcp-client\"}}" + other);
            byte[] oauth = Files.readAllBytes(copilot);
            AiAgent.logoutFromAllAgentsInBackground(mock(Logger.class), "on logout", ex);
            ex.runAll();
            assertArrayEquals(oauth, Files.readAllBytes(copilot));
        }
    }
}
