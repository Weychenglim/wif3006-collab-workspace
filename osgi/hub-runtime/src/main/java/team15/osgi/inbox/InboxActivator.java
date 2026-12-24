package team15.osgi.inbox;

import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import team15.hub.NotificationDispatcher;
import java.util.Hashtable;

public final class InboxActivator implements BundleActivator {
    @Override
    public void start(BundleContext context) {
        Hashtable<String, Object> properties = new Hashtable<>();
        properties.put(Constants.SERVICE_RANKING, 0);
        context.registerService(NotificationDispatcher.class,
                NotificationDispatcher.inApp("In-app", "New team poll · "), properties);
    }

    @Override
    public void stop(BundleContext context) {
        // Felix automatically unregisters services owned by a stopped bundle.
    }
}
