package com.alcovia.tools.service;

import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.model.Faq;
import com.alcovia.tools.model.Role;
import com.alcovia.tools.storage.DataStore;
import com.alcovia.tools.util.DateTimes;
import com.alcovia.tools.util.TextNormalizer;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Keyword search over the supplied FAQ dataset.
 *
 * <ul>
 *   <li>Only entries supported by the dataset are returned.</li>
 *   <li>Internal-audience entries are visible only to coaches.</li>
 *   <li>When duplicate questions exist, the most recently updated answer wins.</li>
 *   <li>Entries older than {@value #FRESHNESS_DAYS} days are considered stale and excluded.</li>
 * </ul>
 */
@Service
public class FaqSearchService {

    static final int FRESHNESS_DAYS = 365;
    private static final int MAX_RESULTS = 5;

    private final DataStore dataStore;
    private final AppClock clock;

    public FaqSearchService(DataStore dataStore, AppClock clock) {
        this.dataStore = dataStore;
        this.clock = clock;
    }

    public List<Faq> search(String rawQuery, Role callerRole) {
        if (rawQuery == null || rawQuery.isBlank()) {
            throw ToolException.invalidRequest("Argument 'query' must not be empty.");
        }
        List<String> queryTokens = TextNormalizer.meaningfulTokens(rawQuery);
        if (queryTokens.isEmpty()) {
            throw ToolException.needsClarification(
                    "The query does not contain enough specific terms to search the FAQs. Ask for more detail.");
        }
        queryTokens = expandSynonyms(queryTokens);

        LocalDate today = clock.today();
        Map<String, Faq> latestPerQuestion = new LinkedHashMap<>();
        Map<Faq, LocalDate> updatedDates = new LinkedHashMap<>();

        for (Faq faq : dataStore.findFaqs()) {
            if (!isVisibleTo(faq, callerRole)) {
                continue;
            }
            Optional<LocalDate> updated = DateTimes.parseDataDate(faq.updated_at());
            if (updated.isEmpty()) {
                continue;
            }
            if (updated.get().isBefore(today.minusDays(FRESHNESS_DAYS))) {
                continue;
            }
            String key = normalizedQuestion(faq.question());
            Faq existing = latestPerQuestion.get(key);
            if (existing == null || updated.get().isAfter(updatedDates.get(existing))) {
                if (existing != null) {
                    updatedDates.remove(existing);
                }
                latestPerQuestion.put(key, faq);
                updatedDates.put(faq, updated.get());
            }
        }

        String normalizedQuery = normalize(rawQuery);
        record ScoredFaq(Faq faq, int score, LocalDate updated) {
        }
        List<ScoredFaq> scored = new ArrayList<>();
        for (Faq faq : latestPerQuestion.values()) {
            int score = score(faq, queryTokens, normalizedQuery);
            if (score > 0) {
                scored.add(new ScoredFaq(faq, score, updatedDates.get(faq)));
            }
        }
        if (scored.isEmpty()) {
            return List.of();
        }
        scored.sort(Comparator.comparingInt(ScoredFaq::score).reversed()
                .thenComparing(s -> s.updated(), Comparator.reverseOrder())
                .thenComparing(s -> s.faq().faq_id()));
        int bestScore = scored.get(0).score();
        // Keep only results reasonably close to the best match to avoid noise.
        return scored.stream()
                .filter(s -> s.score() * 2 >= bestScore)
                .limit(MAX_RESULTS)
                .map(ScoredFaq::faq)
                .toList();
    }

    private static final Map<String, List<String>> SYNONYMS = Map.ofEntries(
            Map.entry("reschedule", List.of("move", "postpone", "change")),
            Map.entry("move", List.of("reschedule", "postpone", "change")),
            Map.entry("change", List.of("reschedule", "move")),
            Map.entry("postpone", List.of("reschedule", "move")),
            Map.entry("length", List.of("long", "duration", "minute")),
            Map.entry("long", List.of("length", "duration", "minute")),
            Map.entry("duration", List.of("long", "length", "minute")),
            Map.entry("last", List.of("long", "duration", "minute")),
            Map.entry("minute", List.of("long", "length", "duration")),
            Map.entry("contact", List.of("reach", "message", "coach")),
            Map.entry("reach", List.of("contact", "message")),
            Map.entry("pause", List.of("break", "stop")),
            Map.entry("break", List.of("pause", "holiday")),
            Map.entry("certificate", List.of("certify", "complete")),
            Map.entry("price", List.of("fee", "payment", "cost")),
            Map.entry("fee", List.of("price", "payment", "discount")),
            Map.entry("cost", List.of("price", "fee", "payment")));

    private static List<String> expandSynonyms(List<String> tokens) {
        java.util.LinkedHashSet<String> expanded = new java.util.LinkedHashSet<>(tokens);
        for (String token : tokens) {
            List<String> synonyms = SYNONYMS.get(token);
            if (synonyms != null) {
                expanded.addAll(synonyms);
            }
        }
        return new ArrayList<>(expanded);
    }

    private boolean isVisibleTo(Faq faq, Role role) {
        String audience = faq.audience() == null ? "all" : faq.audience().trim().toLowerCase(Locale.ROOT);
        if ("all".equals(audience)) {
            return true;
        }
        return "internal".equals(audience) && role == Role.COACH;
    }

    private int score(Faq faq, List<String> queryTokens, String normalizedQuery) {
        Set<String> questionTokens = new HashSet<>(TextNormalizer.tokenize(faq.question()));
        Set<String> answerTokens = new HashSet<>(TextNormalizer.tokenize(faq.answer()));
        int score = 0;
        for (String token : queryTokens) {
            if (questionTokens.contains(token)) {
                score += 3;
            } else if (answerTokens.contains(token)) {
                score += 1;
            }
        }
        if (score > 0 && normalize(faq.question()).contains(normalizedQuery)) {
            score += 5;
        }
        return score;
    }

    private static String normalizedQuestion(String question) {
        return normalize(question);
    }

    private static String normalize(String text) {
        return text == null ? "" : text.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
