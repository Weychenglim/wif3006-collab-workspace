package edu.wif3006.auth.osgi.provider;

import edu.wif3006.auth.AuthWorkspaceHub;
import edu.wif3006.auth.osgi.AuthWorkspaceService;
import java.time.Clock;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceRegistration;

/** Registers and unregisters AuthWorkspaceService in the OSGi service registry. */
public final class AuthActivator implements BundleActivator {
    private ServiceRegistration<AuthWorkspaceService> registration;

    @Override
    public void start(BundleContext context) {
        AuthWorkspaceService service = () -> new AuthWorkspaceHub(Clock.systemUTC());
        registration = context.registerService(AuthWorkspaceService.class, service, null);
    }

    @Override
    public void stop(BundleContext context) {
        registration.unregister();
        registration = null;
    }
}
