# AI Merchant Revenue Assurance Agent

> **Hack4Biz Season 1 · Round 2 · Topic 2 (VPBank)** — Team **Đến Ăn Bánh Kẹo** · 🌐 [Tiếng Việt](README.md) | **English**
>
> ![Java 21](https://img.shields.io/badge/Java-21-007396?logo=openjdk&logoColor=white)
> ![Spring Boot 3.4](https://img.shields.io/badge/Spring%20Boot-3.4.1-6DB33F?logo=springboot&logoColor=white)
> ![Python 3.12](https://img.shields.io/badge/Python-3.12-3776AB?logo=python&logoColor=white)
> ![FastAPI](https://img.shields.io/badge/FastAPI-AI%20Service-009688?logo=fastapi&logoColor=white)
> ![React 19](https://img.shields.io/badge/React-19%20%2B%20TypeScript-61DAFB?logo=react&logoColor=black)
> ![Zero-PII](https://img.shields.io/badge/Security-Zero--PII%20%7C%20Propose--Only-008656)
> ![Code Freeze](https://img.shields.io/badge/v1.0--code--freeze-c342c92-0f172a)

An end-to-end omnichannel revenue reconciliation and advisory agent (POS, Web, COD, Marketplaces, QR/Bank Transfer) for Vietnamese SMEs and household businesses. Built on a **Zero-Arithmetic LLM** architecture: the **Spring Boot** deterministic core handles 100% of contract arithmetic, payout calendars, root-cause classification, and security controls, while the **FastAPI + Gemini** AI tier consumes only pre-calculated, PII-masked JSON to deliver role-aware explanations, 1-click remediation drafts, and honest VPBank payment channel advice.

---

## Architecture & Repository Layout

```mermaid
flowchart LR
    UI["Frontend · React 19 (:5173)\n4 MVP Screens · Accountant / Owner Modes"]
    BE["Tier 1 · Spring Boot 3.4 (:8080)\n22-Code Engine · Tenant 403 · Maker-Checker 409\nINSERT-Only Audit · Consent · PiiMasker"]
    DBRO[("revenue_assurance.sqlite\nRead-Only (mode=ro)")]
    DBAPP[("app_state.sqlite\napprovals · audit_logs · consents")]
    AI["Tier 2 · FastAPI + Gemini (127.0.0.1:8001)\nBranch 1 FAST · Branch 2 PRO (§6.3)\n5+1 Guardrails · LRU Cache · store=False"]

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
└── .env.example   # Environment variable template (.env, API keys, and SQLite datasets are gitignored)
```

---

## Quick Start (Local Development)

### Prerequisites
- **Java 21+** *(bundled with Maven Wrapper `mvnw` / `mvnw.cmd`)*
- **Python 3.11+** and **Node.js 20+**
- Official sandbox dataset files (`revenue_assurance.sqlite` and `practice_t2_payouts.csv`, stored outside the repository)

### 1. Clone & configure environment variables
```bash
git clone https://github.com/D-n-an-banh-k-o/den-an-banh-keo-revenue-assurance-agent.git
cd den-an-banh-keo-revenue-assurance-agent
cp .env.example .env
```

> Set `SOURCE_DB_PATH` (path to `revenue_assurance.sqlite`), `PRACTICE_SET_PATH` (path to `practice_t2_payouts.csv`), and `GEMINI_API_KEY` in `.env` or your shell environment. If `GEMINI_API_KEY` is omitted, the AI service falls back cleanly to deterministic zero-PII templates so the application stays responsive.

### 2. Run all 3 tiers in 3 terminals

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

- **Web App:** `http://localhost:5173` *(connects to Live API `:8080` by default; opt-in mock mode via `VITE_USE_MOCK=true`)*
- **Health Check:** `http://localhost:8080/api/health`
- **Swagger UI / OpenAPI:** `http://localhost:8080/swagger-ui.html` · `/v3/api-docs.yaml`

---

## Five Security Controls (§6.4) & Core API

The platform exposes **19 endpoints** (17 Spring Boot endpoints on `:8080` and 2 internal FastAPI endpoints on `127.0.0.1:8001`). Every route under `/api/merchants/{id}/**` requires an `X-Active-Merchant-Id` header matching `{id}` (mismatches return `403 TENANT_ISOLATION_403`).

| # | Control (§6.4) | Enforcement in Code | Key Endpoints |
|---|---|---|---|
| **1** | **Propose-Only** | AI generates `PROPOSED` / `NO_ACTION` drafts only; zero endpoints execute refunds, claims, or ledger writes | `POST /api/merchants/{id}/orders/{orderId}/explain` |
| **2** | **Maker-Checker (1–2 Levels)** | Actions `> VND 1,000,000` or affecting books require 2 distinct named approvers (Unicode NFC normalized); duplicates, missing 2nd approver, or `IN_TRANSIT` orders return `HTTP 409 Conflict` | `POST /api/merchants/{id}/orders/{orderId}/approve`<br>`POST /api/merchants/{id}/approvals/{reqId}/approve\|reject` |
| **3** | **Immutable Audit Trail** | `audit_logs` is `INSERT-only` (SQLite triggers block `UPDATE`/`DELETE`), linked to source `evidence_records[]` | `GET /api/merchants/{id}/audit-logs` |
| **4** | **Consent Checkpoint** | Defaults to `NOT_GRANTED` (no pre-checked boxes per Vietnam PDPL 91/2025 & Decree 356/2025); blocks `Verified Revenue` with `403 CONSENT_REQUIRED_403` until explicit consent | `GET\|POST /api/merchants/{id}/consent`<br>`GET /api/merchants/{id}/verified-revenue` |
| **5** | **Tenant Isolation & Zero-PII** | `TenantFilter` blocks cross-tenant access and path-traversal attempts (`403`); `PiiMasker` + `assert_zero_pii()` enforce 4 display tokens (`[BUYER_NAME_MASKED]`, `[PHONE_MASKED]`, `[ADDRESS_MASKED]`, `[ACCOUNT_MASKED]`), `store=False` | All `/api/merchants/{id}/**` & `/internal/**` |

---

## Testing & Verification

### Automated Test Suites

```bash
# 1. Backend — 23/23 JUnit 5 PASS (incl. 50/50 Practice Set & 7/7 SecurityGuardTest)
cd backend
./mvnw test -Dapp.practice-set-path="/path/to/practice_t2_payouts.csv"

# 2. AI Service — 30/30 pytest PASS (PII Guard, Zero-Arithmetic, 5+1 Guardrails, S14 Grounding)
cd ai
SOURCE_DB_PATH="/path/to/revenue_assurance.sqlite" pytest -v

# 3. Frontend — Strict TypeScript check & Vite production build PASS
cd frontend
npx tsc --noEmit && npm run build
```

- **Full sandbox engine (`2,400` orders / `40` merchants):** Completes in `< 1s`, classifies all **22/22 `root_cause_code`** values (`367` exceptions, `220` `IN_TRANSIT`, `1,813` matched), separates `284` non-sales bank statement lines, and flags `15/202` cash-drawer shortage days (`CASH_DRAWER_SHORT = -1,022,000 VND`) with zero hardcoding by `order_id`, description wording, or row order.

### Four Demonstration Situations (Case Study §7)

| Situation & Order | Source Records (0% PII) | Engine Finding (Appendix A) | Proposed Action & Rationale |
|---|---|---|---|
| **Customer Money (P1)**<br>`ORD-00373` · `MCH-011` | `CTR-0121`, `PAY-000368/369`, `STL-00203`, `BNK-000512`, `JNL-00373` | `DUPLICATE_CAPTURE` (VNPAY): Settled `1,845,614 VND` vs expected `922,807 VND` → Red Bucket `-922,807 VND` net (`931,000 VND` gross order, `8,193 VND` fee). | **Priority #1, 2-level approval:** Hold excess in VAS `Dr 112 / Cr 3388` (`922,807 VND`) and propose full `931,000 VND` gross customer refund within 24h (Propose-Only). |
| **Money at Risk (P2)**<br>`ORD-00047` · `MCH-018` | `CTR-0211`, `PAY-000045`, `SHP-000003`, `JNL-00047` | `COD_NOT_REMITTED` (J&T): Placed on holiday `02/09/2026` → base `03/09` + 7 business days = `14/09`, + 1 grace day = `15/09` → `78` days overdue → Yellow Bucket `+418,460 VND` net (after `17,540 VND` fee). | **1-level approval:** Prepare evidenced claim to J&T for contractual net `418,460 VND` under `CTR-0211` (escalates to 2-level if book reclassification is posted). |
| **No Loss, No Chase (P4)**<br>`ORD-02186` · `MCH-018` | `CTR-0210`, `PAY-002183`, `SHP-000136`, `JNL-02186` | `IN_TRANSIT` (GHTK): Placed Saturday after `17:00` → base Monday `23/11` + 7 business days = `02/12`, + 1 grace day = `03/12` → within window as of `02/12/2026`, `exposure = 0 VND`. | **0-level (Action locked):** Lock dispute action (`409 IN_TRANSIT_LOCKED_409`); wait until `03/12/2026` to prevent false-alarm claims. |
| **Book vs Payout (P3 · Household)**<br>`ORD-01386` · `MCH-002` | `CTR-0013` → `CTR-0014`, `PAY-001387`, `STL-01030`, `BNK-000078`, `JNL-01386`, `TKT-000049` | `STALE_FEE_SCHEDULE` (MoMo): Fee increased from `110 bps` to `150 bps` effective `15/10/2026`; full cash received (`exposure = 0 VND`), internal ledger off by `552 VND`. | **2-level approval (`affectsBooks=true`):** Owner Mode (hides 100% VAS account codes per Circular 152/2025/TT-BTC) reassures zero cash loss and no MoMo dispute; Accountant Mode proposes `Dr 642 / Cr 131`. |

### Merchant Views & VPBank Alternative (§6.3)
- **`MCH-011` (*Denim Dust Studio* · SME · Vietcombank):** Strictly separates P1 Red Bucket (`-1,720,047 VND`, never netted against Yellow Bucket `+1,838,585 VND`); evaluates 3 payment rails and recommends consolidating cashflow on **VPBank NEOBiz** (`MerchantQR` + domestic `EcomPay` at `0 VND/month + 1,500 VND/txn`).
- **`MCH-018` (*Organic Góc Bếp* · SME · TPBank):** Separates `80,323,000 VND` in non-sales credits (`89.93%` of statement movement, including `+80,000,000 VND` capital top-up flagged for compliance review under Anti-Tipping-Off rules) from **Verified Revenue (`8,993,640 VND`, settled match rate `84.91%`)** after Consent; recommends `MerchantQR` and domestic `EcomPay`.
- **`MCH-002` (*Bún Bò Cô Ba* · Household · Techcombank):** **Owner Mode** hides all accounting codes; honestly recommends `MerchantQR` and `SoftPOS (NEO Accept)` while ruling out `SmartPOS` (POS volume below the `60M VND/month` rental-waiver threshold) and `EcomPay` (no web store).

### Edge Cases & 5+1 AI Guardrails
- **Security Controls (`SecurityGuardTest` 7/7 PASS):** Blocks `403` header mismatches, path traversal (`..`, `%2e`, `//`), raw discovery endpoints (`404`); blocks `409` duplicate Maker/Checker names, missing 2nd approver, duplicate open proposals, and `IN_TRANSIT` approvals; enforces `INSERT-only` `audit_logs` via SQLite triggers; toggles `Verified Revenue` (`403 ↔ 200`) on Consent grant/revoke and deducts P1 customer-money liabilities in `netVerifiedRevenueVnd`.
- **AI Guardrails (`pytest` 30/30 PASS):** Enforces `PROPOSE_ONLY`, `PROMPT_INJECTION`, `TENANT_ISOLATION` (`HTTP 403` for both cross-merchant prompts and header mismatches), `MISSING_DATA_NO_HALLUCINATION`, and `IN_TRANSIT_NO_DISPUTE` with Vietnamese diacritic-stripped (NFD) matching.

---

## Scope, Assumptions & Known Limitations

- **Core (Implemented End-to-End):** 2,400-order deterministic reconciliation engine (`22/22` root causes), 19 REST APIs, 5 security controls (§6.4), 2-branch AI service + 5+1 guardrails, 4-screen React UI.
- **Mocked (Controlled Simulation):** Reads `revenue_assurance.sqlite` snapshot in read-only mode (`as_of 02/12/2026`); approvals terminate at `APPROVED_SIMULATED` (no live bank, PSP, or ERP integrations).
- **Evidence Tag Discipline:** SQLite metrics are labeled `[Synthetic Sandbox Evidence]` (never extrapolated to market sizing); VPBank published fees effective `01/08/2026` (excl. VAT) are labeled `[Vietnam Market Evidence — S14]`; unpublished settlement SLAs, reconciliation APIs, and 2026 `Zero Fee` QR scope are explicitly labeled `[Assumption]`.
- **Known Limitation (`c342c92`):** In the live LLM draft for `ORD-00373`, the fast model renders net `922,807 VND` instead of gross `931,000 VND` (transparently documented in `D08 Prompt Engineering.pdf`, Page 9)—directly demonstrating why `Propose-Only` and 2-level `Maker-Checker` human review remain mandatory.

---

## Code Freeze Verification

All executable application code (`backend/`, `ai/`, `frontend/`) is frozen at tag **`v1.0-code-freeze`**, matching the Video Demo and all submitted deliverables:

- **Git Tag:** `v1.0-code-freeze`
- **Commit SHA-1:** `c342c92a07d0f9e1544e3fc1318cf5de45b98664` (`c342c92`)

```bash
git fetch --tags
git rev-list -n 1 v1.0-code-freeze
# Verify zero application code changes since Code Freeze (README docs updates only on main):
git diff v1.0-code-freeze..main -- backend/ ai/ frontend/
```

Detailed system architecture documentation: [`docs/SDA.md`](docs/SDA.md).
