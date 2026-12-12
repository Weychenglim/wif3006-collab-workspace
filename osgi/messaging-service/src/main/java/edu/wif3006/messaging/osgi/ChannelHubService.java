package edu.wif3006.messaging.osgi;

import edu.wif3006.messaging.ChannelHub;
import java.util.List;
import java.util.Set;

// service offered by the messaging bundle
public interface ChannelHubService {
    // the hub checks messages against whichever filter bundles are running at that moment
    ChannelHub createHub(Set<String> memberIds);

    List<String> activeFilters();
}
