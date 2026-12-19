package com.dabk.revenueassurance.domain.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

public record CreateApprovalRequestDto(
        @JsonAlias({"order_id"}) String orderId,
        @JsonAlias({"action_type"}) String actionType,
        String note,
        @JsonAlias({"approver_1", "maker"}) String approver1,
        @JsonAlias({"approver_2", "checker"}) String approver2
) {
}
