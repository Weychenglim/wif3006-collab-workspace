package edu.wif3006.auth.osgi.demo;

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

record OsgiRuntime(Framework framework, Bundle provider, Bundle consumer) implements AutoCloseable {
    static OsgiRuntime start(Path providerJar, Path consumerJar, Path storage, Map<String, String> options)
            throws BundleException {
        var config = new HashMap<>(options);
        config.put(Constants.FRAMEWORK_STORAGE, storage.toAbsolutePath().toString());
        var factory = ServiceLoader.load(FrameworkFactory.class).findFirst().orElseThrow();
        Framework framework = factory.newFramework(config);
        framework.start();
        try {
            var context = framework.getBundleContext();
            Bundle provider = context.installBundle(providerJar.toAbsolutePath().toUri().toString());
            Bundle consumer = context.installBundle(consumerJar.toAbsolutePath().toUri().toString());
            return new OsgiRuntime(framework, provider, consumer);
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

    String runDemo() throws Exception {
        var context = framework.getBundleContext();
        var reference = context.getServiceReferences(Callable.class, "(auth.demo=true)").stream()
                .findFirst().orElseThrow(() -> new IllegalStateException("The auth demo bundle is not active."));
        Callable<?> command = context.getService(reference);
        if (command == null) {
            throw new IllegalStateException("The auth demo bundle stopped.");
        }
        try {
            return (String) command.call();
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
