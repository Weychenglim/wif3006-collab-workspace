package edu.wif3006.messaging.filter;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

// finds whole words or phrases, ignoring case and extra spaces
final class WordMatcher {
    private final List<Entry> entries;

    private record Entry(String word, Pattern pattern) {}

    WordMatcher(Collection<String> words) {
        this.entries = words.stream()
                .map(w -> w == null ? "" : w.trim().toLowerCase(Locale.ROOT))
                .filter(w -> !w.isEmpty())
                .distinct()
                .map(w -> new Entry(w, Pattern.compile("(?<![\\p{L}\\p{N}])"
                        + String.join("\\s+", Arrays.stream(w.split("\\s+")).map(Pattern::quote).toList())
                        + "(?![\\p{L}\\p{N}])")))
                .toList();
    }

    Optional<String> firstMatch(String text) {
        String folded = text.toLowerCase(Locale.ROOT);
        return entries.stream().filter(e -> e.pattern().matcher(folded).find()).map(Entry::word).findFirst();
    }

    List<String> words() {
        return entries.stream().map(Entry::word).toList();
    }
}
