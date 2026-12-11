package edu.wif3006.docs.osgi.demo;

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

class DocsOsgiRuntimeIT {
    private static final Path PROVIDER = Path.of("target/bundles/docs-osgi-service.jar");
    private static final Path CONSUMER = Path.of("target/docs-osgi-demo.jar");
    private static final String SERVICE = "edu.wif3006.docs.osgi.DocumentHubService";
    @TempDir Path storage;

    @Test
    void liveFrameworkWiresSeparateBundlesAndRunsAllUseCases() throws Exception {
        try (OsgiRuntime runtime = start(Map.of())) {
            runtime.provider().start();
            runtime.consumer().start();
            assertEquals(Bundle.ACTIVE, runtime.provider().getState());
            assertEquals(Bundle.ACTIVE, runtime.consumer().getState());
            assertSame(runtime.provider(), FrameworkUtil.getBundle(runtime.consumer().loadClass(SERVICE)));
            assertSame(runtime.consumer(), FrameworkUtil.getBundle(
                    runtime.consumer().loadClass("edu.wif3006.docs.osgi.demo.DemoActivator")));
            assertNotSame(runtime.provider().loadClass(SERVICE), Class.forName(SERVICE));

            String output = runtime.runDemo();
            assertTrue(output.contains("UC-4.1 stale save refused: DOCUMENT_CHANGED"));
            assertTrue(output.contains("UC-4.2 restoring current version refused: ALREADY_CURRENT"));
            assertTrue(output.contains("UC-4.3 cam sharing refused: NOT_OWNER"));
            assertTrue(output.contains("UC-4.4 ben resolved the comment"));
            assertTrue(output.contains("UC-4.5 cam resubmitted, amy approved: APPROVED"));
            assertTrue(output.contains("UC-4.5 approving own submission refused: SELF_APPROVAL"));
            assertTrue(output.contains("All five use cases passed"));
        }
    }

    @Test
    void consumerRecoversWhenProviderStartsLateAndRestarts() throws Exception {
        try (OsgiRuntime runtime = start(Map.of())) {
            runtime.consumer().start();
            var consumerContext = runtime.consumer().getBundleContext();
            assertNull(consumerContext.getServiceReference(SERVICE));
            assertTrue(runtime.runDemo().contains("Document hub service unavailable"));
            runtime.provider().start();
            var reference = consumerContext.getServiceReference(SERVICE);
            assertNotNull(reference);
            assertSame(runtime.provider(), reference.getBundle());
            assertTrue(runtime.runDemo().contains("All five use cases passed"));
            runtime.provider().stop();
            assertEquals(Bundle.ACTIVE, runtime.consumer().getState());
            assertNull(consumerContext.getServiceReference(SERVICE));
            assertTrue(runtime.runDemo().contains("Document hub service unavailable"));
            runtime.provider().start();
            assertNotEquals(reference, consumerContext.getServiceReference(SERVICE));
            assertTrue(runtime.runDemo().contains("All five use cases passed"));
            runtime.consumer().stop();
            assertNull(runtime.framework().getBundleContext().getServiceReference(Callable.class));
        }
    }

    @Test
    void frameworkPropertyChoosesApproverAndInvalidApproverIsRejected() throws Exception {
        try (OsgiRuntime runtime = start(Map.of("docs.demo.approver", "cam"))) {
            runtime.provider().start();
            runtime.consumer().start();
            String output = runtime.runDemo();
            assertTrue(output.contains("Approver: cam, collaborator: amy"));
            assertTrue(output.contains("All five use cases passed"));
        }
        try (OsgiRuntime runtime = OsgiRuntime.start(PROVIDER, CONSUMER, storage.resolve("invalid"),
                Map.of("docs.demo.approver", "ben"))) {
            runtime.provider().start();
            runtime.consumer().start();
            assertThrows(IllegalArgumentException.class, runtime::runDemo);
        }
    }

    @Test
    void bundlesExcludeSpringClasses() throws Exception {
        try (var provider = new JarFile(PROVIDER.toFile()); var consumer = new JarFile(CONSUMER.toFile())) {
            assertNotNull(provider.getEntry("edu/wif3006/docs/SharedDocument.class"));
            assertNull(provider.getEntry("edu/wif3006/docs/web/DocumentController.class"));
            assertNull(provider.getEntry("edu/wif3006/kanban/KanbanBoard.class"));
            assertNull(consumer.getEntry("edu/wif3006/docs/SharedDocument.class"));
            assertTrue(provider.stream().noneMatch(entry -> entry.getName().startsWith("org/springframework")));
            assertTrue(consumer.stream().noneMatch(entry -> entry.getName().startsWith("org/springframework")));
        }
    }

    @Test
    void runnableJarFindsItsBundlesFromAnotherWorkingDirectory() throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        if (Files.exists(java.resolveSibling("java.exe"))) {
            java = java.resolveSibling("java.exe");
        }
        Path log = storage.resolve("console.log");
        var process = new ProcessBuilder(java.toString(), "-jar", CONSUMER.toAbsolutePath().toString())
                .directory(storage.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Standalone OSGi demo timed out");
            String output = Files.readString(log);
            assertEquals(0, process.exitValue(), output);
            assertTrue(output.contains("Document hub service unavailable"), output);
            assertTrue(output.contains("Provider restarted."), output);
            assertEquals(2, output.lines().filter("All five use cases passed"::equals).count());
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
