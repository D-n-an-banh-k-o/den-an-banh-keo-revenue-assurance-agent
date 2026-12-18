# CONTEXT.md — Trạng thái Dự án Hiện tại

> Cập nhật qua lệnh `/handoff`. Giữ tài liệu **dưới 150 dòng**.

## Current Focus
- Hoàn tất **MS4-01 (Issue `#38` — 5 Chốt chặn Bảo mật Mục 6.4 & Hardening + PR `#6` polish)** trên nhánh local `security_controls` (tách từ `main` `85cad1e`) và báo cáo HTTP tại `DABK-Workspace/returns/ms4/security-api-test-log.md` (`tran_quang_minh`, **19/19 JUnit 5 tests PASS**).
- Chờ người dùng kiểm tra & xác nhận trước khi commit/push lên GitHub và mở PR.

## Completed
- **Bước 1A, 1B & 1C (`MS2-05`):** Base Spring Boot 3.4.1 (`mode=ro`), Practice Set `50/50`, Engine `2.400` đơn (`FullReconciliationEngineTest` 6/6 PASS).
- **Bước 2A (`MS3-01`):** KPI Dashboard (`/dashboard`, `/exceptions`), Evidence Chain `/orders/{orderId}`, `PiiMasker` (`KpiAndEvidenceApiTest` 3/3 PASS).
- **Bước 2B (`MS4-01` Issue `#38`):**
  - `V2__extend_app_state.sql` & `AppStateMigrationRunner` (append-only `audit_logs`, giữ 2 trigger `BEFORE UPDATE/DELETE` từ `V1`).
  - `TenantFilter` (chặn `..`, `//`, `;`, `%2f`, `%5c`, `\`, `%00`, `%` lỗi) + `GlobalExceptionHandler` (`403 TENANT_ISOLATION_403` không lộ `merchantId` thật).
  - `AppStateRepository` (`JdbcClient` `INSERT`/`SELECT`-only cho `audit_logs`), `ApprovalGuardService` (Maker-Checker 1–2 cấp, `409` cho `IN_TRANSIT`/trùng hoặc thiếu cấp 2 kể cả HKD `ORD-01386`, `noRollbackFor` để giữ log `BLOCKED_409`), `ConsentService` (`403 CONSENT_REQUIRED_403`, cấp & rút lại Consent).
  - Endpoints `/orders/{orderId}/approve`, `/approvals/**`, `/audit-logs`, `/consent`, `/verified-revenue` + KPI/Evidence polish (`grossOpenExposureVnd`, `periodAdjustmentsVnd`, `settledMatchRate`, `affectsBooks`, `PAY-...` COD Layer 2).
  - `SecurityGuardTest` (3/3 PASS) + `KpiAndEvidenceApiTest` (`assertZeroPii` toàn diện) + `returns/ms4/security-api-test-log.md`.

## In Progress / Pending
- Chờ user duyệt local diff để commit/push `security_controls` & `DABK-Workspace` (`tran_quang_minh`), sau đó chuyển sang phần còn lại của MS4 (`ChannelAdvisory`, `AiServiceClient` `:8001` + Fallback nếu thuộc phạm vi).

## Key Decisions & Gotchas
- **Số lượng `IN_TRANSIT` theo `sla_policies.csv` (`220` vs `208`):** `GRABFOOD` có `sla_business_days = 7`, tạo thêm 12 đơn trong hạn (`207 + 12 = 219` + `ORD-02400` = `220` đơn `IN_TRANSIT`, `is_exception = 0`).
- **Category `NonSalesStatementResult`:** `KeyResolver` gắn `"NON_SALES_INTEREST"`, `"NON_SALES_BANK_FEE"`, `"NON_SALES_CAPITAL_INJECTION"`; `MerchantKpiService` phân tách khớp 100% để không gộp nhầm lãi và phí (`MCH-011`: `+380k` lãi / `-55k` phí).
- **Zero-PII trên `channelOrderRef`:** Mã đơn Shopee 14 số (vd `64875567737231`) là reference ID không phải STK/SĐT; `KpiAndEvidenceApiTest` kiểm tra cả raw DB PII values lẫn regex trên trường nội dung.

## Known Issues
- Chưa push commit `kpi_and_evidence_api` và `DABK-Workspace/returns/ms3/kpi-api-sample-report.md` theo yêu cầu giữ local của user.
