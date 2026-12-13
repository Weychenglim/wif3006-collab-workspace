package edu.wif3006.auth.osgi;

import edu.wif3006.auth.AuthWorkspaceHub;

/** OSGi service exposing the shared pure-Java Module 1 domain hub. */
@FunctionalInterface
public interface AuthWorkspaceService {
    AuthWorkspaceHub createHub();
}
