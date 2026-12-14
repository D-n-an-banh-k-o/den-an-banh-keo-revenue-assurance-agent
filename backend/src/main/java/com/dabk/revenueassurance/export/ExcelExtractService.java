package com.dabk.revenueassurance.export;

import com.dabk.revenueassurance.repository.DiscoveryQueryRepository;
import com.dabk.revenueassurance.repository.SourceReadRepository;
import com.dabk.revenueassurance.repository.SourceReadRepository.TableData;
import com.dabk.revenueassurance.security.PiiMasker;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Generates raw-demo-orders-extract.xlsx for BA/PO with:
 * - [Synthetic Sandbox Evidence] discovery statistics sheet
 * - Full raw source records for ORD-00047, ORD-00373, ORD-02186
 * - Full raw source records and fee/SLA contracts for MCH-018 and MCH-011
 */
@Service
public class ExcelExtractService {

    public static final List<String> FIXED_ORDER_IDS = List.of("ORD-00047", "ORD-00373", "ORD-02186");
    public static final List<String> FIXED_MERCHANT_IDS = List.of("MCH-018", "MCH-011");

    private final SourceReadRepository sourceReadRepository;
    private final DiscoveryQueryRepository discoveryQueryRepository;
    private final PiiMasker piiMasker;
    private final Path defaultOutputPath;

    public ExcelExtractService(
            SourceReadRepository sourceReadRepository,
            DiscoveryQueryRepository discoveryQueryRepository,
            PiiMasker piiMasker,
            @Value("${app.extract-output-path}") String outputPath) {
        this.sourceReadRepository = sourceReadRepository;
        this.discoveryQueryRepository = discoveryQueryRepository;
        this.piiMasker = piiMasker;
        this.defaultOutputPath = Path.of(outputPath).toAbsolutePath().normalize();
    }

    public Path exportDefaultWorkbook() {
        return exportToPath(defaultOutputPath);
    }

    public Path exportToPath(Path targetPath) {
        try {
            if (targetPath.getParent() != null) {
                Files.createDirectories(targetPath.getParent());
            }

            List<TableData> discoveryTables = discoveryQueryRepository.runAllDiscoveryQueries();
            List<TableData> fixedOrderSections = sourceReadRepository.extractFixedOrdersBundle(FIXED_ORDER_IDS);
            Map<String, TableData> merchantTables = sourceReadRepository.extractMerchantsBundle(FIXED_MERCHANT_IDS);

            try (Workbook workbook = new XSSFWorkbook();
                 OutputStream out = Files.newOutputStream(targetPath)) {

                Styles styles = createStyles(workbook);

                // 1. Tab thống kê DB dán nhãn [Synthetic Sandbox Evidence]
                // Lưu ý: tên tab Excel không cho phép ký tự '[' và ']', nên đặt nhãn ở dòng A1 và tên tab hợp lệ.
                writeStackedSectionsSheet(
                        workbook,
                        "Synthetic Sandbox Evidence",
                        "[Synthetic Sandbox Evidence] — 4 Cau SQL Kham pha DB (40 Merchants, 2.400 Don, 2.019 Dong Sao ke)",
                        discoveryTables,
                        styles
                );

                // 2. Tab chuỗi bản ghi đầy đủ của 3 đơn cố định
                writeStackedSectionsSheet(
                        workbook,
                        "3_Fixed_Orders_Records",
                        "Toan bo chuoi ban ghi goc cua 3 don co dinh: ORD-00047, ORD-00373, ORD-02186",
                        fixedOrderSections,
                        styles
                );

                // 3. Các tab riêng cho 2 merchant (MCH-018 & MCH-011) + bảng tham chiếu
                writeStackedSectionsSheet(
                        workbook,
                        "MCH_Profiles_Contracts_Ref",
                        "Ho so MCH-018 & MCH-011 + Hop dong phi + SLA + 22 Root Causes",
                        List.of(
                                merchantTables.get("merchants"),
                                merchantTables.get("bank_accounts"),
                                merchantTables.get("merchant_provider_contracts"),
                                merchantTables.get("sla_policies"),
                                merchantTables.get("root_causes")
                        ),
                        styles
                );

                writeSingleTableSheet(workbook, "MCH_Sales_Orders", merchantTables.get("sales_orders"), styles);
                writeSingleTableSheet(workbook, "MCH_Order_Lines", merchantTables.get("order_lines"), styles);
                writeStackedSectionsSheet(
                        workbook,
                        "MCH_Payments_Refunds_COD",
                        "Payments, Refunds & COD Shipments cua MCH-018 & MCH-011",
                        List.of(
                                merchantTables.get("payments"),
                                merchantTables.get("refunds"),
                                merchantTables.get("cod_shipments")
                        ),
                        styles
                );
                writeSingleTableSheet(workbook, "MCH_Settlements", merchantTables.get("settlements"), styles);
                writeSingleTableSheet(workbook, "MCH_Settlement_Lines", merchantTables.get("settlement_lines"), styles);
                writeSingleTableSheet(workbook, "MCH_Bank_Statement", merchantTables.get("bank_statement"), styles);
                writeSingleTableSheet(workbook, "MCH_AR_Subledger", merchantTables.get("ar_subledger"), styles);
                writeSingleTableSheet(workbook, "MCH_GL_Journal", merchantTables.get("gl_journal"), styles);
                writeStackedSectionsSheet(
                        workbook,
                        "MCH_Cash_And_Tickets",
                        "Kiem quy tien mat & Ops Tickets cua MCH-018 & MCH-011",
                        List.of(
                                merchantTables.get("cash_drawer_daily"),
                                merchantTables.get("ops_tickets")
                        ),
                        styles
                );

                workbook.write(out);
            }
            return targetPath;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to export Excel workbook to " + targetPath, ex);
        }
    }

    private void writeSingleTableSheet(Workbook wb, String sheetName, TableData table, Styles styles) {
        Sheet sheet = wb.createSheet(sheetName);
        int rowIdx = 0;
        Row bannerRow = sheet.createRow(rowIdx++);
        Cell bannerCell = bannerRow.createCell(0);
        bannerCell.setCellValue(table.title() + " (MCH-018 & MCH-011 | Rows: " + table.rows().size() + ")");
        bannerCell.setCellStyle(styles.banner());

        writeTableAt(sheet, rowIdx, table, styles);
        sheet.createFreezePane(0, 2);
        autoSizeColumns(sheet, table.columns().size());
    }

    private void writeStackedSectionsSheet(
            Workbook wb, String sheetName, String bannerText, List<TableData> sections, Styles styles) {
        Sheet sheet = wb.createSheet(sheetName);
        int rowIdx = 0;

        Row bannerRow = sheet.createRow(rowIdx++);
        Cell bannerCell = bannerRow.createCell(0);
        bannerCell.setCellValue(bannerText);
        bannerCell.setCellStyle(styles.banner());
        rowIdx++;

        int maxCols = 1;
        for (TableData section : sections) {
            Row titleRow = sheet.createRow(rowIdx++);
            Cell titleCell = titleRow.createCell(0);
            titleCell.setCellValue(section.title() + " (" + section.rows().size() + " rows)");
            titleCell.setCellStyle(styles.sectionTitle());

            rowIdx = writeTableAt(sheet, rowIdx, section, styles);
            rowIdx++;
            maxCols = Math.max(maxCols, section.columns().size());
        }
        autoSizeColumns(sheet, maxCols);
    }

    private int writeTableAt(Sheet sheet, int startRow, TableData table, Styles styles) {
        int rowIdx = startRow;
        Row headerRow = sheet.createRow(rowIdx++);
        for (int c = 0; c < table.columns().size(); c++) {
            Cell cell = headerRow.createCell(c);
            cell.setCellValue(table.columns().get(c));
            cell.setCellStyle(styles.header());
        }

        if (table.rows().isEmpty()) {
            Row emptyRow = sheet.createRow(rowIdx++);
            emptyRow.createCell(0).setCellValue("(No matching rows)");
            return rowIdx;
        }

        for (Map<String, Object> dataRow : table.rows()) {
            Row row = sheet.createRow(rowIdx++);
            for (int c = 0; c < table.columns().size(); c++) {
                String col = table.columns().get(c);
                Object val = piiMasker.maskField(col, dataRow.get(col));
                if (val == null) {
                    continue;
                }
                Cell cell = row.createCell(c);
                if (val instanceof Long lVal) {
                    cell.setCellValue(lVal.doubleValue());
                    cell.setCellStyle(styles.integer());
                } else if (val instanceof Integer iVal) {
                    cell.setCellValue(iVal.doubleValue());
                    cell.setCellStyle(styles.integer());
                } else if (val instanceof Number nVal) {
                    cell.setCellValue(nVal.doubleValue());
                } else {
                    cell.setCellValue(val.toString());
                }
            }
        }
        return rowIdx;
    }

    private void autoSizeColumns(Sheet sheet, int columnCount) {
        int limit = Math.min(columnCount, 35);
        for (int c = 0; c < limit; c++) {
            sheet.autoSizeColumn(c);
            int width = sheet.getColumnWidth(c);
            sheet.setColumnWidth(c, Math.min(Math.max(width + 512, 3200), 12000));
        }
    }

    private Styles createStyles(Workbook wb) {
        Font bannerFont = wb.createFont();
        bannerFont.setBold(true);
        bannerFont.setFontHeightInPoints((short) 12);
        bannerFont.setColor(IndexedColors.DARK_GREEN.getIndex());
        CellStyle bannerStyle = wb.createCellStyle();
        bannerStyle.setFont(bannerFont);

        Font sectionFont = wb.createFont();
        sectionFont.setBold(true);
        sectionFont.setFontHeightInPoints((short) 11);
        CellStyle sectionStyle = wb.createCellStyle();
        sectionStyle.setFont(sectionFont);

        Font headerFont = wb.createFont();
        headerFont.setBold(true);
        headerFont.setColor(IndexedColors.WHITE.getIndex());
        CellStyle headerStyle = wb.createCellStyle();
        headerStyle.setFont(headerFont);
        headerStyle.setFillForegroundColor(IndexedColors.DARK_GREEN.getIndex());
        headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);

        DataFormat df = wb.createDataFormat();
        CellStyle intStyle = wb.createCellStyle();
        intStyle.setDataFormat(df.getFormat("#,##0"));

        return new Styles(bannerStyle, sectionStyle, headerStyle, intStyle);
    }

    private record Styles(CellStyle banner, CellStyle sectionTitle, CellStyle header, CellStyle integer) {
    }
}
