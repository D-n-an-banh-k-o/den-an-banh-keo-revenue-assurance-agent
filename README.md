# AI Merchant Revenue Assurance Agent (`den-an-banh-keo-revenue-assurance-agent`)

> **Hack4Biz Mùa 1 — Vòng 2 — Topic 2 (VPBank): AI Merchant Revenue Assurance Agent**  
> **Đội thi:** Đến Ăn Bánh Kẹo (PM • PO • BA • DEV 1 • DEV 2)  
> **Mốc Code Freeze (22:00 – 21/12/2026):** `Commit Hash: [TBD_AFTER_CODE_FREEZE]`  
> **Kiến trúc:** Hub-and-Spoke Monorepo — **React 19 + Vite + Tailwind (`:5173`)** → **Spring Boot 3.4.1 / Java 21 + Dual-SQLite `mode=ro` (`:8080`)** → **FastAPI / Python 3.12 + Gemini `FAST`/`PRO` (`:8001`)**

---

## 1. Tổng quan & Kiến trúc 2 Tầng (Zero-Arithmetic LLM)

Hệ thống giải quyết bài toán đối soát doanh thu đa kênh (POS, Web, COD, Sàn TMĐT, QR/CK) cho doanh nghiệp SME & Hộ kinh doanh Việt Nam theo nguyên tắc **Zero-Arithmetic LLM** và **Zero-PII**:

```mermaid
flowchart LR
    UI["Frontend React 19 (:5173)\n4 màn hình MVP • Chủ shop / Kế toán"]
    BE["Tầng 1: Spring Boot 3.4.1 (:8080)\nTenantFilter 403 • PiiMasker • Engine 22 mã lỗi\nMaker-Checker 1–2 cấp (409) • Audit INSERT-only • Consent"]
    DBRO[("revenue_assurance.sqlite\n(mode=ro — Read-Only)")]
    DBAPP[("app_state.sqlite\n(approvals, audit_logs, consents)")]
    AI["Tầng 2: FastAPI AI (:8001)\nBranch 1 FAST (gemini-3.5-flash-lite)\nBranch 2 PRO (gemini-4-hydrogen -> FAST -> Fallback)\n5+1 Guardrails • LRU Cache • store=False"]

    UI -->|"HTTP + X-Active-Merchant-Id"| BE
    BE -->|"SELECT only"| DBRO
    BE -->|"INSERT / State"| DBAPP
    BE -->|"JSON đã chốt số & 0% PII"| AI
```

- **Tầng 1 — Deterministic Core (`backend/`, `:8080`):** Khóa cứng 100% phép tính tiền (`(amt * bps + 5000) // 10000`), VAT, ngày quyết toán `T+N` + 1 ngày làm việc ân hạn, phân loại đủ **22/22 mã lỗi** trên `2.400` đơn / `40` merchants, tách **`220` đơn `IN_TRANSIT`** và **`284` dòng `non-sales`**.
- **Tầng 2 — Controlled Probabilistic AI (`ai/`, `:8001`):** Chỉ nhận JSON đã chốt số & đã mask PII qua `mask_pii()` + `assert_zero_pii()` (fail-closed). **Frontend tuyệt đối không gọi thẳng `:8001` hay Gemini API** mà luôn đi qua `AiProxyController` của Spring Boot `:8080`.

---

## 2. Cấu trúc Monorepo & Tech Stack

| Thư mục | Vai trò | Công nghệ chính |
|---|---|---|
| `backend/` | Deterministic Engine, KPI/Evidence API, 5 Security Controls §6.4 & AI Proxy (`:8080`) | Java 21, Spring Boot 3.4.1, Spring JDBC, Dual-SQLite (`mode=ro` + `app_state.sqlite`), OpenAPI/Swagger |
| `ai/` | AI Nhánh 1 (Explain & 1-click Draft) & Nhánh 2 (Channel Advisory, VPBank §6.3, 5+1 Guardrails) (`:8001`) | Python 3.12, FastAPI, `google-genai` 3.9.0, Pydantic v2 |
| `frontend/` | Giao diện 4 màn hình MVP (3 Giỏ Hành động, Chi tiết đơn, Audit Trail, Tư vấn kênh & Consent) (`:5173`) | React 19, TypeScript `strict`, Vite 6, Tailwind CSS v4 |
| `docs/` | Kiến trúc (`SDA.md`), trạng thái (`CONTEXT.md`), kế hoạch (`TASKS.md`) | Markdown / ADR |

---

## 3. Yêu cầu môi trường & Cấu hình `.env`

- **Java:** JDK 21 (dùng sẵn Maven Wrapper `backend/mvnw` / `backend/mvnw.cmd`, không cần cài Maven).
- **Python:** Python 3.11+ (`venv` + `pip install -r ai/requirements.txt`).
- **Node.js:** Node 20+ & `npm`.
- **Dữ liệu nguồn BTC:** File `revenue_assurance.sqlite` (tuyệt đối không commit lên GitHub; đã bị `.gitignore` chặn).

### Thiết lập biến môi trường
```bash
git clone https://github.com/D-n-an-banh-k-o/den-an-banh-keo-revenue-assurance-agent.git
cd den-an-banh-keo-revenue-assurance-agent
cp .env.example .env
```
Cập nhật 2 biến chính trong `.env` (hoặc đặt `GEMINI_API_KEY` trong `ai/.env`):
- `SOURCE_DB_PATH`: Đường dẫn tuyệt đối tới file `revenue_assurance.sqlite` trên máy của bạn.
- `GEMINI_API_KEY`: API key Gemini *(nếu bỏ trống hoặc API quá tải, AI Service tự chuyển mượt sang `deterministic-fallback` 0% PII để không bao giờ treo Demo)*.

---

## 4. Khởi chạy Full-Stack Local (3 lệnh)

Mở 3 cửa sổ Terminal và chạy theo thứ tự sau:

### Terminal 1 — FastAPI AI Service (`:8001`)
```bash
cd ai
python -m venv .venv
# Linux/macOS: source .venv/bin/activate  |  Windows PowerShell: .\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
uvicorn app.main:app --host 127.0.0.1 --port 8001
```

### Terminal 2 — Spring Boot Backend (`:8080`)
```bash
# macOS / Linux
cd backend
SOURCE_DB_PATH="<đường-dẫn-tới-revenue_assurance.sqlite>" ./mvnw spring-boot:run
```
```powershell
# Windows PowerShell
cd backend
$env:SOURCE_DB_PATH = "<đường-dẫn-tới-revenue_assurance.sqlite>"
.\mvnw.cmd spring-boot:run
```
- **Health Check:** `http://localhost:8080/api/health`
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **OpenAPI YAML (Deliverable D07):** `http://localhost:8080/v3/api-docs.yaml`

### Terminal 3 — React Frontend (`:5173`, mặc định nối Live API `:8080`)
```bash
cd frontend
npm ci
npm run dev
```
Mở trình duyệt tại **`http://localhost:5173`**. *(Mặc định Frontend gọi Live Spring Boot `:8080`; chỉ bật mock khi đặt `VITE_USE_MOCK=true`.)*

---

## 5. Danh sách API chính & 5 Chốt chặn Bảo mật (§6.4)

Mọi endpoint dưới `/api/merchants/{merchantId}/**` bắt buộc gửi header **`X-Active-Merchant-Id`** khớp `{merchantId}` (lệch trả **`403 TENANT_ISOLATION_403`**).

| Method | Endpoint (`:8080`) | Chức năng | Chốt chặn §6.4 |
|---|---|---|---|
| `GET` | `/api/merchants/{id}/dashboard?view_mode=accountant\|owner` | KPI tổng quan, tách `customerMoneyExposureVnd` & `merchantReceivableExposureVnd`, 3 Giỏ Hành động, tách `non-sales` | `TenantFilter (403)`, Zero-PII |
| `GET` | `/api/merchants/{id}/exceptions` | Hàng đợi ngoại lệ ưu tiên **P1 Customer Money** đầu tiên, tách `IN_TRANSIT` (`P4`) | `TenantFilter (403)`, Zero-PII |
| `GET` | `/api/merchants/{id}/orders/{orderId}` | Chi tiết đơn, 5 lớp chứng từ & `evidenceRecords` sạch PII | `TenantFilter (403)`, Zero-PII |
| `POST` | `/api/merchants/{id}/orders/{orderId}/explain?view_mode=...` | Proxy sang AI Nhánh 1 (`FAST`): Giải thích theo vai + bản nháp 1 chạm | Propose-Only, Zero-Arithmetic, Zero-PII |
| `POST` | `/api/merchants/{id}/orders/{orderId}/approve` | Duyệt mô phỏng `PROPOSED` → `APPROVED_SIMULATED` | **Maker-Checker 1–2 cấp (`409 Conflict` nếu thiếu/trùng người duyệt 2 hoặc đơn `IN_TRANSIT`)** |
| `GET` | `/api/merchants/{id}/audit-logs` | Nhật ký kiểm toán chỉ đọc | **Immutable `INSERT-only` (`app_state.sqlite` trigger chặn `UPDATE`/`DELETE`)** |
| `GET` / `POST` | `/api/merchants/{id}/channel-recommendation` | Proxy sang AI Nhánh 2 (`PRO`): Tư vấn kênh + 3 Payment Rails + **VPBank Alternative §6.3** | **5+1 Guardrails** (`PROPOSE_ONLY`, `PROMPT_INJECTION`, `TENANT_ISOLATION 403`, `MISSING_DATA`, `IN_TRANSIT`) |
| `GET` / `POST` | `/api/merchants/{id}/consent` | Xem / cấp / rút lại Consent Checkpoint (mặc định `NOT_GRANTED`, cấm tick sẵn theo Luật 91/2025 & NĐ 356/2025) | **Consent Checkpoint** |
| `GET` | `/api/merchants/{id}/verified-revenue` | Xuất *Verified Revenue* đã tách sạch dòng `non-sales` / góp vốn | **Chặn `403 CONSENT_REQUIRED_403` nếu chưa cấp Consent** |

- **Zero-PII tuyệt đối:** Toàn bộ API, UI, AI prompt và Audit Log chỉ sử dụng đúng 4 token chuẩn: `[BUYER_NAME_MASKED]`, `[PHONE_MASKED]`, `[ADDRESS_MASKED]`, `[ACCOUNT_MASKED]`.

---

## 6. Kiểm thử chi tiết — Bản ghi gốc → Phương pháp → Phát hiện → Hành động & Lý do

### 6.1. 50/50 Practice Set & Full Engine (`2.400` đơn / `40` merchants)
- **Phương pháp:** Chạy tự động `PracticeSetVerificationTest` (50/50 đơn khớp từng đồng VND và ngày `T+N`), `FullReconciliationEngineTest` (`2.400` đơn, đủ `22/22` mã lỗi, tách `220` đơn `IN_TRANSIT` & `284` dòng `non-sales`), `KpiAndEvidenceApiTest` (40/40 merchants `< 50 ms`/merchant) và `SecurityGuardTest` (4/4 ca bảo mật §6.4).
- **Kết quả:** **20/20 JUnit 5 tests PASS** (0 dòng hardcode).

### 6.2. 4 Đơn hàng Demo (`MCH-011` → `MCH-018` → `MCH-002`)

| Đơn hàng & Merchant | Bản ghi gốc (`evidence_records`, 0% PII) | Phương pháp & Phát hiện | Hành động đề xuất & Lý do |
|---|---|---|---|
| `ORD-00373` (`MCH-011` SME) | `CTR-0121`, `PAY-000368`, `PAY-000369`, `STL-00203`, `BNK-000512`, `JNL-00373` | **P1 Customer-Money-First (`DUPLICATE_CAPTURE` VNPAY):** 2 giao dịch thành công trên 1 đơn → Giỏ Đỏ `openExposureVnd = -922.807đ` net (giao dịch gốc `931.000đ` gross = `922.807đ` net + `8.193đ` phí). | **Duyệt 2 cấp Maker-Checker** (`changesBooks=true`): Ghi tạm giữ **`TK 3388`** và trình duyệt hoàn trả khách `931.000đ` gross trong 24h (Propose-Only). |
| `ORD-00047` (`MCH-018` SME) | `CTR-0211`, `PAY-000045`, `SHP-000003`, `JNL-00047` | **P2 Thất thoát/Quá hạn (`COD_NOT_REMITTED` J&T):** Giao thành công nhưng quá hạn 78 ngày kể từ `10/09/2026` (đã trừ ngày lễ `02/09/2026`) → Giỏ Vàng `+418.460đ`. | **Duyệt 1 cấp:** Xuất hồ sơ nhắc đối tác J&T thanh toán phần net `+418.460đ` theo hợp đồng `CTR-0211` (Propose-Only). |
| `ORD-02186` (`MCH-018` SME) | `CTR-0210`, `PAY-002183`, `SHP-000136`, `JNL-02186` | **P4 Chống báo động giả (`IN_TRANSIT`):** Tại mốc `02/12/2026` còn trong hạn quyết toán đến hết `03/12/2026` (+1 ngày làm việc ân hạn) → `openExposureVnd = 0đ`, `isException = false`. | **0 cấp duyệt (Khóa hành động):** Khóa nút tạo ticket/khiếu nại (API trả `409 Conflict` nếu cố duyệt); chỉ theo dõi đến hết hạn ân hạn. |
| `ORD-01386` (`MCH-002` HKD) | `CTR-0014`, `PAY-001387`, `STL-01030`, `BNK-000078`, `JNL-01386`, `TKT-000049` | **P3 Lỗi sổ sách (`STALE_FEE_SCHEDULE` MoMo):** MoMo áp biểu phí mới `150 bps` từ `15/10/2026` (sổ cũ hạch toán `110 bps`), đã chuyển đủ tiền → `openExposureVnd = 0đ`, `isException = true`, chênh phí `552đ`. | **Duyệt 2 cấp** (`changesBooks=true`): Chế độ `Chủ shop` trấn an *"không bị mất tiền (0đ), không cần khiếu nại MoMo"*; chế độ `Kế toán` lập bút toán điều chỉnh **Nợ `642` / Có `131`** (`552đ`). |

### 6.3. 3 Merchant Views & VPBank Alternative §6.3
- **`MCH-011` (*Denim Dust Studio* — SME • Vietcombank):** Tách bạch `customerMoneyExposureVnd = -1.720.047đ` (Giỏ Đỏ P1) & `merchantReceivableExposureVnd = +1.838.585đ` (Giỏ Vàng); phân tích 3 Payment Rails (`WEB`/`TIKTOK`/`SHOPEE`) & đề xuất VPBank `MerchantQR` + `EcomPay` (cổng nội địa `0đ/tháng + 1.500đ/GD`; quy tắc MS3-03A chỉ bật cổng quốc tế `700.000đ/MID/tháng` khi đủ doanh số thẻ quốc tế).
- **`MCH-018` (*Organic Góc Bếp* — SME • TPBank):** WEB lỗi `25,0%`, POS lỗi `0,0%`, `settledMatchRate = 84,91%`; tách **`80.000.000đ` góp vốn ngoài bán hàng (`89,93%` non-sales, `amlSignalCount = 1`)** khỏi **Verified Revenue (`8.993.640đ`)** và gắn cờ xác minh nguồn (không tự kết luận rửa tiền).
- **`MCH-002` (*Bún Bò Cô Ba* — Hộ KD • Techcombank):** Chỉ gợi ý `VPBank MerchantQR` & `SoftPOS (NEO Accept)` trên `VPBank NEO`; khóa cứng `SmartPOS=False` (POS `5,36tr < 60tr/tháng`) & `EcomPay=False` (HKD không có website).

### 6.4. Kiểm chứng 5 Chốt chặn §6.4 & 5+1 AI Guardrails
- **Backend (`SecurityGuardTest` 4/4 PASS):** Chặn `403 TENANT_ISOLATION_403` (kể cả path-bypass & AI Proxy Guardrail #3), chặn `409 Conflict` Maker-Checker 1–2 cấp & khóa terminal (`IN_TRANSIT` / `APPROVED_SIMULATED`), `audit_logs` `INSERT-only` có trigger chặn `UPDATE`/`DELETE`, Consent `403 CONSENT_REQUIRED_403 ↔ 200 OK` (mặc định `NOT_GRANTED`), và Propose-Only.
- **AI Service (`27/27 pytest` PASS):** Pass đủ 5+1 ca biên Guardrails (`PROPOSE_ONLY`, `PROMPT_INJECTION`, `TENANT_ISOLATION` + `3B Anti-Bypass Header 403`, `MISSING_DATA_NO_HALLUCINATION`, `IN_TRANSIT_NO_DISPUTE`) có chuẩn hóa Unicode NFD chống bypass không dấu và **0% PII**.

---

## 7. Chạy Kiểm thử tự động (Automated Verification)

```bash
# 1) Backend Spring Boot — 20/20 JUnit 5 tests (Practice Set 50/50 + Engine 2.400 đơn + SecurityGuardTest 4/4 + KPI 40 merchants)
cd backend && SOURCE_DB_PATH="<đường-dẫn-revenue_assurance.sqlite>" ./mvnw test

# 2) AI Service FastAPI — 27/27 pytest (Zero-PII + Branch 1 FAST + Branch 2 PRO + 5+1 Guardrails + Deterministic S14 Grounding)
cd ai && pytest -v

# 3) Frontend React/TypeScript — Strict TypeCheck & Production Build (0 errors)
cd frontend && npx tsc --noEmit && npm run build
```

---

## 8. Công bố minh bạch Phạm vi (Scope Freeze) & Nhãn dữ kiện

- **Core (Xây dựng thật 100% End-to-End):** Deterministic Engine (`2.400` đơn, `22/22` mã lỗi, `40` merchants), 5 Chốt chặn §6.4 (`403`, `409`, `INSERT-only` audit, Consent, Propose-Only & Zero-PII), AI Tầng 2 (Nhánh 1 & Nhánh 2 + 5+1 Guardrails), Web UI 4 màn hình nối API thật.
- **Mocked (Giả lập có kiểm soát):**
  - Đọc snapshot `revenue_assurance.sqlite` (`as_of 02/12/2026`, `mode=ro`), không gọi live API ngân hàng/PSP/sàn.
  - Hành động hoàn tiền / gửi khiếu nại / ghi sổ dừng ở trạng thái `PROPOSED` → `APPROVED_SIMULATED` (tuân thủ Propose-Only §6.4).
  - Biểu phí công khai VPBank hiệu lực `01/08/2026` gắn nhãn **`[Vietnam Market Evidence — S14]`**; mọi SLA `T+N`, định dạng file/API đối soát và phạm vi `Zero Fee` SME 2026 chưa công bố gắn nhãn **`[Assumption]`** (tuyệt đối không lấy phí sandbox gán cho VPBank).
- **Excluded / Roadmap (Sau MVP):** Tự động thực thi hoàn tiền/ghi sổ ERP thật; tự động hóa sâu kênh Tiền mặt (két POS/camera); chấm điểm & phê duyệt hạn mức tín dụng tự động sau Consent.

---

## 9. Xác minh Commit Code Freeze (Commit Verification)

- **Code Freeze Commit Hash (`main`):** `[TBD_AFTER_CODE_FREEZE]` *(sẽ dán ngay sau mốc Code Freeze `22:00 – 21/12/2026` và gửi đồng bộ cho PO quay Video Demo `MS5-04`)*.
- **Hướng dẫn Ban Giám khảo đối chiếu mã nguồn trùng khớp với Video Demo:**
```bash
git checkout main
git rev-parse HEAD
```
Đối chiếu chuỗi SHA-1 trả về trùng khớp với Commit Hash hiển thị trong Video Demo và bảng bàn giao gói nộp bài.

---

## 10. Tài liệu Kiến trúc & Quản trị
- Quy tắc làm việc AI Coding Agent: [`AGENT_RULE.md`](AGENT_RULE.md)
- Kiến trúc hệ thống: [`docs/SDA.md`](docs/SDA.md)
- Trạng thái hiện tại: [`docs/CONTEXT.md`](docs/CONTEXT.md)
- Tiến độ & kế hoạch: [`docs/TASKS.md`](docs/TASKS.md)
