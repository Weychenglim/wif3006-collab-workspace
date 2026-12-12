package edu.wif3006.messaging.filter;

import edu.wif3006.messaging.MessageFilter;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

// blocks keywords or phrases the workspace bans, such as spam or leaked answers
public final class KeywordFilter implements MessageFilter {
    private final WordMatcher matcher;

    public KeywordFilter(Collection<String> bannedKeywords) {
        this.matcher = new WordMatcher(bannedKeywords);
    }

    @Override
    public String name() {
        return "keyword";
    }

    @Override
    public Optional<String> check(String text) {
        return matcher.firstMatch(text).map(word -> "\"" + word + "\" is a banned keyword in this workspace.");
    }

    public List<String> keywords() {
        return matcher.words();
    }
}
