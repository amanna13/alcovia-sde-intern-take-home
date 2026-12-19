package com.alcovia.tools.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class TextNormalizer {

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "is", "are", "was", "were", "be", "been", "being",
            "how", "what", "when", "where", "who", "whom", "why", "which",
            "do", "does", "did", "can", "could", "should", "would", "will", "shall", "may", "might", "must",
            "i", "me", "my", "we", "our", "you", "your", "they", "them", "their", "it", "its", "this", "that", "these", "those",
            "to", "of", "in", "on", "for", "with", "at", "by", "from", "about", "as", "into", "or", "and", "if", "not",
            "have", "has", "had", "there", "here", "any", "some", "all");

    private TextNormalizer() {
    }

    public static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null) {
            return tokens;
        }
        String[] parts = text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            tokens.add(stem(part));
        }
        return tokens;
    }

    public static List<String> meaningfulTokens(String text) {
        List<String> tokens = new ArrayList<>();
        for (String token : tokenize(text)) {
            if (!STOP_WORDS.contains(token) && !token.isEmpty()) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    private static String stem(String token) {
        if (token.length() > 3 && token.endsWith("s") && !token.endsWith("ss")) {
            return token.substring(0, token.length() - 1);
        }
        return token;
    }
}
