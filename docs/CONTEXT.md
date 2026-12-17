# CONTEXT.md — Trạng thái Dự án Hiện tại

> Cập nhật qua lệnh `/handoff`. Giữ tài liệu **dưới 150 dòng**.

## Current Focus
- Hoàn tất **Bước 2A (`MS3-01` Issue `#27`): KPI & Evidence API** trên nhánh `kpi_and_evidence_api` với **13/13 JUnit 5 tests PASS** (`40/40` merchants `/dashboard` + `/exceptions` trong `1.289 ms`, `0%` PII rò rỉ).
- Chờ người dùng review và cho phép push Git (`kpi_and_evidence_api` & `DABK-Workspace/returns/ms3/kpi-api-sample-report.md`) trước khi sang **Bước 2B** (Maker-Checker `409`, Consent, AuditLogs, AI Integration).

## Completed
- **Bước 1A & 1B:** Base Spring Boot 3.4.1 (`mode=ro`), 4 SQL khám phá DB, `PiiMasker`, Excel export, Swagger UI, Appendix A Engine (`50/50` Practice Set Pass).
- **Bước 1C (`MS2-05` + `#10`):** `app_state.sqlite` + trigger bất biến `audit_logs`, Full Reconciliation Engine (`2.400` đơn, `22/22` mã lỗi, 4/4 GroundTruth), đã tạo PR `reconciliation_engine`.
- **Bước 2A (`MS3-01` + `#27`):**
  - `CorsConfig` (`:5173`), `TenantFilter` (`403 TENANT_ISOLATION_403` qua `X-Active-Merchant-Id`), tăng cường `PiiMasker`.
  - `ReconciliationSnapshotService`, `EvidenceBuilderSupport`, `MerchantKpiService`, `OrderEvidenceService`, `MerchantController` (`/dashboard`, `/exceptions`), `OrderController` (`/orders/{orderId}`).
  - `KpiAndEvidenceApiTest` PASS 3/3 (tổng suite `13/13` PASS): 40/40 merchants `< 50ms`/call, tách `sales`/`non_sales` (`NON_SALES_INTEREST` vs `NON_SALES_BANK_FEE` vs `NON_SALES_CAPITAL_INJECTION`), ưu tiên `P1` Customer Money, tách `IN_TRANSIT`, `evidenceRecords` sạch PII cho 4 đơn Demo.
  - Báo cáo JSON thực tế `DABK-Workspace/returns/ms3/kpi-api-sample-report.md`.

## In Progress / Pending
- **Bước 2B:** `ApprovalGuardService` (`409` Maker-Checker 1–2 cấp), `Consent`, `AuditLogs`, `ChannelAdvisory`, `AiServiceClient` (`:8001` + Deterministic Fallback).
- Push Git khi được xác nhận (`kpi_and_evidence_api` & `DABK-Workspace`).

## Key Decisions & Gotchas
- **Số lượng `IN_TRANSIT` theo `sla_policies.csv` (`220` vs `208`):** `GRABFOOD` có `sla_business_days = 7`, tạo thêm 12 đơn trong hạn (`207 + 12 = 219` + `ORD-02400` = `220` đơn `IN_TRANSIT`, `is_exception = 0`).
- **Category `NonSalesStatementResult`:** `KeyResolver` gắn `"NON_SALES_INTEREST"`, `"NON_SALES_BANK_FEE"`, `"NON_SALES_CAPITAL_INJECTION"`; `MerchantKpiService` phân tách khớp 100% để không gộp nhầm lãi và phí (`MCH-011`: `+380k` lãi / `-55k` phí).
- **Zero-PII trên `channelOrderRef`:** Mã đơn Shopee 14 số (vd `64875567737231`) là reference ID không phải STK/SĐT; `KpiAndEvidenceApiTest` kiểm tra cả raw DB PII values lẫn regex trên trường nội dung.

## Known Issues
- Chưa push commit `kpi_and_evidence_api` và `DABK-Workspace/returns/ms3/kpi-api-sample-report.md` theo yêu cầu giữ local của user.
