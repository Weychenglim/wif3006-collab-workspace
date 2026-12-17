package edu.wif3006.messaging.web;

import edu.wif3006.kanban.web.WorkspaceDirectory;
import edu.wif3006.messaging.Channel;
import edu.wif3006.messaging.ChannelHub;
import edu.wif3006.messaging.MessageFilter;
import edu.wif3006.messaging.filter.KeywordFilter;
import edu.wif3006.messaging.filter.ProfanityFilter;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

// channel messaging beans; each MessageFilter bean is plugged into every hub
@Configuration
class MessagingConfig {

    // UC-2.3: turn off with messaging.filters.profanity.enabled=false
    @Bean
    @Order(1)
    @ConditionalOnProperty(name = "messaging.filters.profanity.enabled", havingValue = "true", matchIfMissing = true)
    MessageFilter profanityFilter() {
        return new ProfanityFilter();
    }

    // UC-2.3: banned words come from messaging.filters.banned-keywords
    @Bean
    @Order(2)
    MessageFilter keywordFilter(@Value("${messaging.filters.banned-keywords:}") List<String> keywords) {
        return new KeywordFilter(keywords);
    }

    @Bean
    ApplicationRunner seedChannels(JdbcChannelStore store, WorkspaceDirectory directory,
                                   ObjectProvider<MessageFilter> filters, Clock clock) {
        return args -> {
            var workspace = directory.currentWorkspace();
            Set<String> members = workspace.members().stream()
                    .map(WorkspaceDirectory.Member::id).collect(Collectors.toUnmodifiableSet());
            ChannelHub hub = new ChannelHub(members, filters.orderedStream().toList(), clock);
            store.seed(workspace.id(), () -> samples(hub));
        };
    }

    // a public channel with a pinned announcement and a thread, a quiet one, and a private one
    private static List<Channel.State> samples(ChannelHub hub) {
        Channel general = hub.create("amy", "general", "Team-wide chat and announcements", false);
        general.post("amy", "Welcome to the team workspace! Ask questions here.");
        long notice = general.post("amy", "Demo video is due in week 14. Each member records at least 5 minutes.").id();
        general.pin("amy", notice);
        long question = general.post("ben", "Has anyone started the component diagrams?").id();
        general.reply("cam", question, "I'm drawing the OSGi one in draw.io.");
        general.reply("amy", question, "Great, post it here when it's ready.");

        Channel random = hub.create("ben", "random", "Off-topic chat", false);
        random.post("cam", "Lunch at the faculty cafe today?");

        Channel leads = hub.create("amy", "project-leads", "Planning for the group leads", true);
        leads.addMember("amy", "ben");
        leads.post("amy", "Can we fix the demo order on Monday?");

        return List.of(general.state(), random.state(), leads.state());
    }
}
