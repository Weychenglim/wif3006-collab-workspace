package edu.wif3006.docs.osgi.provider;

import edu.wif3006.docs.DocumentHub;
import edu.wif3006.docs.osgi.DocumentHubService;
import java.time.Clock;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

public final class DocsActivator implements BundleActivator {
    private ServiceRegistration<DocumentHubService> registration;

    @Override
    public void start(BundleContext context) {
        DocumentHubService service = (members, approvers) -> new DocumentHub(members, approvers, Clock.systemUTC());
        registration = context.registerService(DocumentHubService.class, service, null);
    }

    @Override
    public void stop(BundleContext context) {
        registration.unregister();
        registration = null;
    }
}
