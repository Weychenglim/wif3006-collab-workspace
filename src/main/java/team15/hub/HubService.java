package team15.hub;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static team15.hub.HubModels.*;

public final class HubService {
    private final JdbcHubStore store;
    private final HubDirectory directory;
    private final DispatcherResolver dispatchers;
    private final Clock clock;

    public HubService(JdbcHubStore store, HubDirectory directory, DispatcherResolver dispatchers, Clock clock) {
        this.store = store;
        this.directory = directory;
        this.dispatchers = dispatchers;
        this.clock = clock;
    }

    public Dashboard dashboard(String workspace, String actor) {
        Member member = member(directory.members(workspace), actor);
        State state = store.read(workspace);
        List<Alert> inbox = state.inboxes().getOrDefault(actor, List.of());
        List<Activity> timeline = Stream.concat(state.activity().stream(), directory.recentActivity(workspace).stream())
                .sorted(Comparator.comparing((Activity entry) -> Instant.parse(entry.time())).reversed())
                .limit(50).toList();
        return new Dashboard(member.name(), dispatchers.use(plugin -> plugin == null ? "Unavailable" : plugin.name()),
                canEditPolls(member),
                state.polls().stream().map(poll -> view(poll, member)).toList(), timeline,
                state.muted().getOrDefault(actor, false), inbox.stream().filter(alert -> !alert.read()).count(),
                inbox.stream().limit(50).toList());
    }

    public String publish(String workspace, String actor, CreatePoll input) {
        List<Member> members = directory.members(workspace);
        Member publisher = member(members, actor);
        requirePollEditor(publisher);
        if (input == null || input.options() == null || input.options().size() < 2 || input.options().size() > 6) {
            throw new HubProblem(400, "Enter two to six options.");
        }
        String question = required(input.question(), 160, "Question");
        List<String> choices = input.options().stream().map(value -> required(value, 80, "Option")).toList();
        if (choices.stream().map(value -> value.toLowerCase(Locale.ROOT)).distinct().count() != choices.size()) {
            throw new HubProblem(400, "Poll options must be distinct.");
        }

        String time = clock.instant().toString();
        String id = UUID.randomUUID().toString();
        NotificationDispatcher.Delivery delivery = dispatchers.use(plugin -> {
            if (plugin == null) {
                throw new HubProblem(503, "No notification dispatcher is available. Try again later.");
            }
            return plugin.dispatchPoll(question);
        });
        store.update(workspace, state -> {
            state.polls().add(0, new Poll(id, question, choices, actor, time, false, new HashMap<>()));
            state.activity().add(0, new Activity(time, "Poll published", publisher.name() + " · " + question));
            members.stream().map(Member::id).distinct()
                    .filter(recipient -> !recipient.equals(actor) && !state.muted().getOrDefault(recipient, false))
                    .forEach(recipient -> state.inboxes().computeIfAbsent(recipient, ignored -> new ArrayList<>())
                            .add(0, new Alert(id, id, delivery.channel(), delivery.message(), time, false)));
        });
        return id;
    }

    public void vote(String workspace, String actor, String id, Vote input) {
        requirePollEditor(member(directory.members(workspace), actor));
        store.update(workspace, state -> {
            Poll poll = state.polls().get(pollIndex(state, id));
            if (poll.closed()) {
                throw new HubProblem(409, "This poll is closed.");
            }
            if (input == null || input.option() == null || input.option() < 0 || input.option() >= poll.choices().size()) {
                throw new HubProblem(400, "Choose a valid poll option.");
            }
            Integer previous = poll.ballots().putIfAbsent(actor, input.option());
            if (previous != null && !previous.equals(input.option())) {
                throw new HubProblem(409, "You already voted in this poll.");
            }
        });
    }

    public void close(String workspace, String actor, String id) {
        Member member = member(directory.members(workspace), actor);
        requirePollEditor(member);
        store.update(workspace, state -> {
            int index = pollIndex(state, id);
            Poll poll = state.polls().get(index);
            if (!canClose(poll, member)) {
                throw new HubProblem(403, "Only the poll owner or a workspace administrator can close this poll.");
            }
            if (!poll.closed()) {
                state.polls().set(index, poll.close());
                state.activity().add(0, new Activity(clock.instant().toString(), "Poll closed",
                        member.name() + " · " + poll.question()));
            }
        });
    }

    public void mute(String workspace, String actor, Mute input) {
        member(directory.members(workspace), actor);
        if (input == null || input.muted() == null) {
            throw new HubProblem(400, "Choose whether new poll alerts should be muted.");
        }
        store.update(workspace, state -> state.muted().put(actor, input.muted()));
    }

    public void markRead(String workspace, String actor, String alertId) {
        member(directory.members(workspace), actor);
        store.update(workspace, state -> {
            List<Alert> inbox = state.inboxes().getOrDefault(actor, List.of());
            for (int index = 0; index < inbox.size(); index++) {
                Alert alert = inbox.get(index);
                if (alertId == null || alert.id().equals(alertId)) {
                    inbox.set(index, alert.markRead());
                }
            }
            if (alertId != null && inbox.stream().noneMatch(alert -> alert.id().equals(alertId))) {
                throw new HubProblem(404, "Alert not found in your inbox.");
            }
        });
    }

    public static DispatcherResolver fixed(NotificationDispatcher dispatcher) {
        return new DispatcherResolver() {
            public <T> T use(Function<NotificationDispatcher, T> action) {
                return action.apply(dispatcher);
            }
        };
    }

    private static Member member(List<Member> members, String id) {
        return members.stream().filter(member -> member.id().equals(id)).findFirst()
                .orElseThrow(() -> new HubProblem(403, "Workspace membership is required."));
    }

    private static String required(String value, int limit, String label) {
        if (value == null || value.isBlank() || value.strip().length() > limit) {
            throw new HubProblem(400, label + " must have 1–" + limit + " characters.");
        }
        return value.strip();
    }

    private static int pollIndex(State state, String id) {
        for (int index = 0; index < state.polls().size(); index++) {
            if (state.polls().get(index).id().equals(id)) {
                return index;
            }
        }
        throw new HubProblem(404, "Poll not found.");
    }

    private static boolean canClose(Poll poll, Member member) {
        return canEditPolls(member)
                && (poll.owner().equals(member.id()) || "OWNER".equals(member.role()) || "ADMIN".equals(member.role()));
    }

    private static void requirePollEditor(Member member) {
        if (!canEditPolls(member)) {
            throw new HubProblem(403, "This workspace is read-only for polls.");
        }
    }

    private static boolean canEditPolls(Member member) {
        return !"GUEST".equals(member.role());
    }

    private static PollView view(Poll poll, Member member) {
        long[] counts = new long[poll.choices().size()];
        poll.ballots().values().forEach(option -> counts[option]++);
        List<Option> options = IntStream.range(0, counts.length)
                .mapToObj(index -> new Option(poll.choices().get(index), counts[index])).toList();
        return new PollView(poll.id(), poll.question(), poll.owner(), poll.closed(),
                !poll.closed() && canClose(poll, member), poll.ballots().get(member.id()), options, poll.ballots().size());
    }
}
