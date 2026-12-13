package edu.wif3006.auth.osgi.demo;

import edu.wif3006.auth.AuthRefused;
import edu.wif3006.auth.AuthWorkspaceHub;
import edu.wif3006.auth.Permission;
import edu.wif3006.auth.Role;
import edu.wif3006.auth.osgi.AuthWorkspaceService;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static edu.wif3006.auth.AuthRefused.Reason.*;

/** Exercises UC-1.1 through UC-1.5 against the OSGi AuthWorkspaceService. */
record AuthScenario(int inviteMaxUses) {
    String run(AuthWorkspaceService service) {
        AuthWorkspaceHub hub = service.createHub();
        List<String> out = new ArrayList<>();
        out.add("Workspace & User Management OSGi demo");
        out.add("Invite maxUses: " + inviteMaxUses);

        // UC-1.1 Register & Log In
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "password123");
        hub.register("ben", "ben", "ben@collab.local", "Ben Lee", "password123");
        hub.register("cam", "cam", "cam@collab.local", "Cam Patel", "password123");
        var amySession = hub.login("amy", "password123");
        expect("amy", hub.authenticate(amySession.token()).userId(), "authenticate session");
        out.add("UC-1.1 registered amy, ben, cam; wrong password refused: "
                + refused(INVALID_CREDENTIALS, () -> hub.login("amy", "wrongpass")));

        // UC-1.2 Manage Workspaces & Members
        var ws = hub.createWorkspace("amy", "ws-demo", "Collab Team");
        expect(Role.OWNER, ws.membershipOf("amy").orElseThrow().role(), "creator is OWNER");
        hub.renameWorkspace("amy", "ws-demo", "Collab Matrix Core");
        out.add("UC-1.2 created & renamed workspace; sole owner removal refused: "
                + refused(LAST_OWNER_PROTECTED, () -> hub.removeMember("amy", "ws-demo", "amy")));

        // UC-1.4 Invite Code Join Workflow (new)
        var invite = hub.createInvite("amy", "ws-demo", Role.MEMBER, inviteMaxUses, Duration.ofHours(2));
        hub.joinByInvite("ben", invite.code());
        if (inviteMaxUses == 1) {
            out.add("UC-1.4 ben joined via " + invite.code() + "; second join refused: "
                    + refused(INVITE_EXHAUSTED, () -> hub.joinByInvite("cam", invite.code())));
            var camInvite = hub.createInvite("amy", "ws-demo", Role.GUEST, 2, Duration.ofHours(2));
            hub.revokeInvite("amy", "ws-demo", camInvite.code());
            out.add("UC-1.4 revoked invite refused: "
                    + refused(INVITE_REVOKED, () -> hub.joinByInvite("cam", camInvite.code())));
            hub.addMember("amy", "ws-demo", "cam", Role.GUEST);
        } else {
            hub.joinByInvite("cam", invite.code());
            out.add("UC-1.4 ben and cam both joined via multi-use invite " + invite.code());
        }

        // UC-1.3 Role-Based Access Control (RBAC)
        out.add("UC-1.3 member activity access refused: "
                + refused(FORBIDDEN, () -> hub.authorize("ben", "ws-demo", Permission.VIEW_ACTIVITY_LOG)));
        hub.changeRole("amy", "ws-demo", "ben", Role.ADMIN);
        expect(Role.ADMIN, hub.authorize("ben", "ws-demo", Permission.MANAGE_INVITES), "promoted ADMIN");
        out.add("UC-1.3 amy promoted ben to ADMIN; admin workspace archive refused: "
                + refused(FORBIDDEN, () -> hub.archiveWorkspace("ben", "ws-demo")));

        // UC-1.5 Workspace Activity Log (new)
        var log = hub.activityLog("ben", "ws-demo", null, null, null, null);
        expect(true, log.size() >= 4, "activity log recorded");
        out.add("UC-1.5 activity log recorded " + log.size() + " events (latest: " + log.get(0).actionType() + ")");

        hub.logout(amySession.token());
        out.add("UC-1.1 amy logged out; reused token refused: "
                + refused(UNAUTHENTICATED, () -> hub.authenticate(amySession.token())));
        out.add("All five use cases passed");
        return String.join(System.lineSeparator(), out);
    }

    private static String refused(AuthRefused.Reason expected, Runnable action) {
        try {
            action.run();
        } catch (AuthRefused refused) {
            expect(expected, refused.reason(), "refusal");
            return refused.reason().name();
        }
        throw new IllegalStateException("Expected " + expected + " but the action succeeded");
    }

    private static void expect(Object expected, Object actual, String action) {
        if (!Objects.equals(expected, actual)) {
            throw new IllegalStateException(action + " expected " + expected + " but was " + actual);
        }
    }
}
