# AGENT_RULE.md — Root Governance (Antigravity / Hub-and-Spoke)

> Quy tắc gốc bắt buộc cho mọi AI Coding Agent làm việc trên dự án `den-an-banh-keo-revenue-assurance-agent`. Bám sát 100% kiến trúc trong [`docs/SDA.md`](docs/SDA.md).

---

## 1. Quy trình 4 Phase Bắt buộc

Mọi thay đổi kỹ thuật hoặc tính năng mới phải đi qua đúng **4 Phase tuần tự**:

1. **Phase 1 — Đọc Spec & Context:**
   - Đọc `docs/SDA.md`, `docs/CONTEXT.md`, `docs/API_CONTRACT.md` và `AGENT_RULE.md` của module liên quan (`backend/`, `ai/`, `frontend/`).
2. **Phase 2 — Lên Kế hoạch vào `docs/TASKS.md` & Chờ xác nhận:**
   - Ghi kế hoạch chi tiết (danh sách file sẽ tạo/sửa, scope thay đổi) vào `docs/TASKS.md`.
   - **Dừng và chờ người dùng xác nhận** trước khi viết code khi đụng đến kiến trúc, schema `app_state.sqlite` hoặc API contract.
3. **Phase 3 — Implement đúng Phạm vi:**
   - Chỉ sửa đúng các file thuộc scope đã duyệt, không tự ý refactor ngoài luồng hay thêm dependency ngoài danh sách đã chốt trong `docs/SDA.md`.
4. **Phase 4 — Tự Audit theo 5 Chốt chặn & Cập nhật `docs/CONTEXT.md`:**
   - Chạy unit/integration test liên quan, tự kiểm tra tuân thủ đủ 5 chốt chặn bảo vệ bên dưới, đánh dấu `[x]` vào `docs/TASKS.md` và cập nhật `docs/CONTEXT.md`.

---

## 2. Bảng Điều hướng (Routing Rules)

| Thư mục thao tác | Tài liệu bắt buộc đọc thêm | Quy tắc phối hợp |
|---|---|---|
| `backend/**` | `backend/AGENT_RULE.md` & `backend/docs/sdd/` | Mọi endpoint/DTO phải khớp `docs/SDA.md` (Mục 5.2) & `docs/API_CONTRACT.md` |
| `ai/**` | `ai/AGENT_RULE.md` & `ai/docs/sdd/` | Không nhận dữ liệu thô chưa qua `PiiMasker`; đồng bộ `docs/prompt-engineering.md` |
| `frontend/**` | `frontend/AGENT_RULE.md` & `frontend/docs/sdd/` | Chỉ gọi Spring Boot `:8080`, cấm gọi thẳng AI Service `:8001` hay Gemini |
| Thay đổi kiến trúc | `docs/SDA.md` & `docs/adr/` | Ghi ADR mới vào `docs/adr/` nếu thay đổi quyết định cốt lõi |

---

## 3. Năm (05) Chốt chặn Bất khả xâm phạm (Mục 1.2 `docs/SDA.md`)

1. **Zero-Arithmetic LLM:** 100% tính phí `(amt * bps + 5000) // 10000`, VAT, ngày payout, kiểm tra quá hạn và phân loại `root_cause_code` do Backend deterministic thực hiện — **tuyệt đối không giao cho LLM tính toán**.
2. **Propose-Only:** Tuyệt đối không có API tự động hoàn tiền, void giao dịch, ghi sổ hay gửi khiếu nại; mọi đề xuất chỉ lưu trạng thái `PROPOSED` / `APPROVED_SIMULATED`.
3. **Maker-Checker 1–2 cấp:** Mọi hành động cần 1 người duyệt đích danh. Hành động **`> 1.000.000 VND`** hoặc **`changes_books = true`** bắt buộc **2 người duyệt đích danh khác nhau** (thiếu hoặc trùng tên trả `409 Conflict`).
4. **Immutable `audit_logs` & Consent Checkpoint:** Bảng `audit_logs` chỉ `INSERT` (append-only), gắn tới `source_records` và người duyệt. Khóa API xuất *Verified Revenue* nếu chưa có bản ghi đồng thuận tại `merchant_consents`.
5. **`PIIMasker` + Tenant Isolation:** Che `customer_name`, `payer_name`, SĐT, địa chỉ, STK, email trước khi gửi sang `ai/` và trong log/UI. Mọi truy vấn bắt buộc lọc `merchant_id` (đối chiếu `X-Active-Merchant-Id`), trả `403 Forbidden` nếu truy cập chéo.

---

## 4. Lệnh `/handoff` & Bảo mật Git

### Cơ chế `/handoff`
Khi người dùng gõ **`/handoff`**, Agent phải lập tức tóm tắt phiên làm việc hiện tại và **ghi đè vào `docs/CONTEXT.md` (giữ dưới 150 dòng)** theo đúng 5 đề mục:
- `Current Focus`
- `Completed`
- `In Progress / Pending`
- `Key Decisions & Gotchas`
- `Known Issues`

### Bảo mật Git & Credentials
- **Cấm hardcode secret/credentials** trong code, prompt hoặc tài liệu; luôn dùng `.env` (đã gitignore).
- Đảm bảo `.gitignore` chặn tuyệt đối: **`*.sqlite`, `*.sqlite3`, `*.db`, `data/`, `reference/`, `practice_set/`, `output/`, `*.zip`, `*.xlsx`, `.env`, `.env.*`**.

