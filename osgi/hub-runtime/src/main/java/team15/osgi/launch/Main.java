package team15.osgi.launch;

import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.launch.FrameworkFactory;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Path;
import java.util.Map;
import java.util.ServiceLoader;

public final class Main {
    private static final String VERSION = "0.1.0-SNAPSHOT";

    public static void main(String[] args) throws Exception {
        Path target = Path.of(args.length == 0 ? "osgi/hub-runtime/target" : args[0]);
        FrameworkFactory factory = ServiceLoader.load(FrameworkFactory.class).findFirst().orElseThrow();
        Framework framework = factory.newFramework(Map.of(
                Constants.FRAMEWORK_STORAGE, System.getProperty("hub.osgi.cache", "./data/felix-cache"),
                Constants.FRAMEWORK_STORAGE_CLEAN, Constants.FRAMEWORK_STORAGE_CLEAN_ONFIRSTINIT,
                Constants.FRAMEWORK_SYSTEMPACKAGES_EXTRA,
                "com.fasterxml.jackson.core,com.fasterxml.jackson.databind,org.h2.jdbcx,com.sun.net.httpserver"));
        framework.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                framework.stop();
                framework.waitForStop(5000);
            } catch (Exception error) {
                System.err.println("Felix shutdown: " + error.getMessage());
            }
        }, "felix-shutdown"));
        BundleContext registry = framework.getBundleContext();
        try {
            install(registry, target.resolve("lib/collab-hub-" + VERSION + ".jar")).start();
            install(registry, bundle(target, "inbox")).start();
            Bundle priority = install(registry, bundle(target, "priority"));
            install(registry, bundle(target, "http")).start();
            System.out.println("Type 'priority on' or 'priority off' to switch the dispatcher. Type 'quit' to exit.");
            BufferedReader input = new BufferedReader(new InputStreamReader(System.in));
            String command;
            while ((command = input.readLine()) != null && !command.equals("quit")) {
                switch (command) {
                    case "priority on" -> {
                        priority.start();
                        System.out.println("Active dispatcher: Priority in-app");
                    }
                    case "priority off" -> {
                        priority.stop();
                        System.out.println("Active dispatcher: In-app");
                    }
                    default -> System.out.println("Commands: priority on, priority off, quit");
                }
            }
            if (command != null) {
                framework.stop();
            }
            framework.waitForStop(0);
        } catch (Exception error) {
            framework.stop();
            throw error;
        }
    }

    private static Path bundle(Path target, String classifier) {
        return target.resolve("collab-hub-osgi-" + VERSION + "-" + classifier + ".jar");
    }

    private static Bundle install(BundleContext context, Path jar) throws Exception {
        return context.installBundle(jar.toAbsolutePath().toUri().toString());
    }
}
