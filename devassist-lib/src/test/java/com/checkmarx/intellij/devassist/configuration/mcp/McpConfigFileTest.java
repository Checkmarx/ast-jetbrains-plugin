package com.checkmarx.intellij.devassist.configuration.mcp;

import com.checkmarx.intellij.common.utils.Utils;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * Real-file tests for MCP config handling. Every file lives in a JUnit {@link TempDir}, so these
 * never touch the user's real Copilot or AI Assistant {@code mcp.json}.
 */
@DisplayName("MCP config file handling (real files)")
class McpConfigFileTest {

    private static final String SERVER_KEY = "TestPlugin";
    private static final String OAUTH_URL = "https://ast.checkmarx.net/api/security-mcp/mcp/acme";
    private static final String TOKEN_URL = "https://ast.checkmarx.net/api/security-mcp/mcp";
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path tempDir;
    private Path copilotConfig;
    private Path aiAssistantConfig;
    private MockedStatic<Utils> utils;

    @BeforeEach
    void setUp() {
        copilotConfig = tempDir.resolve("github-copilot").resolve("intellij").resolve("mcp.json");
        aiAssistantConfig = tempDir.resolve(".ai").resolve("mcp").resolve("mcp.json");
        utils = mockStatic(Utils.class, CALLS_REAL_METHODS);
        utils.when(Utils::getPluginDisplayName).thenReturn(SERVER_KEY);
    }

    @AfterEach
    void tearDown() {
        utils.close();
    }

    private static void write(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, Object> read(Path file) throws Exception {
        return JSON.readValue(Files.readString(file), new TypeReference<Map<String, Object>>() {
        });
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> servers(Path file, String rootKey) throws Exception {
        return (Map<String, Object>) read(file).get(rootKey);
    }

    // ===== Malformed files are rejected and preserved byte-for-byte =====

    /** Each is invalid as a whole file, though several start with a complete, valid JSON object. */
    private static final Map<String, String> MALFORMED = new LinkedHashMap<>();

    static {
        String valid = "{\"servers\":{\"other\":{\"url\":\"https://example.com/mcp\"}}}";
        MALFORMED.put("valid object followed by a second object", valid + "\n{\"servers\":{}}");
        MALFORMED.put("valid object followed by malformed content", valid + "\n{\"oops\": tru");
        MALFORMED.put("valid object followed by stray text", valid + " trailing garbage");
        MALFORMED.put("valid object followed by an extra brace", valid + "}");
        MALFORMED.put("valid object followed by an array", valid + "[1,2]");
        MALFORMED.put("duplicate top-level key", "{\"servers\":{\"a\":{}},\"servers\":{\"b\":{}}}");
        MALFORMED.put("truncated object", "{\"servers\":{\"other\":{\"url\":\"https://exa");
        MALFORMED.put("top-level array", "[{\"servers\":{}}]");
        MALFORMED.put("servers is not an object", "{\"servers\":[\"x\"]}");
        MALFORMED.put("backslash-escaped colon in a URL", "{\"servers\":{\"intellij-idea\":{\"url\":\"http\\://127.0.0.1:64342/sse\"}}}");
    }

    private Stream<DynamicTest> rejectsAndPreserves(Path file, String operation, Executable action) {
        return MALFORMED.entrySet().stream().map(c -> DynamicTest.dynamicTest(operation + ": " + c.getKey(), () -> {
            String content = c.getValue().replace("\"servers\"",
                    file.equals(aiAssistantConfig) ? "\"mcpServers\"" : "\"servers\"");
            write(file, content);
            byte[] before = Files.readAllBytes(file);

            assertThrows(McpConfigUnreadableException.class, action);

            assertArrayEquals(before, Files.readAllBytes(file), "file must be preserved byte-for-byte");
        }));
    }

    @TestFactory
    @DisplayName("Copilot install (OAuth and Token Based) and uninstall reject malformed files")
    Stream<DynamicTest> copilot_MalformedFile_RejectedAndPreservedByteForByte() {
        return Stream.of(
                rejectsAndPreserves(copilotConfig, "OAuth install",
                        () -> McpSettingsInjector.mergeCopilotServerEntry(copilotConfig,
                                McpSettingsInjector.copilotOAuthEntry(OAUTH_URL))),
                rejectsAndPreserves(copilotConfig, "Token install",
                        () -> McpSettingsInjector.mergeCopilotServerEntry(copilotConfig,
                                McpSettingsInjector.copilotTokenEntry(TOKEN_URL, "secret-token"))),
                rejectsAndPreserves(copilotConfig, "uninstall",
                        () -> McpSettingsInjector.removeCheckmarxServer(copilotConfig))
        ).flatMap(s -> s);
    }

    @TestFactory
    @DisplayName("AI Assistant install and uninstall reject malformed files")
    Stream<DynamicTest> aiAssistant_MalformedFile_RejectedAndPreservedByteForByte() {
        return Stream.of(
                rejectsAndPreserves(aiAssistantConfig, "install",
                        () -> McpSettingsInjector.mergeCheckmarxServerStandardSchema(aiAssistantConfig,
                                TOKEN_URL, "secret-token")),
                rejectsAndPreserves(aiAssistantConfig, "uninstall",
                        () -> McpSettingsInjector.removeCheckmarxServerStandardSchema(aiAssistantConfig))
        ).flatMap(s -> s);
    }

    @Test
    @DisplayName("The reported case: valid object + malformed content is not overwritten")
    void reportedCase_ValidObjectThenMalformedContent_FileUnchanged() throws Exception {
        String original = "{\n  \"servers\": {\n    \"my-server\": { \"url\": \"https://example.com/mcp\" }\n  }\n}\n"
                + "{ \"servers\": { \"broken\": ";
        write(copilotConfig, original);
        byte[] before = Files.readAllBytes(copilotConfig);

        McpConfigUnreadableException ex = assertThrows(McpConfigUnreadableException.class,
                () -> McpSettingsInjector.mergeCopilotServerEntry(copilotConfig,
                        McpSettingsInjector.copilotOAuthEntry(OAUTH_URL)));

        assertArrayEquals(before, Files.readAllBytes(copilotConfig));
        assertEquals(copilotConfig, ex.getConfigPath());
        assertTrue(ex.getMessage().contains("line"), "error should point at the bad position: " + ex.getMessage());
    }

    // ===== Switching modes preserves unrelated servers =====

    @Test
    @DisplayName("Copilot: Token -> OAuth -> Token -> uninstall keeps every unrelated entry, IntelliJ's SSE entry included")
    @SuppressWarnings("unchecked")
    void copilot_SwitchingAuthModes_PreservesUnrelatedEntries() throws Exception {
        // As Copilot writes it on Windows: CRLF, and its own IntelliJ SSE entry with nested x-metadata
        write(copilotConfig, String.join("\r\n",
                "{",
                "  \"inputs\": [{\"id\": \"pat\", \"type\": \"promptString\", \"password\": true}],",
                "  \"servers\": {",
                "    \"intellij-idea-2026.2\": {\"type\": \"sse\", \"url\": \"http://127.0.0.1:64342/sse\",",
                "      \"x-metadata\": {\"plugin\": {\"id\": \"com.github.copilot\", \"name\": \"GitHub Copilot\"}}},",
                "    \"github\": {\"url\": \"https://api.githubcopilot.com/mcp/\",",
                "               \"requestInit\": {\"headers\": {\"Authorization\": \"Bearer ${input:pat}\"}}},",
                "    \"local-tool\": {\"command\": \"npx\", \"args\": [\"-y\", \"some-mcp\"], \"env\": {\"K\": \"V\"}}",
                "  }",
                "}", ""));
        Map<String, Object> originalRoot = read(copilotConfig);
        Map<String, Object> originalServers = (Map<String, Object>) originalRoot.get("servers");

        List<Map<String, Object>> steps = List.of(
                McpSettingsInjector.copilotTokenEntry(TOKEN_URL, "secret-token"),
                McpSettingsInjector.copilotOAuthEntry(OAUTH_URL),
                McpSettingsInjector.copilotTokenEntry(TOKEN_URL, "secret-token"),
                McpSettingsInjector.copilotOAuthEntry(OAUTH_URL));
        for (Map<String, Object> entry : steps) {
            assertTrue(McpSettingsInjector.mergeCopilotServerEntry(copilotConfig, entry));

            Map<String, Object> root = read(copilotConfig);
            Map<String, Object> servers = (Map<String, Object>) root.get("servers");
            assertEquals(originalRoot.get("inputs"), root.get("inputs"), "top-level keys must be kept");
            assertEquals(originalServers.get("intellij-idea-2026.2"), servers.get("intellij-idea-2026.2"));
            assertEquals(originalServers.get("github"), servers.get("github"));
            assertEquals(originalServers.get("local-tool"), servers.get("local-tool"));
            assertEquals(entry, servers.get(SERVER_KEY), "Checkmarx entry must be replaced, not merged");
            assertEquals(4, servers.size());
        }
        // The OAuth entry carries no credential from the earlier token entry
        assertFalse(Files.readString(copilotConfig).contains("secret-token"));

        assertTrue(McpSettingsInjector.removeCheckmarxServer(copilotConfig));
        assertEquals(originalRoot, read(copilotConfig), "after uninstall only the Checkmarx entry is gone");
        try (Stream<Path> files = Files.list(copilotConfig.getParent())) {
            assertEquals(List.of("mcp.json"), files.map(p -> p.getFileName().toString()).collect(java.util.stream.Collectors.toList()),
                    "atomic writes leave no temporary files behind");
        }
    }

    @Test
    @DisplayName("AI Assistant: install/update/uninstall keeps every unrelated entry")
    void aiAssistant_InstallAndUninstall_PreservesUnrelatedEntries() throws Exception {
        write(aiAssistantConfig, "{\"mcpServers\": {\"other\": {\"command\": \"uvx\", \"args\": [\"x\"]}},"
                + " \"extra\": {\"keep\": true}}");
        Map<String, Object> original = read(aiAssistantConfig);

        assertTrue(McpSettingsInjector.mergeCheckmarxServerStandardSchema(aiAssistantConfig, TOKEN_URL, "t1"));
        assertTrue(McpSettingsInjector.mergeCheckmarxServerStandardSchema(aiAssistantConfig, TOKEN_URL, "t2"));
        Map<String, Object> servers = servers(aiAssistantConfig, "mcpServers");
        assertEquals(((Map<?, ?>) original.get("mcpServers")).get("other"), servers.get("other"));
        assertEquals(original.get("extra"), read(aiAssistantConfig).get("extra"));

        assertTrue(McpSettingsInjector.removeCheckmarxServerStandardSchema(aiAssistantConfig));
        assertEquals(original, read(aiAssistantConfig));
    }

    @Test
    @DisplayName("Missing and blank files are treated as empty configs")
    void missingOrBlankFile_TreatedAsEmpty() throws Exception {
        assertTrue(McpSettingsInjector.mergeCopilotServerEntry(copilotConfig, McpSettingsInjector.copilotOAuthEntry(OAUTH_URL)));
        assertEquals(1, servers(copilotConfig, "servers").size());

        write(copilotConfig, "  \n");
        assertTrue(McpSettingsInjector.mergeCopilotServerEntry(copilotConfig, McpSettingsInjector.copilotOAuthEntry(OAUTH_URL)));
        assertEquals(1, servers(copilotConfig, "servers").size());
    }

    // ===== Token-bearing configs are never readable by other users =====

    private boolean posix() {
        return tempDir.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    private void assertNoTempFilesLeft(Path config) throws Exception {
        try (Stream<Path> files = Files.list(config.getParent())) {
            assertEquals(List.of(config.getFileName().toString()),
                    files.map(f -> f.getFileName().toString()).collect(java.util.stream.Collectors.toList()), "no temp file left behind");
        }
    }

    @Test
    @DisplayName("A new token config is created owner-only (0600) on POSIX")
    void newTokenConfig_IsOwnerOnly() throws Exception {
        assumeTrue(posix(), "POSIX permissions only");
        Files.createDirectories(copilotConfig.getParent());

        assertTrue(McpSettingsInjector.mergeCopilotServerEntry(copilotConfig,
                McpSettingsInjector.copilotTokenEntry(TOKEN_URL, "secret-token")));

        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(copilotConfig));
        assertNoTempFilesLeft(copilotConfig);
    }

    @Test
    @DisplayName("Rewriting an existing config without a credential keeps its POSIX permissions")
    void existingConfig_WithoutCredential_KeepsItsPermissions() throws Exception {
        assumeTrue(posix(), "POSIX permissions only");
        write(copilotConfig, "{\"servers\":{}}");
        Files.setPosixFilePermissions(copilotConfig, PosixFilePermissions.fromString("rw-r-----"));

        assertTrue(McpSettingsInjector.mergeCopilotServerEntry(copilotConfig, McpSettingsInjector.copilotOAuthEntry(OAUTH_URL)));

        assertEquals(PosixFilePermissions.fromString("rw-r-----"), Files.getPosixFilePermissions(copilotConfig));
    }

    @Test
    @DisplayName("Adding a token to an existing group- and world-readable config makes it owner-only")
    void existingReadableConfig_GainingAToken_BecomesOwnerOnly() throws Exception {
        assumeTrue(posix(), "POSIX permissions only");
        write(copilotConfig, "{\"servers\":{}}");
        assertTrue(McpSettingsInjector.mergeCopilotServerEntry(copilotConfig, McpSettingsInjector.copilotOAuthEntry(OAUTH_URL)));
        Files.setPosixFilePermissions(copilotConfig, PosixFilePermissions.fromString("rw-r--r--"));

        // OAuth to Token Based: the credential must never land in a file others can read
        assertTrue(McpSettingsInjector.mergeCopilotServerEntry(copilotConfig,
                McpSettingsInjector.copilotTokenEntry(TOKEN_URL, "secret-token")));

        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(copilotConfig));
        assertNoTempFilesLeft(copilotConfig);
    }

    @Test
    @DisplayName("Atomic write creates and replaces the config and leaves no temp file, on any OS")
    void atomicWrite_CreatesAndReplaces() throws Exception {
        Files.createDirectories(copilotConfig.getParent());

        McpSettingsInjector.writeAtomically(copilotConfig, "first");
        assertEquals("first", Files.readString(copilotConfig));
        McpSettingsInjector.writeAtomically(copilotConfig, "second");
        assertEquals("second", Files.readString(copilotConfig));

        assertNoTempFilesLeft(copilotConfig);
        if (posix()) {
            assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(copilotConfig));
        }
    }

    // ===== Unsaved text that doesn't parse: does it still hold a credential? =====

    @Test
    @DisplayName("Invalid unsaved text holds a credential if it has an Authorization header or the removed token")
    void mayHoldCredential() {
        Map<String, Object> tokenEntry = McpSettingsInjector.copilotTokenEntry(TOKEN_URL, "secret-token");

        assertTrue(McpSettingsInjector.mayHoldCredential("{\"servers\": {\"x\": {\"AUTHORIZATION\": \"a\"", null));
        assertTrue(McpSettingsInjector.mayHoldCredential("{ broken \"secret-token\"", tokenEntry));
        assertFalse(McpSettingsInjector.mayHoldCredential("{ broken \"other\"", tokenEntry));
        assertFalse(McpSettingsInjector.mayHoldCredential("{ broken", McpSettingsInjector.copilotOAuthEntry(OAUTH_URL)));
        assertFalse(McpSettingsInjector.mayHoldCredential("{ broken", null));
    }

    @Test
    @DisplayName("Credential values: only Authorization headers, recognized even after the header is renamed")
    void credentialValues_OnlyAuthorization_RecognizedAfterRename() {
        Map<String, Object> tokenEntry = McpSettingsInjector.copilotTokenEntry(TOKEN_URL, "Bearer synthetic-token-123");
        java.util.Set<String> values = McpSettingsInjector.credentialValues(tokenEntry);

        assertEquals(java.util.Set.of("Bearer synthetic-token-123", "synthetic-token-123"), values,
                "cx-origin and other headers are not credentials");
        assertTrue(McpSettingsInjector.mayHoldCredentialValues("{ \"X-Renamed\": \"Bearer synthetic-token-123\"", values));
        assertTrue(McpSettingsInjector.mayHoldCredentialValues("{ \"X-Renamed\": \"synthetic-token-123\"", values));
        assertFalse(McpSettingsInjector.mayHoldCredentialValues("{ \"cx-origin\": \"JetBrains\"", values),
                "a cx-origin value alone is not a credential");
    }
}
