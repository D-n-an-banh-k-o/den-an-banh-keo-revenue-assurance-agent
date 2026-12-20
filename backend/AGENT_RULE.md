# AGENT_RULE.md — Backend (`backend/` | Java 17/21 + Spring Boot 3.x + Spring JDBC)

> Tài liệu quy tắc bắt buộc khi phát triển trong `backend/`. Phải đọc cùng `../AGENT_RULE.md` và `../docs/SDA.md`.

---

## 1. Kiến trúc & Truy cập Dữ liệu (CẤM ORM cho DB Nguồn)
- Tuân thủ cấu trúc package trong `docs/SDA.md` (Mục 5.1): `config/`, `domain/`, `repository/`, `engine/`, `security/`, `integration/`, `export/`, `api/`.
- **Bắt buộc dùng `JdbcClient` / `JdbcTemplate`** (`spring-boot-starter-jdbc`) + `org.xerial:sqlite-jdbc`.
- **CẤM dùng Hibernate / JPA** cho `revenue_assurance.sqlite` (`sourceDataSource` mở chế độ **`mode=ro`**): 18 bảng nguồn đều có kiểu `TEXT`, không có PK vật lý (`pk = 0`), và dùng chuỗi rỗng `""` thay cho `NULL`.
- Mọi thao tác ghi (chỉ được phép trên `app_state.sqlite`) phải bọc `@Transactional` cho các cập nhật đa bảng (vd: duyệt `approval_requests` + `INSERT` `audit_logs`), dùng append-only migration cho schema `app_state.sqlite`.

## 2. Xử lý Kiểu dữ liệu Nguồn & Công thức Phụ lục A
- Toàn bộ cột đọc từ `revenue_assurance.sqlite` phải đi qua helper chuẩn hóa **`strip()`**, **`safeInt()`**, **`safeDate()`** để chuyển chuỗi rỗng `""` thành `null` an toàn, tránh `NumberFormatException` hoặc nối chuỗi sai.
- **Khóa nối chuẩn (`KeyResolver.java`):**
  1. `settlements.bank_reference = bank_statement.end_to_end_id`
  2. `settlement_lines.provider_txn_id = payments.provider_txn_id`
  3. `TRIM(settlement_lines.channel_order_ref) = TRIM(sales_orders.channel_order_ref)`
  4. Nếu `payments.order_id` mâu thuẫn với đơn suy từ `TRIM(payments.provider_order_ref)`, tin `provider_order_ref` và gắn `ORDER_MAPPING_ERROR`.
  5. Tách dòng `adjustment` không gắn mã đơn và các báo có phi doanh thu (`TRA LAI`, `PHI DICH VU`, `BO SUNG VON`).
- **Công thức bắt buộc (`ContractFeeCalculator.java` & `SandboxCalendar.java`):**
  - Làm tròn phí nguyên VND: **`(amt * bps + 5000) // 10000`** (tra hợp đồng theo `[effective_from, effective_to]`, chú ý mốc MoMo `15/10/2026`).
  - Lịch làm việc `SandboxCalendar`: Thứ 2 – Thứ 6, **trừ ngày lễ `02/09/2026`**; xử lý `cutoff_hour`, `COD` SLA `7` ngày làm việc từ `order_time`, và `grace_business_days = 1` tại ngày chốt `2026-12-02`.

## 3. Chốt chặn Bảo mật & Xử lý Lỗi
- `TenantFilter`: đối chiếu header `X-Active-Merchant-Id` với `{merchantId}` trên path — lệch trả **`403 Forbidden`**.
- `ApprovalGuardService`: cấm tạo đề xuất cho ca `NONE` / `IN_TRANSIT` (`409 Conflict` — `IN_TRANSIT_LOCKED_409`); với action `> 1.000.000 VND` hoặc `changes_books = true`, thiếu người duyệt 2 hoặc `approver_2 == approver_1` trả **`409 Conflict`**.
- `PiiMasker`: chạy trước khi gọi sang `ai/` (`AiServiceClient`) và trước khi ghi `audit_logs`; nếu `ai/` lỗi hoặc chưa chạy, dùng **Deterministic Fallback** để API không sập.

## 4. Yêu cầu Kiểm thử Bắt buộc (JUnit 5)
- Bắt buộc viết **JUnit 5** test cho:
  1. Khớp **50/50 đơn** `practice_set/practice_t2_payouts.csv`.
  2. Ba tình huống bắt buộc: **`ORD-00047`** (`COD_NOT_REMITTED` - `MCH-018`), **`ORD-00373`** (`MCH-011` - Customer money), **`ORD-02186`** (`IN_TRANSIT` - `MCH-018`).
  3. Chốt chặn bảo mật: Maker-Checker **`409 Conflict`**, cross-tenant **`403 Forbidden`**, Consent gate **`403`**, và `PiiMasker`.

