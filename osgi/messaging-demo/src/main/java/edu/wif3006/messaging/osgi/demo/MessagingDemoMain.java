package edu.wif3006.messaging.osgi.demo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class MessagingDemoMain {
    private MessagingDemoMain() {}

    public static void main(String[] args) throws Exception {
        Path consumer = Path.of(MessagingDemoMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path bundles = consumer.resolveSibling("bundles");
        Path storage = Files.createTempDirectory("messaging-felix-");

        try (var osgi = OsgiRuntime.start(bundles.resolve("messaging-osgi-service.jar"),
                bundles.resolve("messaging-osgi-filter-profanity.jar"), consumer, storage, Map.of())) {
            osgi.consumer().start();
            System.out.println("1. Demo bundle started before the messaging service:");
            System.out.println(osgi.runDemo("full"));

            osgi.service().start();
            osgi.filter().start();
            System.out.println();
            System.out.println("2. Messaging service and profanity filter bundles started:");
            System.out.println(osgi.runDemo("full"));

            osgi.filter().stop();
            System.out.println();
            System.out.println("3. Profanity filter bundle stopped:");
            System.out.println(osgi.runDemo("moderation"));

            osgi.filter().start();
            System.out.println();
            System.out.println("4. Profanity filter bundle started again:");
            System.out.println(osgi.runDemo("moderation"));

            osgi.service().stop();
            System.out.println();
            System.out.println("5. Messaging service bundle stopped:");
            System.out.println(osgi.runDemo("moderation"));

            osgi.service().start();
            System.out.println();
            System.out.println("6. Messaging service bundle restarted:");
            System.out.println(osgi.runDemo("moderation"));
        } finally {
            List<Path> entries;
            try (var paths = Files.walk(storage)) {
                entries = paths.sorted(Comparator.reverseOrder()).toList();
            }
            for (Path path : entries) {
                Files.deleteIfExists(path);
            }
        }
    }
}
