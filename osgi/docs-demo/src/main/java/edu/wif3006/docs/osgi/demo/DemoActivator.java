package edu.wif3006.docs.osgi.demo;

import edu.wif3006.docs.osgi.DocumentHubService;
import java.util.Hashtable;
import java.util.Set;
import java.util.concurrent.Callable;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

// consumer bundle: looks up DocumentHubService each time the demo runs
public final class DemoActivator implements BundleActivator {
    private ServiceRegistration<?> registration;

    @Override
    public void start(BundleContext context) {
        var properties = new Hashtable<String, Object>();
        properties.put("docs.demo", true);
        Callable<String> demo = () -> runWithService(context);
        registration = context.registerService(Callable.class, demo, properties);
    }

    @Override
    public void stop(BundleContext context) {
        registration.unregister();
        registration = null;
    }

    private String runWithService(BundleContext context) {
        var reference = context.getServiceReference(DocumentHubService.class);
        if (reference == null) {
            return "Document hub service unavailable.";
        }
        DocumentHubService service = context.getService(reference);
        if (service == null) {
            return "Document hub service unavailable.";
        }
        try {
            return new DocsScenario(approver(context)).run(service);
        } finally {
            context.ungetService(reference);
        }
    }

    private String approver(BundleContext context) {
        String configured = context.getProperty("docs.demo.approver");
        String approver = configured == null ? "amy" : configured;
        if (!Set.of("amy", "cam").contains(approver)) {
            throw new IllegalArgumentException("docs.demo.approver must be amy or cam for the sample demo.");
        }
        return approver;
    }
}
