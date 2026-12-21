package com.yuelei.appforge.workspace;

import static org.junit.jupiter.api.Assertions.*;
import org.h2.jdbcx.JdbcDataSource;
import org.h2.tools.Server;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import reactor.core.publisher.Flux;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.IdentityHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Process-kill recovery with production services and a controlled model, not real MySQL acceptance. */
@Timeout(35)
class Week9LeaseProcessTest {
    @TempDir Path root;
    private final Map<Process, Path> processLogs = new IdentityHashMap<>();

    @AfterEach
    void retainProcessEvidence() throws Exception {
        Path evidence = Path.of("target/week9-evidence/lease-process");
        Files.createDirectories(evidence);
        for (Path log : processLogs.values())
            if (Files.isRegularFile(log)) Files.copy(log, evidence.resolve(log.getFileName()),
                    StandardCopyOption.REPLACE_EXISTING);
    }

    @Test
    void killedJvmExpiresBeforeNewJvmCanCommitAndOldResultIsRejected() throws Exception {
        var f = fixture();
        f.snapshot("baseline", "<h1>old</h1>");
        byte[] original = Files.readAllBytes(f.store.versionDir(f.id, 1).resolve("index.html"));
        Server server = Server.createTcpServer("-tcpPort", "0").start();
        Process first = null;
        Process second = null;
        try {
            first = start(f, server, "wait");
            await(() -> "GENERATING".equals(f.workspace.requireApp(f.id).getGenerationStatus()), 10);
            var running = f.workspace.requireApp(f.id);
            String oldToken = running.getGenerationToken();
            long oldGeneration = running.getLeaseGeneration();
            f.generation(Flux.never()).recoverInterrupted();
            assertEquals(oldToken, f.workspace.requireApp(f.id).getGenerationToken(),
                    "Starting another instance must not reset a live lease");
            assertThrows(RuntimeException.class,
                    () -> f.generation(Flux.never()).generate(f.workspace.requireApp(f.id), "racing")
                            .blockLast(Duration.ofSeconds(3)));
            first.destroyForcibly();
            assertTrue(first.waitFor(5, TimeUnit.SECONDS));
            assertEquals("GENERATING", f.workspace.requireApp(f.id).getGenerationStatus());
            await(() -> {
                var lease = f.workspace.requireApp(f.id).getLeaseUntil();
                LocalDateTime now = f.jdbc.queryForObject("SELECT NOW()", LocalDateTime.class);
                return lease != null && !lease.isAfter(now);
            }, 8);
            second = start(f, server, "complete");
            assertTrue(second.waitFor(15, TimeUnit.SECONDS));
            assertEquals(0, second.exitValue());
            assertEquals(2, f.workspace.requireApp(f.id).getCurrentVersion());
            assertThrows(RuntimeException.class, () -> f.workspace.complete(f.id, oldToken,
                    oldGeneration, 1, Map.of("index.html", "stale", "style.css", "", "script.js", ""), "late"));
            assertArrayEquals(original, Files.readAllBytes(f.store.versionDir(f.id, 1).resolve("index.html")));
        } finally {
            stop(first); stop(second); server.stop();
        }
    }

    @Test
    void cancelFromAnotherInstanceStopsTheChildJvmWithoutCreatingAVersion() throws Exception {
        var f = fixture();
        f.snapshot("baseline", "<h1>old</h1>");
        Server server = Server.createTcpServer("-tcpPort", "0").start();
        Process process = null;
        try {
            process = start(f, server, "wait");
            await(() -> "GENERATING".equals(f.workspace.requireApp(f.id).getGenerationStatus()), 10);
            f.generation(Flux.never()).stop(f.id, f.owner);
            assertTrue(process.waitFor(10, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
            assertEquals("STOPPED", f.workspace.requireApp(f.id).getGenerationStatus());
            assertEquals(1, f.workspace.requireApp(f.id).getCurrentVersion());
            assertEquals(1, f.workspace.versions(f.id, f.owner).size());
        } finally { stop(process); server.stop(); }
    }

    private AppWorkspaceTest fixture() {
        var fixture = new AppWorkspaceTest();
        fixture.root = root;
        fixture.setup();
        return fixture;
    }

    private Process start(AppWorkspaceTest fixture, Server server, String mode) throws Exception {
        String local = ((JdbcDataSource) fixture.jdbc.getDataSource()).getURL();
        String url = "jdbc:h2:tcp://127.0.0.1:" + server.getPort() + "/" + local.substring("jdbc:h2:".length());
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        Path arguments = Files.createTempFile(root, "process-", ".args");
        Files.writeString(arguments, "-cp\n" + quote(classpath) + "\n"
                + Week9LeaseProcessWorker.class.getName() + "\n" + quote(url) + "\n"
                + quote(root.toAbsolutePath().toString()) + "\n" + fixture.id + "\n" + mode + "\n",
                StandardCharsets.UTF_8);
        String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        Path log = Files.createTempFile(root, "process-", ".log");
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", executable).toString(),
                "@" + arguments).redirectErrorStream(true)
                .redirectOutput(log.toFile()).start();
        processLogs.put(process, log);
        return process;
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static void await(BooleanSupplier condition, int seconds) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(30);
        }
        fail("Timed out waiting for child JVM state");
    }

    private static void stop(Process process) throws Exception {
        if (process != null && process.isAlive()) {
            process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS);
        }
    }
}
