package edu.wif3006.kanban.osgi.demo;

import edu.wif3006.kanban.osgi.KanbanService;
import java.util.Hashtable;
import java.util.concurrent.Callable;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

public final class DemoActivator implements BundleActivator {
    private ServiceRegistration<?> registration;

    @Override
    public void start(BundleContext context) {
        var properties = new Hashtable<String, Object>();
        properties.put("kanban.demo", true);
        Callable<String> demo = () -> runWithService(context);
        registration = context.registerService(Callable.class, demo, properties);
    }

    @Override
    public void stop(BundleContext context) {
        registration.unregister();
        registration = null;
    }

    private String runWithService(BundleContext context) {
        var reference = context.getServiceReference(KanbanService.class);
        if (reference == null) {
            return "Kanban service unavailable.";
        }
        KanbanService service = context.getService(reference);
        if (service == null) {
            return "Kanban service unavailable.";
        }
        try {
            int wip = sampleLimit(context, "kanban.demo.wip", 2);
            int workload = sampleLimit(context, "kanban.demo.workload", 2);
            return new KanbanScenario(wip, workload).run(service);
        } finally {
            context.ungetService(reference);
        }
    }

    private int sampleLimit(BundleContext context, String name, int defaultValue) {
        String configured = context.getProperty(name);
        int value = configured == null ? defaultValue : Integer.parseInt(configured);
        if (value < 1 || value > 20) {
            throw new IllegalArgumentException(name + " must be between 1 and 20 for the sample demo.");
        }
        return value;
    }
}
