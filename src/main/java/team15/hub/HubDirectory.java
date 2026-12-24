package team15.hub;

import java.util.List;
import team15.hub.HubModels.Activity;
import team15.hub.HubModels.Member;

public interface HubDirectory {
    List<Member> members(String workspace);

    default List<Activity> recentActivity(String workspace) {
        return List.of();
    }
}
