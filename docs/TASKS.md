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

## Giai đoạn 2: REST API, Maker-Checker & Audit (`backend/`)
- [ ] Cài đặt `TenantFilter.java`: đối chiếu `X-Active-Merchant-Id` với `{merchantId}` (lệch → **`403 Forbidden`**).
- [ ] Cài đặt `PiiMasker.java`: che `customer_name`, `payer_name`, SĐT, email, STK trước khi ra log / gọi `ai/`.
- [ ] Cài đặt `ApprovalGuardService.java`: cấm tạo đề xuất cho `NONE`/`IN_TRANSIT` (`400`), bắt buộc **2 người duyệt khác nhau** khi `> 1.000.000 VND` hoặc `changes_books = true` (**`409 Conflict`** nếu thiếu/trùng).
- [ ] Hoàn thiện Controllers (`MerchantController`, `OrderController`, `ApprovalController`, `DiscoveryController`), luồng `POST /consent` + `GET /verified-revenue`, và `AiServiceClient.java` (có Deterministic Fallback).
- [ ] Viết & chạy JUnit 5 `SecurityGuardTest.java` kiểm chứng `403` cross-tenant, `409` Maker-Checker, Consent gate và `PiiMasker`.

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

