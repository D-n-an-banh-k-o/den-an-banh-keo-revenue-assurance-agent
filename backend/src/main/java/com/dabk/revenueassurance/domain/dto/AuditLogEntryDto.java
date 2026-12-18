package com.dabk.revenueassurance.domain.dto;

import java.util.List;
import java.util.Map;

public record AuditLogEntryDto(
        String logId,
        String auditId,
        String merchantId,
        String orderId,
        String timestamp,
        String targetId,
        String status,
        String statusLabel,
        String action,
        String statusAfter,
        String actor1,
        String actor2,
        List<String> sourceRecordIds,
        String evidenceSummary,
        String approverSummary,
        String controlNote,
        Map<String, Object> rawJson
) {
}
