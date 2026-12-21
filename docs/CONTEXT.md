# CONTEXT.md — Trạng thái Dự án Hiện tại

> Cập nhật qua lệnh `/handoff`. Giữ tài liệu **dưới 150 dòng**.

## Current Focus
- Hoàn tất **Giai đoạn 5 (nhánh riêng `feature/auth-jwt-rotation` tách từ `main` `5a8b7c9`)**: User/Password Login & Register, Spring Security (`SecurityConfig` + `@PreAuthorize`), Refresh Token Rotation + Reuse Detection và Immediate Revocation (**23/23 JUnit 5 PASS** + **`npm run build` PASS**).
- Toàn bộ thay đổi đang giữ local trên `feature/auth-jwt-rotation` (không đụng `main` `5a8b7c9`), chờ user kiểm tra trước khi commit/push.

## Completed
- **Giai đoạn 1–4 (`main` `5a8b7c9`):** Full-Stack MVP (`backend/` + `ai/` + `frontend/`), 20/20 JUnit 5 PASS (`50/50` Practice Set), 27/27 pytest PASS, 25/25 QA PASS.
- **Giai đoạn 5 (`feature/auth-jwt-rotation` — `docs/AUTH_JWT_SDD.md`):**
  - `V3__auth_jwt.sql` & `AppStateMigrationRunner` (`app_users`, `refresh_tokens`, `revoked_access_tokens` + 7 tài khoản demo seed sẵn cho `MCH-018`, `MCH-011`, `MCH-002`).
  - `SecurityConfig` (`STATELESS`, `JwtAuthFilter`), `TenantFilter` (anti-bypass trước chain), `@PreAuthorize` phân quyền `OWNER`/`ACCOUNTANT`/`CHECKER` + `#merchantId`, `GlobalExceptionHandler` (`401`/`403` JSON).
  - `AuthService` & `AuthController` (`/register`, `/login`, `/refresh` rotation + Reuse Detection + `noRollbackFor`, `/logout`, `/logout-all`, `/me`) ghi `audit_logs`.
  - Frontend (`LoginPage.tsx`, `apiClient.ts` memory token + single-flight refresh lock, `AppShell.tsx`, `App.tsx`) + `AuthJwtRotationTest` (3/3 PASS).

## In Progress / Pending
- Chờ user kiểm tra local trên `feature/auth-jwt-rotation` để quyết định commit/push (giữ `main` sạch cho Code Freeze).

## Key Decisions & Gotchas
- **Số lượng `IN_TRANSIT` theo `sla_policies.csv` (`220` vs `208`):** `GRABFOOD` có `sla_business_days = 7`, tạo thêm 12 đơn trong hạn (`207 + 12 = 219` + `ORD-02400` = `220` đơn `IN_TRANSIT`, `is_exception = 0`).
- **Category `NonSalesStatementResult`:** `KeyResolver` gắn `"NON_SALES_INTEREST"`, `"NON_SALES_BANK_FEE"`, `"NON_SALES_CAPITAL_INJECTION"`; `MerchantKpiService` phân tách khớp 100% để không gộp nhầm lãi và phí (`MCH-011`: `+380k` lãi / `-55k` phí).
- **Zero-PII trên `channelOrderRef`:** Mã đơn Shopee 14 số (vd `64875567737231`) là reference ID không phải STK/SĐT; `KpiAndEvidenceApiTest` kiểm tra cả raw DB PII values lẫn regex trên trường nội dung.

## Known Issues
- Chưa push commit `kpi_and_evidence_api` và `DABK-Workspace/returns/ms3/kpi-api-sample-report.md` theo yêu cầu giữ local của user.
