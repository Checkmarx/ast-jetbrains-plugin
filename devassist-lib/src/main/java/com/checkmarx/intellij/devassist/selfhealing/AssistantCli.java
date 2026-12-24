package com.checkmarx.intellij.devassist.selfhealing;

import com.checkmarx.intellij.common.utils.Utils;
import com.intellij.openapi.diagnostic.Logger;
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
 * Finds and runs an AI agent's CLI (Claude Code, Codex, ...) for the Checkmarx Dev Assist plugin install. Only
 * plugin-management commands are run here; Checkmarx One calls still go through the cx CLI wrapper. Never call
 * this on the EDT.
 * <p>
 * Lookup follows the VS Code extension: the agent's executable on the PATH. The IDE's PATH can miss the install
 * folder of a native installer, so {@code ~/.local/bin} is checked too.
 */
final class AssistantCli {

    private static final Logger LOG = Utils.getLogger(AssistantCli.class);
    private static final long OUTPUT_DRAIN_MILLIS = 2_000;
    private static final long KILL_WAIT_SECONDS = 5;

    private AssistantCli() {
    }

    /** The exit result and the combined stdout/stderr of one run. */
    static final class Result {
        final boolean ok;
        final boolean timedOut;
        final String output;

        Result(boolean ok, boolean timedOut, String output) {
            this.ok = ok;
            this.timedOut = timedOut;
            this.output = output;
        }
    }

    /** True when the agent's CLI executable can be found. */
    static boolean isAvailable(SelfHealingAssistant assistant) {
        return find(assistant) != null;
    }

    /** The path of the agent's CLI, or null when it is not installed. */
    static @Nullable String find(SelfHealingAssistant assistant) {
        return findIn(System.getenv("PATH"), System.getProperty("user.home"),
                assistant.getExecutables(SystemInfo.isWindows));
    }

    /** Pure lookup, for tests: the PATH entries first, then ~/.local/bin (the native installer's folder). */
    static @Nullable String findIn(@Nullable String pathEnv, @Nullable String homeDir, List<String> names) {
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

    static @NotNull Result run(SelfHealingAssistant assistant, long timeoutSeconds, List<String> args)
            throws IOException, InterruptedException {
        String executable = find(assistant);
        if (executable == null) {
            throw new IOException(assistant.getName() + " CLI not found");
        }
        List<String> command = new ArrayList<>();
        command.add(executable);
        command.addAll(args);
        return execute(command, timeoutSeconds, TimeUnit.SECONDS);
    }

    static @NotNull Result execute(List<String> command, long timeout, TimeUnit unit)
            throws IOException, InterruptedException {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        StringBuffer output = new StringBuffer();
        Thread reader = new Thread(() -> readOutput(process, output), "Checkmarx-Assistant-CLI-output");
        reader.setDaemon(true);
        reader.start();

        boolean finished = false;
        try {
            finished = process.waitFor(timeout, unit);
        } finally {
            if (!finished) {
                terminate(process);
            }
            drain(process, reader);
        }
        if (!finished) {
            return new Result(false, true, output.toString());
        }
        return new Result(process.exitValue() == 0, false, output.toString());
    }

    private static void readOutput(Process process, StringBuffer output) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append('\n');
            }
        } catch (IOException e) {
            LOG.debug("CLI output stream closed: " + e.getMessage());
        }
    }

    private static void terminate(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            process.waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void drain(Process process, Thread reader) {
        try {
            reader.join(OUTPUT_DRAIN_MILLIS);
            if (reader.isAlive()) {
                process.getInputStream().close();
                reader.join(OUTPUT_DRAIN_MILLIS);
            }
        } catch (IOException e) {
            LOG.debug("Could not close the CLI output stream: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
