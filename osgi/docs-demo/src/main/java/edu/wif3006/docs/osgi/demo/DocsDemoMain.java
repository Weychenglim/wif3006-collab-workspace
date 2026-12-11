package edu.wif3006.docs.osgi.demo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class DocsDemoMain {
    private DocsDemoMain() {}

    public static void main(String[] args) throws Exception {
        Path consumer = Path.of(DocsDemoMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path provider = consumer.resolveSibling("bundles").resolve("docs-osgi-service.jar");
        Path storage = Files.createTempDirectory("docs-felix-");

        try (var osgi = OsgiRuntime.start(provider, consumer, storage, Map.of())) {
            osgi.consumer().start();
            System.out.println("Consumer started before provider:");
            System.out.println(osgi.runDemo());
            osgi.provider().start();
            System.out.println("Provider started.");
            System.out.println(osgi.runDemo());
            osgi.provider().stop();
            System.out.println("Provider stopped.");
            System.out.println(osgi.runDemo());
            osgi.provider().start();
            System.out.println("Provider restarted.");
            System.out.println(osgi.runDemo());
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
