package edu.wif3006.messaging;

import static edu.wif3006.messaging.MessageRefused.Reason.BLOCKED_BY_FILTER;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

// runs every filter that is plugged in right now
final class Moderation {
    private final Supplier<? extends List<? extends MessageFilter>> filters;

    Moderation(Supplier<? extends List<? extends MessageFilter>> filters) {
        this.filters = filters;
    }

    void check(String text) {
        for (MessageFilter filter : filters.get()) {
            Optional<String> blocked = filter.check(text);
            if (blocked.isPresent()) {
                throw new MessageRefused(BLOCKED_BY_FILTER, "Blocked by the " + filter.name() + " filter: "
                        + blocked.get());
            }
        }
    }

    List<String> names() {
        return filters.get().stream().map(MessageFilter::name).toList();
    }
}
