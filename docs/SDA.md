# Software Design & Architecture (SDA) — AI Merchant Revenue Assurance Agent

- **Dự án:** `den-an-banh-keo-revenue-assurance-agent` (Hack4Biz Mùa 1 — Vòng 2, Topic 2)
- **Đội thi:** Đến Ăn Bánh Kẹo (Backend & Data Engine | AI & Frontend)
- **Tech Stack Final (Code Freeze):**
  - **Backend (`backend/`):** Java 21 + **Spring Boot 3.4.1** + **Spring JDBC (`JdbcClient` / `JdbcTemplate`)** + `sqlite-jdbc` + `apache-poi` + `springdoc-openapi-starter-webmvc-ui` (không dùng ORM cho DB nguồn)
  - **Frontend (`frontend/`):** **React 19** + TypeScript `strict` + Vite 6 + Tailwind CSS v4 (`:5173`)
  - **AI Layer (`ai/`):** Python 3.12 + **FastAPI** (`:8001`) + `google-genai` 3.9.0 (`FAST: gemini-3.5-flash-lite`, `PRO: gemini-4-hydrogen`, `store=False`, 5+1 Guardrails, tenant-scoped LRU cache, deterministic fallback)
  - **Dữ liệu:** Dual-SQLite (`revenue_assurance.sqlite` ở `mode=ro` + `app_state.sqlite` read-write với SQLite triggers chặn `UPDATE`/`DELETE` trên `audit_logs`)
- **Cập nhật:** `21/12/2026` (Final Code Freeze — đồng bộ 1-1 với Source Code & Deliverables D06/D07/D08)

---

## 1. Mục tiêu & Nguyên tắc Kiến trúc Cốt lõi

### 1.1. Nguyên tắc "Zero-Arithmetic LLM" (Chuẩn Banking AI)
Hệ thống tách cứng làm **2 tầng độc lập** để loại bỏ rủi ro mô hình (Model Risk) và sai số tính toán:
1. **Tầng 1 — Deterministic Engine (`backend/` — Spring Boot + SQLite `mode=ro`):**
   - Thực hiện 100% logic nối 4 khóa, ép kiểu `TEXT -> int/date`, tính phí làm tròn `(amt * bps + 5000) // 10000`, tính VAT, tra hợp đồng theo `effective_from/to`, chọn card rail, tính `expected_payout_date` (trừ T7/CN và `02/09/2026`), kiểm tra `grace_business_days = 1`, phân loại 22 `root_cause_code`, tính `open_exposure_vnd` và kiểm soát Maker-Checker / Tenant Isolation.
   - Chạy lặp lại 1.000 lần cho kết quả giống nhau 100%, có Audit Trail đầy đủ tới từng bản ghi nguồn.
2. **Tầng 2 — Controlled Probabilistic AI (`ai/` — Python FastAPI + Gemini):**
   - **Chỉ nhận đầu ra đã chốt số từ Tầng 1 sau khi đi qua `PIIMasker`**.
   - Làm 3 việc `IF/ELSE` không làm được: *(1) giải thích nguyên nhân theo đúng vai người đọc (Chủ hộ KD vs Kế toán SME)*, *(2) soạn bản nháp hồ sơ khiếu nại / hoàn tiền kèm mã chứng từ gốc*, *(3) tư vấn & mô phỏng chuyển kênh thanh toán sang hệ sinh thái VPBank (`MerchantQR`, `POS/SmartPOS`, `SoftPOS`, `EcomPay`)*.

### 1.2. Năm (05) Chốt chặn Bảo vệ Người dùng (Mục 6.4)
| # | Chốt chặn | Cơ chế thực thi trong Kiến trúc |
|---|---|---|
| 1 | **Propose-Only** | Không có API hoàn tiền, void giao dịch, ghi sổ hay gửi khiếu nại tự động. Mọi hành động dừng ở trạng thái `PROPOSED` / `APPROVED_SIMULATED`. |
| 2 | **Maker-Checker 1–2 cấp** | Mọi hành động cần **1 người duyệt đích danh**. Hành động **`> 1.000.000 VND`** hoặc **`changes_books = true`** bắt buộc **2 người duyệt đích danh khác nhau** (thiếu hoặc trùng tên trả `409 Conflict`). |
| 3 | **Immutable Audit Trail** | Bảng `audit_logs` chỉ `INSERT` (append-only), liên kết mọi finding/action tới `source_records` (`order_id`, `payment_id`, `settlement_id`, `statement_line_id`, `journal_id`) và tên người duyệt. |
| 4 | **Consent Checkpoint** | Endpoint `POST /api/merchants/{id}/consent` lưu thời điểm & người xác nhận. Khóa API/luồng xuất *Verified Revenue* cho mục đích financing nếu chưa có consent. |
| 5 | **Zero-PII & Tenant Isolation** | `PIIMasker` che `customer_name`, `payer_name`, SĐT, địa chỉ, STK, email trước khi gửi sang `ai/` và trong log/UI. Mọi query đều lọc bắt buộc theo `merchant_id`, trả `403 Forbidden` nếu truy cập chéo. |

---

## 2. Kiến trúc Hệ thống (System Context & Component Diagram)

```mermaid
flowchart LR
    User["Người dùng (Chủ shop / Kế toán / RM VPBank)"]
    FE["Frontend: React + Vite + Tailwind (:5173)"]
    BE["Backend: Java Spring Boot (:8080)"]
    AI["AI Service: Python FastAPI (:8001)"]
    LLM["Gemini API (Google AI Studio)"]
    RO_DB[("revenue_assurance.sqlite (mode=ro - 18 bảng BTC)")]
    RW_DB[("app_state.sqlite (read-write: Cases, Approvals, Audit, Consent)")]

    User <-->|"HTTPS / UI 3 Giỏ Hành động"| FE
    FE <-->|"REST JSON + Header X-Active-Merchant-Id"| BE
    BE -->|"JdbcClient (Read-Only)"| RO_DB
    BE <-->|"JdbcClient (Read-Write)"| RW_DB
    BE -->|"HTTP Contract (Payload đã mask PII)"| AI
    AI <-->|"HTTPS (Zero-PII Prompts)"| LLM
```

> **Quy tắc gọi nội bộ:** `Frontend (React)` **không bao giờ gọi trực tiếp** `AI Service` hay `Gemini API`. Toàn bộ request phải đi qua `Spring Boot` để ép kiểm tra `merchant_id`, quyền duyệt và ghi `audit_logs`.

---

## 3. Kiến trúc Dữ liệu Dual-SQLite (Vì sao không dùng ORM cho DB nguồn)

### 3.1. Dual DataSource trong Spring Boot
| DataSource | File | Chế độ | Công nghệ truy cập | Lý do thiết kế |
|---|---|---|---|---|
| `sourceDataSource` | `revenue_assurance.sqlite` | **Read-Only (`mode=ro`)** | **`JdbcClient` / `JdbcTemplate`** | 18 bảng BTC toàn cột `TEXT`, không có PK vật lý (`pk=0`), dùng `""` thay `NULL`. Spring JDBC tránh lỗi parse/schema của Hibernate và đảm bảo 0% khả năng ghi nhầm lên dữ liệu gốc. |
| `appDataSource` | `app_state.sqlite` | **Read-Write** | **`JdbcClient` / `JdbcTemplate`** | Lưu trạng thái phát sinh của MVP (`reconciliation_cases`, `approval_requests`, `audit_logs`, `merchant_consents`). Tách file riêng để `git clone` chạy ngay không cần Docker/Postgres. |

### 3.2. Thiết kế Bảng Trạng thái App (`app_state.sqlite`)
```mermaid
erDiagram
    reconciliation_cases ||--o{ approval_requests : "case_id"
    approval_requests ||--o{ audit_logs : "request_id"
    merchant_consents {
        TEXT consent_id PK
        TEXT merchant_id
        INTEGER consent_granted
        TEXT consented_by
        TEXT purpose
        TEXT consented_at
        TEXT updated_at
    }
    reconciliation_cases {
        TEXT case_id PK
        TEXT merchant_id
        TEXT entity_type
        TEXT order_id
        TEXT statement_line_id
        TEXT root_cause_code
        TEXT priority_tier
        INTEGER is_exception
        INTEGER contractual_net_vnd
        TEXT expected_payout_date
        INTEGER open_exposure_vnd
        INTEGER rail_assumed_domestic
        TEXT bucket_color
        TEXT evidence_json
        TEXT computed_at
    }
    approval_requests {
        TEXT request_id PK
        TEXT case_id
        TEXT merchant_id
        TEXT order_id
        TEXT action_type
        INTEGER amount_vnd
        INTEGER changes_books
        INTEGER requires_dual_approval
        TEXT status
        TEXT approver_1
        TEXT approver_2
        TEXT note
        TEXT draft_payload_json
        TEXT created_at
        TEXT updated_at
    }
    audit_logs {
        TEXT log_id PK
        TEXT merchant_id
        TEXT request_id
        TEXT order_id
        TEXT actor
        TEXT actor_1
        TEXT actor_2
        TEXT action
        TEXT status_after
        TEXT event_type
        TEXT source_records_json
        TEXT evidence_summary
        TEXT control_note
        TEXT detail_masked
        TEXT raw_json
        TEXT created_at
    }
```

---

## 4. Luồng xử lý chính (Sequence Diagram & State Machine)

### 4.1. Luồng Đối soát → AI Giải thích → Duyệt 2 cấp
```mermaid
sequenceDiagram
    actor U as Người dùng (Kế toán / Chủ shop)
    participant FE as React UI
    participant BE as Spring Boot (:8080)
    participant DB as SQLite (ro + app_state)
    participant AI as FastAPI AI (:8001)
    participant GEM as Gemini API

    U->>FE: Chọn merchant (vd MCH-018) & mở đơn ORD-00047
    FE->>BE: GET /api/merchants/MCH-018/orders/ORD-00047
    BE->>DB: Đọc 18 bảng (mode=ro) + case đã tính
    BE-->>FE: Trả số liệu deterministic + evidence_records + bucket (Đỏ/Vàng/Xanh)

    U->>FE: Bấm "AI Giải thích & Soạn hồ sơ đề xuất"
    FE->>BE: POST /api/merchants/MCH-018/orders/ORD-00047/explain
    BE->>BE: Chạy PIIMasker (che tên, SĐT, STK)
    BE->>AI: POST /internal/explain (chỉ số liệu đã tính + PII đã mask)
    AI->>GEM: Prompt + Guardrails (Propose-Only, store=False)
    GEM-->>AI: Giải thích theo vai + Nháp ticket/email khiếu nại
    AI-->>BE: Structured JSON (đã validate không chứa hành động tự thực thi)
    BE-->>FE: Hiển thị bản giải thích & nút "Tạo đề xuất chờ duyệt"

    U->>FE: Tạo đề xuất hành động (amount > 1.000.000 hoặc sửa sổ)
    FE->>BE: POST /api/merchants/MCH-018/approvals
    BE->>DB: Lưu approval_requests (status = PENDING_SECOND_APPROVAL) + INSERT audit_logs
    U->>FE: Duyệt cấp 2 (Approver B != Approver A, chuẩn hóa NFC)
    FE->>BE: POST /api/merchants/MCH-018/approvals/{reqId}/approve
    BE->>BE: Kiểm tra rule Maker-Checker (nếu thiếu/trùng tên -> 409 Conflict + log BLOCKED_409)
    BE->>DB: Optimistic lock (AND status = ?) -> APPROVED_SIMULATED + INSERT audit_logs
    BE-->>FE: Hoàn tất mô phỏng (Không tự chuyển tiền/sửa sổ gốc)
```

### 4.2. State Machine của Quy trình Phê duyệt (Maker-Checker)
```mermaid
stateDiagram-v2
    [*] --> PROPOSED: Agent hoặc User tạo đề xuất (whitelist PROPOSE_*)
    PROPOSED --> APPROVED_SIMULATED: Duyệt 1 cấp (khi <= 1tr VND và changes_books = false)
    PROPOSED --> PENDING_SECOND_APPROVAL: Duyệt cấp 1 (khi > 1tr VND hoặc changes_books = true)
    PENDING_SECOND_APPROVAL --> APPROVED_SIMULATED: Duyệt cấp 2 (Approver 2 != Approver 1, Unicode NFC)
    PROPOSED --> REJECTED: Từ chối (khóa terminal state)
    PENDING_SECOND_APPROVAL --> REJECTED: Từ chối (khóa terminal state)
```

---

## 5. Thiết kế Module Backend (`backend/` — Spring Boot)

### 5.1. Phân chia Package
```text
backend/src/main/java/com/dabk/revenueassurance/
├── config/
│   ├── DataSourceConfig.java        # Cấu hình 2 DataSource (sourceDb mode=ro, appStateDb rw)
│   ├── CorsConfig.java              # Cho phép Frontend :5173
│   └── TenantFilter.java            # Đối chiếu header X-Active-Merchant-Id với {merchantId} (lệch -> 403)
├── domain/
│   ├── model/                       # Java records cho 18 bảng nguồn + kết quả đối soát
│   └── enums/                       # RootCauseCode (22 mã), PriorityTier (P1-P4), ActionBucket, ApprovalStatus
├── repository/
│   ├── SourceReadRepository.java    # JdbcClient đọc 18 bảng SQLite (strip(), safeInt, safeDate)
│   ├── DiscoveryQueryRepository.java# 4 câu SQL khám nghiệm DB cho BA/PO
│   └── AppStateRepository.java      # JdbcClient đọc/ghi cases, approvals, audit_logs, merchant_consents
├── engine/
│   ├── SandboxCalendar.java         # Lịch T2-T6 trừ 2026-09-02, cutoff_hour, grace +1, COD 7 ngày
│   ├── ContractFeeCalculator.java   # (amt*bps+5000)//10000, effective_from/to, chọn CARD_DOM/CARD_INT
│   ├── KeyResolver.java             # 4 khóa nối (bank_reference, provider_txn_id, strip, provider_order_ref)
│   ├── RootCauseClassifier.java     # Phân loại 22 mã lỗi, TRANSFER_UNMATCHED, cash_drawer_daily, exposure
│   └── ReconciliationService.java   # Điều phối đối soát 2.400 đơn + dòng sao kê + phân giỏ Đỏ/Vàng/Xanh
├── security/
│   ├── PiiMasker.java               # Mask tên, SĐT, email, STK trước khi gọi AI Service / xuất log
│   └── ApprovalGuardService.java    # Cấm tạo proposal cho NONE/IN_TRANSIT; luật duyệt 1–2 cấp (>1tr VND/sửa sổ -> 409)
├── integration/
│   └── AiServiceClient.java         # RestClient gọi AI Service (có fallback deterministic nếu AI lỗi/chưa sẵn sàng)
├── export/
│   └── ExcelExtractService.java     # Xuất raw-demo-orders-extract.xlsx ra thư mục output/ (Apache POI)
└── api/
    ├── MerchantController.java      # Dashboard, 3 giỏ, đơn hàng, VPBank alternative, Consent, Verified Revenue
    ├── OrderController.java         # Chi tiết đơn + Audit trail + Explain AI
    ├── ApprovalController.java      # Tạo đề xuất, duyệt cấp 1/cấp 2, từ chối
    └── DiscoveryController.java     # Chạy/tải kết quả 4 câu SQL khám nghiệm DB

backend/src/test/java/com/dabk/revenueassurance/
├── PracticeSetVerificationTest.java # Kiểm chứng 50/50 đơn practice_t2_payouts.csv khớp 100%
└── SecurityGuardTest.java           # Kiểm thử 403 cross-tenant, 409 thiếu/trùng approver 2, consent gate
```

### 5.2. Hợp đồng API Lõi (Core REST Endpoints)
| Method | Endpoint | Chức năng | Ghi chú bảo mật / Status |
|---|---|---|---|
| `GET` | `/api/health` | Kiểm tra Spring Boot + SQLite `mode=ro` | `200 OK` |
| `GET` | `/api/merchants/{merchantId}/dashboard` | KPI Mục 6.2 (`match_rate`, `effective_fee`, `settlement_speed`, `ageing`, `non_sales_credits`), 3 Giỏ Hành động (`?view_mode=owner\|accountant`) | Kiểm tra `X-Active-Merchant-Id` (`403` nếu lệch) |
| `GET` | `/api/merchants/{merchantId}/exceptions` | Danh sách ngoại lệ đã đối soát (lọc theo giỏ, `priority_tier`, `root_cause_code`, `channel`) + tách `inTransitOrders` | Không trả PII thô |
| `GET` | `/api/merchants/{merchantId}/orders/{orderId}` | Chi tiết đơn, `contractual_net`, `expected_payout_date`, 5 lớp `evidenceLayers` & `evidenceRecords` | Minh họa `ORD-00047`, `ORD-00373`, `ORD-02186`, `ORD-01386` |
| `POST` | `/api/merchants/{merchantId}/orders/{orderId}/approve` | Duyệt mô phỏng Propose-Only trực tiếp theo đơn (1–2 cấp) | `409 Conflict` nếu `IN_TRANSIT`, trùng/thiếu approver 2, hoặc duyệt lặp |
| `POST` | `/api/merchants/{merchantId}/orders/{orderId}/explain` | Proxy sang AI Service (`:8001/internal/explain`, fallback deterministic nếu offline) | Đã qua `PiiMasker` (`0%` PII) |
| `GET` / `POST` | `/api/merchants/{merchantId}/channel-recommendation` | Đánh giá kênh hiện tại, 3 Payment Rails & đề xuất VPBank Alternative (§6.3 + 5+1 Guardrails) | Pass-through `403` Guardrail #3 |
| `POST` | `/api/merchants/{merchantId}/approvals` | Tạo đề xuất hành động (Propose-Only); chặn `NONE`/`IN_TRANSIT` | Trả `201 Created` (`409 IN_TRANSIT_LOCKED_409` nếu `IN_TRANSIT`, `400` nếu ngoài whitelist `PROPOSE_*`) |
| `POST` | `/api/merchants/{merchantId}/approvals/{requestId}/approve` | Duyệt cấp 1 hoặc cấp 2 (`{approverName}`) | `409 Conflict` nếu thiếu/trùng approver 2 hoặc đã ở terminal state |
| `POST` | `/api/merchants/{merchantId}/approvals/{requestId}/reject` | Từ chối đề xuất (`{approverName, note}`) | `409 Conflict` nếu đã ở terminal state; ghi `audit_logs` |
| `GET` / `POST` | `/api/merchants/{merchantId}/consent` | Xem / cấp / thu hồi đồng thuận của merchant (`explicitConfirmed=true`) | Lưu `merchant_consents` + ghi `audit_logs` |
| `GET` | `/api/merchants/{merchantId}/verified-revenue` | Xuất tóm tắt doanh thu xác thực dùng cho tài trợ vốn | Bắt buộc có consent (`403 CONSENT_REQUIRED_403` nếu chưa/đã rút) |
| `GET` | `/api/merchants/{merchantId}/audit-logs` | Truy vết toàn bộ lịch sử phát hiện & phê duyệt (`INSERT`-only) | Read-only (`PUT`/`DELETE` → `405`, kèm `/{id}` → `404`) |

---

## 6. Giao diện Tích hợp AI (`ai/`) & Frontend (`frontend/`) *(Phạm vi DEV 2)*

> **Ghi chú phân chia công việc:** Ở giai đoạn dựng Base (`MS1`), DEV 1 chỉ cần giữ hợp đồng giao tiếp (API Contract) bên dưới và cài đặt **Deterministic Fallback** trong `AiServiceClient.java` để Backend chạy độc lập 100% ngay cả khi DEV 2 chưa dựng xong `ai/` và `frontend/`.

### 6.1. AI Service (`ai/` — Python FastAPI `:8001` — DEV 2)
```text
ai/
├── app/
│   ├── main.py              # FastAPI endpoints: /internal/explain, /internal/channel-advice, /health
│   ├── pii_guard.py         # Lớp kiểm tra phòng thủ lần 2 (fail-closed nếu còn sót SĐT/STK/Email)
│   ├── gemini_client.py     # Wrapper gọi Gemini API (structured JSON output, fallback model)
│   └── prompts.py           # System prompts (Owner mode vs Accountant mode, VPBank snapshot context)
└── requirements.txt
```
- **Guardrails cứng trong Prompt & Code:**
  - Cấm bịa con số tài chính: mọi số tiền phải lấy nguyên văn từ JSON đầu vào của Spring Boot.
  - Cấm khẳng định tiền `IN_TRANSIT` là mất tiền; bắt buộc nhắc *"Chưa cần hành động, chờ đến ngày `expected_payout_date + 1` ngày làm việc"*.
  - Cấm gán biểu phí sandbox của MoMo/VNPay/OnePay làm biểu phí thật của VPBank (Mục 6.3).

### 6.2. Frontend (`frontend/` — React + TypeScript + Vite)
```text
frontend/src/
├── api/                     # Fetch client gọi duy nhất Spring Boot :8080 (X-Active-Merchant-Id)
├── constants/               # Danh sách merchant chuẩn hóa (merchants.ts)
├── components/
│   ├── AppShell.tsx         # Topbar chuyển merchant, chế độ Chủ shop / Kế toán & mô phỏng 403
│   └── ActionBuckets.tsx    # 3 Giỏ Hành động: Đỏ (Tiền khách) -> Vàng (Quá hạn/Sai sổ) -> Xanh (IN_TRANSIT)
└── pages/
    ├── DashboardPage.tsx    # Màn 1: KPI Merchant (MCH-011, MCH-018, MCH-002), tách Non-Sales & 3 Giỏ
    ├── OrderDetailPage.tsx  # Màn 2: 5 lớp chứng từ, AI Branch 1 & duyệt 1–2 cấp (409 Conflict)
    ├── AuditTrailPage.tsx   # Màn 3: Nhật ký kiểm toán bất biến (INSERT-only)
    └── ChannelAdvisoryPage.tsx # Màn 4: Tư vấn kênh, VPBank Alternative §6.3, 5+1 Guardrails & Consent
```

---

## 7. Cấu trúc Thư mục Repo Chính thức & Bảo mật Git

```text
den-an-banh-keo-revenue-assurance-agent/
├── backend/                 # Java 21 / Spring Boot 3.4.1 (Engine + API + 5 Security Controls §6.4)
├── ai/                      # Python FastAPI (Gemini FAST/PRO + PII Guard + 5+1 Guardrails)
├── frontend/                # React 19 + TypeScript + Vite + Tailwind CSS
├── docs/
│   ├── SDA.md               # Tài liệu kiến trúc hệ thống (file này)
│   └── adr/                 # Architecture Decision Records
├── .gitignore               # Chặn *.sqlite, *.db, data/, reference/, practice_set/, .env, target/, node_modules/, .venv/
├── .env.example             # Mẫu biến môi trường (SOURCE_DB_PATH, GEMINI_API_KEY, APP_AI_BASE_URL)
├── LICENSE                  # MIT License (chỉ áp dụng cho code đội tự viết)
└── README.md                # Deliverable 10 (Hướng dẫn cài đặt, chạy & Testing 4 tình huống)
```

### Quy tắc cấu hình `.gitignore` bắt buộc
- **Chặn dữ liệu BTC & bí mật:** `*.sqlite`, `*.sqlite3`, `*.db`, `data/`, `reference/`, `practice_set/`, `output/`, `*.zip`, `*.xlsx`, `.env`, `.env.*` *(tuyệt đối không commit dữ liệu BTC hoặc secret lên repo nộp bài)*.
- **Chặn build artifacts:** `backend/target/`, `backend/.gradle/`, `backend/build/`, `frontend/node_modules/`, `frontend/dist/`, `ai/.venv/`, `ai/__pycache__/`.

### Kế hoạch cấu hình hóa tham số nghiệp vụ (Round 3)
- Tách các hằng số nghiệp vụ hiện tại (ngưỡng Maker-Checker `1.000.000 VND`, lịch nghỉ lễ sandbox, số ngày `COD SLA` / `grace`, và `readTimeout` / model AI) ra bảng cấu hình trong `app_state.sqlite` hoặc Spring `@ConfigurationProperties` (`application.yml`).
- Hỗ trợ override động theo từng `merchant_id` hoặc nhóm `Hộ KD` / `SME` mà không cần rebuild hoặc deploy lại mã nguồn Java.
- Bổ sung API quản trị tham số nội bộ kèm audit log bất biến cho mọi lần thay đổi cấu hình quy tắc đối soát và hạn mức phê duyệt.
