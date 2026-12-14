# AGENT_RULE.md — Frontend (`frontend/` | React + TypeScript + Vite + Tailwind)

> Tài liệu quy tắc bắt buộc khi phát triển trong `frontend/`. Phải đọc cùng `../AGENT_RULE.md` và `../docs/SDA.md` (Mục 6.2).

---

## 1. Giao tiếp API & Cô lập Service
- **Chỉ gọi về Backend Spring Boot (`:8080`)** qua một API client tập trung (`frontend/src/api/`) có gắn header **`X-Active-Merchant-Id`** và `merchant_id` trên URL path.
- **CẤM gọi thẳng AI Service (`:8001`) hoặc Gemini API từ Frontend** (đảm bảo mọi request đi qua lớp kiểm soát Tenant, `PiiMasker` và `audit_logs` của Spring Boot).
- Sử dụng TypeScript `strict: true`, mọi interface DTO phải khớp với `docs/SDA.md` & `docs/API_CONTRACT.md`.

## 2. Yêu cầu Giao diện & Trải nghiệm Người dùng (UX)
- **Mô hình 3 Giỏ Hành động (`ActionBuckets.tsx`):**
  - **Giỏ Đỏ:** Tiền của khách hàng (`DUPLICATE_CAPTURE`, `CANCEL_NOT_REFUNDED`) — Ưu tiên #1.
  - **Giỏ Vàng:** Tiền shop gặp rủi ro / quá hạn / sai phí / sai sổ (`COD_NOT_REMITTED`, `FEE_OVERCHARGE`, `SETTLEMENT_LATE`, nhóm lỗi hạch toán...).
  - **Giỏ Xanh:** Tiền đang về (`IN_TRANSIT`) & Khớp (`NONE`) — hiển thị rõ *"Chưa cần hành động, chờ đến ngày..."*.
- **Chế độ chuyển đổi vai đọc (`view_mode`):** Hỗ trợ chuyển đổi giữa **Chủ shop (Hộ KD)** (ngôn ngữ đời thường, ẩn mã tài khoản kế toán) và **Kế toán SME** (đầy đủ bút toán `131/138/511/642` và `ar_subledger`).
- **Maker-Checker & Consent UI:**
  - `ApprovalModal.tsx`: Hiển thị rõ 1 ô người duyệt (mặc định) hoặc **bắt buộc 2 ô người duyệt khác nhau** khi `amount_vnd > 1.000.000` hoặc `changes_books = true`, xử lý rõ lỗi `409 Conflict`.
  - `ConsentBanner.tsx`: Điểm chốt xác nhận đồng thuận của merchant trước khi mở luồng *Verified Revenue* cho financing.
- **Bảo vệ dữ liệu hiển thị & Trạng thái UI:** Luôn xử lý đủ `loading` / `empty` / `error` (disable nút khi đang submit duyệt), tránh re-render thừa trên bảng lớn và **không hiển thị PII người mua thô** trên màn hình demo.

