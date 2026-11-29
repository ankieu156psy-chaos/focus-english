# Project Rules — `anti-procrastination-english`

Quy tắc bắt buộc cho mọi phiên làm việc (AGY / Gemini / Firebase Studio) trên dự án này:

1. **Đọc giao ước trước khi hành động:**
   - Luôn đọc kỹ file `SYNC_PROTOCOL.md` tại thư mục gốc trước khi viết, chỉnh sửa hoặc refactor bất kỳ dòng code nào.

2. **Bảo vệ Khế ước Dữ liệu & Giao diện (Mục 1 của `SYNC_PROTOCOL.md`):**
   - **TUYỆT ĐỐI KHÔNG** tự ý sửa đổi Data Schema, JSON Payload Delta Sync, thông số cố định (`core` / `libcore.so`, `com.thanhan.focusenglish`, đường dẫn `generated/`), hay chữ ký hàm của `CoreEngine`, `CoreError`, `VocabItem`, `TaskChunk`, `FocusSession` trong Mục 1 của `SYNC_PROTOCOL.md`.
   - Nếu phía Android/Firebase phát sinh nhu cầu thêm hoặc điều chỉnh hàm từ Rust Core, **không tự sửa `core/src/lib.rs` hay Mục 1** — hãy ghi rõ đề xuất vào **Mục 3 (Bảng tin từ AGY)** của `SYNC_PROTOCOL.md` để điều phối với DeepSeek.

3. **Ràng buộc hạ tầng Firebase (Spark Plan / Free Tier Only):**
   - Chỉ sử dụng các dịch vụ thuộc **Firebase Free Tier (Spark Plan)**.
   - Tối ưu hóa số lượt đọc/ghi Firestore thông qua cơ chế **Delta Sync** (sử dụng `updated_at` / `last_sync_ts` với `get_unsynced_changes` và `apply_remote_changes` từ Rust Core).
   - **CẤM** sử dụng các tính năng yêu cầu gói trả phí (Blaze Plan) như **Cloud Functions** hoặc **Cloud Storage** trả phí.

4. **Đồng bộ trạng thái sau mỗi cột mốc:**
   - Luôn cập nhật **Mục 3 (Bảng tin từ AGY)** trong `SYNC_PROTOCOL.md` ngay sau khi hoàn thành mỗi module Kotlin, màn hình Jetpack Compose, hoặc luồng tích hợp Firebase.
