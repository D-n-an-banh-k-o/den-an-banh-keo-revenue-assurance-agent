# CONTEXT.md — Trạng thái Dự án Hiện tại

> Cập nhật qua lệnh `/handoff`. Giữ tài liệu **dưới 150 dòng**.

## Current Focus
- Hoàn tất **Bước 1A (Base Spring Boot + `mode=ro` + 4 SQL khám phá DB + xuất `raw-demo-orders-extract.xlsx`)**.
- Sẵn sàng chuyển sang **Bước 1B**: Deterministic Engine Phụ lục A (`SandboxCalendar`, `ContractFeeCalculator`, `KeyResolver`, `RootCauseClassifier`) và đối soát 50/50 đơn `practice_t2_payouts.csv`.

## Completed
- Hoàn thiện bộ khung quản trị & `.gitignore` (chặn `*.sqlite`, `*.db`, `data/`, `reference/`, `practice_set/`, `output/`, `*.xlsx`, `.env`).
- Dựng xong base Spring Boot 3.4.1 (`backend/`) kèm Maven Wrapper (`mvnw`, `mvnw.cmd`), `DataSourceConfig` (`mode=ro`), `JdbcValueHelper`, `SourceReadRepository`, `DiscoveryQueryRepository`, `ExcelExtractService`, `ExtractCliRunner`, `HealthController`, `DiscoveryController` & **Swagger UI** (`springdoc-openapi-starter-webmvc-ui:2.7.0`).
- **Kiểm thử thực tế PASS 5/5 tests** (`ReadOnlyAndExtractTest`): `mode=ro` chặn ghi, 4 câu SQL khớp 100% DB (`40` merchants, `2.400` orders, `2.019` bank_statement, `2.397` payments, `146` COD), xuất thành công `output/raw-demo-orders-extract.xlsx` (12 tabs), Swagger UI (`/swagger-ui.html`) & `/v3/api-docs` trả `200 OK`.

## In Progress / Pending
- Push code base lên GitHub repo `den-an-banh-keo-revenue-assurance-agent` và kết nối BuildToLaunch; copy `raw-demo-orders-extract.xlsx` sang `DABK-Workspace/returns/ms1/`.
- **Bước 1B:** Viết append-only schema migration cho `app_state.sqlite` và Engine tính Phụ lục A khớp 50/50 `practice_t2_payouts.csv`.
- **Giai đoạn 2–4:** REST API, chốt chặn Mục 6.4 (`403`/`409`/Consent/`PiiMasker`), `ai/` và `frontend/`.

## Key Decisions & Gotchas
- **Maven Wrapper & `JAVA_HOME`:** Máy có JDK 21 (`C:\Program Files\Eclipse Adoptium\jdk-21.0.8.9-hotspot`) nhưng không cài `mvn` global; `.gitignore` đã ngoại lệ `!backend/.mvn/wrapper/maven-wrapper.jar` để chạy sạch bằng `.\mvnw.cmd`.
- **Excel Sheet Name:** Excel cấm ký tự `[` `]` trong tên tab, nên tên tab là `Synthetic Sandbox Evidence` còn nhãn `[Synthetic Sandbox Evidence]` đặt ở ô `A1`.
- **Cấm ORM cho DB nguồn:** 18 bảng `revenue_assurance.sqlite` dùng `TEXT`, `pk = 0`, chuỗi rỗng `""` → dùng `JdbcClient` + `strip()` / `safeLong()` / `safeInt()` / `safeDate()`.

## Known Issues
- Cần đồng bộ hợp đồng API chi tiết cho `ai/` và `frontend/` với DEV 2 ở các giai đoạn tiếp theo.
