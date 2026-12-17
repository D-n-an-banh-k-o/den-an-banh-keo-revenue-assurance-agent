# CONTEXT.md — Trạng thái Dự án Hiện tại

> Cập nhật qua lệnh `/handoff`. Giữ tài liệu **dưới 150 dòng**.

## Current Focus
- Đã vá đủ **2 🔴 `[BLOCKER]` + 🟡 `[IMPORTANT]` + 🟢 `[POLISH]`** cho **PR `#5` (`MS2-05`) & PR `#33`** trên `reconciliation_engine` & `tran_quang_minh`, đồng thời đồng bộ vào `kpi_and_evidence_api` (**16/16 JUnit 5 tests PASS**).
- Chờ người dùng xác nhận để push `reconciliation_engine`, `DABK-Workspace` (`tran_quang_minh`), và `kpi_and_evidence_api` trước khi chuyển sang **Bước 2B (`MS4`)**.

## Completed
- **Bước 1A & 1B:** Base Spring Boot 3.4.1 (`mode=ro`), 4 SQL khám phá DB, `PiiMasker`, Excel export, Swagger UI, Appendix A Engine (`50/50` Practice Set Pass).
- **Bước 1C (`MS2-05` + `#10`):**
  - `V1__init_app_state.sql` + `AppStateMigrationRunner` (kèm trigger append-only `BEFORE UPDATE/DELETE` trên `audit_logs`).
  - `KeyResolver` (khóa kép `(merchant_id, bank_reference) == (merchant_id, end_to_end_id)` & `(merchant_id, provider_txn_id)`, `misallocatedSourceOrderIds`, mask `non-sales` qua `PiiMasker`, `matchPendingTransfers` lọc `booking_date >= order_date`, `284` non-sales + `24` `adjustment`).
  - `RootCauseClassifier` (22/22 mã lỗi, bỏ tautology ở `bankConfirmedSettlementIds`, `FALSE_PAYMENT_SUCCESS = 15`, `ORDER_MAPPING_ERROR = 16`, tính `contractualNet` trên `PARTIAL_PAYMENT`) & `ReconciliationEngineService` (tự tính variance `CASH_DRAWER_SHORT`, chạy `2.400` đơn trong `563 ms`).
  - `FullReconciliationEngineTest` PASS 6/6 + cập nhật `DABK-Workspace/returns/ms2/reconciliation-engine-report.md`.
- **Bước 2A (`MS3-01` + `#27`):**
  - `CorsConfig` (`:5173`), `TenantFilter` (`403 TENANT_ISOLATION_403` qua `X-Active-Merchant-Id`), tăng cường `PiiMasker`.
  - `ReconciliationSnapshotService`, `EvidenceBuilderSupport`, `MerchantKpiService`, `OrderEvidenceService`, `MerchantController` (`/dashboard`, `/exceptions`), `OrderController` (`/orders/{orderId}`).
  - `KpiAndEvidenceApiTest` PASS 3/3 (tổng suite trên `kpi_and_evidence_api`: **16/16 PASS**) + `DABK-Workspace/returns/ms3/kpi-api-sample-report.md`.

## In Progress / Pending
- **Bước 2B:** `ApprovalGuardService` (`409` Maker-Checker 1–2 cấp), `Consent`, `AuditLogs`, `ChannelAdvisory`, `AiServiceClient` (`:8001` + Deterministic Fallback).
- Push Git khi được xác nhận (`kpi_and_evidence_api` & `DABK-Workspace`).

## Key Decisions & Gotchas
- **Số lượng `IN_TRANSIT` theo `sla_policies.csv` (`220` vs `208`):** `GRABFOOD` có `sla_business_days = 7`, tạo thêm 12 đơn trong hạn (`207 + 12 = 219` + `ORD-02400` = `220` đơn `IN_TRANSIT`, `is_exception = 0`).
- **Category `NonSalesStatementResult`:** `KeyResolver` gắn `"NON_SALES_INTEREST"`, `"NON_SALES_BANK_FEE"`, `"NON_SALES_CAPITAL_INJECTION"`; `MerchantKpiService` phân tách khớp 100% để không gộp nhầm lãi và phí (`MCH-011`: `+380k` lãi / `-55k` phí).
- **Zero-PII trên `channelOrderRef`:** Mã đơn Shopee 14 số (vd `64875567737231`) là reference ID không phải STK/SĐT; `KpiAndEvidenceApiTest` kiểm tra cả raw DB PII values lẫn regex trên trường nội dung.

## Known Issues
- Chưa push commit `kpi_and_evidence_api` và `DABK-Workspace/returns/ms3/kpi-api-sample-report.md` theo yêu cầu giữ local của user.
