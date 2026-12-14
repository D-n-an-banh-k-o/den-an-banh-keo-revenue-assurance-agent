package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.export.ExcelExtractService;
import com.dabk.revenueassurance.repository.DiscoveryQueryRepository;
import com.dabk.revenueassurance.repository.SourceReadRepository;
import com.dabk.revenueassurance.repository.SourceReadRepository.TableData;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/discovery")
@Tag(name = "Discovery & Raw Extract", description = "4 cau SQL kham pha DB va trich xuat du lieu goc tu revenue_assurance.sqlite (mode=ro)")
public class DiscoveryController {

    private final DiscoveryQueryRepository discoveryQueryRepository;
    private final SourceReadRepository sourceReadRepository;

    public DiscoveryController(
            DiscoveryQueryRepository discoveryQueryRepository,
            SourceReadRepository sourceReadRepository) {
        this.discoveryQueryRepository = discoveryQueryRepository;
        this.sourceReadRepository = sourceReadRepository;
    }

    @GetMapping("/summary")
    @Operation(summary = "Chay 4 nhom SQL kham pha DB [Synthetic Sandbox Evidence]")
    public List<TableData> getDiscoverySummary() {
        return discoveryQueryRepository.runAllDiscoveryQueries();
    }

    @GetMapping("/fixed-orders")
    @Operation(summary = "Trich xuat chuoi ban ghi goc cua 3 don co dinh (ORD-00047, ORD-00373, ORD-02186)")
    public List<TableData> getFixedOrdersBundle() {
        return sourceReadRepository.extractFixedOrdersBundle(ExcelExtractService.FIXED_ORDER_IDS);
    }

    @GetMapping("/merchants")
    @Operation(summary = "Trich xuat chuoi ban ghi goc cua 2 merchant co dinh (MCH-018, MCH-011)")
    public Map<String, TableData> getFixedMerchantsBundle() {
        return sourceReadRepository.extractMerchantsBundle(ExcelExtractService.FIXED_MERCHANT_IDS);
    }
}
