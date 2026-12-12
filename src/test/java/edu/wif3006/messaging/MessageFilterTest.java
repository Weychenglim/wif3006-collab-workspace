package edu.wif3006.messaging;

import static edu.wif3006.messaging.ChannelManagementTest.assertRefused;
import static edu.wif3006.messaging.ChannelManagementTest.hub;
import static edu.wif3006.messaging.MessageRefused.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

import edu.wif3006.messaging.filter.KeywordFilter;
import edu.wif3006.messaging.filter.ProfanityFilter;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

// UC-2.3 pluggable keyword and profanity filter
class MessageFilterTest {
    private final ProfanityFilter profanity = new ProfanityFilter();
    private final KeywordFilter keyword = new KeywordFilter(List.of("buy now", "quiz answers"));

    @Test
    void profanityFilterBlocksWholeWordsInAnyCase() {
        assertTrue(profanity.check("This is DAMN broken").isPresent());
        assertTrue(profanity.check("you idiot.").isPresent());
        assertTrue(profanity.check("please shut   up").isPresent());
        assertEquals(Optional.empty(), profanity.check("Amsterdam is lovely"));
        assertEquals(Optional.empty(), profanity.check("Scrapbook club at 5"));
    }

    @Test
    void profanityFilterSeesThroughSimpleDisguises() {
        assertTrue(profanity.check("d@mn it").isPresent());
        assertTrue(profanity.check("1diot").isPresent());
        assertTrue(profanity.check("$tupid bug").isPresent());
    }

    @Test
    void keywordFilterBlocksConfiguredPhrases() {
        assertEquals(Optional.of("\"buy now\" is a banned keyword in this workspace."),
                keyword.check("Cheap laptops, BUY NOW!"));
        assertTrue(keyword.check("anyone got the quiz  answers?").isPresent());
        assertEquals(Optional.empty(), keyword.check("I will buy lunch now"));
        assertEquals(List.of("buy now", "quiz answers"), keyword.keywords());
    }

    @Test
    void blockedPostEditReplyAndChannelNameAreRefused() {
        ChannelHub hub = hub(List.of(profanity, keyword));
        Channel channel = hub.create("amy", "general", "", false);
        long id = channel.post("ben", "Status update").id();

        MessageRefused refused = assertThrows(MessageRefused.class, () -> channel.post("ben", "this is damn broken"));
        assertEquals(BLOCKED_BY_FILTER, refused.reason());
        assertEquals("Blocked by the profanity filter: please keep the language respectful.", refused.getMessage());
        assertRefused(BLOCKED_BY_FILTER, () -> channel.edit("ben", id, "buy now"));
        assertRefused(BLOCKED_BY_FILTER, () -> channel.reply("cam", id, "stupid"));
        assertRefused(BLOCKED_BY_FILTER, () -> hub.create("cam", "crap talk", "", false));
        assertEquals(List.of("Status update"), channel.feed("amy").stream().map(Message::text).toList());
    }

    @Test
    void filtersRunInOrderAndReportTheFirstBlock() {
        ChannelHub hub = hub(List.of(keyword, profanity));
        Channel channel = hub.create("amy", "general", "", false);

        MessageRefused refused = assertThrows(MessageRefused.class, () -> channel.post("ben", "damn, buy now"));

        assertTrue(refused.getMessage().startsWith("Blocked by the keyword filter"));
        assertEquals(List.of("keyword", "profanity"), hub.activeFilters());
    }

    @Test
    void filtersCanBePluggedInAndOutWhileRunning() {
        List<MessageFilter> plugged = new ArrayList<>();
        ChannelHub hub = new ChannelHub(ChannelManagementTest.MEMBERS, () -> List.copyOf(plugged),
                Clock.fixed(ChannelManagementTest.NOW, ZoneOffset.UTC));
        Channel channel = hub.create("amy", "general", "", false);

        assertEquals("damn printer", channel.post("ben", "damn printer").text());
        plugged.add(profanity);
        assertRefused(BLOCKED_BY_FILTER, () -> channel.post("ben", "damn printer"));
        plugged.clear();
        assertDoesNotThrow(() -> channel.post("ben", "damn printer"));
        assertEquals(List.of(), hub.activeFilters());
    }

    @Test
    void customFilterPlugsInWithoutChangingTheHub() {
        MessageFilter shouting = new MessageFilter() {
            public String name() { return "shouting"; }
            public Optional<String> check(String text) {
                return text.length() > 5 && text.equals(text.toUpperCase()) ? Optional.of("no shouting.") : Optional.empty();
            }
        };
        Channel channel = hub(List.of(shouting)).create("amy", "general", "", false);

        assertRefused(BLOCKED_BY_FILTER, () -> channel.post("ben", "WHERE IS EVERYONE"));
        assertDoesNotThrow(() -> channel.post("ben", "OK!"));
    }
}
