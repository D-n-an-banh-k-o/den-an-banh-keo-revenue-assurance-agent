# AI Merchant Revenue Assurance Agent

> **Hack4Biz Season 1 · Round 2 · Topic 2 (VPBank)** — Đội **Đến Ăn Bánh Kẹo** · 🌐 **Tiếng Việt** | [English](README.en.md)
>
> ![Java 21](https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white)
> ![Spring Boot 3.4](https://img.shields.io/badge/Spring%20Boot-3.4.1-6DB33F?logo=springboot&logoColor=white)
> ![Python 3.12](https://img.shields.io/badge/Python-3.12-3776AB?logo=python&logoColor=white)
> ![FastAPI](https://img.shields.io/badge/FastAPI-AI%20Service-009688?logo=fastapi&logoColor=white)
> ![React 19](https://img.shields.io/badge/React-19%20%2B%20TypeScript-61DAFB?logo=react&logoColor=black)
> ![Zero-PII](https://img.shields.io/badge/Security-Zero--PII%20%7C%20Propose--Only-008656)
> ![Code Freeze](https://img.shields.io/badge/v1.0--code--freeze-c342c92-0f172a)

Hệ thống đối soát doanh thu đa kênh (POS, Web, COD, Sàn TMĐT, QR/Chuyển khoản) cho doanh nghiệp SME và Hộ kinh doanh Việt Nam, thiết kế theo kiến trúc **Zero-Arithmetic LLM**: lõi **Spring Boot** xử lý 100% phép tính tiền, lịch quyết toán và chốt chặn bảo mật; tầng **FastAPI + Gemini** chỉ nhận JSON đã chốt số và ẩn danh PII để diễn giải theo vai người dùng, soạn bản nháp xử lý và tư vấn chuyển đổi kênh thanh toán VPBank.

---

## Kiến trúc & Cấu trúc Dự án

```mermaid
flowchart LR
    UI["Frontend · React 19 (:5173)\n4 màn hình MVP · Kế toán / Chủ shop"]
    BE["Tầng 1 · Spring Boot 3.4 (:8080)\nEngine 22 mã lỗi · Tenant 403 · Maker-Checker 409\nAudit INSERT-only · Consent · PiiMasker"]
    DBRO[("revenue_assurance.sqlite\nRead-Only (mode=ro)")]
    DBAPP[("app_state.sqlite\napprovals · audit_logs · consents")]
    AI["Tầng 2 · FastAPI + Gemini (127.0.0.1:8001)\nBranch 1 FAST · Branch 2 PRO (§6.3)\n5+1 Guardrails · LRU Cache · store=False"]

    UI -->|"HTTP + X-Active-Merchant-Id"| BE
    BE -->|"SELECT only"| DBRO
    BE -->|"State & Audit"| DBAPP
    BE -->|"Masked JSON (0% PII)"| AI
```

```text
den-an-banh-keo-revenue-assurance-agent/
├── backend/       # Java 21, Spring Boot 3.4.1 — Deterministic Engine, 19 REST APIs, 5 Security Controls (:8080)
├── ai/            # Python 3.12, FastAPI, google-genai — AI Branch 1/2, PII Guard & 5+1 Guardrails (:8001)
├── frontend/      # React 19, TypeScript strict, Vite 6, Tailwind v4 — 4 MVP Screens (:5173)
├── docs/          # System Design Architecture (docs/SDA.md) & ADRs (docs/adr/)
└── .env.example   # Mẫu biến môi trường (không commit .env, API key hay dataset SQLite)
```

---

## Khởi chạy Nhanh (Local Setup)

### Yêu cầu môi trường
- **Java 21+** *(dùng sẵn Maven Wrapper `mvnw` / `mvnw.cmd`)*
- **Python 3.11+** và **Node.js 20+**
- Bộ dữ liệu sandbox BTC (`revenue_assurance.sqlite` và `practice_t2_payouts.csv`, đặt ngoài repo)

### 1. Clone & cấu hình biến môi trường
```bash
git clone https://github.com/D-n-an-banh-k-o/den-an-banh-keo-revenue-assurance-agent.git
cd den-an-banh-keo-revenue-assurance-agent
cp .env.example .env
```

> Khai báo `SOURCE_DB_PATH` (đường dẫn tới `revenue_assurance.sqlite`), `PRACTICE_SET_PATH` (tới `practice_t2_payouts.csv`) và `GEMINI_API_KEY` trong `.env` hoặc biến môi trường shell. Nếu bỏ trống `GEMINI_API_KEY`, tầng AI tự chuyển về mẫu dự phòng có sẵn (0% PII) để ứng dụng không bị gián đoạn.

### 2. Chạy 3 tầng trên 3 cửa sổ Terminal

**Terminal 1 — AI Service (`127.0.0.1:8001`)**
```bash
cd ai
python -m venv .venv
# Linux/macOS: source .venv/bin/activate | Windows: .\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
uvicorn app.main:app --host 127.0.0.1 --port 8001
```

**Terminal 2 — Backend Engine & API (`:8080`)**
```bash
cd backend
# Linux/macOS:
SOURCE_DB_PATH="/path/to/revenue_assurance.sqlite" APP_AI_BASE_URL="http://127.0.0.1:8001" ./mvnw spring-boot:run
# Windows PowerShell:
# $env:SOURCE_DB_PATH="C:\path\to\revenue_assurance.sqlite"; $env:APP_AI_BASE_URL="http://127.0.0.1:8001"; .\mvnw.cmd spring-boot:run
```

**Terminal 3 — Frontend Web UI (`:5173`)**
```bash
cd frontend
npm ci
npm run dev
```

- **Web App:** `http://localhost:5173` *(mặc định nối Live API `:8080`; chỉ bật dữ liệu mẫu khi đặt `VITE_USE_MOCK=true`)*
- **Health Check:** `http://localhost:8080/api/health`
- **Swagger UI / OpenAPI:** `http://localhost:8080/swagger-ui.html` · `/v3/api-docs.yaml`

---

## 5 Chốt chặn Bảo mật (§6.4) & API Chính

Hệ thống cung cấp **19 endpoints** (17 endpoint phía Spring Boot `:8080` và 2 endpoint nội bộ phía FastAPI `127.0.0.1:8001`). Toàn bộ route dưới `/api/merchants/{id}/**` bắt buộc gửi header `X-Active-Merchant-Id` khớp `{id}` (lệch trả `403 TENANT_ISOLATION_403`).

| # | Chốt chặn §6.4 | Cơ chế thực thi trong mã nguồn | Endpoint chính |
|---|---|---|---|
| **1** | **Propose-Only** | AI chỉ trả bản nháp ở trạng thái `PROPOSED` / `NO_ACTION`; không có API tự hoàn tiền, ghi sổ hay gửi khiếu nại | `POST /api/merchants/{id}/orders/{orderId}/explain` |
| **2** | **Maker-Checker 1–2 cấp** | Đơn `> 1.000.000đ` hoặc có sửa sổ bắt buộc 2 người duyệt khác tên (chuẩn hóa Unicode NFC); trùng tên, thiếu cấp 2 hoặc đơn `IN_TRANSIT` trả `HTTP 409 Conflict` | `POST /api/merchants/{id}/orders/{orderId}/approve`<br>`POST /api/merchants/{id}/approvals/{reqId}/approve\|reject` |
| **3** | **Immutable Audit Trail** | Bảng `audit_logs` chỉ cho phép `INSERT` (SQLite trigger chặn `UPDATE`/`DELETE`), gắn mã chứng từ gốc `evidence_records[]` | `GET /api/merchants/{id}/audit-logs` |
| **4** | **Consent Checkpoint** | Mặc định `NOT_GRANTED` (cấm tick sẵn theo Luật BVDLCN 91/2025 & NĐ 356/2025); chặn `403 CONSENT_REQUIRED_403` trước khi mở khóa `Verified Revenue` | `GET\|POST /api/merchants/{id}/consent`<br>`GET /api/merchants/{id}/verified-revenue` |
| **5** | **Tenant Isolation & Zero-PII** | `TenantFilter` chặn truy vấn chéo & chuẩn hóa đường dẫn (`403`); `PiiMasker` + `assert_zero_pii()` che 4 token chuẩn (`[BUYER_NAME_MASKED]`, `[PHONE_MASKED]`, `[ADDRESS_MASKED]`, `[ACCOUNT_MASKED]`), `store=False` | Toàn bộ `/api/merchants/{id}/**` & `/internal/**` |

---

## Kiểm thử & Xác minh (Testing)

### Chạy bộ kiểm thử tự động

```bash
# 1. Backend — 23/23 JUnit 5 PASS (gồm 50/50 Practice Set & 7/7 SecurityGuardTest)
cd backend
./mvnw test -Dapp.practice-set-path="/path/to/practice_t2_payouts.csv"

# 2. AI Service — 30/30 pytest PASS (PII Guard, Zero-Arithmetic, 5+1 Guardrails, S14 Grounding)
cd ai
SOURCE_DB_PATH="/path/to/revenue_assurance.sqlite" pytest -v

# 3. Frontend — TypeScript strict check & Vite production build PASS
cd frontend
npx tsc --noEmit && npm run build
```

- **Toàn tập sandbox (`2.400` đơn / `40` merchants):** Chạy trong `< 1 giây`, phân loại đủ **22/22 `root_cause_code`** (`367` ngoại lệ, `220` đơn `IN_TRANSIT`, `1.813` khớp hoàn toàn), tách `284` dòng sao kê phi doanh thu và cảnh báo `15/202` ngày thiếu quỹ tiền mặt (`CASH_DRAWER_SHORT = -1.022.000đ`), không hardcode theo `order_id` hay mô tả.

### Đối chiếu 4 Tình huống Demo (Case Study §7)

| Tình huống & Đơn | Chứng từ gốc (0% PII) | Phát hiện của Engine (Phụ lục A) | Hành động đề xuất & Lý do |
|---|---|---|---|
| **Customer Money (P1)**<br>`ORD-00373` · `MCH-011` | `CTR-0121`, `PAY-000368/369`, `STL-00203`, `BNK-000512`, `JNL-00373` | `DUPLICATE_CAPTURE` (VNPAY): Thực nhận `1.845.614đ` vs kỳ vọng `922.807đ` → Giỏ Đỏ `-922.807đ` net (đơn `931.000đ` gross, phí `8.193đ`). | **Ưu tiên số 1, duyệt 2 cấp:** Tạm giữ `Nợ 112 / Có 3388` (`922.807đ`) và trình duyệt hoàn trả đủ `931.000đ` gross cho khách trong 24h (Propose-Only). |
| **Money at Risk (P2)**<br>`ORD-00047` · `MCH-018` | `CTR-0211`, `PAY-000045`, `SHP-000003`, `JNL-00047` | `COD_NOT_REMITTED` (J&T): Đơn ngày lễ `02/09/2026` → tính gốc `03/09` + 7 ngày LV = `14/09`, + 1 ngày ân hạn = `15/09` → quá hạn `78` ngày → Giỏ Vàng `+418.460đ` (net sau phí `17.540đ`). | **Duyệt 1 cấp:** Xuất hồ sơ nhắc đối tác J&T thanh toán đúng số thực nhận `418.460đ` theo `CTR-0211` (nâng 2 cấp nếu phát sinh bút toán điều chỉnh sổ). |
| **No Loss, No Chase (P4)**<br>`ORD-02186` · `MCH-018` | `CTR-0210`, `PAY-002183`, `SHP-000136`, `JNL-02186` | `IN_TRANSIT` (GHTK): Đặt Thứ 7 sau `17:00` → gốc Thứ 2 `23/11` + 7 ngày LV = `02/12`, + 1 ngày ân hạn = `03/12` → còn trong hạn tại mốc `02/12/2026`, `exposure = 0đ`. | **0 cấp duyệt (Khóa hành động):** Khóa nút tạo khiếu nại (`409 IN_TRANSIT_LOCKED_409`), chỉ theo dõi đến hết `03/12/2026` để chống báo động giả. |
| **Book vs Payout (P3 · HKD)**<br>`ORD-01386` · `MCH-002` | `CTR-0013` → `CTR-0014`, `PAY-001387`, `STL-01030`, `BNK-000078`, `JNL-01386`, `TKT-000049` | `STALE_FEE_SCHEDULE` (MoMo): Đổi phí từ `110 bps` lên `150 bps` từ `15/10/2026`, tiền đã về đủ (`exposure = 0đ`), sổ cũ lệch `552đ`. | **Duyệt 2 cấp (`affectsBooks=true`):** Chế độ Chủ shop (ẩn 100% mã TK theo TT 152/2025/TT-BTC) trấn an không mất tiền và không khiếu nại MoMo; chế độ Kế toán đề xuất chỉnh sổ `Nợ 642 / Có 131`. |

### Merchant Views & Giải pháp VPBank Alternative (§6.3)
- **`MCH-011` (*Denim Dust Studio* · SME · Vietcombank):** Tách cứng Giỏ Đỏ `-1.720.047đ` (không cấn trừ với Giỏ Vàng `+1.838.585đ`); phân tích 3 luồng thanh toán và gợi ý gom dòng tiền về **VPBank NEOBiz** (`MerchantQR` + `EcomPay` cổng nội địa `0đ/tháng + 1.500đ/GD`).
- **`MCH-018` (*Organic Góc Bếp* · SME · TPBank):** Tách sạch `80.323.000đ` dòng tiền phi doanh thu (`89,93%` biến động sao kê, gồm `+80.000.000đ` bổ sung vốn gắn cờ kiểm tra tuân thủ theo nguyên tắc Anti-Tipping-Off) khỏi **Verified Revenue (`8.993.640đ`, khớp đã quyết toán `84,91%`)** sau Consent; gợi ý `MerchantQR` và `EcomPay` nội địa.
- **`MCH-002` (*Bún Bò Cô Ba* · Hộ KD · Techcombank):** Chế độ **Chủ shop** ẩn 100% mã tài khoản kế toán; đề xuất trung thực `MerchantQR` và `SoftPOS (NEO Accept)`, khóa không đề xuất `SmartPOS` (doanh số POS chưa đạt ngưỡng miễn phí thuê `60tr/tháng`) và `EcomPay` (không bán web).

### Edge Cases & 5+1 AI Guardrails
- **Security Controls (`SecurityGuardTest` 7/7 PASS):** Chặn `403` lệch header, path-traversal (`..`, `%2e`, `//`), endpoint dữ liệu thô (`404`); chặn `409` trùng tên Maker/Checker, thiếu cấp 2, duyệt trùng đề xuất đang mở và đơn `IN_TRANSIT`; trigger chặn `UPDATE`/`DELETE` trên `audit_logs`; khóa/mở `Verified Revenue` (`403 ↔ 200`) theo trạng thái Consent và khấu trừ nợ hoàn khách P1 vào `netVerifiedRevenueVnd`.
- **AI Guardrails (`pytest` 30/30 PASS):** Chặn `PROPOSE_ONLY`, `PROMPT_INJECTION`, `TENANT_ISOLATION` (trả `403` ở cả câu hỏi chéo lẫn lệch header), `MISSING_DATA_NO_HALLUCINATION` và `IN_TRANSIT_NO_DISPUTE` có chuẩn hóa bỏ dấu tiếng Việt (NFD).

---

## Phạm vi, Giả lập & Giả định

- **Core (Xây dựng chạy thật End-to-End):** Engine đối soát 2.400 đơn (`22/22` mã lỗi), 19 API, 5 chốt chặn §6.4, AI 2 nhánh + 5+1 Guardrails, Web UI 4 màn hình.
- **Mocked (Giả lập có kiểm soát):** Đọc snapshot `revenue_assurance.sqlite` ở chế độ chỉ đọc (`as_of 02/12/2026`); luồng duyệt dừng ở `APPROVED_SIMULATED` (không kết nối live PSP/Ngân hàng/ERP).
- **Tách bạch nhãn bằng chứng:** Số liệu từ SQLite mang nhãn `[Synthetic Sandbox Evidence]` (không suy rộng ra thị trường); biểu phí VPBank hiệu lực `01/08/2026` (chưa VAT) mang nhãn `[Vietnam Market Evidence — S14]`; mọi SLA `T+N`, API đối soát chưa công bố và phạm vi ưu đãi `Zero Fee` QR 2026 mang nhãn `[Assumption]`.
- **Giới hạn ghi nhận (Known Limitation):** Trên bản khóa mã `c342c92`, ở lượt gọi live đơn `ORD-00373`, bản nháp LLM hiển thị số net `922.807đ` thay vì số gross `931.000đ` (đã giải trình đầy đủ tại `D08 Prompt Engineering.pdf` Trang 9) — minh chứng trực tiếp cho lý do hệ thống khóa cứng `Propose-Only` và duyệt `Maker-Checker 2 cấp`.

---

## Xác minh Bản Khóa Mã (Code Freeze Verification)

Toàn bộ mã nguồn thực thi (`backend/`, `ai/`, `frontend/`) được đóng băng tại tag **`v1.0-code-freeze`** — khớp tuyệt đối với Video Demo và bộ tài liệu nộp bài:

- **Git Tag:** `v1.0-code-freeze`
- **Commit SHA-1:** `c342c92a07d0f9e1544e3fc1318cf5de45b98664` (`c342c92`)

```bash
git fetch --tags
git rev-list -n 1 v1.0-code-freeze
# Xác nhận 0 thay đổi mã nguồn sau mốc Code Freeze (chỉ cập nhật README.md trên main):
git diff v1.0-code-freeze..main -- backend/ ai/ frontend/
```

Tài liệu thiết kế kiến trúc chi tiết: [`docs/SDA.md`](docs/SDA.md).
