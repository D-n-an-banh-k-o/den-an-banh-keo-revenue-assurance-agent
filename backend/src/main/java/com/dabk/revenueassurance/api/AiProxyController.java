package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.service.AiProxyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes AI Branch 1 (Explain) & Branch 2 (Channel Advisory) through Spring Boot (:8080)
 * so TenantFilter (403) and PII masking remain enforced at the API gateway boundary.
 */
@RestController
@RequestMapping("/api/merchants/{merchantId}")
@Tag(name = "AI Agent Proxy (Branch 1 & Branch 2)", description = "Controlled AI Tier-2 Proxy via Spring Boot (MS4-02)")
public class AiProxyController {

    private final AiProxyService aiProxyService;

    public AiProxyController(AiProxyService aiProxyService) {
        this.aiProxyService = aiProxyService;
    }

    @PostMapping("/orders/{orderId}/explain")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "AI Branch 1 (FAST): Explain order by view_mode + 1-click Propose-Only draft")
    public Map<String, Object> explainOrder(
            @PathVariable String merchantId,
            @PathVariable String orderId,
            @RequestParam(name = "view_mode", defaultValue = "accountant") String viewMode) {
        return aiProxyService.explainOrder(merchantId, orderId, viewMode);
    }

    @GetMapping("/channel-recommendation")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "AI Branch 2 (PRO): Channel Advisory + VPBank Alternative §6.3 + 3 Payment Rails")
    public Map<String, Object> getChannelRecommendation(@PathVariable String merchantId) {
        return aiProxyService.getChannelRecommendation(merchantId, "");
    }

    @PostMapping("/channel-recommendation")
    @PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")
    @Operation(summary = "AI Branch 2 (PRO): Channel Advisory with optional userPrompt (5 Guardrails enforced)")
    public Map<String, Object> postChannelRecommendation(
            @PathVariable String merchantId,
            @RequestBody(required = false) Map<String, Object> body) {
        String userPrompt = body != null && body.get("userPrompt") != null
                ? String.valueOf(body.get("userPrompt"))
                : "";
        return aiProxyService.getChannelRecommendation(merchantId, userPrompt);
    }
}

