package edu.wif3006.messaging.filter;

import edu.wif3006.messaging.MessageFilter;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

// blocks rude words, including simple disguises such as "d@mn" or "1diot"
public final class ProfanityFilter implements MessageFilter {
    public static final List<String> DEFAULT_WORDS = List.of("damn", "crap", "idiot", "stupid", "shut up");

    private final WordMatcher matcher;

    public ProfanityFilter() {
        this(DEFAULT_WORDS);
    }

    public ProfanityFilter(Collection<String> words) {
        this.matcher = new WordMatcher(words);
    }

    @Override
    public String name() {
        return "profanity";
    }

    @Override
    public Optional<String> check(String text) {
        return matcher.firstMatch(undisguise(text)).map(word -> "please keep the language respectful.");
    }

    // swap look-alike symbols back to letters before matching
    static String undisguise(String text) {
        StringBuilder plain = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            plain.append(switch (c) {
                case '@', '4' -> 'a';
                case '3' -> 'e';
                case '1' -> 'i';
                case '0' -> 'o';
                case '$', '5' -> 's';
                default -> c;
            });
        }
        return plain.toString();
    }
}
