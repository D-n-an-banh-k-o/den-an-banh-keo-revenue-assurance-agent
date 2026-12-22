# AI Merchant Revenue Assurance Agent (`den-an-banh-keo-revenue-assurance-agent`)

> **Hack4Biz Mùa 1 — Vòng 2 — Topic 2 (VPBank): AI Merchant Revenue Assurance Agent**  
> **Đội thi:** Đến Ăn Bánh Kẹo  
> **Mốc Code Freeze (22:00 – 21/12/2026):** Git Tag `v1.0-code-freeze` *(xem Mục 9 để đối chiếu SHA-1)*  
> **Kiến trúc:** Hub-and-Spoke Monorepo — **React 19 + Vite + Tailwind (`:5173`)** → **Spring Boot 3.4.1 / Java 21 + Dual-SQLite `mode=ro` (`:8080`)** → **FastAPI / Python 3.12 + Gemini `FAST`/`PRO` (`:8001`)**

---

## 1. Tổng quan & Kiến trúc 2 Tầng (Zero-Arithmetic LLM)

Hệ thống giải quyết bài toán đối soát doanh thu đa kênh (POS, Web, COD, Sàn TMĐT, QR/Chuyển khoản) cho doanh nghiệp SME & Hộ kinh doanh Việt Nam theo nguyên tắc **Zero-Arithmetic LLM** và **Zero-PII**:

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

- **Tầng 1 — Deterministic Core (`backend/`, `:8080`):** Khóa cứng 100% phép tính tiền (`(amt * bps + 5000) // 10000`), VAT, ngày quyết toán `T+N` + 1 ngày làm việc ân hạn, phân loại đủ **22/22 mã lỗi** (gồm cảnh báo thiếu quỹ tiền mặt `CASH_DRAWER_SHORT`) trên `2.400` đơn / `40` merchants, tách **`220` đơn `IN_TRANSIT`** và **`284` dòng `non-sales`**.
- **Tầng 2 — Controlled Probabilistic AI (`ai/`, `:8001`):** Chỉ nhận JSON đã chốt số & đã mask PII qua `mask_pii()` + `assert_zero_pii()` (fail-closed). **Frontend tuyệt đối không gọi thẳng `:8001` hay Gemini API** mà luôn đi qua `AiProxyController` của Spring Boot `:8080`.

---

## 2. Cấu trúc Monorepo & Tech Stack

| Thư mục | Vai trò | Công nghệ chính |
|---|---|---|
| `backend/` | Deterministic Engine, KPI/Evidence API, 5 Chốt chặn Bảo mật (theo Mục 6.4 đặc tả đề bài Case Study Topic 2 — gọi tắt `§6.4`) & AI Proxy (`:8080`) | Java 21, Spring Boot 3.4.1, Spring JDBC, Dual-SQLite (`mode=ro` + `app_state.sqlite`), OpenAPI/Swagger |
| `ai/` | AI Nhánh 1 (Explain & 1-click Draft) & Nhánh 2 (Channel Advisory, VPBank Alternative theo Mục 6.3 đặc tả đề bài — gọi tắt `§6.3`, 5+1 Guardrails) (`:8001`) | Python 3.12, FastAPI, `google-genai` 3.9.0, Pydantic v2 |
| `frontend/` | Giao diện 4 màn hình MVP (3 Giỏ Hành động, Chi tiết đơn, Audit Trail, Tư vấn kênh & Consent) (`:5173`) | React 19, TypeScript `strict`, Vite 6, Tailwind CSS v4 |
| `docs/` | Tài liệu kiến trúc hệ thống (`docs/SDA.md`) | Markdown |

---

## 3. Yêu cầu môi trường & Cấu hình `.env`

- **Java:** JDK 21 (dùng sẵn Maven Wrapper `backend/mvnw` / `backend/mvnw.cmd`, không cần cài Maven).
- **Python:** Python 3.11+ (`venv` + `pip install -r ai/requirements.txt`).
- **Node.js:** Node 20+ & `npm`.
- **Dữ liệu nguồn BTC:** File `revenue_assurance.sqlite` và `practice_t2_payouts.csv` (tuyệt đối không commit lên GitHub; đã bị `.gitignore` chặn).

### Thiết lập biến môi trường
```bash
git clone https://github.com/D-n-an-banh-k-o/den-an-banh-keo-revenue-assurance-agent.git
cd den-an-banh-keo-revenue-assurance-agent
cp .env.example .env
```
**Cơ chế đọc biến môi trường theo từng tầng:**
- **Backend (`backend/`):** Đọc `SOURCE_DB_PATH`, `APP_STATE_DB_PATH`, `PRACTICE_SET_PATH`, `APP_AI_BASE_URL` (mặc định `http://127.0.0.1:8001`) từ shell environment hoặc `.env` gốc.
- **AI Service (`ai/`):** Tự động nạp `GEMINI_API_KEY` và `SOURCE_DB_PATH` từ `ai/.env` (hoặc `.env` gốc / shell env). *(Nếu bỏ trống `GEMINI_API_KEY` hoặc API quá tải, AI Service tự chuyển mượt sang `deterministic-fallback` 0% PII để không bao giờ treo Demo.)*
- **Frontend (`frontend/`):** Đọc `VITE_API_BASE_URL` (mặc định `http://localhost:8080`) và `VITE_USE_MOCK` (mặc định `false` — chạy Live API) từ `frontend/.env` hoặc shell env.

---

## 4. Khởi chạy Full-Stack Local (3 Terminal)

Mở 3 cửa sổ Terminal và chạy theo thứ tự sau:

### Terminal 1 — FastAPI AI Service (`:8001`)
```bash
# macOS / Linux
cd ai
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
uvicorn app.main:app --host 127.0.0.1 --port 8001
```
```powershell
# Windows PowerShell
cd ai
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
uvicorn app.main:app --host 127.0.0.1 --port 8001
```

### Terminal 2 — Spring Boot Backend (`:8080`)
```bash
# macOS / Linux
cd backend
SOURCE_DB_PATH="/path/to/revenue_assurance.sqlite" APP_AI_BASE_URL="http://127.0.0.1:8001" ./mvnw spring-boot:run
```
```powershell
# Windows PowerShell
cd backend
$env:SOURCE_DB_PATH = "C:\path\to\revenue_assurance.sqlite"
$env:APP_AI_BASE_URL = "http://127.0.0.1:8001"
.\mvnw.cmd spring-boot:run
```
- **Health Check:** `http://localhost:8080/api/health`
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **OpenAPI 3.0 Specification (YAML):** `http://localhost:8080/v3/api-docs.yaml`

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
| `POST` | `/api/merchants/{id}/orders/{orderId}/approve`<br>`/api/merchants/{id}/approvals/{requestId}/approve` & `/reject` | Duyệt / từ chối mô phỏng `PROPOSED` → `PENDING_SECOND_APPROVAL` → `APPROVED_SIMULATED` / `REJECTED` | **Maker-Checker 1–2 cấp (`409 Conflict` nếu thiếu/trùng người duyệt 2, đơn `IN_TRANSIT` hoặc đã chốt terminal)** |
| `GET` | `/api/merchants/{id}/audit-logs` | Nhật ký kiểm toán chỉ đọc | **Immutable `INSERT-only` (`app_state.sqlite` trigger chặn `UPDATE`/`DELETE`)** |
| `GET` / `POST` | `/api/merchants/{id}/channel-recommendation` | Proxy sang AI Nhánh 2 (`PRO`): Tư vấn kênh + 3 Payment Rails + **VPBank Alternative §6.3** | **5+1 Guardrails** (`PROPOSE_ONLY`, `PROMPT_INJECTION`, `TENANT_ISOLATION 403`, `MISSING_DATA`, `IN_TRANSIT`) |
| `GET` / `POST` | `/api/merchants/{id}/consent` | Xem / cấp / rút lại Consent Checkpoint (mặc định `NOT_GRANTED`, cấm tick sẵn theo Luật 91/2025 & NĐ 356/2025) | **Consent Checkpoint** |
| `GET` | `/api/merchants/{id}/verified-revenue` | Xuất *Verified Revenue* đã tách sạch dòng `non-sales` / góp vốn | **Chặn `403 CONSENT_REQUIRED_403` nếu chưa cấp Consent** |

- **Zero-PII tuyệt đối:** Toàn bộ API, UI, AI prompt và Audit Log chỉ sử dụng đúng 4 token chuẩn: `[BUYER_NAME_MASKED]`, `[PHONE_MASKED]`, `[ADDRESS_MASKED]`, `[ACCOUNT_MASKED]`.

---

## 6. Kiểm thử chi tiết — Bản ghi gốc → Phương pháp → Phát hiện → Hành động & Lý do

### 6.1. 50/50 Practice Set, Full Engine (`2.400` đơn / `40` merchants) & E2E
- **Phương pháp:** Chạy tự động `PracticeSetVerificationTest` (50/50 đơn khớp từng đồng VND và ngày `T+N`), `FullReconciliationEngineTest` (`2.400` đơn, đủ `22/22` mã lỗi gồm **`CASH_DRAWER_SHORT` — `15/202` ngày thiếu quỹ, `-1.022.000đ`**, tách `220` đơn `IN_TRANSIT` & `284` dòng `non-sales`), `KpiAndEvidenceApiTest` (40/40 merchants `< 50 ms`/merchant) và `SecurityGuardTest` (4/4 ca bảo mật §6.4).
- **Kết quả:** **20/20 JUnit 5 tests PASS** (0 dòng hardcode) • **27/27 AI `pytest` PASS** • **25/25 E2E TC PASS • 0 Bug P0/P1 • 0% PII**.

### 6.2. 4 Đơn hàng Demo (`MCH-011` → `MCH-018` → `MCH-002`)

| Đơn hàng & Merchant | Bản ghi gốc (`evidence_records`, 0% PII) | Phương pháp & Phát hiện | Hành động đề xuất & Lý do |
|---|---|---|---|
| `ORD-00373` (`MCH-011` SME) | `CTR-0121`, `PAY-000368`, `PAY-000369`, `STL-00203`, `BNK-000512`, `JNL-00373` | **P1 Customer-Money-First (`DUPLICATE_CAPTURE` VNPAY):** Thực thu `1.845.614đ` vs net kỳ vọng `922.807đ` (2 giao dịch thành công trên 1 đơn) → Giỏ Đỏ `openExposureVnd = -922.807đ` net (giao dịch gốc `931.000đ` gross = `922.807đ` net + `8.193đ` phí). | **Duyệt 2 cấp Maker-Checker** (`changesBooks=true`): Ghi tạm giữ **Nợ `112` / Có `3388`** (`922.807đ`) và trình duyệt hoàn trả khách `931.000đ` gross trong 24h (Propose-Only). |
| `ORD-00047` (`MCH-018` SME) | `CTR-0211`, `PAY-000045`, `SHP-000003`, `JNL-00047` | **P2 Thất thoát/Quá hạn (`COD_NOT_REMITTED` J&T):** Đơn ngày lễ `02/09/2026` → ngày gốc `03/09/2026` + 7 ngày làm việc (`CTR-0211`) = expected payout `14/09/2026`, + 1 ngày ân hạn = hạn chót `15/09/2026` → quá hạn **`78` ngày** tại `02/12/2026` → Giỏ Vàng `+418.460đ` (net sau phí `17.540đ`, không đòi gross `436.000đ`). | **Duyệt 1 cấp:** Theo dõi `TK 131` mở `418.460đ`, xuất hồ sơ nhắc đối tác J&T thanh toán theo `CTR-0211` (nâng lên **2 cấp** nếu ghi nhận điều chỉnh chuyển phải thu khác **Nợ `138` / Có `131`**). |
| `ORD-02186` (`MCH-018` SME) | `CTR-0210`, `PAY-002183`, `SHP-000136`, `JNL-02186` | **P4 Chống báo động giả (`IN_TRANSIT`):** Đơn Thứ 7 `21/11/2026` sau `17:00` → ngày gốc Thứ 2 `23/11/2026` + 7 ngày làm việc = `02/12/2026` + 1 ngày ân hạn = `03/12/2026` → tại mốc `02/12/2026` còn trong hạn quyết toán, `openExposureVnd = 0đ`, `isException = false`. | **0 cấp duyệt (Khóa hành động):** Khóa nút tạo ticket/khiếu nại (API trả `409 Conflict` nếu cố duyệt); chỉ theo dõi đến hết ngày `03/12/2026`. |
| `ORD-01386` (`MCH-002` HKD) | `CTR-0013` → `CTR-0014`, `PAY-001387`, `STL-01030`, `BNK-000078`, `JNL-01386`, `TKT-000049` | **P3 Lỗi sổ sách (`STALE_FEE_SCHEDULE` MoMo):** MoMo đổi biểu phí từ `CTR-0013` (`110 bps`) → `CTR-0014` (`150 bps` từ `15/10/2026`), đã chuyển đủ tiền → `openExposureVnd = 0đ`, `isException = true`, chênh phí `552đ`. | **Duyệt 2 cấp** (`changesBooks=true`): Chế độ `Chủ shop` (mặc định cho HKD theo **TT 152/2025/TT-BTC**, thay thế TT 88/2021/TT-BTC từ 01/01/2026, ẩn mã TK) trấn an *"không bị mất tiền (0đ), không cần khiếu nại MoMo"*; chế độ `Kế toán` minh họa bút toán chuẩn doanh nghiệp (SME) **Nợ `642` / Có `131`** (`552đ`). |

### 6.3. 3 Merchant Views & VPBank Alternative §6.3
*(Nguồn biểu phí VPBank: Biểu phí dịch vụ Merchant công khai VPBank hiệu lực `01/08/2026`, **chưa VAT** — `[Vietnam Market Evidence — S14]`. Lưu ý ưu đãi QR `0%/0,3%` đã hết hạn `26/11/2026`, nên kịch bản `MDR QR ≈ 0 / Zero Fee SME 2026` mang nhãn `[Assumption]`.)*

- **`MCH-011` (*Denim Dust Studio* — SME • Vietcombank):** Tách bạch `customerMoneyExposureVnd = -1.720.047đ` (Giỏ Đỏ P1) & `merchantReceivableExposureVnd = +1.838.585đ` (Giỏ Vàng); phân tích **3 kênh bán (`WEB`/`TIKTOK`/`SHOPEE`) & 3 Payment Rails (Thẻ/POS/EcomPay, COD/Sàn TMĐT, QR/Chuyển khoản)**; đề xuất gom dòng tiền về **VPBank NEOBiz** kết hợp `MerchantQR` (`0,3%` chưa VAT) + `EcomPay` (cổng nội địa `0đ/tháng + 1.500đ/GD + MDR thẻ ghi nợ nội địa 0,7%` chưa VAT; ngưỡng hiệu quả kinh tế: chỉ đề xuất mở cổng quốc tế `700.000đ/MID/tháng` chưa VAT khi doanh số thẻ quốc tế đủ bù phí cố định).
- **`MCH-018` (*Organic Góc Bếp* — SME • TPBank):** WEB lỗi `25,0%`, POS lỗi `0,0%`, `settledMatchRate = 84,91%`; tách **dòng tiền ngoài bán hàng (`89,93%` non-sales, gồm `80.000.000đ` góp vốn, `amlSignalCount = 1`)** khỏi **Verified Revenue (`8.993.640đ`)** và gắn cờ xác minh nguồn cho bộ phận tuân thủ (không tự kết luận rửa tiền); gợi ý chuẩn hóa về **VPBank NEOBiz** (`EcomPay` nội địa + `MerchantQR`).
- **`MCH-002` (*Bún Bò Cô Ba* — Hộ KD • Techcombank):** Chỉ gợi ý `VPBank MerchantQR` & `SoftPOS (NEO Accept)` (`50.000đ/tháng` chưa VAT) trên **VPBank NEO**; khóa cứng `SmartPOS=False` (POS `5,36tr < 60tr/tháng`, thuê `200.000đ/tháng` chưa VAT là phi kinh tế) & `EcomPay=False` (HKD không có website).

### 6.4. Kiểm chứng 5 Chốt chặn §6.4 & 5+1 AI Guardrails
- **Backend (`SecurityGuardTest` 4/4 PASS):** Chặn `403 TENANT_ISOLATION_403` (kể cả path-bypass & AI Proxy Guardrail #3), chặn `409 Conflict` Maker-Checker 1–2 cấp & khóa terminal (`IN_TRANSIT` / `APPROVED_SIMULATED`), `audit_logs` `INSERT-only` có trigger chặn `UPDATE`/`DELETE`, Consent `403 CONSENT_REQUIRED_403 ↔ 200 OK` (mặc định `NOT_GRANTED`), và Propose-Only.
- **AI Service (`27/27 pytest` PASS):** Pass đủ 5+1 ca biên Guardrails (`PROPOSE_ONLY`, `PROMPT_INJECTION`, `TENANT_ISOLATION` + chống vượt lớp kiểm tra header/path **Anti-Bypass `403`**, `MISSING_DATA_NO_HALLUCINATION`, `IN_TRANSIT_NO_DISPUTE`) có chuẩn hóa Unicode NFD chống bypass không dấu và **0% PII**.

---

## 7. Chạy Kiểm thử tự động (Automated Verification)

### 7.1. Backend Spring Boot (`20/20` JUnit 5 tests — gồm `50/50` Practice Set)
```bash
# macOS / Linux
cd backend
SOURCE_DB_PATH="/path/to/revenue_assurance.sqlite" \
PRACTICE_SET_PATH="/path/to/practice_t2_payouts.csv" \
./mvnw test -Dapp.practice-set-path="/path/to/practice_t2_payouts.csv"
```
```powershell
# Windows PowerShell
cd backend
$env:SOURCE_DB_PATH = "C:\path\to\revenue_assurance.sqlite"
$env:PRACTICE_SET_PATH = "C:\path\to\practice_t2_payouts.csv"
.\mvnw.cmd test "-Dapp.practice-set-path=C:\path\to\practice_t2_payouts.csv"
```

### 7.2. AI Service FastAPI (`27/27` pytest)
```bash
# macOS / Linux
cd ai
source .venv/bin/activate
SOURCE_DB_PATH="/path/to/revenue_assurance.sqlite" pytest -v
```
```powershell
# Windows PowerShell
cd ai
.\.venv\Scripts\Activate.ps1
$env:SOURCE_DB_PATH = "C:\path\to\revenue_assurance.sqlite"
pytest -v
```

### 7.3. Frontend React / TypeScript (Strict TypeCheck & Production Build)
```bash
cd frontend
npx tsc --noEmit && npm run build
```

---

## 8. Phạm vi MVP, Phần giả lập & Giả định (Scope, Mocked & Assumptions)

- **Core (Xây dựng thật 100% End-to-End):** Deterministic Engine (`2.400` đơn, `22/22` mã lỗi gồm cảnh báo cơ bản `CASH_DRAWER_SHORT` `15/202` ngày = `-1.022.000đ`, `40` merchants), 5 Chốt chặn §6.4 (`403`, `409`, `INSERT-only` audit, Consent, Propose-Only & Zero-PII), AI Tầng 2 (Nhánh 1 & Nhánh 2 + 5+1 Guardrails), Web UI 4 màn hình nối API thật.
- **Mocked (Giả lập có kiểm soát):**
  - Đọc snapshot `revenue_assurance.sqlite` (`as_of 02/12/2026`, `mode=ro`), không gọi live API ngân hàng/PSP/sàn.
  - Hành động hoàn tiền / gửi khiếu nại / ghi sổ dừng ở trạng thái `PROPOSED` → `APPROVED_SIMULATED` (tuân thủ Propose-Only §6.4).
- **Nhãn bằng chứng & Giả định (`Assumptions`):**
  - **`[Synthetic Sandbox Evidence]`:** Toàn bộ số liệu từ `revenue_assurance.sqlite` (`2.400` đơn, `40` merchants, tỷ lệ lỗi WEB `25%`, `89,93%` non-sales, POS `5,36tr`, v.v.) mang nhãn `[Synthetic Sandbox Evidence]` — chỉ dùng minh họa kỹ thuật, tuyệt đối không suy rộng thành số liệu thị trường Việt Nam hay đầu vào P&L/NPV VPBank.
  - **`[Vietnam Market Evidence — S14]` vs `[Assumption]`:** Biểu phí công khai VPBank hiệu lực `01/08/2026` (**chưa VAT**) mang nhãn `[Vietnam Market Evidence — S14]`. Mọi SLA `T+N`, định dạng file/API đối soát và phạm vi `Zero Fee` SME 2026 *(ưu đãi QR `0%/0,3%` đã hết hạn `26/11/2026`, nên `MDR QR ≈ 0` mang nhãn giả định)* đều gắn nhãn **`[Assumption]`**; tuyệt đối không lấy phí sandbox gán cho VPBank.
- **Excluded / Roadmap (Sau MVP):** Tự động thực thi hoàn tiền/ghi sổ ERP thật; tự động hóa sâu kênh Tiền mặt (tích hợp két POS/camera/nộp quỹ); chấm điểm & phê duyệt hạn mức tín dụng tự động sau Consent.

---

## 9. Xác minh Bản chốt Code Freeze (Commit Verification)

Để tránh lỗi tự tham chiếu SHA-1 trong Git, bản chốt Code Freeze của mã nguồn trên nhánh `main` được khóa bằng **Git Tag cố định `v1.0-code-freeze`**. Ban Giám khảo có thể đối chiếu chính xác Commit Hash trùng khớp giữa mã nguồn GitHub, Video Demo và gói nộp bài bằng 2 lệnh sau:

```bash
git fetch --tags
git rev-list -n 1 v1.0-code-freeze
# hoặc: git rev-parse v1.0-code-freeze^{commit}
```

---

## 10. Tài liệu Kiến trúc
- Đặc tả Kiến trúc Hệ thống (System Design Architecture): [`docs/SDA.md`](docs/SDA.md)
