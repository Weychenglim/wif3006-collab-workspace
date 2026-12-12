package edu.wif3006.messaging.osgi.demo;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.Callable;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleException;
import org.osgi.framework.Constants;
import org.osgi.framework.FrameworkEvent;
import org.osgi.framework.launch.Framework;
import org.osgi.framework.launch.FrameworkFactory;

// starts Felix and installs the service, filter and consumer bundles
record OsgiRuntime(Framework framework, Bundle service, Bundle filter, Bundle consumer) implements AutoCloseable {
    static OsgiRuntime start(Path serviceJar, Path filterJar, Path consumerJar, Path storage, Map<String, String> options)
            throws BundleException {
        var config = new HashMap<>(options);
        config.put(Constants.FRAMEWORK_STORAGE, storage.toAbsolutePath().toString());
        var factory = ServiceLoader.load(FrameworkFactory.class).findFirst().orElseThrow();
        Framework framework = factory.newFramework(config);
        framework.start();
        try {
            var context = framework.getBundleContext();
            Bundle service = context.installBundle(serviceJar.toAbsolutePath().toUri().toString());
            Bundle filter = context.installBundle(filterJar.toAbsolutePath().toUri().toString());
            Bundle consumer = context.installBundle(consumerJar.toAbsolutePath().toUri().toString());
            return new OsgiRuntime(framework, service, filter, consumer);
        } catch (BundleException | RuntimeException failure) {
            try {
                stop(framework);
            } catch (BundleException | InterruptedException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
                if (cleanupFailure instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
            }
            throw failure;
        }
    }

    // "full" runs every use case, "moderation" only the filter check
    String runDemo(String command) throws Exception {
        var context = framework.getBundleContext();
        var reference = context.getServiceReferences(Callable.class, "(messaging.demo=" + command + ")").stream()
                .findFirst().orElseThrow(() -> new IllegalStateException("The demo bundle is not active."));
        Callable<?> demo = context.getService(reference);
        if (demo == null) {
            throw new IllegalStateException("The demo bundle stopped.");
        }
        try {
            return (String) demo.call();
        } finally {
            context.ungetService(reference);
        }
    }

    @Override
    public void close() throws BundleException, InterruptedException {
        stop(framework);
    }

    private static void stop(Framework framework) throws BundleException, InterruptedException {
        framework.stop();
        FrameworkEvent result = framework.waitForStop(10_000);
        if (result.getType() != FrameworkEvent.STOPPED) {
            throw new BundleException("Unexpected Felix shutdown result: " + result.getType(), result.getThrowable());
        }
    }
}
