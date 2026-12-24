package team15.hub;

import java.util.List;
import static team15.hub.HubModels.*;

public final class DemoDirectory implements HubDirectory {
    public static final String WORKSPACE = "studio";
    public static final String ACTOR_HEADER = "X-Hub-Demo-Actor";

    @Override
    public List<Member> members(String workspace) {
        return switch (workspace) {
            case WORKSPACE -> List.of(new Member("alice", "Alice Chen", "OWNER"),
                    new Member("ben", "Ben Kumar", "MEMBER"),
                    new Member("maya", "Maya Noor", "MEMBER"));
            case "other-studio" -> List.of(new Member("maya", "Maya Noor", "OWNER"));
            default -> List.of();
        };
    }

    @Override
    public List<Activity> recentActivity(String workspace) {
        if (!WORKSPACE.equals(workspace)) {
            return List.of();
        }
        return List.of(new Activity("2026-01-01T03:00:00Z", "Workspace created", "Collaboration Studio"));
    }
}
