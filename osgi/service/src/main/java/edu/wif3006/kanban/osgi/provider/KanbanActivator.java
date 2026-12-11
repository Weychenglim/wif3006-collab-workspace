package edu.wif3006.kanban.osgi.provider;

import edu.wif3006.kanban.KanbanWorkspace;
import edu.wif3006.kanban.osgi.KanbanService;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

public final class KanbanActivator implements BundleActivator {
    private ServiceRegistration<KanbanService> registration;

    @Override
    public void start(BundleContext context) {
        registration = context.registerService(KanbanService.class, KanbanWorkspace::new, null);
    }

    @Override
    public void stop(BundleContext context) {
        registration.unregister();
        registration = null;
    }
}
