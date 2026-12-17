package edu.wif3006.messaging.osgi.demo;

import edu.wif3006.messaging.osgi.ChannelHubService;
import java.util.Hashtable;
import java.util.concurrent.Callable;
import java.util.function.Function;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

// consumer bundle: looks up ChannelHubService each time a demo command runs
public final class DemoActivator implements BundleActivator {
    private ServiceRegistration<?> full;
    private ServiceRegistration<?> moderation;

    @Override
    public void start(BundleContext context) {
        full = register(context, "full", service -> new MessagingScenario().run(service));
        moderation = register(context, "moderation", service -> new MessagingScenario().moderationCheck(service));
    }

    @Override
    public void stop(BundleContext context) {
        full.unregister();
        moderation.unregister();
        full = moderation = null;
    }

    private static ServiceRegistration<?> register(BundleContext context, String name,
                                                   Function<ChannelHubService, String> command) {
        var properties = new Hashtable<String, Object>();
        properties.put("messaging.demo", name);
        Callable<String> demo = () -> runWithService(context, command);
        return context.registerService(Callable.class, demo, properties);
    }

    private static String runWithService(BundleContext context, Function<ChannelHubService, String> command) {
        var reference = context.getServiceReference(ChannelHubService.class);
        if (reference == null) {
            return "Messaging service unavailable.";
        }
        ChannelHubService service = context.getService(reference);
        if (service == null) {
            return "Messaging service unavailable.";
        }
        try {
            return command.apply(service);
        } finally {
            context.ungetService(reference);
        }
    }
}
