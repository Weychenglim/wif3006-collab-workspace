package team15.osgi.priority;

import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import team15.hub.NotificationDispatcher;
import java.util.Hashtable;

public final class PriorityActivator implements BundleActivator {
    @Override
    public void start(BundleContext context) {
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put(Constants.SERVICE_RANKING, 100);
        context.registerService(NotificationDispatcher.class,
                NotificationDispatcher.inApp("Priority in-app", "Priority team poll · "), properties);
    }

    @Override
    public void stop(BundleContext context) {
        // Felix automatically unregisters services owned by a stopped bundle.
    }
}
