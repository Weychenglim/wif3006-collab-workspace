package edu.wif3006.auth.osgi.demo;

import edu.wif3006.auth.osgi.AuthWorkspaceService;
import java.util.Hashtable;
import java.util.concurrent.Callable;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

/** Consumer bundle: discovers AuthWorkspaceService dynamically on each run. */
public final class DemoActivator implements BundleActivator {
    private ServiceRegistration<?> registration;

    @Override
    public void start(BundleContext context) {
        var properties = new Hashtable<String, Object>();
        properties.put("auth.demo", true);
        Callable<String> demo = () -> runWithService(context);
        registration = context.registerService(Callable.class, demo, properties);
    }

    @Override
    public void stop(BundleContext context) {
        registration.unregister();
        registration = null;
    }

    private String runWithService(BundleContext context) {
        var reference = context.getServiceReference(AuthWorkspaceService.class);
        if (reference == null) {
            return "Auth workspace service unavailable.";
        }
        AuthWorkspaceService service = context.getService(reference);
        if (service == null) {
            return "Auth workspace service unavailable.";
        }
        try {
            return new AuthScenario(inviteMaxUses(context)).run(service);
        } finally {
            context.ungetService(reference);
        }
    }

    private int inviteMaxUses(BundleContext context) {
        String configured = context.getProperty("auth.demo.inviteMaxUses");
        int value = configured == null ? 1 : Integer.parseInt(configured);
        if (value < 1) {
            throw new IllegalArgumentException("auth.demo.inviteMaxUses must be >= 1.");
        }
        return value;
    }
}
