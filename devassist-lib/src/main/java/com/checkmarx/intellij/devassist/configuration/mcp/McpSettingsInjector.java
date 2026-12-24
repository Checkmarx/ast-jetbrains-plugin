package com.checkmarx.intellij.devassist.configuration.mcp;

import com.checkmarx.intellij.common.utils.Constants;
import com.checkmarx.intellij.common.utils.Utils;
import com.intellij.ide.plugins.PluginManager;
import com.intellij.openapi.extensions.PluginDescriptor;
import com.fasterxml.jackson.core.JsonLocation;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.regex.Pattern;

public final class McpSettingsInjector {
    private static final Logger LOG = Logger.getInstance(McpSettingsInjector.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ObjectReader STRICT_CONFIG_READER = MAPPER
            .readerFor(new TypeReference<Map<String, Object>>() {
            })
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    private static final String FALLBACK_BASE = "https://ast-master-components.dev.cxast.net";
    /** Predefined Checkmarx One OAuth client for MCP (as in VS Code). */
    static final String OAUTH_CLIENT_ID = "cx-mcp-client";
    /** Plain realm-name characters, but not only dots: "." or ".." would be a relative URL path segment. */
    private static final Pattern TENANT_PATTERN = Pattern.compile("(?!\\.+$)[A-Za-z0-9._-]+");

    private McpSettingsInjector() {
    }

    /**
     * Adds or updates the Checkmarx MCP server entry. Returns true if file was updated.
     */
    public static boolean installForCopilot(String token) throws Exception {
        String issuer = tryExtractIssuer(token);
        String baseUrl = deriveBaseUrlFromIssuer(issuer);
        String mcpUrl = baseUrl + "/api/security-mcp/mcp";

        Path cfg = resolveCopilotMcpConfigPath();
        boolean changed = mergeCheckmarxServer(cfg, mcpUrl, token);
        if (changed) {
            LOG.info("Installed/updated Checkmarx MCP for Copilot at: " + cfg);
        } else {
            LOG.debug("MCP config unchanged at: " + cfg);
        }
        return changed;
    }

    /** No headers, so Copilot runs OAuth itself; the credential only derives the tenant and is never written. */
    public static boolean installForCopilotOAuth(String credential) throws Exception {
        String mcpUrl = getOAuthMCPUrl(credential);
        Path cfg = resolveCopilotMcpConfigPath();

        boolean changed = mergeCopilotServerEntry(cfg, copilotOAuthEntry(mcpUrl));
        if (changed) {
            LOG.info("Installed/updated Checkmarx MCP (OAuth) for Copilot at: " + cfg);
        } else {
            LOG.debug("MCP (OAuth) config unchanged at: " + cfg);
        }
        return changed;
    }

    /**
     * Removes the Checkmarx MCP server entry. Returns true if removal happened.
     */
    public static boolean uninstallFromCopilot() throws Exception {
        Path cfg = resolveCopilotMcpConfigPath();
        boolean removed = removeCheckmarxServer(cfg);
        if (removed) {
            LOG.info("Removed Checkmarx MCP from Copilot at: " + cfg);
        } else {
            LOG.debug("No Checkmarx MCP entry found to remove at: " + cfg);
        }
        return removed;
    }

    /**
     * Adds or updates the Checkmarx MCP server entry in JetBrains AI Assistant's MCP client
     * configuration. Returns true if the file was updated.
     */
    public static boolean installForAiAssistant(String token) throws Exception {
        String mcpUrl = getMCPUrl(token);
        Path cfg = resolveAiAssistantMcpConfigPath();
        boolean changed = mergeCheckmarxServerStandardSchema(cfg, mcpUrl, token);
        if (changed) {
            LOG.info("AI-Assistant: Installed/updated Checkmarx MCP for AI Assistant at: " + cfg);
        } else {
            LOG.debug("AI-Assistant: MCP config unchanged at: " + cfg);
        }
        return changed;
    }

    /**
     * Removes the Checkmarx MCP server entry from AI Assistant's MCP configuration.
     */
    public static boolean uninstallFromAiAssistant() throws Exception {
        Path cfg = resolveAiAssistantMcpConfigPath();
        boolean removed = removeCheckmarxServerStandardSchema(cfg);
        if (removed) {
            LOG.info("AI-Assistant: Removed Checkmarx MCP from AI Assistant at: " + cfg);
        } else {
            LOG.debug("AI-Assistant: No Checkmarx MCP entry found to remove at: " + cfg);
        }
        return removed;
    }

    /**
     * Public accessor used by UI components to locate AI Assistant's MCP configuration file.
     */
    public static Path getAiAssistantMcpJsonPath() {
        return resolveAiAssistantMcpConfigPath();
    }

    /* ---------- Path resolution ---------- */

    /** Test-only replacements for the real config files; always null in the IDE. */
    private static volatile Path copilotConfigOverride;
    private static volatile Path aiAssistantConfigOverride;

    /** Points both configs at test files, or back at the real ones with nulls. */
    @TestOnly
    static void overrideConfigPathsForTests(@Nullable Path copilot, @Nullable Path aiAssistant) {
        copilotConfigOverride = copilot;
        aiAssistantConfigOverride = aiAssistant;
    }

    private static Path resolveCopilotMcpConfigPath() {
        Path override = copilotConfigOverride;
        if (override != null) {
            return override;
        }
        String os = System.getProperty("os.name").toLowerCase(Locale.ENGLISH);
        String home = System.getProperty("user.home");

        if (os.contains("win")) {
            String localAppData = System.getenv("LOCALAPPDATA");
            if (localAppData == null || localAppData.isBlank()) {
                throw new IllegalStateException("%LOCALAPPDATA% is not set on Windows.");
            }
            return Path.of(localAppData, "github-copilot", "intellij", "mcp.json");
        }

        // For macOS and Linux/Unix, use XDG_CONFIG_HOME if set, otherwise fallback to ~/.config
        // This fallback logic resolves to ~/.config/github-copilot/intellij/mcp.json
        String xdgConfig = System.getenv("XDG_CONFIG_HOME");
        if (xdgConfig != null && !xdgConfig.isBlank()) {
            return Path.of(xdgConfig, "github-copilot", "intellij", "mcp.json");
        }
        // Fallback to ~/.config/github-copilot/intellij/mcp.json (common on macOS where XDG_CONFIG_HOME is not set)
        Path configBase = Path.of(home, ".config");
        return configBase.resolve(Path.of("github-copilot", "intellij", "mcp.json"));
    }

    /**
     * Resolves AI Assistant's global MCP config path: {@code ~/.ai/mcp/mcp.json}, matching the
     * IDE's default registry value for {@code llm.mcp.client.global.mcp.json.path}.
     */
    private static Path resolveAiAssistantMcpConfigPath() {
        Path override = aiAssistantConfigOverride;
        if (override != null) {
            return override;
        }
        String home = System.getProperty("user.home");
        return Path.of(home, ".ai", "mcp", "mcp.json");
    }

    /* ---------- Helpers ---------- */

    private static String deriveBaseUrlFromIssuer(String issuer) {
        if (issuer == null || issuer.isBlank()) return FALLBACK_BASE;
        try {
            String host = URI.create(issuer).getHost();
            if (host != null && !host.isBlank()) {
                return astBaseUrl(host);
            }
        } catch (Exception e) {
            LOG.warn("Could not derive AST base URL from issuer: " + issuer, e);
        }
        return FALLBACK_BASE;
    }

    private static String astBaseUrl(String issuerHost) {
        String host = issuerHost.contains("iam.") ? issuerHost.replace("iam", "ast") : issuerHost;
        return "https://" + host;
    }

    /** The issuer's host if it is an absolute http(s) URL with a valid host, else null. */
    private static String strictIssuerHost(String issuer) {
        if (issuer == null || issuer.isBlank()) return null;
        try {
            URI uri = new URI(issuer.trim());
            String scheme = uri.getScheme();
            if (!uri.isAbsolute() || !("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))) {
                return null;
            }
            String host = uri.getHost(); // null when the authority isn't a valid host name
            return host == null || host.isBlank() ? null : host;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static String tryExtractIssuer(String rawToken) {
        if (rawToken == null) return null;
        String[] parts = rawToken.split("\\.");
        if (parts.length < 2) return null;
        try {
            byte[] payload = Base64.getUrlDecoder().decode(parts[1]);
            String json = new String(payload, StandardCharsets.UTF_8);
            Map<String, Object> map =
                    MAPPER.readValue(json, new TypeReference<Map<String, Object>>() {
                    });
            Object iss = map.get("iss");
            return iss != null ? iss.toString() : null;
        } catch (Exception e) {
            LOG.warn("Failed to parse token payload for issuer", e);
            return null;
        }
    }

    /** Tenant (Keycloak realm) from {@code .../auth/realms/<tenant>}, or null. */
    private static String tryExtractTenantFromIssuer(String issuer) {
        if (issuer == null || issuer.isBlank()) return null;
        try {
            String path = URI.create(issuer).getPath();
            if (path == null) return null;
            String marker = "/realms/";
            int idx = path.indexOf(marker);
            if (idx < 0) return null;
            String tenant = path.substring(idx + marker.length());
            int slash = tenant.indexOf('/');
            if (slash >= 0) tenant = tenant.substring(0, slash);
            // The tenant becomes a URL path segment, so only plain realm-name characters are accepted
            return TENANT_PATTERN.matcher(tenant).matches() ? tenant : null;
        } catch (Exception e) {
            LOG.warn("Could not derive tenant from issuer", e);
            return null;
        }
    }

    private static boolean mergeCheckmarxServer(Path configPath, String url, String token) throws Exception {
        return mergeCopilotServerEntry(configPath, copilotTokenEntry(url, token));
    }

    static Map<String, Object> copilotTokenEntry(String url, String token) {
        Map<String, Object> headers = new LinkedHashMap<>();
        headers.put("cx-origin", Constants.JET_BRAINS_AGENT_NAME);
        headers.put("Authorization", token);

        Map<String, Object> serverEntry = new LinkedHashMap<>();
        serverEntry.put("url", url);
        Map<String, Object> requestInit = new LinkedHashMap<>();
        requestInit.put("headers", headers);
        serverEntry.put("requestInit", requestInit);
        return serverEntry;
    }

    /** The VS Code extension's OAuth template; the predefined client avoids Dynamic Client Registration. */
    static Map<String, Object> copilotOAuthEntry(String url) {
        Map<String, Object> oauth = new LinkedHashMap<>();
        oauth.put("clientId", OAUTH_CLIENT_ID);
        Map<String, Object> serverEntry = new LinkedHashMap<>();
        serverEntry.put("type", "http");
        serverEntry.put("url", url);
        serverEntry.put("oauth", oauth);
        return serverEntry;
    }

    /** Replaces any previous Checkmarx entry (token or OAuth), leaving other servers untouched. */
    static boolean mergeCopilotServerEntry(Path configPath, Map<String, Object> serverEntry) throws Exception {
        return updateCheckmarxEntry(configPath, readConfig(configPath, "servers"), getMCPServerKey(), serverEntry);
    }

    static boolean removeCheckmarxServer(Path configPath) throws Exception {
        return updateCheckmarxEntry(configPath, readConfigForRemoval(configPath, "servers"), getMCPServerKey(), null);
    }

    /**
     * Merges the Checkmarx server entry using the standard MCP client {@code mcpServers} schema
     * (flat {@code headers} map, no {@code requestInit} wrapper) used by AI Assistant.
     */
    static boolean mergeCheckmarxServerStandardSchema(Path configPath, String url, String token) throws Exception {
        return updateCheckmarxEntry(configPath, readConfig(configPath, "mcpServers"), getMCPServerKey(),
                getServerEntryWithHeader(url, token));
    }

    /**
     * Builds a server entry map with the given URL and Authorization token, using the standard
     * MCP client schema (flat headers map) used by AI Assistant's built-in MCP client.
     *
     * @param url   - the MCP server URL
     * @param token - the Authorization token to include in the headers
     * @return the server entry map
     */
    private static @NotNull Map<String, Object> getServerEntryWithHeader(String url, String token) {
        Map<String, Object> headers = new LinkedHashMap<>();
        headers.put("cx-origin", Constants.JET_BRAINS_AGENT_NAME);
        headers.put("Authorization", token);

        Map<String, Object> serverEntry = new LinkedHashMap<>();
        serverEntry.put("url", url);
        serverEntry.put("headers", headers);
        return serverEntry;
    }

    static boolean removeCheckmarxServerStandardSchema(Path configPath) throws Exception {
        return updateCheckmarxEntry(configPath, readConfigForRemoval(configPath, "mcpServers"), getMCPServerKey(), null);
    }

    private static boolean updateCheckmarxEntry(Path path, LoadedConfig config, String key,
                                                @Nullable Object entry) throws IOException {
        Map<String, Object> updated = servers(config.root, config.rootKey);
        Map<String, Object> installed = servers(config.diskRoot, config.rootKey);
        List<String> legacyKeys = ownLegacyKeys(updated);
        if (Objects.equals(updated.get(key), entry) && Objects.equals(installed.get(key), entry)
                && legacyKeys.isEmpty() && ownLegacyKeys(installed).isEmpty()) {
            warnIfCredentialLeftInEditor(path, config);
            return false;
        }

        Map<String, Object> result = new LinkedHashMap<>(updated);
        result.keySet().removeAll(legacyKeys);
        if (entry == null) {
            result.remove(key);
        } else {
            result.put(key, entry);
        }
        config.root.put(config.rootKey, result);
        // Warned before the write, so the warning comes ahead of IntelliJ's File Cache Conflict dialog
        Runnable withdrawWarning = warnIfCredentialLeftInEditor(path, config);
        try {
            Files.createDirectories(path.getParent());
            writeConfig(path, config);
        } catch (IOException | RuntimeException e) {
            withdrawWarning.run(); // nothing was removed from disk
            throw e;
        }
        return true;
    }

    /** For a removal from disk only: warns if the invalid unsaved text may still hold the credential. */
    private static Runnable warnIfCredentialLeftInEditor(Path path, LoadedConfig config) {
        if (config.editorTextWithCredential != null) {
            return McpConfigIdeSync.warnCredentialLeftInEditor(path, config.editorTextWithCredential,
                    config.removedCredentialValues);
        }
        return () -> {
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> servers(Map<String, Object> root, String rootKey) {
        Object value = root.get(rootKey);
        return value == null ? Collections.emptyMap() : (Map<String, Object>) value;
    }

    /** The document being updated and the separately parsed config currently installed on disk. */
    private static final class LoadedConfig {
        final String rootKey;
        final Map<String, Object> root;
        final Map<String, Object> diskRoot;
        final @Nullable String unsavedText;
        /**
         * Set when this was read from disk because the unsaved text isn't valid JSON and may hold a
         * credential: that text, so the warning can act only on the edits it is about.
         */
        final @Nullable String editorTextWithCredential;
        /** The credential values of the entry removed from disk, to recognize them in the editor later. */
        final Set<String> removedCredentialValues;

        LoadedConfig(String rootKey, Map<String, Object> root, Map<String, Object> diskRoot,
                     @Nullable String unsavedText) {
            this(rootKey, root, diskRoot, unsavedText, null, Collections.emptySet());
        }

        LoadedConfig(String rootKey, Map<String, Object> root, Map<String, Object> diskRoot,
                     @Nullable String unsavedText, @Nullable String editorTextWithCredential,
                     Set<String> removedCredentialValues) {
            this.rootKey = rootKey;
            this.root = root;
            this.diskRoot = diskRoot;
            this.unsavedText = unsavedText;
            this.editorTextWithCredential = editorTextWithCredential;
            this.removedCredentialValues = removedCredentialValues;
        }
    }

    private static LoadedConfig readConfig(Path path, String rootKey) throws McpConfigUnreadableException {
        String unsaved = McpConfigIdeSync.unsavedText(path);
        Map<String, Object> updated = unsaved == null ? null : parseConfig(path, rootKey, unsaved, true);
        Map<String, Object> installed = readDiskConfig(path, rootKey);
        return new LoadedConfig(rootKey, updated == null ? installed : updated, installed, unsaved);
    }

    /**
     * Like {@link #readConfig}, but invalid unsaved editor text doesn't block a removal: the entry is
     * removed from the file on disk, so logout never leaves a token on disk because of a half-edited
     * file. The entry can't be reliably removed from text that doesn't parse, so the user's edits are
     * kept; if they may still hold a credential, the user is warned before a save could write it back.
     */
    private static LoadedConfig readConfigForRemoval(Path path, String rootKey) throws McpConfigUnreadableException {
        try {
            return readConfig(path, rootKey);
        } catch (McpConfigUnreadableException e) {
            String unsaved = McpConfigIdeSync.unsavedText(path);
            if (unsaved == null) {
                throw e; // the file on disk itself is unreadable
            }
            LOG.warn(e.getMessage() + "; removing the Checkmarx entry from the file on disk instead");
            Map<String, Object> disk = readDiskConfig(path, rootKey);
            Map<String, Object> diskServers = servers(disk, rootKey);
            Set<String> removedValues = credentialValues(diskServers.get(getMCPServerKey()));
            for (String legacyKey : legacyServerKeys()) {
                removedValues.addAll(credentialValues(diskServers.get(legacyKey)));
            }
            boolean credentialLeft = mayHoldCredentialValues(unsaved, removedValues);
            return new LoadedConfig(rootKey, disk, readDiskConfig(path, rootKey), null,
                    credentialLeft ? unsaved : null, removedValues);
        }
    }

    /**
     * Whether text that doesn't parse may still hold a Checkmarx credential: any Authorization header,
     * or the value of one in the entry on disk.
     */
    static boolean mayHoldCredential(String text, @Nullable Object diskEntry) {
        return mayHoldCredentialValues(text, credentialValues(diskEntry));
    }

    /**
     * Whether text that doesn't parse may still hold a credential: any Authorization header, or one of
     * {@code credentialValues} even if its header was renamed.
     */
    static boolean mayHoldCredentialValues(String text, Collection<String> credentialValues) {
        if (text.toLowerCase(Locale.ROOT).contains("authorization")) {
            return true;
        }
        for (String value : credentialValues) {
            if (text.contains(value)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The Authorization header values of an entry (also without a "Bearer " prefix), so the credential
     * is still recognized after its header name is edited. Other headers, such as cx-origin, are not
     * credentials. Held in memory only; never logged or shown.
     */
    @SuppressWarnings("unchecked")
    static Set<String> credentialValues(@Nullable Object entry) {
        Set<String> values = new LinkedHashSet<>();
        if (!(entry instanceof Map)) {
            return values;
        }
        Map<String, Object> server = (Map<String, Object>) entry;
        Object requestInit = server.get("requestInit");
        List<Object> headerMaps = Arrays.asList(server.get("headers"),
                requestInit instanceof Map ? ((Map<String, Object>) requestInit).get("headers") : null);
        for (Object headers : headerMaps) {
            if (!(headers instanceof Map)) {
                continue;
            }
            for (Map.Entry<String, Object> header : ((Map<String, Object>) headers).entrySet()) {
                if (!"authorization".equalsIgnoreCase(header.getKey()) || !(header.getValue() instanceof String)) {
                    continue;
                }
                String value = ((String) header.getValue()).trim();
                if (!value.isEmpty()) {
                    values.add(value);
                }
                int space = value.indexOf(' ');
                if (space > 0 && !value.substring(space + 1).isBlank()) {
                    values.add(value.substring(space + 1).trim()); // "Bearer <token>": the token alone
                }
            }
        }
        return values;
    }

    private static Map<String, Object> readDiskConfig(Path path, String rootKey) throws McpConfigUnreadableException {
        if (!Files.exists(path)) {
            return emptyRoot(rootKey);
        }
        String text;
        try {
            text = Files.readString(path);
        } catch (IOException | UncheckedIOException | SecurityException e) {
            throw new McpConfigUnreadableException(path, "could not be read", e);
        }
        return parseConfig(path, rootKey, text, false);
    }

    /**
     * Throws on invalid JSON in the editor buffer or file instead of merging: rewriting it would lose
     * content, so the file is left unchanged.
     */
    private static Map<String, Object> parseConfig(Path path, String rootKey, String text, boolean unsaved)
            throws McpConfigUnreadableException {
        String content = stripLineComments(text);
        if (content.isBlank()) {
            return emptyRoot(rootKey);
        }

        String source = unsaved ? "has unsaved changes in the IDE that are" : "is";
        String fix = unsaved ? ". Save valid JSON or revert the unsaved changes, then try again" : "";
        Map<String, Object> map;
        try {
            // One JSON object only: trailing content and duplicate keys would be silently dropped on rewrite.
            map = STRICT_CONFIG_READER.readValue(content);
        } catch (JsonProcessingException e) {
            // Not chained: Jackson's message can quote file content, including other servers' credentials.
            JsonLocation location = e.getLocation();
            String reason = location == null
                    ? source + " not valid JSON"
                    : source + " not valid JSON (line " + location.getLineNr() + ", column " + location.getColumnNr() + ")";
            throw new McpConfigUnreadableException(path, reason + fix, null);
        }
        if (map == null || map.isEmpty()) return emptyRoot(rootKey);
        Object servers = map.get(rootKey);
        if (servers != null && !(servers instanceof Map)) {
            throw new McpConfigUnreadableException(path,
                    (unsaved ? "has unsaved changes in the IDE with" : "has")
                            + " a \"" + rootKey + "\" value that is not a JSON object" + fix, null);
        }
        return map;
    }

    /** Temp file + move, so readers never see a half-written config; then syncs the IDE's copy. */
    private static void writeConfig(Path path, LoadedConfig config) throws IOException {
        writeAtomically(path, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(config.root));
        McpConfigIdeSync.afterWrite(path, config.unsavedText);
    }

    /** Owner read/write only, for any file that may hold a token. */
    static final Set<PosixFilePermission> OWNER_ONLY = EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);

    static void writeAtomically(Path path, String content) throws IOException {
        // Any Authorization header (Checkmarx or another server's) makes the file owner-only
        boolean holdsCredential = content.toLowerCase(Locale.ROOT).contains("authorization");
        Path temp = path.resolveSibling("." + path.getFileName() + "." + UUID.randomUUID() + ".tmp");
        try {
            // Owner-only from creation, so no byte of a token is ever readable by other users
            createOwnerOnly(temp);
            Files.writeString(temp, content);
            copyPosixPermissions(path, temp, holdsCredential);
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException | AccessDeniedException e) {
                // No atomic replace here, or (on Windows) another process holds the file open: write in place.
                LOG.debug("Atomic replace of " + path + " not possible (" + e.getClass().getSimpleName() + "); writing in place");
                try {
                    createOwnerOnly(path); // a new config gets owner-only permissions on this path too
                } catch (FileAlreadyExistsException existing) {
                    if (holdsCredential) {
                        restrictToOwner(path); // before the credential is written into it
                    }
                }
                Files.writeString(path, content);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** Creates an empty file readable only by its owner on POSIX; elsewhere a plain new file. */
    private static void createOwnerOnly(Path file) throws IOException {
        if (isPosix(file)) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(OWNER_ONLY));
        } else {
            Files.createFile(file);
        }
    }

    /**
     * Keeps an existing config's POSIX permissions on the file replacing it, without the group and
     * other bits when the new content holds a credential; a new config keeps the owner-only
     * permissions it was created with.
     */
    private static void copyPosixPermissions(Path from, Path to, boolean ownerOnly) throws IOException {
        if (!isPosix(from)) {
            return;
        }
        try {
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(from);
            Files.setPosixFilePermissions(to, ownerOnly ? ownerBitsOf(permissions) : permissions);
        } catch (NoSuchFileException e) {
            // A new config: stays owner-only.
        }
    }

    /** Drops the group and other permissions of an existing file on POSIX; elsewhere does nothing. */
    private static void restrictToOwner(Path file) throws IOException {
        if (isPosix(file)) {
            Files.setPosixFilePermissions(file, ownerBitsOf(Files.getPosixFilePermissions(file)));
        }
    }

    private static Set<PosixFilePermission> ownerBitsOf(Set<PosixFilePermission> permissions) {
        Set<PosixFilePermission> owner = EnumSet.noneOf(PosixFilePermission.class);
        for (PosixFilePermission permission : permissions) {
            if (permission == PosixFilePermission.OWNER_READ || permission == PosixFilePermission.OWNER_WRITE
                    || permission == PosixFilePermission.OWNER_EXECUTE) {
                owner.add(permission);
            }
        }
        return owner;
    }

    private static boolean isPosix(Path path) {
        return path.getFileSystem().supportedFileAttributeViews().contains("posix");
    }

    private static Map<String, Object> emptyRoot(String rootKey) {
        return new LinkedHashMap<>(Collections.singletonMap(rootKey, new LinkedHashMap<>()));
    }

    private static String stripLineComments(String s) {
        return s.replaceAll("(?m)^\\s*//.*$", "");
    }

    /**
     * Public accessor used by UI components to locate the MCP configuration file.
     */
    public static Path getMcpJsonPath() {
        return resolveCopilotMcpConfigPath();
    }

    static final String CHECKMARX_PLUGIN_ID = "com.checkmarx.checkmarx-ast-jetbrains-plugin";
    static final String DEVASSIST_PLUGIN_ID = "com.checkmarx.devassist-jetbrains-plugin";
    static final String DEVASSIST_SERVER_KEY = "Checkmarx Developer Assist";
    /** The Checkmarx One Assist server name, as the remediation prompts refer to it. */
    static final String CHECKMARX_SERVER_KEY = "Checkmarx One Assist";
    /** The name this plugin wrote before the rename; renamed or removed on every write. */
    static final String LEGACY_CHECKMARX_SERVER_KEY = "Checkmarx";
    /** Only a Checkmarx entry whose URL has this path is ours; the cx-devassist plugin's "Checkmarx" bridge is not. */
    static final String CHECKMARX_MCP_URL_MARKER = "/api/security-mcp/mcp";

    /**
     * The mcp.json server name for this product, decided by the plugin that loaded this class, so
     * it is right from startup, before the tool window sets {@code PluginContext}.
     */
    static String getMCPServerKey() {
        String owner = owningPluginId();
        if (DEVASSIST_PLUGIN_ID.equals(owner)) {
            return DEVASSIST_SERVER_KEY;
        }
        if (CHECKMARX_PLUGIN_ID.equals(owner)) {
            return CHECKMARX_SERVER_KEY;
        }
        String name = Utils.getPluginDisplayName(); // no plugin registry, e.g. plain unit tests
        return name != null && !name.isBlank() && !Constants.TOOL_WINDOW_ID.equals(name) ? name : CHECKMARX_SERVER_KEY;
    }

    /** The legacy names this product may have written: only the Checkmarx plugin ever used the old name. */
    private static List<String> legacyServerKeys() {
        return CHECKMARX_SERVER_KEY.equals(getMCPServerKey())
                ? Collections.singletonList(LEGACY_CHECKMARX_SERVER_KEY)
                : Collections.emptyList();
    }

    /** The legacy keys in this server map that hold one of our entries (URL on the Checkmarx MCP endpoint). */
    private static List<String> ownLegacyKeys(Map<String, Object> servers) {
        List<String> keys = new ArrayList<>();
        for (String key : legacyServerKeys()) {
            Object entry = servers.get(key);
            if (entry != null && String.valueOf(entry).contains(CHECKMARX_MCP_URL_MARKER)) {
                keys.add(key);
            }
        }
        return keys;
    }

    /**
     * Renames this plugin's pre-rename entry to the current name in the Copilot and AI Assistant configs. An entry
     * already under the current name wins. Never throws: a config that can't be read is left alone.
     */
    public static void migrateLegacyServerNames() {
        if (legacyServerKeys().isEmpty()) {
            return;
        }
        migrateLegacyEntry(resolveCopilotMcpConfigPath(), "servers");
        migrateLegacyEntry(resolveAiAssistantMcpConfigPath(), "mcpServers");
    }

    private static void migrateLegacyEntry(Path path, String rootKey) {
        try {
            LoadedConfig config = readConfig(path, rootKey);
            Map<String, Object> servers = servers(config.root, rootKey);
            List<String> legacyKeys = ownLegacyKeys(servers);
            if (legacyKeys.isEmpty()) {
                return;
            }
            Object current = servers.get(CHECKMARX_SERVER_KEY);
            Object entry = current != null ? current : servers.get(legacyKeys.get(0));
            if (updateCheckmarxEntry(path, config, CHECKMARX_SERVER_KEY, entry)) {
                LOG.info("Renamed the legacy Checkmarx MCP entry to \"" + CHECKMARX_SERVER_KEY + "\" in " + path);
            }
        } catch (Exception e) {
            LOG.warn("Could not rename the legacy Checkmarx MCP entry in " + path, e);
        }
    }

    private static @Nullable String owningPluginId() {
        try {
            PluginDescriptor owner = PluginManager.getPluginByClass(McpSettingsInjector.class);
            return owner != null ? owner.getPluginId().getIdString() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Build MCP url using token
     *
     * @param token - the token to use for building the MCP URL
     * @return the MCP URL
     */
    private static String getMCPUrl(String token) {
        String issuer = tryExtractIssuer(token);
        String baseUrl = deriveBaseUrlFromIssuer(issuer);
        return baseUrl + "/api/security-mcp/mcp";
    }

    /** Never falls back to a default host, which would send the user to the wrong sign-in page. */
    public static String getOAuthMCPUrl(String credential) {
        String issuer = tryExtractIssuer(credential);
        String host = strictIssuerHost(issuer);
        String tenant = host == null ? null : tryExtractTenantFromIssuer(issuer);
        if (host == null || tenant == null) {
            throw new McpOAuthTenantUnresolvedException();
        }
        return astBaseUrl(host) + "/api/security-mcp/mcp/" + tenant;
    }

    /** What kind of Checkmarx entry Copilot's MCP config currently holds. */
    public enum CopilotEntryKind {
        NONE,
        /** Sends an {@code Authorization} header (in either header format). */
        TOKEN,
        /** Any other Checkmarx entry (OAuth template or URL-only); never given a credential. */
        OAUTH
    }

    /** Reads (never changes) Copilot's config, to keep an existing Token Based install on upgrade. */
    @SuppressWarnings("unchecked")
    public static CopilotEntryKind findCopilotCheckmarxEntry() throws McpConfigUnreadableException {
        Map<String, Object> root = readDiskConfig(resolveCopilotMcpConfigPath(), "servers");
        Object entry = servers(root, "servers").get(getMCPServerKey());
        if (entry == null) return CopilotEntryKind.NONE;
        if (!(entry instanceof Map)) return CopilotEntryKind.OAUTH; // carries no header, so no token
        Map<String, Object> server = (Map<String, Object>) entry;
        Object requestInit = server.get("requestInit");
        boolean token = hasAuthorizationHeader(requestInit instanceof Map ? ((Map<String, Object>) requestInit).get("headers") : null)
                || hasAuthorizationHeader(server.get("headers"));
        return token ? CopilotEntryKind.TOKEN : CopilotEntryKind.OAUTH;
    }

    /**
     * On logout: removes the entry unless the one on disk is credential-free OAuth. Decided from the
     * file, never from the saved mode, so a Token Based entry is always removed.
     */
    public static boolean uninstallTokenEntryFromCopilot() throws Exception {
        Path path = resolveCopilotMcpConfigPath();
        LoadedConfig config = readConfigForRemoval(path, "servers");
        String key = getMCPServerKey();
        Object installed = servers(config.diskRoot, config.rootKey).get(key);
        Object edited = servers(config.root, config.rootKey).get(key);
        boolean installedOAuth = isCredentialFreeCopilotEntry(installed);
        if ((installed != null && !installedOAuth) || (edited != null && !isCredentialFreeCopilotEntry(edited))) {
            // A deleted or OAuth-looking editor entry must not hide a token still on disk.
            // If disk already has OAuth, keep that entry while clearing the editor's stale token.
            return updateCheckmarxEntry(path, config, key, installedOAuth ? installed : null);
        }
        if (installedOAuth) {
            LOG.info("Kept the Checkmarx OAuth MCP entry for Copilot on logout (it holds no credential)");
        }
        warnIfCredentialLeftInEditor(path, config);
        return false;
    }

    /** A URL and no Authorization header in either supported header map. */
    @SuppressWarnings("unchecked")
    private static boolean isCredentialFreeCopilotEntry(@Nullable Object entry) {
        if (!(entry instanceof Map)) return false;
        Map<String, Object> server = (Map<String, Object>) entry;
        if (!(server.get("url") instanceof String)) return false;
        Object requestInit = server.get("requestInit");
        if (requestInit != null && !(requestInit instanceof Map)) return false;
        return !hasAuthorizationKey(requestInit == null ? null : ((Map<String, Object>) requestInit).get("headers"))
                && !hasAuthorizationKey(server.get("headers"));
    }

    @SuppressWarnings("unchecked")
    private static boolean hasAuthorizationKey(Object headers) {
        if (headers == null) return false;
        if (!(headers instanceof Map)) return true; // unexpected shape: don't assume it is credential-free
        for (String key : ((Map<String, Object>) headers).keySet()) {
            if ("authorization".equalsIgnoreCase(key)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static boolean hasAuthorizationHeader(Object headers) {
        if (!(headers instanceof Map)) return false;
        for (Map.Entry<String, Object> header : ((Map<String, Object>) headers).entrySet()) {
            if ("authorization".equalsIgnoreCase(header.getKey())
                    && header.getValue() instanceof String && !((String) header.getValue()).isBlank()) {
                return true;
            }
        }
        return false;
    }
}

