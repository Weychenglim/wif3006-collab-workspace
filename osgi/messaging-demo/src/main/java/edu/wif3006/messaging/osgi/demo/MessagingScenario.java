package edu.wif3006.messaging.osgi.demo;

import static edu.wif3006.messaging.MessageRefused.Reason.*;

import edu.wif3006.messaging.Channel;
import edu.wif3006.messaging.ChannelHub;
import edu.wif3006.messaging.MessageRefused;
import edu.wif3006.messaging.osgi.ChannelHubService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

// walks through UC-2.1 to UC-2.5 and prints each step
record MessagingScenario() {
    static final Set<String> MEMBERS = Set.of("amy", "ben", "cam");
    static final String RUDE = "this is damn broken";

    String run(ChannelHubService service) {
        ChannelHub hub = service.createHub(MEMBERS);
        List<String> out = new ArrayList<>();
        out.add("Channel Messaging OSGi demo");
        out.add("Active filters: " + filters(service));

        // UC-2.1
        Channel general = hub.create("amy", "general", "Team chat", false);
        Channel leads = hub.create("amy", "Project Leads", "Planning", true);
        out.add("UC-2.1 amy created #" + general.id() + " and private #" + leads.id());
        long slides = general.post("ben", "Slides are ready").id();
        general.edit("ben", slides, "Slides v2 are ready");
        out.add("UC-2.1 ben posted and edited: \"" + general.feed("ben").get(0).text() + "\"");
        out.add("UC-2.1 cam editing ben's message refused: " + refused(NOT_AUTHOR, () -> general.edit("cam", slides, "x")));
        out.add("UC-2.1 ben opening #project-leads refused: " + refused(NO_ACCESS, () -> hub.open("ben", "project-leads")));
        leads.addMember("amy", "ben");
        out.add("UC-2.1 amy added ben; ben now sees " + hub.visibleTo("ben").size() + " channels");

        // UC-2.2
        long question = general.post("amy", "Who records the demo?").id();
        long answer = general.reply("cam", question, "I will").id();
        expect(1, general.thread("ben", question).replies().size(), "thread reply");
        out.add("UC-2.2 cam replied in a thread; feed has " + general.feed("ben").size()
                + " messages, thread has " + general.replyCount(question) + " reply");
        out.add("UC-2.2 reply to a reply refused: " + refused(NESTED_REPLY, () -> general.reply("ben", answer, "Me too")));

        // UC-2.3
        out.add("UC-2.3 " + moderationLine(general, service));

        // UC-2.4
        long notice = general.post("amy", "Demo video due Friday").id();
        general.pin("amy", notice);
        expect("Demo video due Friday", general.pinned("cam").get(0).text(), "pin");
        out.add("UC-2.4 amy pinned \"Demo video due Friday\"; ben pinning refused: "
                + refused(NOT_CHANNEL_OWNER, () -> general.pin("ben", slides)));
        out.add("UC-2.4 pinning a reply refused: " + refused(REPLY_NOT_PINNABLE, () -> general.pin("amy", answer)));

        // UC-2.5
        leads.post("amy", "Slides review on Monday");
        var hits = hub.search("ben", "slides", null);
        out.add("UC-2.5 ben searched \"slides\": " + hits.size() + " messages in "
                + hits.stream().map(h -> "#" + h.channelId()).distinct().sorted().toList());
        out.add("UC-2.5 cam searching #project-leads refused: "
                + refused(NO_ACCESS, () -> hub.search("cam", "slides", "project-leads")));

        // UC-2.1 delete
        out.add("UC-2.1 ben deleting #general refused: " + refused(NOT_CHANNEL_OWNER, () -> hub.delete("ben", "general")));
        hub.delete("amy", "general");
        expect(1, hub.visibleTo("amy").size(), "delete channel");
        out.add("UC-2.1 amy deleted #general");
        out.add("All five use cases passed");
        return String.join(System.lineSeparator(), out);
    }

    // UC-2.3 on its own, to show the filter bundle being stopped and started
    String moderationCheck(ChannelHubService service) {
        Channel channel = service.createHub(MEMBERS).create("amy", "general", "", false);
        return "Moderation check (active filters: " + filters(service) + "): " + moderationLine(channel, service);
    }

    private static String moderationLine(Channel channel, ChannelHubService service) {
        if (service.activeFilters().contains("profanity")) {
            return "ben posting \"" + RUDE + "\" refused: " + refused(BLOCKED_BY_FILTER, () -> channel.post("ben", RUDE));
        }
        channel.post("ben", RUDE);
        return "ben posting \"" + RUDE + "\" was allowed: no profanity filter is running";
    }

    private static String filters(ChannelHubService service) {
        List<String> names = service.activeFilters();
        return names.isEmpty() ? "none" : String.join(", ", names);
    }

    private static String refused(MessageRefused.Reason expected, Runnable action) {
        try {
            action.run();
        } catch (MessageRefused refused) {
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
