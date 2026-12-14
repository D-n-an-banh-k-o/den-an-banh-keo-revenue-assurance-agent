# AGENT_RULE.md — AI Service (`ai/` | Python 3.11+ + FastAPI + `google-genai`)

> Tài liệu quy tắc bắt buộc khi phát triển trong `ai/`. Phải đọc cùng `../AGENT_RULE.md` và `../docs/SDA.md` (Mục 6.1).

---

## 1. Cấu trúc & Quản lý Prompt Tập trung
- Bám sát cấu trúc trong `docs/SDA.md`: `ai/app/main.py`, `ai/app/pii_guard.py`, `ai/app/gemini_client.py`, `ai/app/prompts.py`, `ai/requirements.txt`.
- **Tách biệt 100% prompt khỏi logic code:** Toàn bộ system prompt, few-shot examples, model parameters (`model`, `temperature`, `max_output_tokens`) đặt trong **`ai/app/prompts.py`** và phải đồng bộ tuyệt đối với `docs/prompt-engineering.md` (Deliverable 08).

## 2. PII Guard (Fail-Closed) & Quản lý Token
- **Chạy `pii_guard.py` bắt buộc trước khi gửi prompt tới Gemini:** Quét regex SĐT Việt Nam (`03/05/07/08/09`, `+84`, cả dạng che một phần), Email, CCCD/CMND, Số tài khoản ngân hàng (8–16 chữ số). Nếu phát hiện còn PII thô → **từ chối gọi LLM (fail-closed)** và trả lỗi/fallback an toàn.
- Chỉ nhận JSON tóm tắt đã tính sẵn từ Spring Boot (`backend/`), không nhồi bảng dữ liệu thô vào context window để kiểm soát token limit và chi phí OpEx.

## 3. Guardrails Cứng & Fallback Deterministic
- **Zero-Arithmetic:** Tuyệt đối không để LLM tự cộng trừ tiền, tính `bps` hay tự suy ngày payout; mọi con số trong output phải trùng khớp với JSON đầu vào từ Spring Boot.
- **Không xuyên tạc `IN_TRANSIT`:** Với đơn còn trong hạn quyết toán (`expected_payout_date + 1` ngày làm việc), cấm gán nhãn thất thoát hay gợi ý gửi khiếu nại.
- **Không gán phí sandbox cho VPBank:** Cấm lấy biểu phí giả lập của `MOMO`, `VNPAY`, `ONEPAY`... trong dataset gán làm phí của VPBank (`MerchantQR`, `POS/SmartPOS`, `SoftPOS`, `EcomPay`); mọi so sánh thiếu phí công bố phải ghi nhãn giả định.
- **Timeout & Fallback:** Mọi call Gemini qua `google-genai` phải có timeout rõ ràng; khi timeout/hết quota hoặc JSON trả về sai schema/vi phạm guardrail, chuyển ngay sang deterministic fallback template.
