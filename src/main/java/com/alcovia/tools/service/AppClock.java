package com.alcovia.tools.service;

import com.alcovia.tools.model.Meta;
import com.alcovia.tools.storage.DataStore;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

/**
 * Application clock backed exclusively by {@code data/meta.json}. The system clock is
 * never consulted for application dates.
 */
@Service
public class AppClock {

    private final DataStore dataStore;

    public AppClock(DataStore dataStore) {
        this.dataStore = dataStore;
    }

    public OffsetDateTime now() {
        Meta meta = dataStore.loadMeta();
        ZoneId zone = zone(meta);
        String raw = meta.now();
        if (raw == null || raw.isBlank()) {
            throw new IllegalStateException("meta.json is missing 'now'.");
        }
        try {
            return OffsetDateTime.parse(raw.trim());
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDateTime.parse(raw.trim()).atZone(zone).toOffsetDateTime();
            } catch (DateTimeParseException ex) {
                throw new IllegalStateException("meta.json 'now' is not a valid datetime.");
            }
        }
    }

    public ZoneId zone() {
        return zone(dataStore.loadMeta());
    }

    public LocalDate today() {
        return now().atZoneSameInstant(zone()).toLocalDate();
    }

    private static ZoneId zone(Meta meta) {
        if (meta.timezone() == null || meta.timezone().isBlank()) {
            return ZoneId.of("Asia/Kolkata");
        }
        return ZoneId.of(meta.timezone().trim());
    }
}
