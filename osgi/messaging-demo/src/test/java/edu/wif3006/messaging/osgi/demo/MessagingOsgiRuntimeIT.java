package edu.wif3006.messaging.osgi.demo;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

class MessagingOsgiRuntimeIT {
    private static final Path SERVICE = Path.of("target/bundles/messaging-osgi-service.jar");
    private static final Path FILTER = Path.of("target/bundles/messaging-osgi-filter-profanity.jar");
    private static final Path CONSUMER = Path.of("target/messaging-osgi-demo.jar");
    private static final String HUB_SERVICE = "edu.wif3006.messaging.osgi.ChannelHubService";
    private static final String FILTER_API = "edu.wif3006.messaging.MessageFilter";
    @TempDir Path storage;

    @Test
    void liveFrameworkWiresSeparateBundlesAndRunsAllUseCases() throws Exception {
        try (OsgiRuntime runtime = start()) {
            runtime.service().start();
            runtime.filter().start();
            runtime.consumer().start();
            for (Bundle bundle : new Bundle[] {runtime.service(), runtime.filter(), runtime.consumer()}) {
                assertEquals(Bundle.ACTIVE, bundle.getState(), bundle.getSymbolicName());
            }
            // the consumer and the filter both use the service bundle's classes, not copies of their own
            assertSame(runtime.service(), FrameworkUtil.getBundle(runtime.consumer().loadClass(HUB_SERVICE)));
            assertSame(runtime.service(), FrameworkUtil.getBundle(runtime.filter().loadClass(FILTER_API)));
            assertSame(runtime.filter(), FrameworkUtil.getBundle(
                    runtime.filter().loadClass("edu.wif3006.messaging.filter.ProfanityFilter")));
            assertThrows(ClassNotFoundException.class,
                    () -> runtime.consumer().loadClass("edu.wif3006.messaging.filter.ProfanityFilter"));
            assertNotSame(runtime.service().loadClass(HUB_SERVICE), Class.forName(HUB_SERVICE));

            String output = runtime.runDemo("full");
            assertTrue(output.contains("Active filters: profanity"), output);
            assertTrue(output.contains("UC-2.1 cam editing ben's message refused: NOT_AUTHOR"), output);
            assertTrue(output.contains("UC-2.2 reply to a reply refused: NESTED_REPLY"), output);
            assertTrue(output.contains("UC-2.3 ben posting \"this is damn broken\" refused: BLOCKED_BY_FILTER"), output);
            assertTrue(output.contains("UC-2.4 pinning a reply refused: REPLY_NOT_PINNABLE"), output);
            assertTrue(output.contains("UC-2.5 ben searched \"slides\": 2 messages in [#general, #project-leads]"), output);
            assertTrue(output.contains("All five use cases passed"), output);
        }
    }

    @Test
    void consumerRecoversWhenServiceStartsLateAndRestarts() throws Exception {
        try (OsgiRuntime runtime = start()) {
            runtime.consumer().start();
            var consumerContext = runtime.consumer().getBundleContext();
            assertNull(consumerContext.getServiceReference(HUB_SERVICE));
            assertEquals("Messaging service unavailable.", runtime.runDemo("full"));

            runtime.service().start();
            var reference = consumerContext.getServiceReference(HUB_SERVICE);
            assertSame(runtime.service(), reference.getBundle());
            assertTrue(runtime.runDemo("full").contains("All five use cases passed"));

            runtime.service().stop();
            assertEquals(Bundle.ACTIVE, runtime.consumer().getState());
            assertNull(consumerContext.getServiceReference(HUB_SERVICE));
            assertEquals("Messaging service unavailable.", runtime.runDemo("moderation"));

            runtime.service().start();
            assertNotEquals(reference, consumerContext.getServiceReference(HUB_SERVICE));
            assertTrue(runtime.runDemo("full").contains("All five use cases passed"));
        }
    }

    @Test
    void stoppingTheFilterBundleUnplugsTheFilterWhileTheServiceKeepsRunning() throws Exception {
        try (OsgiRuntime runtime = start()) {
            runtime.service().start();
            runtime.consumer().start();
            String before = runtime.runDemo("moderation");
            assertTrue(before.contains("active filters: none"), before);
            assertTrue(before.contains("was allowed"), before);

            runtime.filter().start();
            assertTrue(runtime.runDemo("moderation").contains("refused: BLOCKED_BY_FILTER"));

            runtime.filter().stop();
            assertEquals(Bundle.ACTIVE, runtime.service().getState());
            assertTrue(runtime.runDemo("moderation").contains("was allowed"));

            runtime.filter().start();
            assertTrue(runtime.runDemo("moderation").contains("refused: BLOCKED_BY_FILTER"));
            assertTrue(runtime.runDemo("full").contains("All five use cases passed"));
        }
    }

    @Test
    void eachBundleHoldsOnlyItsOwnClassesAndNoSpring() throws Exception {
        try (var service = new JarFile(SERVICE.toFile()); var filter = new JarFile(FILTER.toFile());
             var consumer = new JarFile(CONSUMER.toFile())) {
            assertNotNull(service.getEntry("edu/wif3006/messaging/ChannelHub.class"));
            assertNotNull(service.getEntry("edu/wif3006/messaging/MessageFilter.class"));
            assertNull(service.getEntry("edu/wif3006/messaging/filter/ProfanityFilter.class"));
            assertNull(service.getEntry("edu/wif3006/messaging/web/MessagingController.class"));
            assertNull(service.getEntry("edu/wif3006/docs/DocumentHub.class"));

            assertNotNull(filter.getEntry("edu/wif3006/messaging/filter/ProfanityFilter.class"));
            assertNull(filter.getEntry("edu/wif3006/messaging/MessageFilter.class"));
            assertNull(filter.getEntry("edu/wif3006/messaging/filter/KeywordFilter.class"));

            assertNull(consumer.getEntry("edu/wif3006/messaging/ChannelHub.class"));
            for (JarFile jar : new JarFile[] {service, filter, consumer}) {
                assertTrue(jar.stream().noneMatch(entry -> entry.getName().startsWith("org/springframework")), jar.getName());
            }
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
            assertTrue(output.contains("Messaging service unavailable."), output);
            assertTrue(output.contains("All five use cases passed"), output);
            assertTrue(output.contains("was allowed: no profanity filter is running"), output);
            assertEquals(2, output.lines().filter(line -> line.contains("refused: BLOCKED_BY_FILTER")
                    && line.startsWith("Moderation check")).count(), output);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    private OsgiRuntime start() throws Exception {
        return OsgiRuntime.start(SERVICE, FILTER, CONSUMER, storage.resolve("felix"), Map.of());
    }
}
