package com.checkmarx.intellij.devassist.configuration.mcp;

import com.checkmarx.intellij.ast.test.integration.standard.LocalBasePlatformTest;
import com.checkmarx.intellij.common.settings.GlobalSettingsState;
import com.checkmarx.intellij.common.utils.Utils;
import com.checkmarx.intellij.devassist.aiagents.AiAgent;
import com.checkmarx.intellij.devassist.aiagents.McpInstallRequest;
import com.checkmarx.intellij.devassist.aiagents.McpWriteOutcome;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.impl.FileCacheConflictForTests;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.EdtTestUtil;
import com.intellij.testFramework.PlatformTestUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.Map;

/**
 * Copilot's mcp.json open in IntelliJ with unsaved changes - the state seen in idea.log, where
 * Copilot keeps its {@code intellij-idea-*} SSE entry in the same file. IntelliJ keeps an unsaved
 * document's text when the file changes on disk and writes it back on the next save. Before the
 * fix that undid the plugin's write: logout's removal of the Token Based entry came back, and the
 * entry written at sign-in disappeared. Runs on the real platform (VFS, documents, save-all)
 * against a temporary file, never the user's config.
 */
@DisplayName("Copilot mcp.json open in the IDE with unsaved changes")
public class McpEditorDocumentSyncTest extends LocalBasePlatformTest {

    private static final String KEY = "TestPlugin";
    private static final String IDE_SERVER = "intellij-idea-2026.2";
    private static final ObjectMapper JSON = new ObjectMapper();

    private static String config(String port, boolean withCheckmarxToken) {
        return "{\n"
                + "  \"servers\" : {\n"
                + "    \"" + IDE_SERVER + "\" : {\n"
                + "      \"type\" : \"sse\",\n"
                + "      \"url\" : \"http://127.0.0.1:" + port + "/sse\",\n"
                + "      \"x-metadata\" : {\n"
                + "        \"plugin\" : {\n"
                + "          \"id\" : \"com.github.copilot\",\n"
                + "          \"name\" : \"GitHub Copilot\",\n"
                + "          \"publisher\" : \"GitHub\",\n"
                + "          \"description\" : \"IntelliJ IDEA MCP server registered by GitHub Copilot\"\n"
                + "        }\n"
                + "      }\n"
                + "    },\n"
                + (withCheckmarxToken
                ? "    \"" + KEY + "\" : {\n"
                + "      \"url\" : \"https://ast.checkmarx.net/api/security-mcp/mcp\",\n"
                + "      \"requestInit\" : { \"headers\" : { \"cx-origin\" : \"JetBrains\", \"Authorization\" : \"" + CREDENTIAL + "\" } }\n"
                + "    },\n"
                : "")
                + "    \"other\" : { \"url\" : \"https://example.com/mcp\" }\n"
                + "  }\n"
                + "}\n";
    }

    private static String token(String issuer) {
        Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
        return enc.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8)) + "."
                + enc.encodeToString(("{\"iss\":\"" + issuer + "\"}").getBytes(StandardCharsets.UTF_8)) + ".sig";
    }

    /** Unsigned JWT carrying only an issuer; never a real credential. */
    private static final String CREDENTIAL = token("https://iam.checkmarx.net/auth/realms/acme");

    private Path copilot;
    private MockedStatic<Utils> utils;
    private Document document;

    @BeforeEach
    public void setUpConfig() throws Exception {
        File dir = FileUtil.createTempDirectory("mcp-ide-sync", null, true);
        copilot = dir.toPath().resolve("mcp.json");
        McpSettingsInjector.overrideConfigPathsForTests(copilot, dir.toPath().resolve("ai-mcp.json"));
        utils = Mockito.mockStatic(Utils.class, Mockito.CALLS_REAL_METHODS);
        utils.when(Utils::getPluginDisplayName).thenReturn(KEY);
    }

    @AfterEach
    public void tearDownConfig() {
        if (document != null) {
            EdtTestUtil.runInEdtAndWait(() -> FileDocumentManager.getInstance().reloadFromDisk(document));
        }
        utils.close();
        McpSettingsInjector.overrideConfigPathsForTests(null, null);
    }

    /** Writes {@code onDisk}, opens it as a document and changes that document to {@code unsaved} without saving. */
    private void openWithUnsavedChanges(String onDisk, String unsaved) throws Exception {
        Files.writeString(copilot, onDisk);
        VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(copilot);
        Assertions.assertNotNull(file);
        document = ReadAction.compute(() -> FileDocumentManager.getInstance().getDocument(file));
        EdtTestUtil.runInEdtAndWait(() ->
                WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText(unsaved)));
        Assertions.assertTrue(FileDocumentManager.getInstance().isDocumentUnsaved(document));
    }

    /**
     * What the IDE does next: notices the changed file off the UI thread (in the IDE the native file
     * watcher does this within moments), runs the work queued for the UI thread, including the
     * plugin's, then saves all documents, as when the IDE window loses focus.
     */
    private void saveAllLikeTheIde() {
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(copilot).refresh(false, false);
        EdtTestUtil.runInEdtAndWait(() -> {
            PlatformTestUtil.dispatchAllInvocationEventsInIdeEventQueue();
            FileDocumentManager.getInstance().saveAllDocuments();
        });
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> serversOnDisk() throws Exception {
        Map<String, Object> root = JSON.readValue(Files.readString(copilot), new TypeReference<Map<String, Object>>() {
        });
        return (Map<String, Object>) root.get("servers");
    }

    @SuppressWarnings("unchecked")
    private void assertIdeEntryOnPort(String port) throws Exception {
        Map<String, Object> ide = (Map<String, Object>) serversOnDisk().get(IDE_SERVER);
        Assertions.assertEquals("sse", ide.get("type"));
        Assertions.assertEquals("http://127.0.0.1:" + port + "/sse", ide.get("url"));
        Map<String, Object> plugin = (Map<String, Object>) ((Map<String, Object>) ide.get("x-metadata")).get("plugin");
        Assertions.assertEquals("com.github.copilot", plugin.get("id"));
        Assertions.assertEquals(Map.of("url", "https://example.com/mcp"), serversOnDisk().get("other"));
    }

    private void assertDocumentMatchesDisk() throws Exception {
        Assertions.assertFalse(FileDocumentManager.getInstance().isDocumentUnsaved(document));
        Assertions.assertEquals(Files.readString(copilot).replace("\r\n", "\n"), document.getText());
    }

    private static GlobalSettingsState savedMode(McpAuthMode mode) {
        GlobalSettingsState state = Mockito.mock(GlobalSettingsState.class);
        Mockito.when(state.getMcpAuthMode()).thenReturn(mode.name());
        Mockito.when(state.getAiAgent()).thenReturn(AiAgent.GITHUB_COPILOT.name());
        return state;
    }

    @Test
    @DisplayName("Platform behavior: a write made only on disk is undone by the next save of the unsaved document")
    public void diskOnlyWrite_IsUndoneBySaveAll() throws Exception {
        openWithUnsavedChanges(config("64342", true), config("64343", true));
        watchWarningsAndAnswerConflicts(false); // the conflict this write causes is answered within the test

        Files.writeString(copilot, config("64342", false)); // what logout did before the fix
        saveAllLikeTheIde();

        Assertions.assertTrue(serversOnDisk().containsKey(KEY), "the stale document brought the Token Based entry back");
        Assertions.assertTrue(seen.stream().allMatch("Keep Memory Changes"::equals), seen.toString());
    }

    @Test
    @DisplayName("Logout removes the Token Based entry and it stays removed after the IDE saves")
    public void logout_StaysRemovedAfterSave() throws Exception {
        openWithUnsavedChanges(config("64342", true), config("64343", true));

        AiAgent.logoutFromAllAgentsInBackground(Mockito.mock(Logger.class), "on logout", Runnable::run).join();
        saveAllLikeTheIde();

        Assertions.assertFalse(serversOnDisk().containsKey(KEY));
        Assertions.assertFalse(Files.readString(copilot).toLowerCase().contains("authorization"));
        assertIdeEntryOnPort("64343"); // the unsaved change to Copilot's own entry is kept too
        assertDocumentMatchesDisk();
    }

    @Test
    @DisplayName("Sign-in adds the entry for the saved mode and it survives the IDE's save")
    public void signIn_EntrySurvivesSave() throws Exception {
        openWithUnsavedChanges(config("64342", false), config("64343", false));

        McpInstallRequest request = McpInstallService.newConfiguredInstallRequest(CREDENTIAL, savedMode(McpAuthMode.OAUTH));
        Assertions.assertEquals(McpWriteOutcome.CHANGED, AiAgent.GITHUB_COPILOT.install(request));
        saveAllLikeTheIde();

        Assertions.assertEquals(Map.of(
                "type", "http",
                "url", "https://ast.checkmarx.net/api/security-mcp/mcp/acme",
                "oauth", Map.of("clientId", "cx-mcp-client")), serversOnDisk().get(KEY));
        assertIdeEntryOnPort("64343");
        assertDocumentMatchesDisk();
    }

    @Test
    @DisplayName("Logout clears the token on disk even when it is already absent from the editor")
    public void logout_RemovesDiskTokenWhenEditorEntryIsMissing() throws Exception {
        openWithUnsavedChanges(config("64342", true), config("64343", false));

        Assertions.assertTrue(McpSettingsInjector.uninstallTokenEntryFromCopilot());
        Assertions.assertFalse(serversOnDisk().containsKey(KEY));
        saveAllLikeTheIde();

        Assertions.assertFalse(serversOnDisk().containsKey(KEY));
        assertIdeEntryOnPort("64343");
        assertDocumentMatchesDisk();
    }

    @Test
    @DisplayName("Sign-in replaces the disk token even when the editor already shows the desired OAuth entry")
    public void oauthInstall_ReplacesDiskTokenWhenEditorAlreadyMatches() throws Exception {
        String oauthConfig = oauthConfig("64343");
        openWithUnsavedChanges(config("64342", true), oauthConfig);

        Assertions.assertTrue(McpSettingsInjector.installForCopilotOAuth(CREDENTIAL));
        assertOAuthEntry();
        saveAllLikeTheIde();

        assertOAuthEntry();
        assertIdeEntryOnPort("64343");
        assertDocumentMatchesDisk();
    }

    @Test
    @DisplayName("Logout keeps installed OAuth when a stale editor still contains a token")
    public void logout_KeepsDiskOAuthAndRemovesStaleEditorToken() throws Exception {
        String oauthConfig = oauthConfig("64342");
        openWithUnsavedChanges(oauthConfig, config("64343", true));

        Assertions.assertTrue(McpSettingsInjector.uninstallTokenEntryFromCopilot());
        saveAllLikeTheIde();

        assertOAuthEntry();
        assertIdeEntryOnPort("64343");
        assertDocumentMatchesDisk();
    }

    @SuppressWarnings("unchecked")
    private static String oauthConfig(String port) throws Exception {
        Map<String, Object> root = JSON.readValue(config(port, false), new TypeReference<Map<String, Object>>() { });
        ((Map<String, Object>) root.get("servers")).put(KEY, expectedOAuthEntry());
        return JSON.writeValueAsString(root);
    }

    private static Map<String, Object> expectedOAuthEntry() {
        return Map.of("type", "http", "url", "https://ast.checkmarx.net/api/security-mcp/mcp/acme",
                "oauth", Map.of("clientId", "cx-mcp-client"));
    }

    private void assertOAuthEntry() throws Exception {
        Assertions.assertEquals(expectedOAuthEntry(), serversOnDisk().get(KEY));
        Assertions.assertFalse(Files.readString(copilot).contains(CREDENTIAL));
    }

    @Test
    @DisplayName("Unsaved changes that aren't valid JSON stop sign-in with an actionable error and change nothing")
    public void invalidUnsavedText_RefusedAndUnchanged() throws Exception {
        String onDisk = config("64342", false);
        String unsaved = config("64342", false).replace("http://", "http\\://");
        openWithUnsavedChanges(onDisk, unsaved);

        McpInstallRequest request = McpInstallService.newConfiguredInstallRequest(CREDENTIAL, savedMode(McpAuthMode.TOKEN));
        McpConfigUnreadableException error = Assertions.assertThrows(McpConfigUnreadableException.class,
                () -> AiAgent.GITHUB_COPILOT.install(request));

        Assertions.assertTrue(error.getMessage().contains("has unsaved changes in the IDE that are not valid JSON"), error.getMessage());
        Assertions.assertTrue(error.getMessage().contains("Save valid JSON or revert the unsaved changes"), error.getMessage());
        Assertions.assertEquals(onDisk, Files.readString(copilot));
        Assertions.assertEquals(unsaved, document.getText());
    }

    @Test
    @DisplayName("Logout still removes the token from disk when the unsaved changes aren't valid JSON, keeping those changes")
    public void logout_InvalidUnsavedText_RemovesDiskTokenAndKeepsEdits() throws Exception {
        String unsaved = config("64343", true).replace("http://", "http\\://");
        openWithUnsavedChanges(config("64342", true), unsaved);
        watchWarningsAndAnswerConflicts(false); // IntelliJ's conflict prompt is answered within the test

        logoutAndLetTheIdeCatchUp();

        Assertions.assertTrue(seen.stream().allMatch(e -> e.equals("warning") || e.equals("Keep Memory Changes")), seen.toString());
        Assertions.assertFalse(serversOnDisk().containsKey(KEY));
        Assertions.assertFalse(Files.readString(copilot).contains(CREDENTIAL));
        assertIdeEntryOnPort("64342");
        Assertions.assertEquals(unsaved, document.getText(), "the user's half-edited text is left for them to fix");
    }

    /**
     * What the user sees, in order: Checkmarx warnings ("warning") and the answers given to
     * IntelliJ's File Cache Conflict dialog, which this test answers with {@code conflictAnswer}.
     */
    private List<String> seen;
    private List<Notification> warnings;

    private void watchWarningsAndAnswerConflicts(boolean loadFileSystemChanges) {
        seen = new CopyOnWriteArrayList<>();
        warnings = new CopyOnWriteArrayList<>();
        ApplicationManager.getApplication().getMessageBus().connect(getTestRootDisposable())
                .subscribe(Notifications.TOPIC, new Notifications() {
                    @Override
                    public void notify(Notification notification) {
                        warnings.add(notification);
                        seen.add("warning");
                    }
                });
        FileCacheConflictForTests.answer(getTestRootDisposable(), loadFileSystemChanges, seen);
    }

    /** Logout, then the IDE notices the changed file and runs the UI thread's queued work. */
    private void logoutAndLetTheIdeCatchUp() {
        AiAgent.logoutFromAllAgentsInBackground(Mockito.mock(Logger.class), "on logout", Runnable::run).join();
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(copilot).refresh(false, false);
        EdtTestUtil.runInEdtAndWait(PlatformTestUtil::dispatchAllInvocationEventsInIdeEventQueue);
    }

    private void assertOneCredentialWarning() {
        Assertions.assertEquals(1, warnings.size(), "one visible warning");
        Notification warning = warnings.get(0);
        Assertions.assertEquals(NotificationType.WARNING, warning.getType());
        Assertions.assertTrue(warning.getContent().contains("Keep Memory Changes"), warning.getContent());
        Assertions.assertFalse(warning.getContent().contains(CREDENTIAL), "the warning never shows the credential");
        Assertions.assertEquals(1, warning.getActions().size(), "offers to discard the unsaved changes");
    }

    private static String invalidUnsaved(boolean withToken) {
        return config("64343", withToken).replace("http://", "http\\://");
    }

    @Test
    @DisplayName("Invalid unsaved text holding the token: warned before Keep Memory Changes, which then saves it back")
    public void logout_InvalidUnsavedTextWithToken_WarnsBeforeKeepMemoryChanges() throws Exception {
        String unsaved = invalidUnsaved(true);
        openWithUnsavedChanges(config("64342", true), unsaved);
        watchWarningsAndAnswerConflicts(false);

        logoutAndLetTheIdeCatchUp();

        assertOneCredentialWarning();
        // IntelliJ asks again on each refresh while the memory copy is kept; the warning comes first
        Assertions.assertEquals("warning", seen.get(0), "the warning comes before the choice");
        Assertions.assertTrue(seen.size() > 1, "IntelliJ asked about the conflict");
        Assertions.assertTrue(seen.subList(1, seen.size()).stream().allMatch("Keep Memory Changes"::equals), seen.toString());
        Assertions.assertEquals(unsaved, document.getText(), "the user's edits are kept");
        // A later save writes the kept text back as it is, the token included: what the warning said
        saveAllLikeTheIde();
        Assertions.assertEquals(unsaved, Files.readString(copilot).replace("\r\n", "\n"));
    }

    @Test
    @DisplayName("Invalid unsaved text holding the token: Load File System Changes keeps it off disk after a later save")
    public void logout_InvalidUnsavedTextWithToken_LoadFileSystemChangesKeepsItOffDisk() throws Exception {
        openWithUnsavedChanges(config("64342", true), invalidUnsaved(true));
        watchWarningsAndAnswerConflicts(true);

        logoutAndLetTheIdeCatchUp();
        saveAllLikeTheIde();

        assertOneCredentialWarning();
        Assertions.assertEquals(List.of("warning", "Load File System Changes"), seen);
        assertDocumentMatchesDisk();
        Assertions.assertFalse(Files.readString(copilot).contains(CREDENTIAL), "a later save can't bring it back");
        Assertions.assertFalse(serversOnDisk().containsKey(KEY));
        assertIdeEntryOnPort("64342");
    }

    @Test
    @DisplayName("Invalid unsaved text holding the token: the warning's Discard, before IntelliJ's conflict prompt, keeps it off disk after a later save")
    public void logout_InvalidUnsavedTextWithToken_DiscardFromTheWarningKeepsItOffDisk() throws Exception {
        openWithUnsavedChanges(config("64342", true), invalidUnsaved(true));
        watchWarningsAndAnswerConflicts(false);

        // The UI thread is held from before the logout until the click: IntelliJ's refresh of the written
        // file and its conflict prompt need the UI thread, so neither can come before the click. The
        // logout itself runs on this thread, where the test's static mocks apply.
        CountDownLatch uiHeld = new CountDownLatch(1);
        CountDownLatch loggedOut = new CountDownLatch(1);
        CompletableFuture<List<String>> clicked = new CompletableFuture<>();
        ApplicationManager.getApplication().invokeLater(() -> {
            uiHeld.countDown();
            try {
                Assertions.assertTrue(loggedOut.await(60, TimeUnit.SECONDS), "logout finished");
                clicked.complete(snapshotAndClickDiscard(0));
            } catch (Throwable t) {
                clicked.completeExceptionally(t);
            }
        }, ModalityState.defaultModalityState());
        try {
            Assertions.assertTrue(uiHeld.await(60, TimeUnit.SECONDS), "the UI thread is held");
            AiAgent.logoutFromAllAgentsInBackground(Mockito.mock(Logger.class), "on logout", Runnable::run).join();
        } finally {
            loggedOut.countDown();
        }
        List<String> beforeDiscard = clicked.get(90, TimeUnit.SECONDS);

        Assertions.assertEquals(List.of("warning"), beforeDiscard, "clicked before IntelliJ asked about the conflict");
        checkTheCleanupAfterDiscard(beforeDiscard);
    }

    @Test
    @DisplayName("Invalid unsaved text holding the token: Discard after IntelliJ's conflict prompt keeps it off disk after a later save")
    public void logout_InvalidUnsavedTextWithToken_DiscardAfterTheConflictPromptKeepsItOffDisk() throws Exception {
        openWithUnsavedChanges(config("64342", true), invalidUnsaved(true));
        watchWarningsAndAnswerConflicts(false);

        logoutAndLetTheIdeCatchUp(); // IntelliJ notices the write first; Keep Memory Changes keeps the edits
        List<String> beforeDiscard = EdtTestUtil.runInEdtAndGet(() -> snapshotAndClickDiscard(0));

        Assertions.assertEquals("warning", beforeDiscard.get(0), "the warning comes first");
        Assertions.assertTrue(beforeDiscard.size() > 1, "IntelliJ asked about the conflict");
        Assertions.assertTrue(beforeDiscard.subList(1, beforeDiscard.size()).stream().allMatch("Keep Memory Changes"::equals),
                beforeDiscard.toString());
        checkTheCleanupAfterDiscard(beforeDiscard);
    }

    /**
     * On the UI thread: what was seen so far, then warning {@code index}'s Discard Unsaved Changes, as a
     * click does. Nothing else can run on the UI thread in between.
     */
    private List<String> snapshotAndClickDiscard(int index) {
        Assertions.assertEquals(1, warnings.size(), "one visible warning");
        List<String> beforeDiscard = List.copyOf(seen);
        Notification warning = warnings.get(index);
        Notification.fire(warning, warning.getActions().get(0), null);
        return beforeDiscard;
    }

    /** After Discard and a later save: the token stays gone and nothing conflicts any more. */
    private void checkTheCleanupAfterDiscard(List<String> beforeDiscard) throws Exception {
        Assertions.assertFalse(document.getText().contains(CREDENTIAL), "the token is gone from the editor");
        Assertions.assertTrue(warnings.get(0).isExpired(), "the warning is dismissed once the cleanup happened");
        Assertions.assertEquals(1, warnings.size(), "no further warning");
        saveAllLikeTheIde();

        Assertions.assertEquals(beforeDiscard, seen, "nothing left to conflict with after Discard");
        assertDocumentMatchesDisk();
        Assertions.assertFalse(Files.readString(copilot).contains(CREDENTIAL), "a later save can't bring it back");
        assertIdeEntryOnPort("64342");
    }

    /** Runs warning {@code index}'s Discard Unsaved Changes action, as a click does. */
    private void clickDiscard(int index) {
        Notification warning = warnings.get(index);
        EdtTestUtil.runInEdtAndWait(() -> Notification.fire(warning, warning.getActions().get(0), null));
    }

    private void editAfterTheWarning(String newer) {
        EdtTestUtil.runInEdtAndWait(() ->
                WriteCommandAction.runWriteCommandAction(getProject(), () -> document.setText(newer)));
    }

    @Test
    @DisplayName("Discard after newer edits that still hold the token: keeps the edits and a warning that nothing was discarded")
    public void logout_DiscardAfterNewerEditsWithToken_KeepsEditsAndAWarning() throws Exception {
        openWithUnsavedChanges(config("64342", true), invalidUnsaved(true));
        watchWarningsAndAnswerConflicts(false);

        AiAgent.logoutFromAllAgentsInBackground(Mockito.mock(Logger.class), "on logout", Runnable::run).join();
        assertOneCredentialWarning();
        String newer = config("64344", true).replace("http://", "http\\://"); // still invalid, still the token
        editAfterTheWarning(newer);
        clickDiscard(0); // the old warning, clicked later

        Assertions.assertEquals(newer, document.getText(), "the newer edits are kept");
        Assertions.assertTrue(FileDocumentManager.getInstance().isDocumentUnsaved(document));
        Assertions.assertEquals(2, warnings.size(), "a warning about the current edits replaces the old one");
        Notification current = warnings.get(1);
        Assertions.assertFalse(current.isExpired(), "a warning stays visible");
        Assertions.assertEquals(NotificationType.WARNING, current.getType());
        Assertions.assertTrue(current.getContent().contains("Nothing was discarded"), current.getContent());
        Assertions.assertTrue(current.getContent().contains("Remove the Checkmarx entry before saving"), current.getContent());
        Assertions.assertFalse(current.getContent().contains(CREDENTIAL), "the warning never shows the credential");
        Assertions.assertEquals(1, current.getActions().size(), "Discard is offered for the current edits");

        clickDiscard(1); // Discard on the new warning now acts on what the editor holds
        Assertions.assertFalse(document.getText().contains(CREDENTIAL));
        Assertions.assertTrue(current.isExpired());
        Assertions.assertEquals(2, warnings.size());
    }

    @Test
    @DisplayName("Discard after the header name was edited but the credential kept: keeps the edits and a warning")
    public void logout_DiscardAfterRenamingTheHeaderKeepingTheCredential_KeepsEditsAndAWarning() throws Exception {
        openWithUnsavedChanges(config("64342", true), invalidUnsaved(true));
        watchWarningsAndAnswerConflicts(false);

        AiAgent.logoutFromAllAgentsInBackground(Mockito.mock(Logger.class), "on logout", Runnable::run).join();
        assertOneCredentialWarning();
        // The header is renamed after the warning: no "Authorization" anywhere, but the credential is still there
        String newer = invalidUnsaved(true).replace("\"Authorization\"", "\"X-Renamed-Header\"");
        Assertions.assertFalse(newer.toLowerCase().contains("authorization"));
        Assertions.assertTrue(newer.contains(CREDENTIAL));
        editAfterTheWarning(newer);
        clickDiscard(0);

        Assertions.assertEquals(newer, document.getText(), "the newer edits are kept");
        Assertions.assertTrue(FileDocumentManager.getInstance().isDocumentUnsaved(document));
        Assertions.assertEquals(2, warnings.size(), "removal can't be confirmed, so a warning stays");
        Notification current = warnings.get(1);
        Assertions.assertFalse(current.isExpired(), "a warning stays visible");
        Assertions.assertTrue(current.getContent().contains("Nothing was discarded"), current.getContent());
        Assertions.assertFalse(current.getContent().contains(CREDENTIAL), "the warning never shows the credential");

        // Removing the credential by hand, then Discard on the current warning: confirmed gone, dismissed
        String fixed = newer.replace(CREDENTIAL, "");
        editAfterTheWarning(fixed);
        clickDiscard(1);
        Assertions.assertEquals(fixed, document.getText(), "those edits are kept too");
        Assertions.assertTrue(current.isExpired(), "the credential is confirmed gone");
        Assertions.assertEquals(2, warnings.size(), "no further warning");
    }

    @Test
    @DisplayName("Discard after newer edits that removed the token: keeps the edits and dismisses the warning")
    public void logout_DiscardAfterNewerEditsWithoutToken_KeepsEditsAndDismisses() throws Exception {
        openWithUnsavedChanges(config("64342", true), invalidUnsaved(true));
        watchWarningsAndAnswerConflicts(false);

        AiAgent.logoutFromAllAgentsInBackground(Mockito.mock(Logger.class), "on logout", Runnable::run).join();
        assertOneCredentialWarning();
        String newer = config("64344", false); // the user fixed the file by hand after the warning
        editAfterTheWarning(newer);
        clickDiscard(0);

        Assertions.assertEquals(newer, document.getText(), "the newer edits are kept");
        Assertions.assertTrue(warnings.get(0).isExpired(), "no credential left, so the warning is dismissed");
        Assertions.assertEquals(1, warnings.size(), "no further warning");
    }

    @Test
    @DisplayName("Invalid unsaved text without a credential: removed from disk, no warning")
    public void logout_InvalidUnsavedTextWithoutCredential_NoWarning() throws Exception {
        String unsaved = invalidUnsaved(false);
        openWithUnsavedChanges(config("64342", true), unsaved);
        watchWarningsAndAnswerConflicts(false);

        logoutAndLetTheIdeCatchUp();

        Assertions.assertTrue(warnings.isEmpty(), "nothing in the editor can bring the token back");
        Assertions.assertFalse(Files.readString(copilot).contains(CREDENTIAL));
        Assertions.assertEquals(unsaved, document.getText());
    }

    @Test
    @DisplayName("Valid unsaved text: the token is removed from the editor too, with no warning")
    public void logout_ValidUnsavedText_RemovedFromTheEditorWithoutWarning() throws Exception {
        openWithUnsavedChanges(config("64342", true), config("64343", true));
        watchWarningsAndAnswerConflicts(false);

        logoutAndLetTheIdeCatchUp();
        saveAllLikeTheIde();

        Assertions.assertTrue(warnings.isEmpty());
        Assertions.assertFalse(document.getText().contains(CREDENTIAL));
        Assertions.assertFalse(Files.readString(copilot).contains(CREDENTIAL), "a later save keeps it removed");
    }
}
