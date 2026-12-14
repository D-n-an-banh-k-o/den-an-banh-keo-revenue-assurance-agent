package com.dabk.revenueassurance.domain.model;

public record SlaPolicyRecord(
        String providerCode,
        String methodCode,
        int slaBusinessDays,
        int cutoffHourLocal,
        int graceBusinessDays
) {
}
