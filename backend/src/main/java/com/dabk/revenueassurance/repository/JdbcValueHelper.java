package com.dabk.revenueassurance.repository;

import java.time.LocalDate;

/**
 * Normalizes TEXT columns from revenue_assurance.sqlite where empty strings represent NULL.
 */
public final class JdbcValueHelper {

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

    public static Integer safeInt(Object value) {
        String cleaned = strip(value);
        if (cleaned == null) {
            return null;
        }
        return Integer.parseInt(cleaned);
    }

    public static LocalDate safeDate(Object value) {
        String cleaned = strip(value);
        if (cleaned == null) {
            return null;
        }
        // Handles YYYY-MM-DD and ISO timestamps like 2026-09-03T10:00:05+07:00
        return LocalDate.parse(cleaned.substring(0, 10));
    }
}
