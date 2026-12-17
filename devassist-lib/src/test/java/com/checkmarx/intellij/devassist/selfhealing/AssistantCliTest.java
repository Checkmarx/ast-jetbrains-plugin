package com.checkmarx.intellij.devassist.selfhealing;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AssistantCliTest {

    private static final long TIMEOUT_SECONDS = 5;
    private static final Pattern PID = Pattern.compile("^pid=(\\d+)$", Pattern.MULTILINE);
    private static final Pattern CHILD_PID = Pattern.compile("^child=(\\d+)$", Pattern.MULTILINE);

    public static final class Child {
        public static void main(String[] args) throws Exception {
            switch (args[0]) {
                case "echo":
                    System.out.println(args[1]);
                    System.exit(Integer.parseInt(args[2]));
                    break;
                case "hang":
                    System.out.println("pid=" + ProcessHandle.current().pid());
                    System.out.flush();
                    Thread.sleep(120_000);
                    break;
                case "hang-with-child":
                    Process child = new ProcessBuilder(javaBinary(), "-cp", classesDir(), Child.class.getName(), "hang")
                            .inheritIO().start();
                    System.out.println("pid=" + ProcessHandle.current().pid());
                    System.out.println("child=" + child.pid());
                    System.out.flush();
                    Thread.sleep(120_000);
                    break;
                default:
                    throw new IllegalArgumentException(args[0]);
            }
        }
    }

    private static String javaBinary() {
        return Paths.get(System.getProperty("java.home"), "bin", "java").toString();
    }

    private static String classesDir() throws URISyntaxException {
        String resource = Child.class.getName().replace('.', '/') + ".class";
        Path root = Paths.get(Child.class.getClassLoader().getResource(resource).toURI());
        for (int i = 0; i < resource.split("/").length; i++) {
            root = root.getParent();
        }
        return root.toString();
    }

    private static List<String> childCommand(String... args) throws URISyntaxException {
        List<String> command = new ArrayList<>(Arrays.asList(javaBinary(), "-cp", classesDir(), Child.class.getName()));
        command.addAll(Arrays.asList(args));
        return command;
    }

    private static long pidIn(Pattern pattern, String output) {
        Matcher matcher = pattern.matcher(output);
        assertTrue(matcher.find(), "the child should have printed its pid before the timeout, output: " + output);
        return Long.parseLong(matcher.group(1));
    }

    private static boolean isAlive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    private static void assertGone(long pid) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (isAlive(pid) && System.nanoTime() < deadline) {
            Thread.sleep(100);
        }
        assertFalse(isAlive(pid), "process " + pid + " should have been terminated");
    }

    @Test
    @DisplayName("execute_ReturnsTheOutputAndOkWhenTheProcessSucceeds")
    void execute_ReturnsTheOutputAndOkWhenTheProcessSucceeds() throws Exception {
        AssistantCli.Result result = AssistantCli.execute(childCommand("echo", "all good", "0"), TIMEOUT_SECONDS * 4, TimeUnit.SECONDS);

        assertTrue(result.ok);
        assertFalse(result.timedOut);
        assertTrue(result.output.contains("all good"), result.output);
    }

    @Test
    @DisplayName("execute_ReportsAFailureWithoutATimeoutWhenTheProcessExitsNonZero")
    void execute_ReportsAFailureWithoutATimeoutWhenTheProcessExitsNonZero() throws Exception {
        AssistantCli.Result result = AssistantCli.execute(childCommand("echo", "it broke", "3"), TIMEOUT_SECONDS * 4, TimeUnit.SECONDS);

        assertFalse(result.ok);
        assertFalse(result.timedOut);
        assertTrue(result.output.contains("it broke"), result.output);
    }

    @Test
    @DisplayName("execute_StopsAProcessThatNeverFinishesAfterTheTimeout")
    void execute_StopsAProcessThatNeverFinishesAfterTheTimeout() throws Exception {
        long start = System.nanoTime();

        AssistantCli.Result result = assertTimeoutPreemptively(Duration.ofSeconds(60),
                () -> AssistantCli.execute(childCommand("hang"), TIMEOUT_SECONDS, TimeUnit.SECONDS));

        long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertFalse(result.ok);
        assertTrue(result.timedOut);
        assertTrue(elapsedMillis >= TimeUnit.SECONDS.toMillis(TIMEOUT_SECONDS) - 500,
                "the timeout must be waited for, took " + elapsedMillis + " ms");
        assertGone(pidIn(PID, result.output));
    }

    @Test
    @DisplayName("execute_AlsoStopsTheProcessesTheCliStarted")
    void execute_AlsoStopsTheProcessesTheCliStarted() throws Exception {
        AssistantCli.Result result = assertTimeoutPreemptively(Duration.ofSeconds(60),
                () -> AssistantCli.execute(childCommand("hang-with-child"), TIMEOUT_SECONDS, TimeUnit.SECONDS));

        assertTrue(result.timedOut);
        assertGone(pidIn(PID, result.output));
        assertGone(pidIn(CHILD_PID, result.output));
    }

    @Test
    @DisplayName("execute_FailsWhenTheExecutableCannotBeStarted")
    void execute_FailsWhenTheExecutableCannotBeStarted() {
        List<String> missing = new ArrayList<>();
        missing.add(Paths.get(System.getProperty("java.io.tmpdir"), "no-such-cli").toString());

        assertThrows(IOException.class, () -> AssistantCli.execute(missing, TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }

    @Test
    @DisplayName("findIn_FindsTheFirstExecutableOnPathOrInLocalBin")
    void findIn_FindsTheFirstExecutableOnPathOrInLocalBin(@TempDir Path tmp) throws IOException {
        Path onPath = Files.createDirectories(tmp.resolve("path"));
        Path home = tmp.resolve("home");
        Path localBin = Files.createDirectories(home.resolve(".local").resolve("bin"));
        Files.createFile(localBin.resolve("codex"));
        Files.createFile(onPath.resolve("codex.cmd"));
        Files.createFile(onPath.resolve("codex.exe"));

        assertEquals(onPath.resolve("codex.exe").toString(),
                AssistantCli.findIn(onPath.toString(), home.toString(), Arrays.asList("codex.exe", "codex.cmd")));
        assertEquals(localBin.resolve("codex").toString(),
                AssistantCli.findIn(tmp.resolve("empty").toString(), home.toString(), Arrays.asList("codex")));
        assertNull(AssistantCli.findIn(tmp.resolve("empty").toString(), tmp.resolve("nohome").toString(), Arrays.asList("codex")));
        assertNull(AssistantCli.findIn(null, null, Arrays.asList("codex")));
    }
}
