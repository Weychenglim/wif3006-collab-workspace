package edu.wif3006.kanban.osgi.demo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public final class OsgiDemoMain {
    private OsgiDemoMain() {}

    public static void main(String[] args) throws Exception {
        Path consumer = Path.of(OsgiDemoMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path provider = consumer.resolveSibling("bundles").resolve("kanban-osgi-service.jar");
        Path storage = Files.createTempDirectory("kanban-felix-");

        try (var osgi = OsgiRuntime.start(provider, consumer, storage, Map.of())) {
            osgi.consumer().start();
            System.out.println(osgi.runDemo());
            osgi.provider().start();
            System.out.println(osgi.runDemo());
            osgi.provider().stop();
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
