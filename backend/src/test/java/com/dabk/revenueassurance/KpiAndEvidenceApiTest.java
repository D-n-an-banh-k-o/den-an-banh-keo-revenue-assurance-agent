package com.dabk.revenueassurance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dabk.revenueassurance.domain.model.MerchantRecord;
import com.dabk.revenueassurance.repository.SourceReadRepository;
import com.dabk.revenueassurance.security.PiiMasker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.auth.require-jwt=false")
class KpiAndEvidenceApiTest {

    private static final Pattern RAW_EMAIL_PATTERN =
            Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final Pattern RAW_VN_PHONE_PATTERN =
            Pattern.compile("(?<!\\d)(?:\\+84|0)(?:3|5|7|8|9)[0-9*xX\\-]{6,10}(?!\\d)");
    private static final Set<String> SAFE_REFERENCE_ID_FIELDS = Set.of(
            "orderId", "arOrderId", "channelOrderRef", "contractId",
            "paymentIds", "settlementIds", "bankStatementIds",
            "shipmentIds", "refundIds", "glJournalIds", "ticketIds"
    );

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SourceReadRepository sourceReadRepository;

    @Autowired
    @Qualifier("sourceJdbcClient")
    private JdbcClient sourceJdbc;

    @Test
    void all40MerchantsDashboardAndExceptionsRespondUnder500msWithZeroPii() throws Exception {
        // Warm-up cache
        mockMvc.perform(get("/api/merchants/MCH-011/dashboard")
                        .header("X-Active-Merchant-Id", "MCH-011"))
                .andExpect(status().isOk());

        List<MerchantRecord> merchants = sourceReadRepository.loadAllMerchants();
        assertThat(merchants).hasSize(40);

        List<String> rawPiiSamples = new java.util.ArrayList<>();
        rawPiiSamples.addAll(sourceJdbc
                .sql("SELECT DISTINCT customer_name FROM sales_orders WHERE TRIM(customer_name) != '' LIMIT 100")
                .query(String.class).list());
        rawPiiSamples.addAll(sourceJdbc
                .sql("SELECT DISTINCT bank_account_no FROM merchants WHERE TRIM(bank_account_no) != ''")
                .query(String.class).list());
        rawPiiSamples.addAll(sourceJdbc
                .sql("SELECT DISTINCT contact_email FROM merchants WHERE TRIM(contact_email) != ''")
                .query(String.class).list());
        rawPiiSamples.addAll(sourceJdbc
                .sql("SELECT DISTINCT address FROM merchants WHERE TRIM(address) != ''")
                .query(String.class).list());
        rawPiiSamples.addAll(sourceJdbc
                .sql("SELECT DISTINCT bank_account_name FROM merchants WHERE TRIM(bank_account_name) != ''")
                .query(String.class).list());
        rawPiiSamples.addAll(sourceJdbc
                .sql("SELECT DISTINCT payer_name FROM payments WHERE TRIM(payer_name) != '' LIMIT 100")
                .query(String.class).list());

        long totalAll40StartNs = System.nanoTime();
        for (MerchantRecord m : merchants) {
            long startNs = System.nanoTime();
            MvcResult dashRes = mockMvc.perform(get("/api/merchants/" + m.merchantId() + "/dashboard")
                            .param("view_mode", "accountant")
                            .header("X-Active-Merchant-Id", m.merchantId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.merchant.merchantId").value(m.merchantId()))
                    .andExpect(jsonPath("$.merchant.accountMasked").value(PiiMasker.ACCOUNT_MASKED))
                    .andExpect(jsonPath("$.nonSalesAccountMasked").value(PiiMasker.ACCOUNT_MASKED))
                    .andExpect(jsonPath("$.kpi.totalOrdersCount").isNumber())
                    .andExpect(jsonPath("$.kpi.matchRate").isNumber())
                    .andReturn();
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            assertThat(elapsedMs).as("Dashboard SLA < 500ms for %s", m.merchantId()).isLessThan(500L);

            String dashJson = dashRes.getResponse().getContentAsString();
            assertZeroPii(dashJson, rawPiiSamples);

            MvcResult excRes = mockMvc.perform(get("/api/merchants/" + m.merchantId() + "/exceptions")
                            .header("X-Active-Merchant-Id", m.merchantId()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.merchantId").value(m.merchantId()))
                    .andReturn();
            assertZeroPii(excRes.getResponse().getContentAsString(), rawPiiSamples);
        }
        long totalAll40Ms = (System.nanoTime() - totalAll40StartNs) / 1_000_000L;
        System.out.println("=== ALL 40 MERCHANTS DASHBOARD + EXCEPTIONS TOTAL TIME: " + totalAll40Ms + " ms ===");
        assertThat(totalAll40Ms).isLessThan(2000L);
    }

    @Test
    void enforcesStrictTenantIsolation403AcrossEndpoints() throws Exception {
        // Missing header -> 403
        mockMvc.perform(get("/api/merchants/MCH-018/dashboard"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"))
                .andExpect(jsonPath("$.requestedMerchantId").value("MCH-018"));

        // Mismatched header on dashboard -> 403
        mockMvc.perform(get("/api/merchants/MCH-018/dashboard")
                        .header("X-Active-Merchant-Id", "MCH-011"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"))
                .andExpect(jsonPath("$.activeMerchantId").value("MCH-011"))
                .andExpect(jsonPath("$.requestedMerchantId").value("MCH-018"));

        // Mismatched header on exceptions -> 403
        mockMvc.perform(get("/api/merchants/MCH-002/exceptions")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"));

        // Order belongs to MCH-018, queried under MCH-011 -> 403 TENANT_ISOLATION_403 without leaking MCH-018
        MvcResult crossOrderRes = mockMvc.perform(get("/api/merchants/MCH-011/orders/ORD-00047")
                        .header("X-Active-Merchant-Id", "MCH-011"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.code").value("TENANT_ISOLATION_403"))
                .andReturn();
        assertThat(crossOrderRes.getResponse().getContentAsString()).doesNotContain("MCH-018");

        // Unknown order -> 404
        mockMvc.perform(get("/api/merchants/MCH-011/orders/ORD-99999")
                        .header("X-Active-Merchant-Id", "MCH-011"))
                .andExpect(status().isNotFound());
    }

    @Test
    void verifies3DemoMerchantsAnd4DemoOrdersWithEvidenceRecords() throws Exception {
        // 1. MCH-011 (Customer Money P1 first + ORD-00373 + non-sales interest/fee separation)
        mockMvc.perform(get("/api/merchants/MCH-011/dashboard")
                        .param("view_mode", "accountant")
                        .header("X-Active-Merchant-Id", "MCH-011"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.kpi.salesVsNonSales.nonSalesInterestVnd").value(380000))
                .andExpect(jsonPath("$.kpi.salesVsNonSales.nonSalesBankFeeVnd").value(-55000));

        MvcResult mch11Exc = mockMvc.perform(get("/api/merchants/MCH-011/exceptions")
                        .header("X-Active-Merchant-Id", "MCH-011"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exceptions[0].priorityTier").value("P1"))
                .andExpect(jsonPath("$.exceptions[0].orderId").value("ORD-00373"))
                .andExpect(jsonPath("$.exceptions[0].openExposureVnd").value(-922807))
                .andReturn();

        JsonNode mch11Node = objectMapper.readTree(mch11Exc.getResponse().getContentAsString());
        assertThat(mch11Node.get("customerMoneyExposureVnd").asLong()).isLessThan(0L);

        List<String> orderPiiSamples = sourceJdbc
                .sql("SELECT DISTINCT customer_name FROM sales_orders WHERE TRIM(customer_name) != '' LIMIT 50")
                .query(String.class).list();

        MvcResult ord373Res = mockMvc.perform(get("/api/merchants/MCH-011/orders/ORD-00373")
                        .header("X-Active-Merchant-Id", "MCH-011"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rootCauseCode").value("DUPLICATE_CAPTURE"))
                .andExpect(jsonPath("$.priorityTier").value("P1"))
                .andExpect(jsonPath("$.openExposureVnd").value(-922807))
                .andExpect(jsonPath("$.approvalRequiredLevels").value(2))
                .andExpect(jsonPath("$.changesBooks").value(true))
                .andExpect(jsonPath("$.affectsBooks").value(true))
                .andExpect(jsonPath("$.buyerNameMasked").value(PiiMasker.BUYER_NAME_MASKED))
                .andExpect(jsonPath("$.buyerPhoneMasked").value(PiiMasker.PHONE_MASKED))
                .andExpect(jsonPath("$.shipAddressMasked").value(PiiMasker.ADDRESS_MASKED))
                .andExpect(jsonPath("$.accountMasked").value(PiiMasker.ACCOUNT_MASKED))
                .andExpect(jsonPath("$.evidenceRecords.piiMasked").value(true))
                .andExpect(jsonPath("$.evidenceRecords.paymentIds.length()").value(2))
                .andExpect(jsonPath("$.evidenceRecords.glJournalIds").isNotEmpty())
                .andReturn();
        assertZeroPii(ord373Res.getResponse().getContentAsString(), orderPiiSamples);

        // 2. MCH-018 (Non-sales 80M AML + ORD-00047 P2 + ORD-02186 P4 IN_TRANSIT separated)
        mockMvc.perform(get("/api/merchants/MCH-018/dashboard")
                        .param("view_mode", "owner")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.viewMode").value("owner"))
                .andExpect(jsonPath("$.kpi.totalOrdersCount").value(59))
                .andExpect(jsonPath("$.kpi.totalRevenueVnd").value(13508000))
                .andExpect(jsonPath("$.kpi.grossOpenExposureVnd").isNumber())
                .andExpect(jsonPath("$.kpi.periodAdjustmentsVnd").isNumber())
                .andExpect(jsonPath("$.kpi.settledMatchRate").isNumber())
                .andExpect(jsonPath("$.kpi.salesVsNonSales.nonSalesCapitalInjectionVnd").value(80000000))
                .andExpect(jsonPath("$.kpi.salesVsNonSales.amlSignalCount").value(1))
                .andExpect(jsonPath("$.kpi.rmRiskSignals.amlSignalCount").value(1))
                .andExpect(jsonPath("$.nonSalesItems[0].noteBadge").value("Kiểm tra"));

        MvcResult mch18Exc = mockMvc.perform(get("/api/merchants/MCH-018/exceptions")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode mch18Node = objectMapper.readTree(mch18Exc.getResponse().getContentAsString());
        assertThat(mch18Node.get("exceptions")).noneSatisfy(n ->
                assertThat(n.get("rootCauseCode").asText()).isEqualTo("IN_TRANSIT"));
        assertThat(mch18Node.get("inTransitOrders")).anySatisfy(n ->
                assertThat(n.get("orderId").asText()).isEqualTo("ORD-02186"));

        MvcResult ord47Res = mockMvc.perform(get("/api/merchants/MCH-018/orders/ORD-00047")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rootCauseCode").value("COD_NOT_REMITTED"))
                .andExpect(jsonPath("$.openExposureVnd").value(418460))
                .andExpect(jsonPath("$.approvalRequiredLevels").value(1))
                .andExpect(jsonPath("$.evidenceRecords.shipmentIds").isNotEmpty())
                .andReturn();
        assertZeroPii(ord47Res.getResponse().getContentAsString(), orderPiiSamples);

        MvcResult ord2186Res = mockMvc.perform(get("/api/merchants/MCH-018/orders/ORD-02186")
                        .header("X-Active-Merchant-Id", "MCH-018"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rootCauseCode").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.isInTransit").value(true))
                .andExpect(jsonPath("$.isException").value(false))
                .andExpect(jsonPath("$.approvalRequiredLevels").value(0))
                .andReturn();
        assertZeroPii(ord2186Res.getResponse().getContentAsString(), orderPiiSamples);

        // 3. MCH-002 (HKD + ORD-01386 P3 STALE_FEE_SCHEDULE)
        mockMvc.perform(get("/api/merchants/MCH-002/dashboard")
                        .param("view_mode", "accountant")
                        .header("X-Active-Merchant-Id", "MCH-002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.merchant.isHousehold").value(true))
                .andExpect(jsonPath("$.kpi.totalOrdersCount").value(61))
                .andExpect(jsonPath("$.kpi.totalRevenueVnd").value(10199000));

        MvcResult ord1386Res = mockMvc.perform(get("/api/merchants/MCH-002/orders/ORD-01386")
                        .header("X-Active-Merchant-Id", "MCH-002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rootCauseCode").value("STALE_FEE_SCHEDULE"))
                .andExpect(jsonPath("$.priorityTier").value("P3"))
                .andExpect(jsonPath("$.openExposureVnd").value(0))
                .andExpect(jsonPath("$.isException").value(true))
                .andExpect(jsonPath("$.changesBooks").value(true))
                .andExpect(jsonPath("$.affectsBooks").value(true))
                .andExpect(jsonPath("$.approvalRequiredLevels").value(2))
                .andExpect(jsonPath("$.evidenceRecords.ticketIds[0]").value("TKT-000049"))
                .andExpect(jsonPath("$.evidenceRecords.glJournalIds").isNotEmpty())
                .andReturn();
        assertZeroPii(ord1386Res.getResponse().getContentAsString(), orderPiiSamples);
    }

    private void assertZeroPii(String json, List<String> rawPiiSamples) throws Exception {
        for (String pii : rawPiiSamples) {
            assertThat(json).as("Raw DB PII leaked in JSON").doesNotContain(pii);
        }
        JsonNode root = objectMapper.readTree(json);
        assertNodeZeroPii(root, "");
    }

    private void assertNodeZeroPii(JsonNode node, String fieldName) {
        if (node.isTextual()) {
            String val = node.asText();
            assertThat(RAW_EMAIL_PATTERN.matcher(val).find())
                    .as("No raw email allowed in field %s", fieldName).isFalse();
            if (!SAFE_REFERENCE_ID_FIELDS.contains(fieldName)) {
                assertThat(RAW_VN_PHONE_PATTERN.matcher(val).find())
                        .as("No raw VN phone allowed in field %s", fieldName).isFalse();
                assertThat(val)
                        .as("No raw bank account allowed in field %s", fieldName)
                        .doesNotContainPattern("(?i)\\b(?:STK|TK|so tai khoan|account)\\s*[:#-]?\\s*\\d{8,16}\\b");
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                assertNodeZeroPii(child, fieldName);
            }
        } else if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                assertNodeZeroPii(entry.getValue(), entry.getKey());
            }
        }
    }
}
