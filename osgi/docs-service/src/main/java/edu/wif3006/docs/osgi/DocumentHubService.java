package edu.wif3006.docs.osgi;

import edu.wif3006.docs.DocumentHub;
import java.util.Set;

// service offered by the document hub bundle
public interface DocumentHubService {
    DocumentHub createHub(Set<String> memberIds, Set<String> approverIds);
}
