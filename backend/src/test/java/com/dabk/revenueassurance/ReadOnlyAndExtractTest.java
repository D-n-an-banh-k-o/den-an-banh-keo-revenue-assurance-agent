package com.dabk.revenueassurance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dabk.revenueassurance.export.ExcelExtractService;
import com.dabk.revenueassurance.repository.DiscoveryQueryRepository;
import com.dabk.revenueassurance.repository.SourceReadRepository;
import com.dabk.revenueassurance.repository.SourceReadRepository.TableData;
import com.dabk.revenueassurance.security.PiiMasker;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class ReadOnlyAndExtractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    @Qualifier("sourceJdbcClient")
    private JdbcClient sourceJdbc;

    @Autowired
    private SourceReadRepository sourceReadRepository;

    @Autowired
    private DiscoveryQueryRepository discoveryQueryRepository;

    @Autowired
    private ExcelExtractService excelExtractService;

    @Test
    void sourceDatabaseIsStrictlyReadOnly() {
        assertThatThrownBy(() -> sourceJdbc.sql("CREATE TABLE should_fail (id INTEGER)").update())
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void discoveryQueriesMatchExactDatabaseTotals() {
        TableData q1 = discoveryQueryRepository.queryBusinessTypeScale();
        long merchantTotal = sumLongColumn(q1, "merchant_count");
        long orderTotalQ1 = sumLongColumn(q1, "order_count");
        assertThat(merchantTotal).isEqualTo(40L);
        assertThat(orderTotalQ1).isEqualTo(2400L);

        TableData q2 = discoveryQueryRepository.queryChannelPaymentStructure();
        assertThat(sumLongColumn(q2, "order_count")).isEqualTo(2400L);

        TableData q3 = discoveryQueryRepository.queryNonSalesBankStatements();
        assertThat(sumLongColumn(q3, "line_count")).isEqualTo(2019L);
        assertThat(q3.rows())
                .extracting(r -> r.get("txn_category"))
                .contains("TRA_LAI_TIEN_GUI", "PHI_DICH_VU_TAI_KHOAN", "BO_SUNG_VON_LUU_DONG");

        TableData q4Pay = discoveryQueryRepository.queryPaymentStatusDistribution();
        assertThat(sumLongColumn(q4Pay, "payment_count")).isEqualTo(2397L);

        TableData q4Oms = discoveryQueryRepository.queryOmsStatusDistribution();
        assertThat(sumLongColumn(q4Oms, "order_count")).isEqualTo(2400L);

        TableData q4Cod = discoveryQueryRepository.queryCodRemittanceStatusDistribution();
        assertThat(sumLongColumn(q4Cod, "shipment_count")).isEqualTo(146L);
    }

    @Test
    void extractsCompleteRecordsForFixedOrdersAndMerchants() {
        List<TableData> orderSections = sourceReadRepository.extractFixedOrdersBundle(ExcelExtractService.FIXED_ORDER_IDS);
        TableData salesOrders = orderSections.stream()
                .filter(s -> s.title().startsWith("sales_orders"))
                .findFirst()
                .orElseThrow();
        assertThat(salesOrders.rows()).hasSize(3);

        TableData codShipments = orderSections.stream()
                .filter(s -> s.title().startsWith("cod_shipments"))
                .findFirst()
                .orElseThrow();
        assertThat(codShipments.rows()).isNotEmpty();

        Map<String, TableData> mchBundle = sourceReadRepository.extractMerchantsBundle(ExcelExtractService.FIXED_MERCHANT_IDS);
        assertThat(mchBundle.get("merchants").rows()).hasSize(2);
        assertThat(mchBundle.get("sales_orders").rows()).isNotEmpty();
        assertThat(mchBundle.get("sla_policies").rows()).hasSize(15);
        assertThat(mchBundle.get("root_causes").rows()).hasSize(22);
    }

    @Test
    void exportsValidExcelWorkbookWithEvidenceAndAllTabs(@TempDir Path tempDir) throws Exception {
        Path outFile = tempDir.resolve("test-extract.xlsx");
        excelExtractService.exportToPath(outFile);
        assertThat(Files.exists(outFile)).isTrue();
        assertThat(Files.size(outFile)).isGreaterThan(5000L);

        try (InputStream in = Files.newInputStream(outFile);
             Workbook wb = new XSSFWorkbook(in)) {
            assertThat(wb.getSheet("Synthetic Sandbox Evidence")).isNotNull();
            assertThat(wb.getSheet("Synthetic Sandbox Evidence").getRow(0).getCell(0).getStringCellValue())
                    .startsWith("[Synthetic Sandbox Evidence]");
            assertThat(wb.getSheet("3_Fixed_Orders_Records")).isNotNull();
            assertThat(wb.getSheet("MCH_Profiles_Contracts_Ref")).isNotNull();
            assertThat(wb.getSheet("MCH_Sales_Orders")).isNotNull();
            assertThat(wb.getSheet("MCH_Payments_Refunds_COD")).isNotNull();
            assertThat(wb.getSheet("MCH_Settlements")).isNotNull();
            assertThat(wb.getSheet("MCH_Bank_Statement")).isNotNull();

            // Verify PII masking across extracted sheets
            assertMaskedColumnValues(wb.getSheet("MCH_Sales_Orders"), "customer_name", PiiMasker.BUYER_NAME_MASKED);
            assertMaskedColumnValues(wb.getSheet("MCH_Sales_Orders"), "customer_phone_masked", PiiMasker.PHONE_MASKED);
            assertMaskedColumnValues(wb.getSheet("MCH_Payments_Refunds_COD"), "payer_name", PiiMasker.BUYER_NAME_MASKED);
            assertMaskedColumnValues(wb.getSheet("MCH_Settlements"), "bank_account_no", PiiMasker.ACCOUNT_MASKED);
            assertMaskedColumnValues(wb.getSheet("MCH_Profiles_Contracts_Ref"), "address", PiiMasker.ADDRESS_MASKED);
            assertMaskedColumnValues(wb.getSheet("MCH_Profiles_Contracts_Ref"), "contact_email", PiiMasker.EMAIL_MASKED);
            assertMaskedColumnValues(wb.getSheet("MCH_Profiles_Contracts_Ref"), "bank_account_no", PiiMasker.ACCOUNT_MASKED);
            assertMaskedColumnValues(wb.getSheet("3_Fixed_Orders_Records"), "customer_name", PiiMasker.BUYER_NAME_MASKED);
            assertMaskedColumnValues(wb.getSheet("3_Fixed_Orders_Records"), "payer_name", PiiMasker.BUYER_NAME_MASKED);
            assertMaskedColumnValues(wb.getSheet("3_Fixed_Orders_Records"), "customer_phone_masked", PiiMasker.PHONE_MASKED);
            assertMaskedColumnValues(wb.getSheet("3_Fixed_Orders_Records"), "address", PiiMasker.ADDRESS_MASKED);
            assertMaskedColumnValues(wb.getSheet("3_Fixed_Orders_Records"), "contact_email", PiiMasker.EMAIL_MASKED);
            assertMaskedColumnValues(wb.getSheet("3_Fixed_Orders_Records"), "bank_account_no", PiiMasker.ACCOUNT_MASKED);
        }
    }

    private void assertMaskedColumnValues(Sheet sheet, String columnName, String expectedMask) {
        Map<String, Integer> activeCols = new HashMap<>();
        int checked = 0;
        for (Row row : sheet) {
            if (row.getCell(0) != null && row.getCell(0).getCellType() == org.apache.poi.ss.usermodel.CellType.STRING) {
                String first = row.getCell(0).getStringCellValue();
                if (first.endsWith("rows)")) {
                    activeCols.clear();
                    continue;
                }
                if (first.endsWith("_id") || first.equals("provider_code") || first.equals("root_cause_code")) {
                    activeCols.clear();
                    for (int c = 0; c < row.getLastCellNum(); c++) {
                        if (row.getCell(c) != null) {
                            activeCols.put(row.getCell(c).getStringCellValue(), c);
                        }
                    }
                    continue;
                }
            }
            Integer colIdx = activeCols.get(columnName);
            if (colIdx != null && row.getCell(colIdx) != null) {
                String val = row.getCell(colIdx).getStringCellValue();
                if (!val.isBlank() && !val.equals("(No matching rows)")) {
                    assertThat(val).isEqualTo(expectedMask);
                    checked++;
                }
            }
        }
        assertThat(checked).as("Expected masked rows for %s in %s", columnName, sheet.getSheetName()).isGreaterThan(0);
    }

    @Test
    void swaggerUiAndDiscoveryEndpointsRespondOk() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.salesOrdersCount").value(2400));

        mockMvc.perform(get("/api/discovery/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6));

        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.info.title").value("AI Merchant Revenue Assurance API"));

        mockMvc.perform(get("/swagger-ui/index.html"))
                .andExpect(status().isOk());
    }

    private long sumLongColumn(TableData table, String colName) {
        return table.rows().stream()
                .map(r -> r.get(colName))
                .filter(Number.class::isInstance)
                .mapToLong(v -> ((Number) v).longValue())
                .sum();
    }
}
