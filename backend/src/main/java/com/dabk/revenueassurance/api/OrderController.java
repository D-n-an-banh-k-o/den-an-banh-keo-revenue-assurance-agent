package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.domain.dto.OrderDetailResponse;
import com.dabk.revenueassurance.service.OrderEvidenceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/merchants/{merchantId}/orders")
@Tag(name = "Order Evidence", description = "Deterministic Order Detail & PII-Masked Evidence Records (MS3-01)")
public class OrderController {

    private final OrderEvidenceService orderEvidenceService;

    public OrderController(OrderEvidenceService orderEvidenceService) {
        this.orderEvidenceService = orderEvidenceService;
    }

    @GetMapping("/{orderId}")
    @Operation(summary = "Get deterministic order detail, evidence layers & masked evidence_records")
    public OrderDetailResponse getOrderDetail(
            @PathVariable String merchantId,
            @PathVariable String orderId) {
        return orderEvidenceService.getOrderDetail(merchantId, orderId);
    }
}
