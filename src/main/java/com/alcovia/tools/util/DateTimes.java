package com.alcovia.tools.util;

import com.alcovia.tools.error.ToolException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;

public final class DateTimes {

    private static final DateTimeFormatter OUTPUT_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");
    private static final DateTimeFormatter DMY_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/uuuu");

    private DateTimes() {
    }

    /**
     * Parses an ISO-8601 date-time that MUST carry an explicit UTC offset ("Z" or "+05:30").
     * Local date-times without an offset are rejected as ambiguous.
     */
    public static OffsetDateTime parseOffsetDateTimeStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ToolException.invalidRequest("A datetime value is required.");
        }
        try {
            return OffsetDateTime.parse(raw.trim(), DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        } catch (DateTimeParseException ex) {
            throw ToolException.invalidRequest(
                    "Datetime must be ISO-8601 with an explicit UTC offset, e.g. 2026-12-28T17:30:00+05:30.");
        }
    }

    public static String formatInZone(OffsetDateTime value, ZoneId zone) {
        ZoneOffset offset = zone.getRules().getOffset(value.toInstant());
        return value.withOffsetSameInstant(offset).format(OUTPUT_FORMAT);
    }

    public static String formatUtc(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant);
    }

    public static LocalDate parseIsoDateStrict(String raw, String fieldName) {
        try {
            return LocalDate.parse(raw.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException ex) {
            throw ToolException.invalidRequest(fieldName + " must be a valid date in YYYY-MM-DD format.");
        }
    }

    /**
     * Normalises the date formats found in the supplied data. Some progress logs use DD/MM/YYYY.
     */
    public static Optional<LocalDate> parseDataDate(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        try {
            return Optional.of(LocalDate.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE));
        } catch (DateTimeParseException ignored) {
            // fall through to DD/MM/YYYY
        }
        try {
            return Optional.of(LocalDate.parse(trimmed, DMY_FORMAT));
        } catch (DateTimeParseException ignored) {
            return Optional.empty();
        }
    }
}
