package edu.wif3006.auth.osgi.demo;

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

class AuthOsgiRuntimeIT {
    private static final Path PROVIDER = Path.of("target/bundles/auth-osgi-service.jar");
    private static final Path CONSUMER = Path.of("target/auth-osgi-demo.jar");
    private static final String SERVICE = "edu.wif3006.auth.osgi.AuthWorkspaceService";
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
                    runtime.consumer().loadClass("edu.wif3006.auth.osgi.demo.DemoActivator")));
            assertNotSame(runtime.provider().loadClass(SERVICE), Class.forName(SERVICE));

            String output = runtime.runDemo();
            assertTrue(output.contains("UC-1.1 registered amy, ben, cam; wrong password refused: INVALID_CREDENTIALS"));
            assertTrue(output.contains("UC-1.2 created & renamed workspace; sole owner removal refused: LAST_OWNER_PROTECTED"));
            assertTrue(output.contains("second join refused: INVITE_EXHAUSTED"));
            assertTrue(output.contains("UC-1.3 member activity access refused: FORBIDDEN"));
            assertTrue(output.contains("UC-1.5 activity log recorded"));
            assertTrue(output.contains("All five use cases passed"));
        }
    }

    @Test
    void consumerRecoversWhenProviderStartsLateAndRestarts() throws Exception {
        try (OsgiRuntime runtime = start(Map.of())) {
            runtime.consumer().start();
            var consumerContext = runtime.consumer().getBundleContext();
            assertNull(consumerContext.getServiceReference(SERVICE));
            assertTrue(runtime.runDemo().contains("Auth workspace service unavailable"));
            runtime.provider().start();
            var reference = consumerContext.getServiceReference(SERVICE);
            assertNotNull(reference);
            assertSame(runtime.provider(), reference.getBundle());
            assertTrue(runtime.runDemo().contains("All five use cases passed"));
            runtime.provider().stop();
            assertEquals(Bundle.ACTIVE, runtime.consumer().getState());
            assertNull(consumerContext.getServiceReference(SERVICE));
            assertTrue(runtime.runDemo().contains("Auth workspace service unavailable"));
            runtime.provider().start();
            assertNotEquals(reference, consumerContext.getServiceReference(SERVICE));
            assertTrue(runtime.runDemo().contains("All five use cases passed"));
            runtime.consumer().stop();
            assertNull(runtime.framework().getBundleContext().getServiceReference(Callable.class));
        }
    }

    @Test
    void frameworkPropertyConfiguresInviteLimitAndRejectsInvalidValue() throws Exception {
        try (OsgiRuntime runtime = start(Map.of("auth.demo.inviteMaxUses", "2"))) {
            runtime.provider().start();
            runtime.consumer().start();
            String output = runtime.runDemo();
            assertTrue(output.contains("Invite maxUses: 2"));
            assertTrue(output.contains("ben and cam both joined via multi-use invite"));
            assertTrue(output.contains("All five use cases passed"));
        }
        try (OsgiRuntime runtime = OsgiRuntime.start(PROVIDER, CONSUMER, storage.resolve("invalid"),
                Map.of("auth.demo.inviteMaxUses", "0"))) {
            runtime.provider().start();
            runtime.consumer().start();
            assertThrows(IllegalArgumentException.class, runtime::runDemo);
        }
    }

    @Test
    void bundlesExcludeSpringClasses() throws Exception {
        try (var provider = new JarFile(PROVIDER.toFile()); var consumer = new JarFile(CONSUMER.toFile())) {
            assertNotNull(provider.getEntry("edu/wif3006/auth/AuthWorkspaceHub.class"));
            assertNull(provider.getEntry("edu/wif3006/auth/web/AuthController.class"));
            assertNull(provider.getEntry("edu/wif3006/docs/SharedDocument.class"));
            assertNull(consumer.getEntry("edu/wif3006/auth/AuthWorkspaceHub.class"));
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
            assertTrue(output.contains("Auth workspace service unavailable"), output);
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
