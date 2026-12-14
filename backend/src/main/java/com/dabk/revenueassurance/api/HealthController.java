package com.dabk.revenueassurance.api;

import com.dabk.revenueassurance.repository.JdbcValueHelper;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class HealthController {

    private final JdbcClient sourceJdbc;

    public HealthController(@Qualifier("sourceJdbcClient") JdbcClient sourceJdbc) {
        this.sourceJdbc = sourceJdbc;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        Long orderCount = sourceJdbc.sql("SELECT COUNT(*) FROM sales_orders")
                .query((rs, rowNum) -> JdbcValueHelper.safeLong(rs.getObject(1)))
                .single();
        Long merchantCount = sourceJdbc.sql("SELECT COUNT(*) FROM merchants")
                .query((rs, rowNum) -> JdbcValueHelper.safeLong(rs.getObject(1)))
                .single();
        return Map.of(
                "status", "UP",
                "sourceDbMode", "READ_ONLY",
                "merchantsCount", merchantCount != null ? merchantCount : 0L,
                "salesOrdersCount", orderCount != null ? orderCount : 0L
        );
    }
}
