package edu.wif3006.messaging;

import static edu.wif3006.messaging.MessageRefused.Reason.*;

import java.text.Normalizer;
import java.time.Clock;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

// channels of one workspace
public final class ChannelHub {
    public static final int MAX_RESULTS = 50;

    public record SearchHit(String channelId, String channelName, Message message) {}

    private final Map<String, Channel> channels = new LinkedHashMap<>();
    private final Set<String> memberIds;
    private final Moderation moderation;
    private final Clock clock;

    // filters is asked again on every check, so filters can be plugged in and out while running
    public ChannelHub(Set<String> memberIds, Supplier<? extends List<? extends MessageFilter>> filters, Clock clock) {
        this.memberIds = Set.copyOf(memberIds);
        this.moderation = new Moderation(filters);
        this.clock = clock;
    }

    public ChannelHub(Set<String> memberIds, List<? extends MessageFilter> filters, Clock clock) {
        this(memberIds, supplierOf(List.copyOf(filters)), clock);
    }

    // UC-2.1 manage channels
    public synchronized Channel create(String actorId, String name, String description, boolean privateChannel) {
        requireMember(actorId);
        String cleanName = Channel.cleanName(name);
        String cleanDescription = Channel.cleanDescription(description);
        String id = slug(cleanName);
        if (channels.containsKey(id)) {
            throw new MessageRefused(CHANNEL_EXISTS, "A channel named #" + id + " already exists.");
        }
        moderation.check(cleanName + "\n" + cleanDescription);
        return restore(Channel.newState(id, actorId, cleanName, cleanDescription, privateChannel, clock.instant()));
    }

    // load a saved channel into this hub
    public synchronized Channel restore(Channel.State state) {
        Channel channel = new Channel(state, memberIds, moderation, clock);
        channels.put(state.id(), channel);
        return channel;
    }

    public synchronized Channel open(String actorId, String id) {
        requireMember(actorId);
        Channel channel = channels.get(id);
        if (channel == null) {
            throw new MessageRefused(NOT_FOUND, "This channel does not exist.");
        }
        if (!channel.canView(actorId)) {
            throw new MessageRefused(NO_ACCESS, "This channel is private.");
        }
        return channel;
    }

    public synchronized List<Channel> visibleTo(String actorId) {
        requireMember(actorId);
        return channels.values().stream().filter(c -> c.canView(actorId)).toList();
    }

    public synchronized void delete(String actorId, String id) {
        if (!open(actorId, id).isOwner(actorId)) {
            throw new MessageRefused(NOT_CHANNEL_OWNER, "Only the channel owner can delete this channel.");
        }
        channels.remove(id);
    }

    // UC-2.5 search messages by keyword; every word must appear, newest first
    public synchronized List<SearchHit> search(String actorId, String query, String channelId) {
        requireMember(actorId);
        String clean = query == null ? "" : query.trim();
        if (clean.length() < 2 || clean.length() > 100) {
            throw new IllegalArgumentException("Search for 2 to 100 characters.");
        }
        List<String> words = Arrays.stream(fold(clean).split("\\s+")).toList();
        List<Channel> scope = channelId == null || channelId.isBlank()
                ? visibleTo(actorId) : List.of(open(actorId, channelId));
        return scope.stream()
                .flatMap(c -> c.allMessages().stream().map(m -> new SearchHit(c.id(), c.name(), m)))
                .filter(hit -> words.stream().allMatch(fold(hit.message().text())::contains))
                .sorted(Comparator.comparing((SearchHit hit) -> hit.message().createdAt()).reversed()
                        .thenComparing(hit -> hit.message().id(), Comparator.reverseOrder()))
                .limit(MAX_RESULTS)
                .toList();
    }

    // UC-2.3 which filters are plugged in right now
    public List<String> activeFilters() {
        return moderation.names();
    }

    public Set<String> memberIds() {
        return memberIds;
    }

    // "Project Leads!" becomes "project-leads"
    public static String slug(String name) {
        String plain = Normalizer.normalize(name, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        String slug = plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        if (slug.isEmpty()) {
            throw new IllegalArgumentException("Channel name needs at least one letter or digit.");
        }
        return slug;
    }

    private static String fold(String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    private static <T> Supplier<List<T>> supplierOf(List<T> fixed) {
        return () -> fixed;
    }

    private void requireMember(String actorId) {
        if (!memberIds.contains(actorId)) {
            throw new MessageRefused(NOT_MEMBER, actorId + " is not a workspace member.");
        }
    }
}
