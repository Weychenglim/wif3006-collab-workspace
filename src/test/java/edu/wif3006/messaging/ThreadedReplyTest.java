package edu.wif3006.messaging;

import static edu.wif3006.messaging.ChannelManagementTest.assertRefused;
import static edu.wif3006.messaging.ChannelManagementTest.hub;
import static edu.wif3006.messaging.MessageRefused.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

// UC-2.2 threaded replies
class ThreadedReplyTest {
    private final ChannelHub hub = hub(List.of());
    private final Channel channel = hub.create("amy", "general", "", false);
    private final long question = channel.post("ben", "Who is presenting?").id();

    @Test
    void replyJoinsThreadNotTheFeed() {
        Message reply = channel.reply("cam", question, "I can do the demo");

        assertEquals(question, reply.parentId());
        assertTrue(reply.reply());
        assertEquals(List.of("Who is presenting?"), channel.feed("amy").stream().map(Message::text).toList());
        assertEquals(1, channel.replyCount(question));
    }

    @Test
    void threadListsRepliesOldestFirst() {
        channel.reply("cam", question, "Me");
        channel.reply("amy", question, "Me too");

        Channel.ReplyThread thread = channel.thread("ben", question);

        assertEquals("Who is presenting?", thread.parent().text());
        assertEquals(List.of("Me", "Me too"), thread.replies().stream().map(Message::text).toList());
    }

    @Test
    void replyToAReplyIsRefused() {
        long reply = channel.reply("cam", question, "Me").id();

        assertRefused(NESTED_REPLY, () -> channel.reply("amy", reply, "Nested"));
        assertRefused(NESTED_REPLY, () -> channel.thread("amy", reply));
    }

    @Test
    void replyToMissingMessageIsRefused() {
        assertRefused(NOT_FOUND, () -> channel.reply("cam", 99, "Hello?"));
    }

    @Test
    void deletingThreadStartDeletesItsReplies() {
        channel.reply("cam", question, "Me");
        channel.post("cam", "Unrelated");

        channel.delete("ben", question);

        assertEquals(List.of("Unrelated"), channel.feed("amy").stream().map(Message::text).toList());
        assertEquals(0, channel.replyCount(question));
    }

    @Test
    void repliesInPrivateChannelNeedAccess() {
        Channel leads = hub.create("amy", "leads", "", true);
        long id = leads.post("amy", "Budget?").id();

        assertRefused(NO_ACCESS, () -> leads.reply("ben", id, "Fine"));
        assertRefused(NO_ACCESS, () -> leads.thread("ben", id));
    }
}
