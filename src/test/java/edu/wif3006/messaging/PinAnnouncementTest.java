package edu.wif3006.messaging;

import static edu.wif3006.messaging.ChannelManagementTest.assertRefused;
import static edu.wif3006.messaging.ChannelManagementTest.hub;
import static edu.wif3006.messaging.MessageRefused.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

// UC-2.4 pin announcements
class PinAnnouncementTest {
    private final ChannelHub hub = hub(List.of());
    private final Channel channel = hub.create("amy", "general", "", false);
    private final long notice = channel.post("amy", "Demo video due Friday").id();

    @Test
    void ownerPinsAnnouncement() {
        Message pinned = channel.pin("amy", notice);

        assertTrue(pinned.pinned());
        assertEquals("amy", pinned.pinnedBy());
        assertEquals(List.of("Demo video due Friday"), channel.pinned("cam").stream().map(Message::text).toList());
    }

    @Test
    void onlyChannelOwnerPinsOrUnpins() {
        assertRefused(NOT_CHANNEL_OWNER, () -> channel.pin("ben", notice));
        channel.pin("amy", notice);
        assertRefused(NOT_CHANNEL_OWNER, () -> channel.unpin("ben", notice));
    }

    @Test
    void unpinRemovesFromPinnedList() {
        channel.pin("amy", notice);
        channel.unpin("amy", notice);

        assertTrue(channel.pinned("amy").isEmpty());
        assertFalse(channel.feed("amy").get(0).pinned());
    }

    @Test
    void pinningTwiceKeepsFirstPin() {
        Message first = channel.pin("amy", notice);

        assertEquals(first, channel.pin("amy", notice));
        assertEquals(1, channel.pinned("amy").size());
    }

    @Test
    void repliesCannotBePinned() {
        long reply = channel.reply("ben", notice, "Noted").id();

        assertRefused(REPLY_NOT_PINNABLE, () -> channel.pin("amy", reply));
    }

    @Test
    void atMostThreePinsAndNewestPinComesFirst() {
        var now = new AtomicReference<>(ChannelManagementTest.NOW);
        Clock ticking = new Clock() {
            public ZoneOffset getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return now.getAndUpdate(t -> t.plus(Duration.ofMinutes(1))); }
        };
        Channel board = new ChannelHub(Set.of("amy", "ben"), List.of(), ticking).create("amy", "news", "", false);
        long a = board.post("amy", "A").id();
        long b = board.post("amy", "B").id();
        long c = board.post("amy", "C").id();
        long d = board.post("amy", "D").id();
        board.pin("amy", a);
        board.pin("amy", b);
        board.pin("amy", c);

        assertRefused(PIN_LIMIT_REACHED, () -> board.pin("amy", d));
        assertEquals(List.of("C", "B", "A"), board.pinned("ben").stream().map(Message::text).toList());

        board.unpin("amy", a);
        board.pin("amy", d);
        assertEquals(List.of("D", "C", "B"), board.pinned("ben").stream().map(Message::text).toList());
    }

    @Test
    void deletingPinnedMessageRemovesThePin() {
        channel.pin("amy", notice);
        channel.delete("amy", notice);

        assertTrue(channel.pinned("amy").isEmpty());
    }
}
