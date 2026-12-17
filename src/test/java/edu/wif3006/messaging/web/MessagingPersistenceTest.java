package edu.wif3006.messaging.web;

import static org.junit.jupiter.api.Assertions.*;

import edu.wif3006.CollabWorkspaceApplication;
import edu.wif3006.messaging.Channel;
import edu.wif3006.messaging.Channel.State;
import edu.wif3006.messaging.ChannelHub;
import edu.wif3006.messaging.Message;
import edu.wif3006.messaging.MessageRefused;
import edu.wif3006.messaging.web.JdbcChannelStore.ChannelKey;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

class MessagingPersistenceTest {
    private static final String WS = "test-ws";
    private static final ChannelKey KEY = new ChannelKey(WS, "leads");
    @TempDir Path directory;

    private final ChannelHub hub = new ChannelHub(Set.of("amy", "ben", "cam"), List.of(),
            Clock.fixed(Instant.parse("2026-12-14T02:00:00Z"), ZoneOffset.UTC));

    @Test
    void restartKeepsMembersMessagesRepliesEditsAndPins() {
        State saved;
        try (var instance = start()) {
            JdbcChannelStore store = instance.getBean(JdbcChannelStore.class);
            store.insert(WS, hub.create("amy", "Leads", "Planning", true).state());
            change(store, c -> c.addMember("amy", "ben"));
            change(store, c -> c.post("amy", "Demo order?"));
            change(store, c -> c.reply("ben", 1, "Me first"));
            change(store, c -> c.edit("ben", 2, "Me first, please"));
            change(store, c -> c.pin("amy", 1));
            change(store, c -> c.rename("amy", "Team leads", "Planning only"));
            saved = store.read(KEY).orElseThrow();
        }
        try (var instance = start()) {
            State reloaded = instance.getBean(JdbcChannelStore.class).read(KEY).orElseThrow();

            assertEquals(saved, reloaded);
            assertEquals("Team leads", reloaded.name());
            assertEquals(Set.of("amy", "ben"), reloaded.memberIds());
            Message reply = reloaded.messages().get(1);
            assertEquals(1L, reply.parentId());
            assertEquals("Me first, please", reply.text());
            assertNotNull(reply.editedAt());
            assertEquals("amy", reloaded.messages().get(0).pinnedBy());
            assertEquals(3, reloaded.nextMessageId());
        }
    }

    @Test
    void deletingThreadStartRemovesItsRepliesFromStorage() {
        try (var instance = start()) {
            JdbcChannelStore store = instance.getBean(JdbcChannelStore.class);
            store.insert(WS, hub.create("amy", "Leads", "", true).state());
            change(store, c -> c.post("amy", "Question"));
            change(store, c -> c.reply("amy", 1, "Answer"));
            change(store, c -> c.post("amy", "Other"));

            change(store, c -> c.delete("amy", 1));

            assertEquals(List.of("Other"), store.read(KEY).orElseThrow().messages().stream().map(Message::text).toList());
        }
    }

    @Test
    void deleteRemovesChannelAndItsMessages() {
        try (var instance = start()) {
            JdbcChannelStore store = instance.getBean(JdbcChannelStore.class);
            store.insert(WS, hub.create("amy", "Leads", "", true).state());
            change(store, c -> c.post("amy", "note"));

            assertThrows(MessageRefused.class, () -> store.delete(KEY, state -> hub.delete("ben", "leads")));
            assertTrue(store.read(KEY).isPresent());
            assertTrue(store.delete(KEY, state -> hub.delete("amy", "leads")));
            assertTrue(store.read(KEY).isEmpty());
            assertFalse(store.delete(KEY, state -> {}));
        }
    }

    @Test
    void refusedChangeSavesNothing() {
        try (var instance = start()) {
            JdbcChannelStore store = instance.getBean(JdbcChannelStore.class);
            store.insert(WS, hub.create("amy", "Leads", "", true).state());

            assertThrows(MessageRefused.class, () -> change(store, c -> c.post("cam", "let me in")));

            assertTrue(store.read(KEY).orElseThrow().messages().isEmpty());
        }
    }

    private void change(JdbcChannelStore store, Consumer<Channel> action) {
        store.update(KEY, state -> {
            Channel channel = hub.restore(state);
            action.accept(channel);
            return channel.state();
        }).orElseThrow();
    }

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(CollabWorkspaceApplication.class)
                .web(WebApplicationType.NONE)
                .run("--spring.main.banner-mode=off", "--spring.datasource.url=jdbc:h2:file:" +
                        directory.resolve("messaging").toString().replace('\\', '/') + ";WRITE_DELAY=0");
    }
}
