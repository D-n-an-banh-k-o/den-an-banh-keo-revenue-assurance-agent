# CONTEXT.md — Trạng thái Dự án Hiện tại

> Cập nhật qua lệnh `/handoff`. Giữ tài liệu **dưới 150 dòng**.

## Current Focus
- Đã vá toàn bộ **1 🔴 `[BLOCKER]` + 5 🟡 `[IMPORTANT]` + 3 🟢 `[POLISH]`** cho **PR `#8` (`MS4-01`, `security_controls`)** và cập nhật **PR `#40` (`DABK-Workspace/returns/ms4/security-api-test-log.md`, `tran_quang_minh`)** trên local (**20/20 JUnit 5 tests PASS**).
- Chờ người dùng kiểm tra diff local và xác nhận push lên GitHub.

## Completed
- **Bước 1A, 1B & 1C (`MS2-05`):** Base Spring Boot 3.4.1 (`mode=ro`), Practice Set `50/50`, Engine `2.400` đơn (`FullReconciliationEngineTest` 6/6 PASS).
- **Bước 2A (`MS3-01`):** KPI Dashboard (`/dashboard`, `/exceptions`), Evidence Chain `/orders/{orderId}`, `PiiMasker` (`KpiAndEvidenceApiTest` 3/3 PASS).
- **Bước 2B & 2C (`MS4-01` Issue `#38`, PR `#8` & PR `#40`):**
  - `V2__extend_app_state.sql` & `AppStateMigrationRunner` (append-only `audit_logs`, giữ 2 trigger `BEFORE UPDATE/DELETE` từ `V1`).
  - `TenantFilter`: chặn `%2e`, `%25`, `..`, `//`, `;`, `%2f`, `%5c`, `\`, `%00`, `%` ở prefix `/api/<resource>` trước early-return và kiểm tra song song `servletPath`.
  - `AppStateRepository` (`JdbcClient` `INSERT`/`SELECT`-only cho `audit_logs`, `AND status = ?` optimistic lock cho `approval_requests`), `ApprovalGuardService` (khóa terminal state ở `rejectApproval()`, chống duyệt lặp `approveOrder()`, whitelist `PROPOSE_*`, `statusAfter` thực tế ở `BLOCKED_409`, Unicode `NFC` & `PiiMasker` trên tên actor).
  - `ConsentService` + `ConsentUpdateRequestDto` (`@JsonAlias("consentGranted")`) + `VerifiedRevenueResponseDto` (`customerMoneyExposureVnd`, `settledMatchRate`) + `OrderEvidenceService` phrasing HKD đồng bộ.
  - `SecurityGuardTest` (4/4 PASS với `@TempDir` tách riêng `app_state.sqlite`) + `returns/ms4/security-api-test-log.md` (kèm 4 ca bypass trên Tomcat thực tế).

## In Progress / Pending
- Chờ user xác nhận để commit & push bản vá `PR #8` (`security_controls`) và `PR #40` (`tran_quang_minh`).

## Key Decisions & Gotchas
- **Số lượng `IN_TRANSIT` theo `sla_policies.csv` (`220` vs `208`):** `GRABFOOD` có `sla_business_days = 7`, tạo thêm 12 đơn trong hạn (`207 + 12 = 219` + `ORD-02400` = `220` đơn `IN_TRANSIT`, `is_exception = 0`).
- **Category `NonSalesStatementResult`:** `KeyResolver` gắn `"NON_SALES_INTEREST"`, `"NON_SALES_BANK_FEE"`, `"NON_SALES_CAPITAL_INJECTION"`; `MerchantKpiService` phân tách khớp 100% để không gộp nhầm lãi và phí (`MCH-011`: `+380k` lãi / `-55k` phí).
- **Zero-PII trên `channelOrderRef`:** Mã đơn Shopee 14 số (vd `64875567737231`) là reference ID không phải STK/SĐT; `KpiAndEvidenceApiTest` kiểm tra cả raw DB PII values lẫn regex trên trường nội dung.

## Known Issues
- Chưa push commit `kpi_and_evidence_api` và `DABK-Workspace/returns/ms3/kpi-api-sample-report.md` theo yêu cầu giữ local của user.
