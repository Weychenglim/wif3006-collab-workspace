package edu.wif3006.messaging;

import static edu.wif3006.messaging.MessageRefused.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

// UC-2.1 manage channels and messages
class ChannelManagementTest {
    static final Instant NOW = Instant.parse("2026-12-14T02:00:00Z");
    static final Set<String> MEMBERS = Set.of("amy", "ben", "cam");

    private final ChannelHub hub = hub(List.of());

    static ChannelHub hub(List<MessageFilter> filters) {
        return new ChannelHub(MEMBERS, filters, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    static void assertRefused(MessageRefused.Reason reason, Executable action) {
        assertEquals(reason, assertThrows(MessageRefused.class, action).reason());
    }

    @Test
    void creatorOwnsNewChannelWithSlugId() {
        Channel channel = hub.create("amy", "  Project Leads! ", " Weekly plans ", false);

        assertEquals("project-leads", channel.id());
        assertEquals("Project Leads!", channel.name());
        assertEquals("Weekly plans", channel.description());
        assertEquals("amy", channel.ownerId());
        assertEquals(NOW, channel.createdAt());
    }

    @Test
    void hashPrefixIsDroppedFromName() {
        assertEquals("general", hub.create("amy", "#general", "", false).name());
    }

    @Test
    void duplicateOrInvalidNameIsRejected() {
        hub.create("amy", "general", "", false);

        assertRefused(CHANNEL_EXISTS, () -> hub.create("ben", "General", "", false));
        assertThrows(IllegalArgumentException.class, () -> hub.create("amy", " ", "", false));
        assertThrows(IllegalArgumentException.class, () -> hub.create("amy", "x".repeat(41), "", false));
        assertThrows(IllegalArgumentException.class, () -> hub.create("amy", "!!!", "", false));
        assertThrows(IllegalArgumentException.class, () -> hub.create("amy", "ok", "x".repeat(201), false));
    }

    @Test
    void outsiderCannotUseTheHub() {
        assertRefused(NOT_MEMBER, () -> hub.create("zoe", "general", "", false));
        assertRefused(NOT_MEMBER, () -> hub.visibleTo("zoe"));
    }

    @Test
    void privateChannelIsVisibleOnlyToItsMembers() {
        hub.create("amy", "general", "", false);
        Channel leads = hub.create("amy", "leads", "", true);

        assertEquals(List.of("general"), hub.visibleTo("ben").stream().map(Channel::id).toList());
        assertRefused(NO_ACCESS, () -> hub.open("ben", "leads"));

        leads.addMember("amy", "ben");
        assertEquals("leads", hub.open("ben", "leads").id());
        assertRefused(NOT_CHANNEL_OWNER, () -> leads.addMember("ben", "cam"));

        leads.removeMember("amy", "ben");
        assertRefused(NO_ACCESS, () -> leads.post("ben", "hello"));
        assertThrows(IllegalArgumentException.class, () -> leads.removeMember("amy", "amy"));
        assertRefused(NOT_MEMBER, () -> leads.addMember("amy", "zoe"));
    }

    @Test
    void ownerRenamesAndDeletesChannel() {
        Channel channel = hub.create("amy", "general", "", false);

        channel.rename("amy", "General chat", "Anything goes");
        assertEquals("General chat", channel.name());
        assertEquals("general", channel.id());
        assertRefused(NOT_CHANNEL_OWNER, () -> channel.rename("ben", "Mine", ""));

        assertRefused(NOT_CHANNEL_OWNER, () -> hub.delete("ben", "general"));
        hub.delete("amy", "general");
        assertRefused(NOT_FOUND, () -> hub.open("amy", "general"));
    }

    @Test
    void membersPostAndFeedIsOldestFirst() {
        Channel channel = hub.create("amy", "general", "", false);

        Message first = channel.post("ben", "  Hello team  ");
        channel.post("cam", "Hi Ben");

        assertEquals(new Message(1, "general", "ben", "Hello team", null, NOW, null, null, null), first);
        assertEquals(List.of("Hello team", "Hi Ben"), channel.feed("amy").stream().map(Message::text).toList());
    }

    @Test
    void emptyOrTooLongMessageIsRejected() {
        Channel channel = hub.create("amy", "general", "", false);

        assertThrows(IllegalArgumentException.class, () -> channel.post("ben", "  "));
        assertThrows(IllegalArgumentException.class, () -> channel.post("ben", "x".repeat(2001)));
        assertDoesNotThrow(() -> channel.post("ben", "x".repeat(2000)));
    }

    @Test
    void onlyAuthorEditsMessage() {
        Channel channel = hub.create("amy", "general", "", false);
        long id = channel.post("ben", "Meeting at 3").id();

        Message edited = channel.edit("ben", id, "Meeting at 4");

        assertEquals("Meeting at 4", edited.text());
        assertEquals(NOW, edited.editedAt());
        assertRefused(NOT_AUTHOR, () -> channel.edit("amy", id, "Meeting at 5"));
        assertRefused(NOT_FOUND, () -> channel.edit("ben", 99, "x"));
    }

    @Test
    void authorOrChannelOwnerDeletesMessage() {
        Channel channel = hub.create("amy", "general", "", false);
        long bens = channel.post("ben", "one").id();
        long cams = channel.post("cam", "two").id();

        assertRefused(NOT_AUTHOR, () -> channel.delete("cam", bens));
        channel.delete("ben", bens);
        channel.delete("amy", cams);

        assertTrue(channel.feed("amy").isEmpty());
    }

    @Test
    void stateRoundTripRestoresChannel() {
        Channel channel = hub.create("amy", "leads", "Plans", true);
        channel.addMember("amy", "ben");
        channel.post("ben", "Draft ready");

        Channel reloaded = hub(List.of()).restore(channel.state());

        assertEquals(channel.state(), reloaded.state());
        assertEquals(2, reloaded.post("amy", "Thanks").id());
    }
}
