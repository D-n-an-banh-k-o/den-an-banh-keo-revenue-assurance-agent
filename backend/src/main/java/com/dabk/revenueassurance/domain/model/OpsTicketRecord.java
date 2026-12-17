package com.dabk.revenueassurance.domain.model;

public record OpsTicketRecord(
        String ticketId,
        String merchantId,
        String orderId,
        String status,
        String priority,
        String assignedTeam,
        String symptom,
        long amountClaimedVnd,
        String latestNote
) {
}
