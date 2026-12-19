package com.dabk.revenueassurance.domain.dto;

import java.util.List;

public record OrderDetailResponse(
        String orderId,
        String merchantId,
        String merchantName,
        String channelOrderRef,
        String providerLabel,
        String rootCauseCode,
        String rootCauseLabelVi,
        String priorityTier,
        long openExposureVnd,
        boolean isInTransit,
        String graceNote,
        int approvalRequiredLevels,
        boolean changesBooks,
        boolean affectsBooks,
        String contractInfo,
        String ownerTeamAndSla,
        String buyerNameMasked,
        String buyerPhoneMasked,
        String shipAddressMasked,
        String accountMasked,
        List<EvidenceLayerRowDto> evidenceLayers,
        AiExplainBlockDto aiExplainAccountant,
        AiExplainBlockDto aiExplainOwner,
        String draftText,
        String approvalDescription,
        long gmvVnd,
        long customerPayableVnd,
        Long contractualNetVnd,
        long actualSettledVnd,
        String expectedPayoutDate,
        String graceDeadline,
        boolean isException,
        EvidenceRecordsDto evidenceRecords
) {
    public record EvidenceLayerRowDto(
            String layerName,
            String sourceDocIds,
            String expectedAccountant,
            String expectedOwner,
            String actualAccountant,
            String actualOwner,
            String highlightStatus
    ) {
    }

    public record AiExplainBlockDto(
            String cause,
            String proposal
    ) {
    }
}
