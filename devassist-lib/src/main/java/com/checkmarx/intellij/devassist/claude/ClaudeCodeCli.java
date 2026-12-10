package com.checkmarx.intellij.devassist.claude;

import com.intellij.openapi.util.SystemInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Finds and runs the Claude Code CLI for the Checkmarx Dev Assist plugin install. Only plugin-management
 * commands are run here; Checkmarx One calls still go through the cx CLI wrapper. Never call this on the EDT.
 * <p>
 * Lookup follows the VS Code extension: {@code claude} on the PATH. The IDE's PATH can miss the install folder
 * of the native installer, so {@code ~/.local/bin} is checked too. On Windows only {@code claude.exe} is looked for.
 */
final class ClaudeCodeCli {

    private ClaudeCodeCli() {
    }

    /** The exit result and the combined stdout/stderr of one run. */
    static final class Result {
        final boolean ok;
        final String output;

        Result(boolean ok, String output) {
            this.ok = ok;
            this.output = output;
        }
    }

    /** True when the Claude Code CLI executable can be found. */
    static boolean isAvailable() {
        return find() != null;
    }

    /** The path of the Claude Code CLI, or null when it is not installed. */
    static @Nullable String find() {
        return findIn(System.getenv("PATH"), System.getProperty("user.home"), SystemInfo.isWindows);
    }

    /** Pure lookup, for tests: the PATH entries first, then ~/.local/bin (the native installer's folder). */
    static @Nullable String findIn(@Nullable String pathEnv, @Nullable String homeDir, boolean windows) {
        List<String> names = windows ? Arrays.asList("claude.exe") : Arrays.asList("claude");
        List<String> dirs = new ArrayList<>();
        if (pathEnv != null) {
            dirs.addAll(Arrays.asList(pathEnv.split(File.pathSeparator)));
        }
        if (homeDir != null) {
            dirs.add(Paths.get(homeDir, ".local", "bin").toString());
        }
        for (String dir : dirs) {
            if (dir == null || dir.isBlank()) {
                continue;
            }
            for (String name : names) {
                Path candidate = Paths.get(dir.trim(), name);
                if (candidate.toFile().isFile()) {
                    return candidate.toString();
                }
            }
        }
        return null;
    }

    static @NotNull Result run(long timeoutSeconds, String... args) throws IOException, InterruptedException {
        String executable = find();
        if (executable == null) {
            throw new IOException("Claude Code CLI not found");
        }
        List<String> command = new ArrayList<>();
        command.add(executable);
        command.addAll(Arrays.asList(args));

        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
            }
        }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            return new Result(false, output.toString());
        }
        return new Result(process.exitValue() == 0, output.toString());
    }
}
