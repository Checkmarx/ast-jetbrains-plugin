package com.checkmarx.intellij.devassist.selfhealing;

import com.checkmarx.intellij.common.utils.Utils;
import com.intellij.openapi.diagnostic.Logger;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Writes {@code ~/.checkmarx/cx-onboarding-jetbrains.properties}, the state file owned by the Checkmarx plugin
 * for JetBrains. The Claude Code and Codex hooks (cx-agentic-ai) and ast-cli read it when the agent runs inside
 * a JetBrains IDE: in the AI chat or in the integrated terminal. It is separate from the VS Code extension's
 * {@code cx-onboarding-ide.properties}, so the two IDEs never overwrite each other, and from the standalone
 * CLI's {@code cx-onboarding.properties}, which this class never touches.
 * <p>
 * The file is written atomically (temp file in the same directory, then a move) and is not rewritten when only
 * the timestamp would change. It never contains credentials. Failures are logged and reported, never thrown.
 */
public final class JetBrainsOnboardingWriter {

    private static final Logger LOGGER = Utils.getLogger(JetBrainsOnboardingWriter.class);

    public static final String DIRECTORY_NAME = ".checkmarx";
    public static final String FILE_NAME = "cx-onboarding-jetbrains.properties";
    public static final String SCHEMA_VERSION = "1";

    static final String KEY_SCHEMA_VERSION = "cx_schema_version";
    static final String KEY_SELF_HEALING = "cx_self_healing_enabled";
    static final String KEY_ASCA = "cx_asca_scanner_enabled";
    static final String KEY_SCA = "cx_sca_scanner_enabled";
    static final String KEY_SECRET = "cx_secret_scanner_enabled";
    static final String KEY_KICS = "cx_kics_scanner_enabled";
    static final String KEY_CONTAINERS = "cx_containers_scanner_enabled";
    static final String KEY_SEVERITY_THRESHOLD = "cx_severity_threshold";
    static final String KEY_UPDATED_AT = "cx_updated_at";

    private static final String LINE_SEPARATOR = "\n";
    private static final String TEMP_SUFFIX = ".tmp";
    private static final long RETRY_DELAY_MILLIS = 100L;

    /** Outcome of {@link #write(JetBrainsOnboardingValues, Path, Instant)}. */
    public enum Result {
        WRITTEN,
        UNCHANGED,
        ERROR
    }

    private JetBrainsOnboardingWriter() {
    }

    /** {@code <user home>/.checkmarx/cx-onboarding-jetbrains.properties}. */
    public static @NotNull Path defaultFile() {
        return Paths.get(System.getProperty("user.home"), DIRECTORY_NAME, FILE_NAME);
    }

    /** Writes the default file now. */
    public static @NotNull Result write(@NotNull JetBrainsOnboardingValues values) {
        return write(values, defaultFile(), Instant.now());
    }

    /**
     * Writes {@code values} to {@code file} unless the file already says the same thing.
     *
     * @param file destination; its directory is created when missing
     * @param now  the value of {@code cx_updated_at}
     */
    public static @NotNull Result write(@NotNull JetBrainsOnboardingValues values, @NotNull Path file, @NotNull Instant now) {
        Path temp = null;
        try {
            String content = render(values, now);
            String existing = readExisting(file);
            if (existing != null && withoutTimestamp(existing).equals(withoutTimestamp(content))) {
                return Result.UNCHANGED;
            }
            Path directory = file.toAbsolutePath().getParent();
            Files.createDirectories(directory);
            temp = Files.createTempFile(directory, "." + FILE_NAME + ".", TEMP_SUFFIX);
            Files.write(temp, content.getBytes(StandardCharsets.UTF_8));
            moveIntoPlace(temp, file);
            temp = null;
            LOGGER.info(String.format("RTS: Updated %s (self-healing %s, severity threshold %s)", file,
                    values.isSelfHealingEnabled() ? "enabled" : "disabled", values.getSeverityThreshold()));
            return Result.WRITTEN;
        } catch (IOException | RuntimeException e) {
            LOGGER.warn(String.format("RTS: Failed to write %s", file), e);
            return Result.ERROR;
        } finally {
            deleteQuietly(temp);
        }
    }

    /** The file content for {@code values}. Visible for tests. */
    static @NotNull String render(@NotNull JetBrainsOnboardingValues values, @NotNull Instant now) {
        return String.join(LINE_SEPARATOR,
                KEY_SCHEMA_VERSION + "=" + SCHEMA_VERSION,
                KEY_SELF_HEALING + "=" + values.isSelfHealingEnabled(),
                KEY_ASCA + "=" + values.isAscaEnabled(),
                KEY_SCA + "=" + values.isScaEnabled(),
                KEY_SECRET + "=" + values.isSecretEnabled(),
                KEY_KICS + "=" + values.isKicsEnabled(),
                KEY_CONTAINERS + "=" + values.isContainersEnabled(),
                KEY_SEVERITY_THRESHOLD + "=" + values.getSeverityThreshold(),
                KEY_UPDATED_AT + "=" + now) + LINE_SEPARATOR;
    }

    private static String readExisting(Path file) {
        try {
            return Files.exists(file) ? new String(Files.readAllBytes(file), StandardCharsets.UTF_8) : null;
        } catch (IOException e) {
            LOGGER.debug("RTS: Could not read the existing onboarding file, it will be rewritten.", e);
            return null;
        }
    }

    private static String withoutTimestamp(String content) {
        return Arrays.stream(content.split("\\r?\\n"))
                .map(String::trim)
                .filter(line -> !line.isEmpty())
                .filter(line -> !line.startsWith(KEY_UPDATED_AT + "="))
                .collect(Collectors.joining(LINE_SEPARATOR));
    }

    /** Atomic where the file system supports it; one retry for a reader that holds the file open (Windows). */
    private static void moveIntoPlace(Path temp, Path file) throws IOException {
        try {
            move(temp, file);
        } catch (IOException first) {
            LOGGER.debug("RTS: Moving the onboarding file failed, retrying once.", first);
            try {
                Thread.sleep(RETRY_DELAY_MILLIS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw first;
            }
            move(temp, file);
        }
    }

    private static void move(Path temp, Path file) throws IOException {
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path temp) {
        if (temp == null) {
            return;
        }
        try {
            Files.deleteIfExists(temp);
        } catch (IOException e) {
            LOGGER.debug("RTS: Could not delete the temporary onboarding file " + temp, e);
        }
    }
}
