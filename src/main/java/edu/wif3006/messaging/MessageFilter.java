package edu.wif3006.messaging;

import java.util.Optional;

// UC-2.3: a pluggable moderation rule; Spring injects them as beans, OSGi finds them as services
public interface MessageFilter {
    // short name shown to members, such as "profanity"
    String name();

    // empty when the text is allowed, otherwise the reason it was blocked
    Optional<String> check(String text);
}
