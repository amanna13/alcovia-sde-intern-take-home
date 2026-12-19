package com.alcovia.tools.service;

import com.alcovia.tools.model.Meta;
import com.alcovia.tools.storage.DataStore;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AppClockTest {

    @Test
    void readsNowAndTimezoneFromMeta() {
        DataStore store = mock(DataStore.class);
        when(store.loadMeta()).thenReturn(new Meta("2026-12-21T10:00:00+05:30", "Asia/Kolkata", ""));
        AppClock clock = new AppClock(store);
        assertEquals(OffsetDateTime.parse("2026-12-21T10:00:00+05:30"), clock.now());
        assertEquals("2026-12-21", clock.today().toString());
        assertEquals("Asia/Kolkata", clock.zone().getId());
    }

    @Test
    void appliesTimezoneWhenMetaNowHasNoOffset() {
        DataStore store = mock(DataStore.class);
        when(store.loadMeta()).thenReturn(new Meta("2026-12-21T10:00:00", "Asia/Kolkata", ""));
        AppClock clock = new AppClock(store);
        assertEquals(OffsetDateTime.parse("2026-12-21T10:00:00+05:30"), clock.now());
    }

    @Test
    void invalidMetaNowFailsFast() {
        DataStore store = mock(DataStore.class);
        when(store.loadMeta()).thenReturn(new Meta("not-a-date", "Asia/Kolkata", ""));
        AppClock clock = new AppClock(store);
        assertThrows(IllegalStateException.class, clock::now);
    }
}
