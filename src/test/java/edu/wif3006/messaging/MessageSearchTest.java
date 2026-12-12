package edu.wif3006.messaging;

import static edu.wif3006.messaging.ChannelManagementTest.assertRefused;
import static edu.wif3006.messaging.ChannelManagementTest.hub;
import static edu.wif3006.messaging.MessageRefused.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

// UC-2.5 search messages by keyword
class MessageSearchTest {
    private final ChannelHub hub = hub(List.of());
    private final Channel general = hub.create("amy", "general", "", false);
    private final Channel random = hub.create("ben", "random", "", false);
    private final Channel leads = hub.create("amy", "leads", "", true);

    MessageSearchTest() {
        long q = general.post("ben", "When is the demo video due?").id();
        general.reply("amy", q, "The DEMO is due Friday");
        random.post("cam", "Lunch demo of the new cafe");
        leads.post("amy", "Secret demo plan");
    }

    @Test
    void findsMessagesAndRepliesAcrossVisibleChannels() {
        List<String> texts = hub.search("ben", "demo", null).stream().map(h -> h.message().text()).toList();

        assertEquals(3, texts.size());
        assertTrue(texts.contains("The DEMO is due Friday"));
        assertFalse(texts.contains("Secret demo plan"));
    }

    @Test
    void everyWordMustAppear() {
        var hits = hub.search("ben", "Demo  DUE", null);

        assertEquals(List.of("The DEMO is due Friday", "When is the demo video due?"),
                hits.stream().map(h -> h.message().text()).toList());
        assertEquals("general", hits.get(0).channelId());
        assertEquals("general", hits.get(0).channelName());
    }

    @Test
    void searchCanBeLimitedToOneChannel() {
        assertEquals(List.of("Lunch demo of the new cafe"),
                hub.search("ben", "demo", "random").stream().map(h -> h.message().text()).toList());
    }

    @Test
    void privateChannelResultsNeedAccess() {
        assertRefused(NO_ACCESS, () -> hub.search("ben", "demo", "leads"));
        assertEquals(4, hub.search("amy", "demo", null).size());
    }

    @Test
    void tooShortOrTooLongQueryIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> hub.search("ben", " a ", null));
        assertThrows(IllegalArgumentException.class, () -> hub.search("ben", "x".repeat(101), null));
        assertRefused(NOT_MEMBER, () -> hub.search("zoe", "demo", null));
    }

    @Test
    void noMatchGivesEmptyList() {
        assertTrue(hub.search("ben", "presentation", null).isEmpty());
    }
}
