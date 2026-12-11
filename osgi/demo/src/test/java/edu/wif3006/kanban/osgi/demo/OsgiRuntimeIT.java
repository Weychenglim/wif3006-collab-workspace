package edu.wif3006.kanban.osgi.demo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import static org.junit.jupiter.api.Assertions.*;

class OsgiRuntimeIT {
    private static final Path PROVIDER = Path.of("target/bundles/kanban-osgi-service.jar");
    private static final Path CONSUMER = Path.of("target/kanban-osgi-demo.jar");
    private static final String SERVICE = "edu.wif3006.kanban.osgi.KanbanService";
    @TempDir Path storage;

    @Test
    void liveFrameworkWiresSeparateBundlesAndRunsAllWorkflows() throws Exception {
        try (OsgiRuntime runtime = start(Map.of())) {
            runtime.provider().start();
            runtime.consumer().start();
            assertEquals(Bundle.ACTIVE, runtime.provider().getState());
            assertEquals(Bundle.ACTIVE, runtime.consumer().getState());
            assertSame(runtime.provider(), FrameworkUtil.getBundle(runtime.consumer().loadClass(SERVICE)));
            assertSame(runtime.consumer(), FrameworkUtil.getBundle(
                    runtime.consumer().loadClass("edu.wif3006.kanban.osgi.demo.DemoActivator")));
            assertNotSame(runtime.provider().loadClass(SERVICE), Class.forName(SERVICE));

            String output = runtime.runDemo();
            assertTrue(output.contains("Board created, renamed, listed and archived"));
            assertTrue(output.contains("Card created, renamed and deleted"));
            assertTrue(output.contains("Full column blocked the move; retry succeeded"));
            assertTrue(output.contains("Workload warning preserved the assignee; confirmation saved"));
            assertTrue(output.contains("Overdue cards 1 -> 0"));
            assertTrue(output.contains("Completion 0% -> 33%"));
        }
    }

    @Test
    void consumerRecoversWhenProviderStartsLateAndRestarts() throws Exception {
        try (OsgiRuntime runtime = start(Map.of())) {
            runtime.consumer().start();
            var consumerContext = runtime.consumer().getBundleContext();
            assertNull(consumerContext.getServiceReference(SERVICE));
            assertTrue(runtime.runDemo().contains("Kanban service unavailable"));
            runtime.provider().start();
            var reference = consumerContext.getServiceReference(SERVICE);
            assertNotNull(reference);
            assertSame(runtime.provider(), reference.getBundle());
            assertTrue(runtime.runDemo().contains("retry succeeded"));
            runtime.provider().stop();
            assertEquals(Bundle.ACTIVE, runtime.consumer().getState());
            assertNull(consumerContext.getServiceReference(SERVICE));
            assertTrue(runtime.runDemo().contains("Kanban service unavailable"));
            runtime.provider().start();
            assertNotEquals(reference, consumerContext.getServiceReference(SERVICE));
            assertTrue(runtime.runDemo().contains("retry succeeded"));
            runtime.consumer().stop();
            assertNull(runtime.framework().getBundleContext().getServiceReference(Callable.class));
        }
    }

    @Test
    void frameworkPropertiesAreAppliedAndInvalidLimitsAreRejected() throws Exception {
        try (OsgiRuntime runtime = start(Map.of("kanban.demo.workload", "1", "kanban.demo.wip", "3"))) {
            runtime.provider().start();
            runtime.consumer().start();
            String output = runtime.runDemo();
            assertTrue(output.contains("In Progress limit 3, workload threshold 1"));
            assertTrue(output.contains("retry succeeded"));
        }
        try (OsgiRuntime runtime = OsgiRuntime.start(PROVIDER, CONSUMER, storage.resolve("invalid"),
                Map.of("kanban.demo.wip", "0"))) {
            runtime.provider().start();
            runtime.consumer().start();
            assertThrows(IllegalArgumentException.class, runtime::runDemo);
        }
    }

    @Test
    void bundlesExcludeSpringClasses() throws Exception {
        try (var provider = new JarFile(PROVIDER.toFile()); var consumer = new JarFile(CONSUMER.toFile())) {
            assertNotNull(provider.getEntry("edu/wif3006/kanban/KanbanBoard.class"));
            assertNull(provider.getEntry("edu/wif3006/kanban/web/BoardController.class"));
            assertNull(consumer.getEntry("edu/wif3006/kanban/KanbanBoard.class"));
        }
    }

    @Test
    void runnableJarFindsItsBundlesFromAnotherWorkingDirectory() throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        if (Files.exists(java.resolveSibling("java.exe"))) {
            java = java.resolveSibling("java.exe");
        }
        Path log = storage.resolve("console.log");
        var process = new ProcessBuilder(java.toString(), "-Dkanban.demo.wip=1", "-jar",
                CONSUMER.toAbsolutePath().toString())
                .directory(storage.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Standalone OSGi demo timed out");
            String output = Files.readString(log);
            assertEquals(0, process.exitValue(), output);
            assertTrue(output.contains("In Progress limit 1, workload threshold 2"), output);
            assertTrue(output.contains("Kanban service unavailable"), output);
            assertTrue(output.contains("Provider restarted."), output);
            assertEquals(2, output.lines().filter("Overdue cards 1 -> 0"::equals).count());
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private OsgiRuntime start(Map<String, String> options) throws Exception {
        return OsgiRuntime.start(PROVIDER, CONSUMER, storage.resolve("felix"), options);
    }
}
