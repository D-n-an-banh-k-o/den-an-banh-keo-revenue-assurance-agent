package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.repository.DiscoveryQueryRepository;
import com.dabk.revenueassurance.repository.SourceReadRepository.TableData;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/discovery")
@Tag(name = "Discovery & Summary", description = "Truy vấn SQL tổng hợp không chứa PII từ revenue_assurance.sqlite (mode=ro)")
public class DiscoveryController {

    private final DiscoveryQueryRepository discoveryQueryRepository;

    public DiscoveryController(DiscoveryQueryRepository discoveryQueryRepository) {
        this.discoveryQueryRepository = discoveryQueryRepository;
    }

    @GetMapping("/summary")
    @Operation(summary = "Chạy 6 nhóm SQL tổng hợp khám phá DB (0% PII)")
    public List<TableData> getDiscoverySummary() {
        return discoveryQueryRepository.runAllDiscoveryQueries();
    }
}
