# SDD — Authentication (User/Password), JWT Rotation & Token Revocation

- **Nhánh thực hiện:** `feature/auth-jwt-rotation` *(tách từ `main` `5a8b7c9`, không ảnh hưởng bản Code Freeze trên `main`)*
- **Trạng thái:** **Đã triển khai local trên `feature/auth-jwt-rotation` (`23/23` JUnit 5 PASS & `npm run build` PASS — chờ User Review trước khi commit/push)**
- **Phạm vi tác động:** `backend/` (Spring Boot 3.4.1 / `app_state.sqlite`), `frontend/` (React 19 / Vite), **KHÔNG chạm `revenue_assurance.sqlite` (`mode=ro`)** và **KHÔNG chạm `ai/` (`:8001`)**.

---

## 1. Mục tiêu & Nguyên tắc Thiết kế

1. **Xác thực User/Password chuẩn nghiệp vụ B2B VPBank Merchant:**
   - Hỗ trợ **Đăng nhập (`Login`)** và **Đăng ký (`Register`)** bằng `username` + `password`.
   - Ngăn đăng ký chiếm quyền chéo: mỗi tài khoản gắn cố định `merchant_id` + `role` (`OWNER`, `ACCOUNTANT`, `CHECKER`); đăng ký mới bắt buộc nhập đúng `inviteCode` của merchant đó (tài khoản mới không được tự đổi sang merchant khác).
2. **JWT Access Token ngắn hạn + Refresh Token Rotation + Reuse Detection:**
   - `Access Token` (`HS256`, TTL 15 phút) chỉ giữ trong bộ nhớ Frontend (RAM React state), không lưu `localStorage`.
   - `Refresh Token` (chuỗi ngẫu nhiên 256-bit) gửi qua **`HttpOnly; SameSite=Lax; Path=/api/auth` Cookie**, chỉ lưu **SHA-256 hash** trong `app_state.sqlite`.
   - Mỗi lần gọi `/api/auth/refresh`, Refresh Token cũ bị đánh dấu `used_at` và cấp cặp token mới cùng `family_id`. Nếu token đã `used_at` bị dùng lại (**Token Reuse Attack**), hệ thống **revoke ngay toàn bộ `family_id`**, tăng `token_version` của user và ghi sự kiện bảo mật vào `audit_logs`.
3. **Revocation tức thì (Immediate Session Invalidation):**
   - `/api/auth/logout` thu hồi `family_id` hiện tại + đưa `jti` của `Access Token` đang dùng vào bảng `revoked_access_tokens`.
   - `/api/auth/logout-all` thu hồi toàn bộ `refresh_tokens` của user và tăng `token_version = token_version + 1` → vô hiệu hóa tức thì mọi `Access Token` còn hạn trên tất cả thiết bị.
4. **Kiến trúc Spring Security 6 chuẩn kết hợp 2 tầng (`SecurityConfig` + `@PreAuthorize`):**
   - Bổ sung `spring-boot-starter-security` (+ `spring-security-test`) vào `backend/pom.xml`.
   - **Tầng HTTP (`SecurityConfig` / `SecurityFilterChain`):** quản lý route `permitAll` vs `authenticated`, tắt CSRF cho stateless REST API (`SessionCreationPolicy.STATELESS`), cấu hình `CorsFilter`, gắn `JwtAuthFilter` (dùng JDK 21 chuẩn `PBKDF2WithHmacSHA256` & `HmacSHA256` — không cần thư viện JWT ngoài), và trả JSON chuẩn ở `AuthenticationEntryPoint` (`401`) / `AccessDeniedHandler` (`403`).
   - **Tầng Method (`@EnableMethodSecurity` + `@PreAuthorize`):** kiểm soát chi tiết RBAC theo role (`ROLE_OWNER`, `ROLE_ACCOUNTANT`, `ROLE_CHECKER`) kết hợp ràng buộc `#merchantId == authentication.principal.merchantId` trên từng endpoint Controller.
   - **Chống path-bypass trước Security Chain:** `TenantFilter` (`@Order(Ordered.HIGHEST_PRECEDENCE + 10)`) vẫn chạy trước `SecurityFilterChain` để chặn sớm `..`, `//`, `;`, `%2e`, `%2f`, `%5c`, `%25`, `/api/%6d`, `servletPath` lệch bằng `403 TENANT_ISOLATION_403`.
5. **Tích hợp mượt với 5 Chốt chặn §6.4:**
   - Khi `app.auth.require-jwt=true` (mặc định runtime): `JwtAuthFilter` chỉ lấy `merchantId` & `role` từ **Access JWT hợp lệ**, không tin header `X-Active-Merchant-Id` do client tự khai; lệch `merchantId` hoặc thiếu role → `@PreAuthorize` chặn **`403 TENANT_ISOLATION_403` / `403 FORBIDDEN_403`**.
   - Khi `app.auth.require-jwt=false` (dành riêng cho legacy tests `KpiAndEvidenceApiTest`, `SecurityGuardTest` qua `@TestPropertySource`): `JwtAuthFilter` tổng hợp `AuthPrincipal` giả lập từ `X-Active-Merchant-Id` nếu thiếu Bearer token để bảo toàn 20/20 test cũ mà vẫn đi qua được `@PreAuthorize`.
   - Các sự kiện `AUTH_REGISTERED`, `AUTH_LOGIN`, `AUTH_REFRESH_REUSE_REVOKED`, `AUTH_LOGOUT_REVOKED`, `AUTH_REVOKE_ALL` được ghi `INSERT`-only vào `audit_logs`.

---

## 2. Thiết kế Dữ liệu (`V3__auth_jwt.sql` trên `app_state.sqlite`)

```sql
CREATE TABLE IF NOT EXISTS app_users (
    user_id        TEXT PRIMARY KEY,
    username       TEXT NOT NULL UNIQUE,
    password_hash  TEXT NOT NULL,          -- pbkdf2_sha256$<iter>$<salt_b64>$<hash_b64>
    display_name   TEXT NOT NULL,
    merchant_id    TEXT NOT NULL,
    role           TEXT NOT NULL,          -- OWNER | ACCOUNTANT | CHECKER
    token_version  INTEGER NOT NULL DEFAULT 1,
    status         TEXT NOT NULL DEFAULT 'ACTIVE',
    created_at     TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS refresh_tokens (
    token_id       TEXT PRIMARY KEY,       -- jti
    family_id      TEXT NOT NULL,          -- chuỗi phiên rotation cho mỗi lần login
    user_id        TEXT NOT NULL,
    token_hash     TEXT NOT NULL UNIQUE,   -- SHA-256 hex (64 ký tự)
    expires_at     TEXT NOT NULL,
    used_at        TEXT,
    replaced_by_id TEXT,
    revoked_at     TEXT,
    revoked_reason TEXT,
    created_at     TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS revoked_access_tokens (
    jti            TEXT PRIMARY KEY,
    user_id        TEXT NOT NULL,
    expires_at     TEXT NOT NULL,
    revoked_at     TEXT NOT NULL
);
```

- **Tài khoản Demo Seed idempotent trong `AppStateMigrationRunner`** *(mật khẩu demo theo cấu hình, hash PBKDF2 khi khởi động nếu chưa tồn tại)*:
  - `MCH-018`: `mch018_owner` (`OWNER`), `mch018_acc` (`ACCOUNTANT`)
  - `MCH-011`: `mch011_owner` (`OWNER`), `mch011_maker` (`ACCOUNTANT`), `mch011_checker` (`CHECKER`)
  - `MCH-002`: `mch002_owner` (`OWNER`), `mch002_checker` (`CHECKER`)

---

## 3. Hợp đồng API Auth (`/api/auth/**`)

| Method | Endpoint | Auth | Mô tả & Hành vi | Mã lỗi |
|---|---|---|---|---|
| `POST` | `/api/auth/register` | Public | Tạo user mới gắn cứng `merchantId` + `role` (`inviteCode` khớp `merchantId`, password >= 8 ký tự). Ghi `AUTH_REGISTERED` vào `audit_logs`. | `201`, `400`, `409` (trùng username) |
| `POST` | `/api/auth/login` | Public | Xác thực `username`/`password`, tạo `family_id`, trả `accessToken` + `user` ở JSON và đặt cookie `HttpOnly` `dabk_refresh_token`. Ghi `AUTH_LOGIN`. | `200`, `401` (sai credentials/LOCKED) |
| `POST` | `/api/auth/refresh` | Cookie `dabk_refresh_token` | Đọc & hash cookie; **Reuse Detection** (`used_at != null` → revoke cả `family_id` + tăng `token_version` + audit `AUTH_REFRESH_REUSE_REVOKED` + `401`); hợp lệ → đánh dấu `used_at`, cấp `accessToken` + cookie `refreshToken` mới. | `200`, `401` (`AUTH_TOKEN_EXPIRED` / `REUSED` / `REVOKED`) |
| `POST` | `/api/auth/logout` | Bearer + Cookie | Revoke `family_id` hiện tại + chèn `jti` vào `revoked_access_tokens` + xóa cookie. Ghi `AUTH_LOGOUT_REVOKED`. | `200`, `401` |
| `POST` | `/api/auth/logout-all` | Bearer | Revoke mọi `refresh_tokens` còn sống của `user_id` + tăng `token_version = token_version + 1` + xóa cookie. Ghi `AUTH_REVOKE_ALL`. | `200`, `401` |
| `GET` | `/api/auth/me` | Bearer | Trả thông tin phiên hiện tại (`userId`, `username`, `displayName`, `merchantId`, `role`). | `200`, `401` |

### Cấu trúc Access JWT Payload (`HS256`)
```json
{
  "sub": "USR-...",
  "username": "mch011_maker",
  "displayName": "Nguyễn Minh A",
  "merchantId": "MCH-011",
  "role": "ACCOUNTANT",
  "ver": 1,
  "jti": "JWT-...",
  "iat": 1797841920,
  "exp": 1797842820
}
```

---

## 4. Thay đổi ở Backend (`backend/`) — `SecurityConfig` + `@PreAuthorize`

1. **`backend/pom.xml`:**
   - Thêm `spring-boot-starter-security` và `spring-security-test` (`scope=test`).
2. **`config/CorsConfig.java` & `config/SecurityConfig.java` (`@Configuration`, `@EnableWebSecurity`, `@EnableMethodSecurity`):**
   - `CorsConfig`: bật `config.setAllowCredentials(true)` cho `http://localhost:5173`, `http://127.0.0.1:5173` để gửi/nhận cookie `HttpOnly` `dabk_refresh_token`.
   - `SecurityConfig`:
     - `SessionCreationPolicy.STATELESS`, tắt `csrf`, tích hợp CORS.
     - `authorizeHttpRequests`: `permitAll` cho `/api/auth/login`, `/api/auth/register`, `/api/auth/refresh`, `/api/health`, `/api/discovery/**`, `/swagger-ui/**`, `/v3/api-docs/**`; các route `/api/merchants/**`, `/api/auth/me`, `/api/auth/logout*` yêu cầu `authenticated()`.
     - Đăng ký `JwtAuthFilter` trước `UsernamePasswordAuthenticationFilter`.
     - Cấu hình `authenticationEntryPoint` (`401 UNAUTHORIZED_401`) & `accessDeniedHandler` (`403 FORBIDDEN_403` / `TENANT_ISOLATION_403`) trả JSON đồng bộ `ApiErrorResponse`.
3. **Phân quyền `@PreAuthorize` trên các Controller (`MerchantController`, `OrderController`, `ApprovalController`, `AiProxyController`):**
   - **Xem KPI, Exceptions, Chi tiết đơn, Audit Logs, AI Explain & Channel Advisory:**
     `@PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")`
   - **Tạo đề xuất / Phê duyệt / Từ chối (`POST /orders/{id}/approve`, `POST /approvals/**`):**
     `@PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT','CHECKER') and #merchantId == authentication.principal.merchantId")` *(kết hợp `ApprovalGuardService` khóa Maker ≠ Checker & 1–2 cấp)*.
   - **Xem Consent & Xuất Verified Revenue (`GET /consent`, `GET /verified-revenue`):**
     `@PreAuthorize("hasAnyRole('OWNER','ACCOUNTANT') and #merchantId == authentication.principal.merchantId")` *(chặn `CHECKER` tự xuất hồ sơ vay vốn)*.
   - **Cấp / Thu hồi Consent (`POST /consent` — Luật BVDLCN 91/2025 & NĐ 356/2025):**
     `@PreAuthorize("hasRole('OWNER') and #merchantId == authentication.principal.merchantId")` *(chỉ Chủ shop / Chủ hộ mới được cấp hoặc thu hồi đồng thuận)*.
   - **`GlobalExceptionHandler.java`:** Bắt `AuthorizationDeniedException` / `AccessDeniedException` từ `@PreAuthorize` trả HTTP `403` JSON chuẩn (`TENANT_ISOLATION_403` nếu lệch `#merchantId`, `ROLE_FORBIDDEN_403` nếu thiếu quyền role).
4. **`security/JwtTokenService.java`, `security/PasswordHashService.java`, `security/JwtAuthFilter.java`:**
   - `JwtTokenService` & `PasswordHashService` dùng chuẩn JDK 21 (`HmacSHA256`, `PBKDF2WithHmacSHA256`, `MessageDigest.isEqual`).
   - `JwtAuthFilter` (`OncePerRequestFilter`): xác thực `Bearer <token>` (chữ ký, `exp`, `jti NOT IN revoked_access_tokens`, `ver == app_users.token_version`, `status == ACTIVE`) → nạp `UsernamePasswordAuthenticationToken` với `AuthPrincipal` (`userId`, `username`, `displayName`, `merchantId`, `role`) + `SimpleGrantedAuthority("ROLE_" + role)`.
5. **`config/TenantFilter.java`:**
   - Giữ nguyên `@Order(Ordered.HIGHEST_PRECEDENCE + 10)` chạy **trước** `SecurityFilterChain`: tiếp tục chặn sớm path traversal/obfuscation (`..`, `//`, `;`, `%2e`, `%2f`, `%5c`, `%25`, `/api/%6d`, `servletPath`), còn khi `app.auth.require-jwt=true`, kiểm tra tenant ưu tiên dựa trên JWT (`JwtAuthFilter` + `@PreAuthorize`), vẫn giữ chặn sớm nếu `X-Active-Merchant-Id` (nếu có gửi kèm) cố tình mâu thuẫn với path `{merchantId}`.
6. **`AuthJwtRotationTest.java` & tương thích test cũ:**
   - Test đầy đủ: `register` (inviteCode + trùng username), `login` (Access JWT + `HttpOnly` cookie), `refresh` rotation (`used_at`), **Reuse Detection** (dùng lại refresh token cũ → revoke cả `family_id` + tăng `token_version` + Access Token hiện tại bị `401` tức thì + ghi `AUTH_REFRESH_REUSE_REVOKED`), `logout` / `logout-all` (`401` tức thì), **`@PreAuthorize` RBAC (`403` khi `ACCOUNTANT`/`CHECKER` gọi `POST /consent`, `403` khi gọi chéo `#merchantId` khác với JWT)**, và `401` khi thiếu JWT.
   - Các test legacy (`KpiAndEvidenceApiTest`, `SecurityGuardTest`) gắn `@TestPropertySource(properties = "app.auth.require-jwt=false")` để tiếp tục pass `20/20` song song với `AuthJwtRotationTest`.

---

## 5. Thay đổi ở Frontend (`frontend/`)

1. **`frontend/src/types/auth.ts` & `frontend/src/api/apiClient.ts`:**
   - Bổ sung `loginApi()`, `registerApi()`, `refreshSessionApi()`, `logoutApi()`, `logoutAllApi()`, `fetchMeApi()` với `credentials: 'include'`.
   - Lưu `accessToken` trong biến memory (`tokenStore` — không dùng `localStorage`).
   - Bọc `apiFetch()` tự động gắn `Authorization: Bearer <accessToken>` + `X-Active-Merchant-Id: activeMerchantId`; khi gặp `401`, thực hiện **single-flight refresh lock** (1 promise chung nếu `Promise.all` gọi nhiều API cùng lúc) rồi retry 1 lần; nếu refresh thất bại → chuyển về màn Login.
2. **Màn `LoginPage.tsx` & `RegisterPage.tsx` (phong cách Emerald VPBank đồng bộ):**
   - Form Đăng nhập (`username`, `password`) + Nút **Đăng ký tài khoản merchant** (`username`, `password`, `displayName`, `merchantId`, `role`, `inviteCode`).
   - Thẻ **"Tài khoản Demo nhanh"** (1-click điền form cho `MCH-018`, `MCH-011`, `MCH-002`) để giữ tốc độ demo nhưng vẫn đi qua luồng Auth + JWT thật 100%.
3. **`AppShell.tsx` & `App.tsx`:**
   - Khóa `Merchant Switcher` theo `authUser.merchantId` (hiển thị badge Merchant + Role `OWNER`/`ACCOUNTANT`/`CHECKER` đang đăng nhập); giữ nút test **Kiểm tra chặn 403** (gọi chéo merchant khác với JWT đang giữ → BE trả `403 TENANT_ISOLATION_403` thật!).
   - Thêm nút **Đăng xuất** (revoke phiên hiện tại) và **Đăng xuất tất cả thiết bị** (`logout-all` revoke toàn bộ).
   - Mặc định `viewMode` khởi tạo theo `authUser.role` (`OWNER` → `'owner'`, `ACCOUNTANT`/`CHECKER` → `'accountant'`).

---

## 6. Những điểm cần bạn xác nhận trước khi mình code

1. **Chế độ `X-Active-Merchant-Id` vs JWT:** Bạn muốn để `app.auth.require-jwt=true` mặc định khi chạy thật (chỉ để `false` qua test property cho các test legacy cũ), đúng không?
2. **Quy tắc Đăng ký (`inviteCode`):** Mình dự kiến dùng mã mời rõ ràng theo merchant (ví dụ `DABK-MCH-011`, `DABK-MCH-018`, `DABK-MCH-002` cấu hình qua env/application.yml, hỗ trợ mọi merchant `MCH-xxx` nếu hợp lệ dạng `DABK-<MERCHANT_ID>`) để vừa đăng ký được dễ khi test, vừa chặn đăng ký bừa vào shop của người khác — bạn thấy ổn không?
3. **Thao tác Browser / Test:** Sau khi code xong Backend + Frontend, mình sẽ chạy full JUnit 5 (`mvnw.cmd test`), `npm run build` (`tsc`), và kiểm thử trực tiếp luồng **Register → Login → Rotation → Reuse Detection (`401`) → Logout Revocation (`401`) → Cross-tenant (`403`)** trước khi báo bạn review để commit/push.
