# CONTEXT.md — Trạng thái Dự án Hiện tại

> Cập nhật qua lệnh `/handoff`. Giữ tài liệu **dưới 150 dòng**.

## Current Focus
- Hoàn tất **Bước 1B: Deterministic Engine Phụ lục A** (`SandboxCalendar`, `ContractFeeCalculator`, `KeyResolver`, `AppendixAEngineService`) đạt **50/50 Pass** trên `practice_t2_payouts.csv`.
- Sẵn sàng chuyển sang **Bước 1C**: `app_state.sqlite` migration + `RootCauseClassifier` (22 mã lỗi, `cash_drawer_daily`, `TRANSFER_UNMATCHED`, `open_exposure_vnd`, phân giỏ Đỏ/Vàng/Xanh).

## Completed
- **Bước 1A & PII Guard:** Base Spring Boot 3.4.1 (`mode=ro`), 4 SQL khám phá DB, `PiiMasker` che toàn bộ PII (`[BUYER_NAME_MASKED]`, `[PHONE_MASKED]`, `[ADDRESS_MASKED]`, `[EMAIL_MASKED]`, `[ACCOUNT_MASKED]`), xuất lại `raw-demo-orders-extract.xlsx` sạch PII & copy sang `DABK-Workspace/returns/ms1/`, Swagger UI (`/swagger-ui.html`).
- **Bước 1B:** Domain records + `SandboxCalendar` + `ContractFeeCalculator` + `KeyResolver` + `AppendixAEngineService`.
- **Kiểm thử thực tế PASS 7/7 JUnit 5 tests (`.\mvnw.cmd test`):**
  - `PracticeSetVerificationTest` (2/2): khớp **50/50 đơn (100%)** `practice_t2_payouts.csv` (gồm 8 ca `NULL`, `ORD-00223` `CARD` rail indeterminate, `ORD-00409` lệch `provider_order_ref`, MoMo `15/10`, lễ `02/09`, COD 7 ngày) + kiểm chứng 3 đơn mẫu (`ORD-00047`, `ORD-00373`, `ORD-02186`).
  - `ReadOnlyAndExtractTest` (5/5): `mode=ro` chặn ghi, 4 SQL khớp tổng DB, Excel & Swagger UI `200 OK`.
- Xuất báo cáo `DABK-Workspace/returns/ms1/practice-set-test-report.md`.

## In Progress / Pending
- Push code Bước 1B lên GitHub (`den-an-banh-keo-revenue-assurance-agent`) & báo cáo lên `DABK-Workspace` khi được xác nhận.
- **Bước 1C & Giai đoạn 2:** `app_state.sqlite` migration, `RootCauseClassifier` (22 mã lỗi), REST API (`TenantFilter`, `PiiMasker`, `ApprovalGuardService` `409`, `Consent`, `Audit Trail`).
- **Giai đoạn 3 & 4:** `ai/` (FastAPI + Gemini) và `frontend/` (React).

## Key Decisions & Gotchas
- **Card rail indeterminate (`ORD-00223`):** Khi phí thẻ thực thu không khớp `CARD_DOM` lẫn `CARD_INT`, `contractualNetVnd` trả `null` để khớp `practice_t2_payouts.csv`, còn `exposureNetBasisVnd` fallback về `CARD_DOM` với cờ `railAssumedDomestic = true`.
- **Xung đột `payments.order_id` (`ORD-00409`):** `KeyResolver` ưu tiên `TRIM(payments.provider_order_ref)` khớp `TRIM(sales_orders.channel_order_ref)`.
- **Môi trường test:** JUnit 5 chạy qua `.\mvnw.cmd test` (JDK 21), đọc đường dẫn `PRACTICE_SET_PATH` từ `.env`.

## Known Issues
- Chưa push commit Bước 1B lên remote theo yêu cầu giữ local của user.
