# ADR-001: Kiến trúc Dual-SQLite (Read-Only Source + Spring JDBC) & Zero-Arithmetic LLM

- **Trạng thái:** `[x] Accepted`
- **Ngày:** `2026-12-14`
- **Người đề xuất:** DEV 1 (Backend & Data Engine) — Theo `docs/SDA.md`

---

## 1. Bối cảnh (Context)
- Bộ dữ liệu nguồn do BTC cấp (`revenue_assurance.sqlite`) gồm 18 bảng (36.705 dòng) là snapshot tĩnh từ các hệ thống vận hành, có đặc thù:
  - Toàn bộ cột được khai báo kiểu `TEXT`, **không có khóa chính/khóa ngoại vật lý (`pk = 0`)**, dùng chuỗi rỗng `""` thay cho `NULL`.
  - Chứa thông tin nhạy cảm (PII) và yêu cầu tuyệt đối không làm biến đổi dữ liệu gốc của BTC.
- Bài toán yêu cầu độ chính xác tuyệt đối 100% về mặt tài chính (làm tròn `(amt * bps + 5000) // 10000`, lịch làm việc trừ `02/09/2026`, chọn card rail, kiểm soát Maker-Checker `> 1.000.000 VND`) và khả năng kiểm toán (Audit Trail).

## 2. Các Phương án Đã Xem xét (Options Considered)
1. **Dùng JPA/Hibernate ORM đọc trực tiếp `revenue_assurance.sqlite` + Giao LLM tính toán & phân loại trực tiếp:**
   - *Nhược điểm:* Hibernate đòi hỏi `@Id` và hay lỗi parse với cột `TEXT`/`""`; `ddl-auto` có nguy cơ ghi vào DB nguồn; giao LLM làm toán dẫn đến Model Risk (ảo giác số tiền, sai ngày `T+N`).
2. **Dual-SQLite (`mode=ro` + `app_state.sqlite`) dùng Spring JDBC (`JdbcClient`) + Tách 2 tầng Zero-Arithmetic LLM:**
   - *Ưu điểm:* Không lỗi schema/PK, bảo vệ tuyệt đối dữ liệu gốc (`mode=ro`), tách sạch trạng thái ứng dụng (`app_state.sqlite`), zero-config khi clone repo chạy local hoặc Vòng 3 Hackathon, và tách cứng tính toán deterministic (Spring Boot) khỏi diễn giải ngôn ngữ (FastAPI + Gemini).

## 3. Quyết định (Decision)
Chọn **Phương án 2**:
1. **Dual-SQLite DataSources trong Spring Boot:**
   - `sourceDataSource`: Mở `revenue_assurance.sqlite` ở chế độ **`mode=ro`**, truy vấn bằng **`JdbcClient` / `JdbcTemplate`** qua các helper `strip()`, `safeInt()`, `safeDate()`. Cấm Hibernate/JPA trên DataSource này.
   - `appDataSource`: Mở `app_state.sqlite` (read-write) lưu 4 bảng trạng thái (`reconciliation_cases`, `approval_requests`, `audit_logs` append-only, `merchant_consents`).
2. **Zero-Arithmetic LLM (2 tầng tách biệt):**
   - **Tầng 1 (`backend/` — Java Spring Boot):** Thực hiện toàn bộ đối soát, công thức Phụ lục A, Maker-Checker (`409`), Tenant Isolation (`403`), Consent Gate và `PiiMasker`.
   - **Tầng 2 (`ai/` — Python FastAPI + Gemini):** Chỉ nhận payload JSON đã tính xong & đã che PII để giải thích theo vai, soạn nháp hồ sơ và tư vấn VPBank Alternative (kèm `pii_guard.py` fail-closed và Deterministic Fallback).

## 4. Hệ quả & Lưu ý Triển khai (Consequences)
- Mọi thay đổi schema của `app_state.sqlite` phải dùng append-only migration.
- Cả `revenue_assurance.sqlite` lẫn `app_state.sqlite` đều bị chặn bởi `.gitignore` (`*.sqlite`, `*.db`, `data/`), đảm bảo an toàn dữ liệu cuộc thi.
- Backend Spring Boot có thể chạy và kiểm thử độc lập 100% (bao gồm 50/50 đơn Practice Set) ngay cả khi `ai/` chưa khởi chạy nhờ cơ chế Deterministic Fallback.
