# Fucca XAPK Installer

Ứng dụng Android giúp xem thông tin và cài đặt các gói **`.xapk`**, **`.apks`**, **`.apkm`** và **`.zip`** (Split APK) bằng `PackageInstaller.Session` chính thức của Android.

## Tính năng
- Chọn tệp `.xapk`, `.apks`, `.apkm`, `.zip` từ bộ nhớ máy bằng trình chọn tệp hệ thống (SAF).
- Hỗ trợ mở trực tiếp tệp từ trình quản lý tệp hoặc trình duyệt (`ACTION_VIEW`).
- Tự động đọc `manifest.json` (tên ứng dụng, package name, phiên bản, dung lượng, icon, danh sách split APK, tệp OBB).
- Tự động quét các tệp `.apk` bên trong ngay cả khi gói không có `manifest.json`.
- Cài đặt nhiều tệp Split APK trong một phiên `PackageInstaller` duy nhất.
- Hướng dẫn cấp quyền **Cài đặt ứng dụng không rõ nguồn gốc** ngay trong ứng dụng.
- Hỗ trợ giải nén tệp OBB (trên Android 10 trở xuống) và cảnh báo rõ ràng trên Android 11+ do giới hạn Scoped Storage.

## Tải file APK
APK được build tự động bằng GitHub Actions:
- Vào mục **Releases** của repo để tải trực tiếp `fucca_xapk_installer.apk`, hoặc
- Vào tab **Actions** → chọn lần chạy mới nhất → tải artifact `fucca_xapk_installer`.

## Yêu cầu hệ thống
- Android 7.0 (API 24) trở lên.
