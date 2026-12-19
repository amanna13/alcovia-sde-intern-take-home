package com.alcovia.tools.service;

import com.alcovia.tools.error.ToolException;
import com.alcovia.tools.model.Faq;
import com.alcovia.tools.model.Meta;
import com.alcovia.tools.model.Role;
import com.alcovia.tools.storage.DataStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FaqSearchServiceTest {

    private DataStore store;
    private FaqSearchService service;

    @BeforeEach
    void setUp() {
        store = mock(DataStore.class);
        when(store.loadMeta()).thenReturn(new Meta("2026-12-21T10:00:00+05:30", "Asia/Kolkata", ""));
        service = new FaqSearchService(store, new AppClock(store));
    }

    private Faq faq(String id, String question, String answer, String updatedAt, String audience) {
        return new Faq(id, question, answer, "general", updatedAt, audience);
    }

    @Test
    void excludesStaleEntriesOlderThanFreshnessWindow() {
        when(store.findFaqs()).thenReturn(List.of(
                faq("F100", "What is the refund policy?", "Old refund answer.", "2025-12-20", "all"),
                faq("F101", "What is the scholarship policy?", "Current scholarship answer.", "2026-11-01", "all")));
        assertEquals(List.of("F101"), service.search("policy", Role.TEEN).stream().map(Faq::faq_id).toList());
    }

    @Test
    void duplicateQuestionsResolveToNewestUpdatedAt() {
        when(store.findFaqs()).thenReturn(List.of(
                faq("F002", "How do I reschedule a session?", "Old 24 hour rule.", "2025-08-10", "all"),
                faq("F017", "How do I reschedule a session?", "New 12 hour rule.", "2026-09-01", "all")));
        List<Faq> results = service.search("reschedule session", Role.PARENT);
        assertEquals(1, results.size());
        assertEquals("F017", results.get(0).faq_id());
    }

    @Test
    void internalEntriesOnlyVisibleToCoaches() {
        when(store.findFaqs()).thenReturn(List.of(
                faq("F020", "What retention discount can a coach offer?", "Up to 10%", "2026-10-02", "internal"),
                faq("F015", "Is there a sibling discount?", "Yes, 15%", "2026-05-30", "all")));
        assertTrue(service.search("discount", Role.TEEN).stream().noneMatch(f -> f.faq_id().equals("F020")));
        assertTrue(service.search("discount", Role.PARENT).stream().noneMatch(f -> f.faq_id().equals("F020")));
        List<Faq> coachResults = service.search("retention discount coach", Role.COACH);
        assertEquals("F020", coachResults.get(0).faq_id());
    }

    @Test
    void entriesWithInvalidDatesAreIgnored() {
        when(store.findFaqs()).thenReturn(List.of(
                faq("F900", "How long is a session?", "45 minutes.", "not-a-date", "all")));
        assertEquals(0, service.search("session length", Role.TEEN).size());
    }

    @Test
    void emptyOrStopwordQueryIsRejected() {
        ToolException blank = assertThrows(ToolException.class, () -> service.search("  ", Role.TEEN));
        assertEquals("invalid_request", blank.getCode().value());
        ToolException vague = assertThrows(ToolException.class, () -> service.search("how do i the", Role.TEEN));
        assertEquals("needs_clarification", vague.getCode().value());
    }
}
