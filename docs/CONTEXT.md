# CONTEXT.md — Trạng thái Dự án Hiện tại

> Cập nhật qua lệnh `/handoff`. Giữ tài liệu **dưới 150 dòng**.

## Current Focus
- Hoàn tất **Bước 1C (`MS2-05` + Issue `#10`): Full Deterministic Reconciliation Engine (2.400 đơn, 22/22 mã lỗi)** với **10/10 JUnit 5 tests PASS** (`717 ms`).
- Sẵn sàng triển khai **Bước 2A (`MS3-01` — Issue `#27`): KPI & Evidence API** khớp 100% `frontend/src/types/revenue.ts` & `apiClient.ts`.

## Completed
- **Bước 1A & 1B:** Base Spring Boot 3.4.1 (`mode=ro`), 4 SQL khám phá DB, `PiiMasker`, Excel export, Swagger UI, Appendix A Engine (`50/50` Practice Set Pass).
- **Bước 1C (`MS2-05` + `#10`):**
  - `V1__init_app_state.sql` + `AppStateMigrationRunner` (kèm trigger append-only `BEFORE UPDATE/DELETE` trên `audit_logs`).
  - `KeyResolver` (khóa kép `(merchant_id, bank_reference) == (merchant_id, end_to_end_id)`, `CHARGEBACK`, `TRANSFER_UNMATCHED`, tách `284` non-sales + `24` `adjustment`).
  - `RootCauseClassifier` (22/22 mã lỗi) & `ReconciliationEngineService` (xử lý `2.400` đơn trong `717 ms`).
  - `FullReconciliationEngineTest` PASS 3/3 (tổng suite `10/10` PASS): khớp 100% 4 đơn GroundTruth (`ORD-00373`, `ORD-00047`, `ORD-02186`, `ORD-01386`), 15 `CASH_DRAWER_SHORT` (`1.022.000đ`), 220 `IN_TRANSIT` (`0` exception).
  - Báo cáo `DABK-Workspace/returns/ms2/reconciliation-engine-report.md`.

## In Progress / Pending
- **Bước 2A (`MS3-01` Issue `#27`):** `TenantFilter` (`403` qua `X-Active-Merchant-Id`), `CorsConfig`, `MerchantKpiService`, `OrderEvidenceService`, `MerchantController` (`/dashboard`, `/exceptions`), `OrderController` (`/orders/{orderId}`), `KpiAndEvidenceApiTest` & `returns/ms3/kpi-api-sample-report.md`.
- **Bước 2B:** `ApprovalGuardService` (`409` Maker-Checker 1–2 cấp), `Consent`, `AuditLogs`, `ChannelAdvisory`, `AiServiceClient`.
- Push Git khi được xác nhận (`reconciliation_engine` & `DABK-Workspace`).

## Key Decisions & Gotchas
- **Số lượng `IN_TRANSIT` theo `sla_policies.csv` (`220` vs `208`):** `GRABFOOD` có `sla_business_days = 7`, tạo thêm 12 đơn trong hạn (`207 + 12 = 219` theo lịch + `1` đơn `ORD-02400` COD `pending` ngày `02/12` = `220` đơn `IN_TRANSIT`, `is_exception = 0`).
- **Tách biệt `app_state.sqlite`:** Chỉ `AppStateMigrationRunner` ghi vào `app_state.sqlite`; `revenue_assurance.sqlite` giữ nguyên `mode=ro`.

## Known Issues
- Chưa push commit `MS2-05` lên GitHub theo yêu cầu giữ local của user.
