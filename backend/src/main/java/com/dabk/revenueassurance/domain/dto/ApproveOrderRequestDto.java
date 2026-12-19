package com.dabk.revenueassurance.domain.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

public record ApproveOrderRequestDto(
        @JsonAlias({"approver_1", "maker"}) String approver1,
        @JsonAlias({"approver_2", "checker"}) String approver2,
        @JsonAlias({"approver_name"}) String approverName,
        @JsonAlias({"action_type"}) String actionType,
        String note,
        @JsonAlias({"skip_second_approval"}) Boolean skipSecondApproval
) {
}
