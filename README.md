# AI Merchant Revenue Assurance Agent (`den-an-banh-keo-revenue-assurance-agent`)

> **Hack4Biz Mùa 1 — Vòng 2 (Topic 2: VPBank Revenue Assurance)**  
> Kiến trúc Hub-and-Spoke Monorepo: **Spring Boot 3.x (Java 21 + Spring JDBC + Dual-SQLite)** + **AI Service (Python FastAPI)** + **Frontend (React + Vite + Tailwind)**.

---

## 1. Yêu cầu môi trường
- **Java:** JDK 21 (hoặc JDK 17+)
- **Maven:** Không cần cài sẵn — sử dụng Maven Wrapper đi kèm (`backend/mvnw` / `backend/mvnw.cmd`).
- **Dữ liệu nguồn BTC:** File `revenue_assurance.sqlite` (không commit lên GitHub; cấu hình đường dẫn qua `.env` hoặc biến môi trường `SOURCE_DB_PATH`).

---

## 2. Cài đặt & Khởi chạy nhanh

### Bước 1: Clone & tạo file `.env`
```bash
git clone https://github.com/D-n-an-banh-k-o/den-an-banh-keo-revenue-assurance-agent.git
cd den-an-banh-keo-revenue-assurance-agent
cp .env.example .env
```
Cập nhật `SOURCE_DB_PATH` trong `.env` trỏ tới đường dẫn file `revenue_assurance.sqlite` trên máy của bạn.

### Bước 2: Chạy kiểm thử (`mode=ro`, 4 câu SQL khám phá DB, trích xuất 3 đơn & 2 merchant)
Trên **Windows PowerShell** *(nếu chưa set sẵn `JAVA_HOME`, trỏ tới thư mục cài JDK 21 trước)*:
```powershell
# $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.8.9-hotspot"
cd backend
.\mvnw.cmd test
```
Trên **macOS / Linux**:
```bash
cd backend
./mvnw test
```

### Bước 3: Chạy API Server (Spring Boot `:8080`)
```powershell
# Đảm bảo đã set SOURCE_DB_PATH hoặc chạy trong thư mục có .env
cd backend
.\mvnw.cmd spring-boot:run
```
Kiểm tra kết nối DB `mode=ro` & mở **Swagger UI**:
```bash
curl http://localhost:8080/api/health
```
- **Swagger UI:** `http://localhost:8080/swagger-ui.html`
- **OpenAPI YAML (Deliverable 07):** `http://localhost:8080/v3/api-docs.yaml`

### Bước 4: Xuất file Excel khám phá DB & bản ghi gốc cho BA/PO
```powershell
cd backend
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--extract"
```
File kết quả sẽ được ghi ra `output/raw-demo-orders-extract.xlsx` (bị `.gitignore` chặn để bảo mật dữ liệu BTC).

---

## 3. Tài liệu Kiến trúc & Quản trị
- Quy tắc làm việc AI Coding Agent: [`AGENT_RULE.md`](AGENT_RULE.md)
- Kiến trúc hệ thống: [`docs/SDA.md`](docs/SDA.md)
- Trạng thái hiện tại: [`docs/CONTEXT.md`](docs/CONTEXT.md)
- Tiến độ & kế hoạch: [`docs/TASKS.md`](docs/TASKS.md)
