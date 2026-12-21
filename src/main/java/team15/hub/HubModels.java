package team15.hub;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class HubModels {
    private HubModels() {}

    public record Member(String id, String name, String role) {}
    public record CreatePoll(String question, List<String> options) {}
    public record Vote(Integer option) {}
    public record Mute(Boolean muted) {}
    public record Option(String label, long votes) {}
    public record Poll(String id, String question, List<String> choices, String owner, String published,
                       boolean closed, Map<String, Integer> ballots) {
        public Poll close() {
            return new Poll(id, question, choices, owner, published, true, ballots);
        }
    }
    public record PollView(String id, String question, String owner, boolean closed, boolean canClose,
                           Integer myVote, List<Option> options, int votes) {}
    public record Activity(String time, String action, String detail) {}
    public record Alert(String id, String pollId, String channel, String message, String time, boolean read) {
        public Alert markRead() {
            return new Alert(id, pollId, channel, message, time, true);
        }
    }
    public record Dashboard(String member, String dispatcher, boolean canEditPolls, List<PollView> polls, List<Activity> activity,
                            boolean muted, long unread, List<Alert> alerts) {}
    public record State(List<Poll> polls, List<Activity> activity, Map<String, Boolean> muted,
                        Map<String, List<Alert>> inboxes) {
        static State empty() {
            return new State(new ArrayList<>(), new ArrayList<>(), new HashMap<>(), new HashMap<>());
        }
    }
}
