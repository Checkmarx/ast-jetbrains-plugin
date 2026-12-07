package com.checkmarx.intellij.devassist.test.selfhealing;

import com.checkmarx.intellij.devassist.selfhealing.JetBrainsOnboardingValues;
import com.checkmarx.intellij.devassist.selfhealing.JetBrainsOnboardingWriter;
import com.checkmarx.intellij.devassist.selfhealing.JetBrainsOnboardingWriter.Result;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The JetBrains onboarding file: its name, its content (same schema as the VS Code file) and how it is written.
 */
class JetBrainsOnboardingWriterTest {

    private static final Instant T1 = Instant.parse("2026-12-07T10:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-07T11:00:00Z");

    @TempDir
    Path temp;

    private static JetBrainsOnboardingValues.JetBrainsOnboardingValuesBuilder values() {
        return JetBrainsOnboardingValues.builder().severityThreshold("high");
    }

    private Path file() {
        return temp.resolve(".checkmarx").resolve(JetBrainsOnboardingWriter.FILE_NAME).normalize();
    }

    private static String read(Path file) throws IOException {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }

    @Test
    void fileName_IsTheJetBrainsFile_NotTheVsCodeFile() {
        assertEquals("cx-onboarding-jetbrains.properties", JetBrainsOnboardingWriter.FILE_NAME);
        assertEquals(".checkmarx", JetBrainsOnboardingWriter.DIRECTORY_NAME);
        Path defaultFile = JetBrainsOnboardingWriter.defaultFile();
        assertEquals("cx-onboarding-jetbrains.properties", defaultFile.getFileName().toString());
        assertEquals(".checkmarx", defaultFile.getParent().getFileName().toString());
        assertEquals(Path.of(System.getProperty("user.home")).normalize(), defaultFile.getParent().getParent().normalize());
    }

    @Test
    void write_ProducesTheSharedSchema() throws IOException {
        JetBrainsOnboardingValues on = values().selfHealingEnabled(true).ascaEnabled(true).scaEnabled(true)
                .secretEnabled(false).kicsEnabled(true).containersEnabled(false).severityThreshold("critical").build();

        assertEquals(Result.WRITTEN, JetBrainsOnboardingWriter.write(on, file(), T1));

        assertEquals("cx_schema_version=1\n"
                + "cx_self_healing_enabled=true\n"
                + "cx_asca_scanner_enabled=true\n"
                + "cx_sca_scanner_enabled=true\n"
                + "cx_secret_scanner_enabled=false\n"
                + "cx_kics_scanner_enabled=true\n"
                + "cx_containers_scanner_enabled=false\n"
                + "cx_severity_threshold=critical\n"
                + "cx_updated_at=2026-12-07T10:00:00Z\n", read(file()));
    }

    @Test
    void write_DefaultValuesAreAllOff() throws IOException {
        JetBrainsOnboardingWriter.write(values().build(), file(), T1);

        String content = read(file());
        assertTrue(content.contains("cx_self_healing_enabled=false\n"));
        for (String key : List.of("asca", "sca", "secret", "kics", "containers")) {
            assertTrue(content.contains("cx_" + key + "_scanner_enabled=false\n"), key);
        }
    }

    @Test
    void write_CreatesTheDirectory() {
        assertFalse(Files.exists(file().getParent()));

        assertEquals(Result.WRITTEN, JetBrainsOnboardingWriter.write(values().build(), file(), T1));

        assertTrue(Files.isRegularFile(file()));
    }

    @Test
    void write_SkipsAWriteThatOnlyChangesTheTimestamp() throws IOException {
        JetBrainsOnboardingWriter.write(values().selfHealingEnabled(true).build(), file(), T1);
        String first = read(file());

        assertEquals(Result.UNCHANGED, JetBrainsOnboardingWriter.write(values().selfHealingEnabled(true).build(), file(), T2));

        assertEquals(first, read(file()));
    }

    @Test
    void write_RewritesWhenAValueChanges() throws IOException {
        JetBrainsOnboardingWriter.write(values().selfHealingEnabled(true).build(), file(), T1);

        assertEquals(Result.WRITTEN, JetBrainsOnboardingWriter.write(values().selfHealingEnabled(false).build(), file(), T2));

        String content = read(file());
        assertTrue(content.contains("cx_self_healing_enabled=false\n"));
        assertTrue(content.contains("cx_updated_at=2026-12-07T11:00:00Z\n"));
    }

    @Test
    void write_RewritesWhenTheSeverityThresholdChanges() throws IOException {
        JetBrainsOnboardingWriter.write(values().severityThreshold("high").build(), file(), T1);

        assertEquals(Result.WRITTEN, JetBrainsOnboardingWriter.write(values().severityThreshold("low").build(), file(), T2));

        assertTrue(read(file()).contains("cx_severity_threshold=low\n"));
    }

    @Test
    void write_TreatsAHandEditedFileWithCrlfAndATimestampOnlyDifferenceAsUnchanged() throws IOException {
        JetBrainsOnboardingWriter.write(values().build(), file(), T1);
        String crlf = read(file()).replace("2026-12-07T10:00:00Z", "1999-01-01T00:00:00Z").replace("\n", "\r\n");
        Files.write(file(), crlf.getBytes(StandardCharsets.UTF_8));

        assertEquals(Result.UNCHANGED, JetBrainsOnboardingWriter.write(values().build(), file(), T2));
    }

    @Test
    void write_RepairsAFileSomeoneChanged() throws IOException {
        JetBrainsOnboardingWriter.write(values().selfHealingEnabled(false).build(), file(), T1);
        Files.write(file(), "cx_self_healing_enabled=true\n".getBytes(StandardCharsets.UTF_8));

        assertEquals(Result.WRITTEN, JetBrainsOnboardingWriter.write(values().selfHealingEnabled(false).build(), file(), T2));

        assertTrue(read(file()).contains("cx_self_healing_enabled=false\n"));
    }

    @Test
    void write_LeavesNoTemporaryFilesBehind() throws IOException {
        JetBrainsOnboardingWriter.write(values().selfHealingEnabled(true).build(), file(), T1);
        JetBrainsOnboardingWriter.write(values().selfHealingEnabled(false).build(), file(), T2);

        try (Stream<Path> entries = Files.list(file().getParent())) {
            List<String> names = entries.map(p -> p.getFileName().toString()).collect(Collectors.toList());
            assertEquals(List.of(JetBrainsOnboardingWriter.FILE_NAME), names);
        }
    }

    @Test
    void write_ReportsAnErrorInsteadOfThrowing() throws IOException {
        // The directory that should hold the file is a regular file.
        Path blocker = temp.resolve("blocker");
        Files.write(blocker, new byte[]{1});

        assertEquals(Result.ERROR, JetBrainsOnboardingWriter.write(values().build(), blocker.resolve("x").resolve("f.properties"), T1));
    }

    @Test
    void write_NeverContainsCredentials() throws IOException {
        JetBrainsOnboardingWriter.write(values().selfHealingEnabled(true).build(), file(), T1);

        String content = read(file()).toLowerCase();
        for (String forbidden : List.of("token", "apikey", "api_key", "secret=", "password", "tenant", "base_uri", "http")) {
            assertFalse(content.contains(forbidden), forbidden);
        }
    }

    @Test
    void write_StaysUnderTheReadersEightKilobyteLimit() throws IOException {
        JetBrainsOnboardingWriter.write(values().selfHealingEnabled(true).ascaEnabled(true).build(), file(), T1);

        assertTrue(Files.size(file()) < 8192);
    }
}
