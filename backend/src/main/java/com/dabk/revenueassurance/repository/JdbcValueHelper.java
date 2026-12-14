package com.dabk.revenueassurance.repository;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Normalizes TEXT columns from revenue_assurance.sqlite where empty strings represent NULL.
 */
public final class JdbcValueHelper {

    public static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private JdbcValueHelper() {
    }

    public static String strip(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.toString().strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static Long safeLong(Object value) {
        String cleaned = strip(value);
        if (cleaned == null) {
            return null;
        }
        return Long.parseLong(cleaned);
    }

    public static long safeLongOrZero(Object value) {
        Long val = safeLong(value);
        return val != null ? val : 0L;
    }

    public static Integer safeInt(Object value) {
        String cleaned = strip(value);
        if (cleaned == null) {
            return null;
        }
        return Integer.parseInt(cleaned);
    }

    public static int safeIntOrZero(Object value) {
        Integer val = safeInt(value);
        return val != null ? val : 0;
    }

    public static LocalDate safeDate(Object value) {
        String cleaned = strip(value);
        if (cleaned == null) {
            return null;
        }
        // Handles YYYY-MM-DD and ISO timestamps like 2026-09-03T10:00:05+07:00
        return LocalDate.parse(cleaned.substring(0, 10));
    }

    public static ZonedDateTime safeDateTime(Object value) {
        String cleaned = strip(value);
        if (cleaned == null) {
            return null;
        }
        if (cleaned.length() == 10) {
            return LocalDate.parse(cleaned).atStartOfDay(VN_ZONE);
        }
        return OffsetDateTime.parse(cleaned).atZoneSameInstant(VN_ZONE);
    }
}
