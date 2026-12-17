package edu.wif3006.messaging.osgi.filter;

import edu.wif3006.messaging.MessageFilter;
import edu.wif3006.messaging.filter.ProfanityFilter;
import java.util.Hashtable;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.Constants;
import org.osgi.framework.ServiceRegistration;

// plugs the profanity filter in while this bundle runs; stopping the bundle unplugs it
public final class ProfanityFilterActivator implements BundleActivator {
    private ServiceRegistration<MessageFilter> registration;

    @Override
    public void start(BundleContext context) {
        var properties = new Hashtable<String, Object>();
        properties.put("filter.name", "profanity");
        properties.put(Constants.SERVICE_RANKING, 100);
        registration = context.registerService(MessageFilter.class, new ProfanityFilter(), properties);
    }

    @Override
    public void stop(BundleContext context) {
        registration.unregister();
        registration = null;
    }
}
