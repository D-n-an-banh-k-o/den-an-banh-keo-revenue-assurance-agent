# TASKS.md — Kế hoạch & Tiến độ Triển khai (Theo `docs/SDA.md`)

> Agent lập kế hoạch chi tiết vào đây ở **Phase 2** và cập nhật `[x]` kèm kết quả kiểm chứng ở **Phase 4**.

---

## Giai đoạn 1: Dual-SQLite & Deterministic Engine (`backend/`)

### Bước 1A — Base Spring Boot, Read-Only `mode=ro` & Excel Extractor (Đã xong & kiểm thử)
- **Hiện trạng môi trường:** **OpenJDK 21.0.8 LTS** + **Maven Wrapper (`backend/mvnw`, `backend/mvnw.cmd`)**.
- [x] `.env.example` & `README.md` (root): biến `SOURCE_DB_PATH`, `APP_STATE_DB_PATH`, `EXTRACT_OUTPUT_PATH`, hướng dẫn clone & chạy `mvnw`.
- [x] `backend/pom.xml` + Maven Wrapper (`backend/mvnw`, `backend/mvnw.cmd`, `backend/.mvn/wrapper/`): Java 21, Spring Boot 3.4.1 (`web`, `jdbc`, `sqlite-jdbc`, `poi-ooxml`, JUnit 5).
- [x] `backend/src/main/resources/application.yml` & `RevenueAssuranceApplication.java`.
- [x] `DataSourceConfig.java`: `sourceDataSource` mở `revenue_assurance.sqlite` ở chế độ **`mode=ro`**, tách riêng `appDataSource` (`app_state.sqlite`).
- [x] `JdbcValueHelper.java` & `SourceReadRepository.java`: dùng `JdbcClient` với `strip()`, `safeLong()`, `safeInt()`, `safeDate()`, xuất đủ chuỗi bản ghi của `ORD-00047`, `ORD-00373`, `ORD-02186` và `MCH-018`, `MCH-011`.
- [x] `DiscoveryQueryRepository.java`: 4 câu SQL khám phá DB dùng `CAST(NULLIF(col, '') AS INTEGER)` khớp 100% tổng gốc (`40` merchants, `2.400` orders, `2.019` bank_statement, `2.397` payments, `146` COD).
- [x] `ExcelExtractService.java` & `ExtractCliRunner.java`: xuất thành công `output/raw-demo-orders-extract.xlsx` (12 tabs, có `[Synthetic Sandbox Evidence]`).
- [x] `HealthController.java` (`GET /api/health`), `DiscoveryController.java` (`/api/discovery/*`) & `OpenApiConfig.java` (Swagger UI tại `/swagger-ui.html`).
- [x] `ReadOnlyAndExtractTest.java`: **5/5 JUnit 5 tests PASS** (`mode=ro` chặn ghi, 4 câu SQL khớp tổng DB, trích xuất đủ bản ghi, xuất Excel hợp lệ, Swagger UI & Discovery API `200 OK`).

### Bước 1B — Deterministic Engine Phụ lục A & Kiểm chứng 50/50 Practice Set (Đã xong & kiểm thử)
- **Phạm vi & Quy tắc:** Bám sát `docs/SDA.md`, `backend/AGENT_RULE.md` (`JdbcClient`, `strip()`/`safeLong()`/`safeDate()`, **0 dòng hardcode**, **Zero-Arithmetic LLM**), cài đặt bằng Java 21 + JUnit 5 (chưa push Git).
- [x] `.env.example`, `.env`, `backend/src/main/resources/application.yml`: bổ sung `PRACTICE_SET_PATH` (`app.practice-set-path`).
- [x] `domain/model/` (`OrderRecord`, `MerchantRecord`, `PaymentRecord`, `ContractRecord`, `SlaPolicyRecord`, `SettlementLineRecord`, `AppendixAEntitlementResult`) & mở rộng `JdbcValueHelper` (`safeDateTime`, `safeLongOrZero`, `safeIntOrZero`) + `SourceReadRepository` typed loaders.
- [x] `SandboxCalendar.java`: T2–T6, **trừ `2026-09-02`**, `cutoff_hour`, COD SLA `7` ngày làm việc từ `order_time`, `grace_business_days = 1` tại `2026-12-02`.
- [x] `ContractFeeCalculator.java`: **`(amt * bps + 5000) // 10000`**, `calcVatVnd()`, tra `effective_from <= txn_date <= effective_to` (bắt mốc MoMo `2026-10-15`), tách `CARD_DOM`/`CARD_INT` (fallback `CARD_DOM` với cờ `railIndeterminate`/`railAssumedDomestic`).
- [x] `KeyResolver.java` & `AppendixAEngineService.java`: chuẩn hóa 4 khóa nối (`strip()`, ưu tiên `provider_order_ref`, loại `adjustment` không gắn đơn).
- [x] `PracticeSetVerificationTest.java`: **7/7 JUnit 5 tests PASS** (`PracticeSetVerificationTest`: 2/2, `ReadOnlyAndExtractTest`: 5/5) — khớp **50/50 đơn (100%)** `practice_t2_payouts.csv` không hardcode.
- [x] Xuất báo cáo `DABK-Workspace/returns/ms1/practice-set-test-report.md`.

### Bước 1C — Full Reconciliation Engine (`MS2-05` & Issue `#10`, Đã xong & kiểm thử)
- **Nguồn đầu vào đã đồng bộ:** `DABK-Workspace/returns/ms2/business-rules-matrix.docx` (`RULE-01`..`RULE-05`, Bảng 4.1), `returns/ms1/demo-4-cases-groundtruth.xlsx`, Issue `#10` & `#19`.
- [x] `backend/src/main/resources/db/migration/V1__init_app_state.sql` + `AppStateMigrationRunner.java`: khởi tạo `app_state.sqlite` gồm 4 bảng (`reconciliation_cases`, `approval_requests`, `audit_logs` kèm SQLite trigger `BEFORE UPDATE` / `BEFORE DELETE` `RAISE(ABORT, ...)` bất biến append-only, `merchant_consents`).
- [x] `domain/enums/` (`RootCauseCode` đủ 22 mã, `PriorityTier`, `BucketType`) & `domain/model/` (`SettlementRecord`, `BankStatementRecord`, `RefundRecord`, `CodShipmentRecord`, `ArSubledgerRecord`, `CashDrawerDailyRecord`, `OpsTicketRecord`, `ReconciliationCaseResult`, `ReconciliationSummaryResult`, `NonSalesStatementResult`, `PeriodAdjustmentResult`).
- [x] Mở rộng `SourceReadRepository.java` (0 ORM, dùng `JdbcClient` + `JdbcValueHelper`) tải đủ 18 bảng nguồn.
- [x] `KeyResolver.java`, `RootCauseClassifier.java`, `ReconciliationEngineService.java`:
  - Khóa kép Issue `#10` (#1): `(merchant_id, bank_reference) == (merchant_id, end_to_end_id)`.
  - Gom đủ mọi payment `success` Issue `#10` (#2): bắt đúng `DUPLICATE_CAPTURE` (`ORD-00373`, `-922.807` VND).
  - Tách nhánh `CASH` Issue `#10` (#3): bypass hợp đồng/SLA, `15` ngày `CASH_DRAWER_SHORT` (`1.022.000` VND).
  - Phân loại đủ **22/22 `root_cause_code`** (`367` exception + `220` `IN_TRANSIT` + `1.813` `NONE` = `2.400` đơn), tách `284` non-sales (`4` AML `BO SUNG VON`) & `24` period adjustments, chạy hết `717 ms` (`< 5s`).
- [x] `FullReconciliationEngineTest.java`: **10/10 JUnit 5 tests PASS** (`FullReconciliationEngineTest`: 3/3, `PracticeSetVerificationTest`: 2/2, `ReadOnlyAndExtractTest`: 5/5) — khớp 100% 4 đơn GroundTruth (`ORD-00373`, `ORD-00047`, `ORD-02186`, `ORD-01386`), trigger `audit_logs` bất biến.
- [x] Viết báo cáo `DABK-Workspace/returns/ms2/reconciliation-engine-report.md` (chưa push Git).

## Giai đoạn 2: KPI & Evidence API + Chốt chặn Bảo mật Mục 6.4 (`backend/` — `MS3-01` Issue `#27`)

### Bước 2A — KPI & Evidence API (`MS3-01` Issue `#27`, Đã xong & kiểm thử)
- **Nhánh làm việc:** `kpi_and_evidence_api` (tách từ `reconciliation_engine`); báo cáo mẫu đặt tại `DABK-Workspace/returns/ms3/kpi-api-sample-report.md` (nhánh `tran_quang_minh`, chưa push).
- **Danh sách file đã tạo/sửa & kết quả kiểm chứng:**
  - [x] Mở rộng `MerchantRecord.java`, thêm `GlJournalRecord.java` & cập nhật `SourceReadRepository.java`: tải `trade_name`, `bank_name`, `channels` (40 merchants) và `gl_journal`.
  - [x] `config/CorsConfig.java` & `config/TenantFilter.java`: bật CORS cho `http://localhost:5173`; lọc `/api/merchants/{merchantId}/**` đối chiếu `X-Active-Merchant-Id` — thiếu hoặc lệch trả **`403 Forbidden`** chuẩn `TenantForbiddenErrorResponse` (`TENANT_ISOLATION_403`).
  - [x] `domain/dto/` (`MerchantDashboardResponse.java`, `MerchantExceptionListResponse.java`, `OrderDetailResponse.java`, `EvidenceRecordsDto.java`, `TenantForbiddenErrorResponse.java`) & tăng cường `PiiMasker.java`: khớp `frontend/src/types/revenue.ts` + bổ sung KPI Issue `#27` (`matchRate`, `effectiveFeeBps`, `deductionsVnd`, `avgSettlementDays`, `channelBreakdown`, `ageingBuckets`, `salesVsNonSales`, `rmRiskSignals`, `evidenceRecords`).
  - [x] `service/ReconciliationSnapshotService.java`, `EvidenceBuilderSupport.java`, `MerchantKpiService.java`, `OrderEvidenceService.java`: trả KPI cho **40/40 merchants** (tổng 40 merchants `/dashboard` + `/exceptions` = **`1.289 ms`**, `< 50 ms`/call), xếp `P1` Customer Money đầu tiên, tách rạch ròi `IN_TRANSIT` (`P4`), tách `sales` vs `non_sales` (gồm `NON_SALES_INTEREST`, `NON_SALES_BANK_FEE`, `NON_SALES_CAPITAL_INJECTION`), trả `evidenceRecords` sạch PII.
  - [x] `api/MerchantController.java` (`GET /api/merchants/{merchantId}/dashboard`, `GET /api/merchants/{merchantId}/exceptions`) & `api/OrderController.java` (`GET /api/merchants/{merchantId}/orders/{orderId}`).
  - [x] `KpiAndEvidenceApiTest.java`: **13/13 JUnit 5 tests PASS** (`KpiAndEvidenceApiTest`: 3/3, `FullReconciliationEngineTest`: 3/3, `PracticeSetVerificationTest`: 2/2, `ReadOnlyAndExtractTest`: 5/5) + xuất `DABK-Workspace/returns/ms3/kpi-api-sample-report.md` cho `MCH-011`, `MCH-018`, `MCH-002` & 4 đơn Demo (chưa push Git).

### Bước 2B — Kế hoạch Chốt chặn Bảo mật & Hardening (`MS4-01` Issue `#38`, Hoàn tất local — 19/19 PASS)
- **Nhánh làm việc:** `security_controls` (tách từ `main` mới nhất `85cad1e`); báo cáo log kiểm thử tại `DABK-Workspace/returns/ms4/security-api-test-log.md` (nhánh `tran_quang_minh`, đồng bộ `origin/main` `fc61757`).
- **Phạm vi file đã tạo/sửa:**
  - [x] `PiiMasker.java`: đã che `customer_name`, `payer_name`, SĐT, email, STK, `counterparty`/`description`.
  - [x] `db/migration/V2__extend_app_state.sql` & `AppStateMigrationRunner.java`: chạy migration append-only bổ sung cột (`order_id`, `note` cho `approval_requests`; `actor_1`, `actor_2`, `action`, `status_after`, `evidence_summary`, `control_note`, `raw_json` cho `audit_logs`, giữ nguyên `V1` & 2 SQLite trigger `BEFORE UPDATE`/`BEFORE DELETE`).
  - [x] `domain/exception/` (`TenantForbiddenException.java`, `ApprovalConflictException.java`, `ConsentRequiredException.java`, `BadRequestException.java`, `ResourceNotFoundException.java`), `domain/dto/ApiErrorResponse.java` & `api/GlobalExceptionHandler.java` (`@RestControllerAdvice`): chuẩn hóa `403` (`TENANT_ISOLATION_403` / `CONSENT_REQUIRED_403`), `409` (`MAKER_CHECKER_CONFLICT_409` / `IN_TRANSIT_LOCKED_409`), `400`, `404` không lộ thông tin merchant khác.
  - [x] `config/TenantFilter.java`: hardening chặn path traversal/obfuscation (`..`, `//`, `;`, `%2f`/`%2F`, `%5c`/`%5C`, `\`, `%00`, `%` sai cú pháp) bằng `403 TENANT_ISOLATION_403` (tránh `500` từ `URLDecoder`).
  - [x] `domain/dto/` (`ApproveOrderRequestDto.java`, `CreateApprovalRequestDto.java`, `ApprovalActionResponseDto.java`, `AuditLogEntryDto.java`, `ConsentStatusResponseDto.java`, `ConsentUpdateRequestDto.java`, `VerifiedRevenueResponseDto.java`) & bổ sung KPI polish (`grossOpenExposureVnd`, `periodAdjustmentsVnd`, `settledMatchRate`, đồng bộ `affectsBooks` với `changesBooks`).
  - [x] `repository/AppStateRepository.java`: dùng `JdbcClient` (`appJdbcClient`) đọc/ghi `approval_requests`, `merchant_consents` và **chỉ `INSERT`/`SELECT`** trên `audit_logs`.
  - [x] `security/ApprovalGuardService.java` & `service/ConsentService.java`:
    - State machine `PROPOSED` → `PENDING_SECOND_APPROVAL` (khi `abs(amount) > 1.000.000 VND` hoặc `changesBooks == true`, gồm cả HKD `ORD-01386`) → `APPROVED_SIMULATED`.
    - Trả **`409 Conflict`** và ghi `BLOCKED_409` vào `audit_logs` (`noRollbackFor = ApprovalConflictException.class`) nếu trùng `approver_1`/`approver_2` (sau normalize), thiếu/bỏ qua `approver_2`, hoặc cố duyệt đơn `IN_TRANSIT`/`NONE` (`ORD-02186`).
    - Quản lý `GET/POST /consent` (mặc định chưa cấp quyền, bắt buộc `explicitConfirmed == true`, hỗ trợ cấp & rút lại, ghi `CONSENT_GRANTED`/`CONSENT_REVOKED`) và khóa `GET /verified-revenue` (`403`) khi chưa có Consent.
  - [x] `api/OrderController.java` (`POST /api/merchants/{merchantId}/orders/{orderId}/approve`), `api/ApprovalController.java` (`/approvals`, `/approvals/{requestId}/approve`, `/reject`), `api/MerchantController.java` (`GET /audit-logs`, `GET/POST /consent`, `GET /verified-revenue`).
  - [x] Polish `OrderEvidenceService.java` (ghép `PAY-...` vào Layer 2 COD, phrasing HKD `Chủ hộ & Đồng chủ hộ / Kế toán dịch vụ`) & `MerchantKpiService.java` (`grossOpenExposureVnd`, `periodAdjustmentsVnd`, `settledMatchRate`).
  - [x] `SecurityGuardTest.java` & cập nhật `KpiAndEvidenceApiTest.java` (`assertZeroPii` cho `/orders/{orderId}` + `payer_name`/`bank_account_name`), xuất `DABK-Workspace/returns/ms4/security-api-test-log.md` (19/19 JUnit 5 PASS).

### Bước 2C — Kế hoạch vá Review PR `#8` & PR `#40` (`MS4-01`, Hoàn tất local — 20/20 PASS)
- **Phân tích nhận xét từ `@martlnz`:** `PR #8` (nhánh `security_controls`) và `PR #40` (`tran_quang_minh`) đang `REQUEST CHANGES` với **1 🔴 BLOCKER**, **5 🟡 IMPORTANT**, **3 🟢 POLISH** và **2 mục đồng bộ test log**.
- **Kế hoạch sửa trên `security_controls` (`PR #8`):**
  - [x] **`TenantFilter.java` (`🔴 BLOCKER`):** Kiểm tra `containsPathBypassAttempt(rawUri)` trên toàn bộ `/api...` **trước** khi early-return; bổ sung `lower.contains("%2e")`, `%25` và phát hiện `%` ở prefix `/api/<resource>`; kiểm tra song song `rawUri` và `request.getServletPath()`.
  - [x] **`ApprovalGuardService.java` & `AppStateRepository.java` (`🟡 IMPORTANT` + `🟢 POLISH`):**
    1. `rejectApproval()`: khóa terminal states (`APPROVED_SIMULATED` / `REJECTED`) bằng `409 Conflict` (`MAKER_CHECKER_CONFLICT_409`) kèm `@Transactional(noRollbackFor = ApprovalConflictException.class)` & ghi `BLOCKED_409`.
    2. `recordBlocked409Audit()`: truyền đúng `statusAfter` thực tế (`"IN_TRANSIT"`, `"NONE"`, `existing.status()`, `"APPROVED_SIMULATED"` hoặc `"PROPOSED"`).
    3. Optimistic locking & chống duyệt lặp: `updateApprovalRequest(..., expectedStatus, ...)` kiểm tra `AND status = ?` (`updated == 0` → `409`); `approveOrder()` & `createProposal()` kiểm tra `findLatestApprovalByOrder()` để chặn `409` nếu đơn đã `APPROVED_SIMULATED`; whitelist `actionType` (`ALLOWED_PROPOSE_ACTION_TYPES`).
    4. Polish: `Normalizer.normalize(..., Form.NFC)` trong `normalizeName()`, lọc `piiMasker.maskFreeText()` lên `approver1`/`approver2`/`consentedBy`, và bỏ dead case `CROSS_TENANT_BLOCKED_403` ở `resolveStatusLabel()`.
  - [x] **`ConsentUpdateRequestDto.java`, `VerifiedRevenueResponseDto.java` & `ConsentService.java` (`🟡 IMPORTANT`):** Thêm `@JsonAlias({"consentGranted", "consent_granted"})` cho `granted`; bổ sung `customerMoneyExposureVnd` và `settledMatchRate` vào `VerifiedRevenueResponseDto` & `ConsentService.getVerifiedRevenue()`.
  - [x] **`OrderEvidenceService.java` (`🟢 POLISH`):** Truyền `isHousehold` vào `buildApprovalDescription(c, isHousehold)` để hiển thị phrasing `"Chủ hộ & Đồng chủ hộ / Kế toán dịch vụ"` cho đơn HKD 2 cấp.
  - [x] **`SecurityGuardTest.java`:** Tách test riêng `blocksPrefixEncodingAndNormalizationBypassInTenantFilter()` (4/4 test trong `SecurityGuardTest`, tổng **20/20 JUnit 5 PASS**), test `rejectApproval` terminal `409`, duyệt lặp `409`, `actionType` whitelist, NFC/NFD Unicode, `consentGranted` alias, và `customerMoneyExposureVnd`/`settledMatchRate`.
- **Cập nhật `DABK-Workspace/returns/ms4/security-api-test-log.md` (`PR #40`):**
  - [x] Chạy lại JAR server + `.\mvnw.cmd test`, bổ sung log 4 ca bypass `TenantFilter` trên Tomcat thực tế (tất cả `403 TENANT_ISOLATION_403`), đồng bộ payload `POST /consent` (`granted` / `consentGranted`) và cập nhật **20/20 JUnit 5 PASS**.

## Giai đoạn 3: AI Service & PII Guard (`ai/` — DEV 2 / Integration)
- [ ] Khởi tạo FastAPI (`ai/app/main.py`, `requirements.txt`) lắng nghe `:8001` cho `/internal/explain`, `/internal/channel-advice`, `/health`.
- [ ] Cài đặt `pii_guard.py` (fail-closed regex SĐT VN, Email, CCCD, STK 8–16 số).
- [ ] Tách toàn bộ system prompt & model config vào `ai/app/prompts.py` (đồng bộ `docs/prompt-engineering.md`).
- [ ] Cài đặt `gemini_client.py` (`google-genai`, timeout, structured JSON output, fallback deterministic, không tự tính toán, không gán phí sandbox cho VPBank).

## Giai đoạn 4: React UI & Demo 3 Case Mẫu (`frontend/` — DEV 2 / E2E)
- [ ] Khởi tạo React + TypeScript + Vite + Tailwind (`frontend/`) gọi duy nhất về Spring Boot `:8080` kèm `X-Active-Merchant-Id`.
- [ ] Xây dựng `ActionBuckets.tsx` (3 Giỏ Đỏ/Vàng/Xanh), `DashboardPage.tsx` (chuyển vai Chủ shop vs Kế toán, góc nhìn `MCH-018`, `MCH-011`).
- [ ] Xây dựng `OrderDetailPage.tsx` & `OrderTimeline.tsx` trình diễn **`ORD-00047`**, **`ORD-00373`**, **`ORD-02186`** + Copilot giải thích.
- [ ] Xây dựng `ApprovalModal.tsx` (Maker-Checker 1–2 cấp), `ConsentBanner.tsx` và `VpbankCompare.tsx` (Mục 6.3).

## Giai đoạn 5 (Branch `feature/auth-jwt-rotation`): Auth User/Password, JWT Rotation & Revocation
- [x] Tách nhánh `feature/auth-jwt-rotation` từ `main` (`5a8b7c9`) và viết SDD [docs/AUTH_JWT_SDD.md](AUTH_JWT_SDD.md) (Spring Security `SecurityConfig` + `@PreAuthorize`).
- [x] Backend (`pom.xml` `spring-boot-starter-security`, `V3__auth_jwt.sql`, `SecurityConfig`, `@PreAuthorize` trên Controllers, `JwtTokenService`, `PasswordHashService`, `JwtAuthFilter`, `AuthRepository`, `AuthService`, `AuthController`, `CorsConfig`, `GlobalExceptionHandler`).
- [x] Frontend (`auth.ts`, `LoginPage.tsx`, `apiClient.ts` memory token + single-flight refresh, `AppShell.tsx` / `App.tsx` logout & revoke all).
- [x] Kiểm thử (`AuthJwtRotationTest` 3/3 + toàn bộ **23/23 JUnit 5 PASS** + `tsc -b && vite build` PASS `3.33s`).


