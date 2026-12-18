package com.dabk.revenueassurance.domain.dto;

import com.fasterxml.jackson.annotation.JsonAlias;

public record ConsentUpdateRequestDto(
        Boolean granted,
        @JsonAlias({"consented_by", "signerName", "signer_name"}) String consentedBy,
        String purpose,
        @JsonAlias({"explicit_confirmed", "checked"}) Boolean explicitConfirmed
) {
}
