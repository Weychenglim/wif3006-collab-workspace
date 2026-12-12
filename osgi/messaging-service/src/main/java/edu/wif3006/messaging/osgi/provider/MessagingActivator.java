package edu.wif3006.messaging.osgi.provider;

import edu.wif3006.messaging.ChannelHub;
import edu.wif3006.messaging.MessageFilter;
import edu.wif3006.messaging.osgi.ChannelHubService;
import java.time.Clock;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;
import org.osgi.framework.ServiceReference;
import org.osgi.framework.ServiceRegistration;
import org.osgi.util.tracker.ServiceTracker;

// registers the hub service and tracks MessageFilter services from other bundles
public final class MessagingActivator implements BundleActivator {
    private ServiceTracker<MessageFilter, MessageFilter> filters;
    private ServiceRegistration<ChannelHubService> registration;

    @Override
    public void start(BundleContext context) {
        filters = new ServiceTracker<>(context, MessageFilter.class, null);
        filters.open();
        ChannelHubService service = new ChannelHubService() {
            @Override
            public ChannelHub createHub(Set<String> memberIds) {
                return new ChannelHub(memberIds, MessagingActivator.this::currentFilters, Clock.systemUTC());
            }

            @Override
            public List<String> activeFilters() {
                return currentFilters().stream().map(MessageFilter::name).toList();
            }
        };
        registration = context.registerService(ChannelHubService.class, service, null);
    }

    @Override
    public void stop(BundleContext context) {
        registration.unregister();
        registration = null;
        filters.close();
        filters = null;
    }

    // filters running right now, highest service.ranking first
    private List<MessageFilter> currentFilters() {
        ServiceTracker<MessageFilter, MessageFilter> tracker = filters;
        if (tracker == null) {
            return List.of();
        }
        ServiceReference<MessageFilter>[] references = tracker.getServiceReferences();
        if (references == null) {
            return List.of();
        }
        Arrays.sort(references, Collections.reverseOrder());
        return Arrays.stream(references).map(tracker::getService).filter(Objects::nonNull).toList();
    }
}
