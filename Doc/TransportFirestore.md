# Giám sát vận chuyển với Cloud Firestore

Spring Boot đồng bộ trạng thái mới nhất của mỗi xe theo lô hàng lên Firestore. Màn hình hành trình của Distributor đọc trạng thái qua API của ChainTrack. API kiểm tra tài khoản được phân công cho lô trước khi đọc Firestore.

Firestore lưu `batchId`, `vehicleId`, `sequence`, `recordKey` và `receivedAt`. GPS, nhiệt độ, độ ẩm và chữ ký được xử lý theo cơ chế bản ghi riêng tư của ChainTrack. Mỗi document có ID dạng `<batchId>_<vehicleId>` trong collection `chaintrack_telemetry_<namespace>`.

## Tạo project và bật tính năng

1. Trong Firebase Console, tạo hoặc chọn project, rồi mở **Firestore Database**. Tạo database **(default)** ở chế độ **Production**. Ghi lại **Project ID** trong Project settings.
2. Trong Google Cloud Console, vào **IAM & Admin → Service Accounts** và tạo service account với vai trò **Cloud Datastore User** (`roles/datastore.user`). Để chạy trên máy cá nhân với service account, mở **Keys → Add key → Create new key → JSON** rồi lưu file bên ngoài thư mục repo. Backend sử dụng Application Default Credentials.
3. Reload Maven trong IntelliJ để tải thư viện Firestore. Khởi động PostgreSQL, IPFS và các dịch vụ demo như khi chạy ChainTrack trước đó. Flyway tự chạy migration V10 khi khởi động backend.

Thêm biến vào cấu hình chạy backend trong IntelliJ, hoặc chạy các dòng sau trước khi khởi động Spring Boot từ cùng cửa sổ PowerShell.

```powershell
$env:FIRESTORE_ENABLED = "true"
$env:FIRESTORE_PROJECT_ID = "your-firebase-project-id"
$env:FIRESTORE_NAMESPACE = "demo"
$env:GOOGLE_APPLICATION_CREDENTIALS = "C:\Users\YourName\Secrets\chaintrack-firestore.json"
```

Dùng namespace riêng cho mỗi môi trường dùng chung project Firebase. Khi khởi tạo lại PostgreSQL với bộ ID mới, chọn một namespace mới để khởi tạo collection riêng cho dữ liệu mới.

Khi chạy backend trên Google Cloud, có thể gắn service account vào dịch vụ và dùng ADC của môi trường. Dùng HTTPS cho địa chỉ backend mà simulator và trình duyệt truy cập.

## Thử nghiệm

1. Đăng nhập Distributor, nhận một lô và vào hành trình của lô. Mục **Giám sát vận chuyển qua Cloud Firestore** hiện thông báo đang chờ điểm đo khi chưa có dữ liệu.
2. Chạy simulator để ghi ít nhất một điểm vận chuyển hợp lệ. Xem mã xe, `sequence` và mã bản ghi trong dashboard. Trong Firebase Console, kiểm tra các trường tương ứng trong collection `chaintrack_telemetry_demo`.
3. Chạy phép thử toàn vẹn bản tin trong trang hành trình. Khi backend từ chối bản tin sửa nhiệt độ hoặc bản tin phát lại, Firestore tiếp tục hiển thị bản tin hợp lệ gần nhất.
4. Có thể kiểm tra trực tiếp API `GET /api/distributor/batches/{batchId}/firestore-telemetry` bằng JWT của Distributor đã được phân công. API trả `404` nếu tài khoản không có lô, và `503` khi tạm thời không đọc được Firestore. Trang kiểm tra lại sau khoảng 10 giây.
5. Đặt `FIRESTORE_ENABLED=false` trong cấu hình chạy và khởi động lại để tắt tính năng.

Worker đồng bộ đọc sự kiện đã commit trong PostgreSQL. Nếu Firestore tạm thời lỗi, bản cập nhật được ghi lại để thử gửi sau. Bản ghi đang chờ được gộp theo từng cặp lô và xe. `sequence` mới hơn có ưu tiên khi hai phiên đồng bộ diễn ra cùng lúc. Tính năng bắt đầu nhận điểm mới kể từ lúc bật.

- [Firebase Console](https://console.firebase.google.com/)
- [Firestore Quickstart cho server](https://firebase.google.com/docs/firestore/quickstart-server)
- [Vai trò IAM của Firestore](https://firebase.google.com/docs/firestore/security/iam)
- [Application Default Credentials trên máy cá nhân](https://cloud.google.com/docs/authentication/set-up-adc-local-dev-environment)
