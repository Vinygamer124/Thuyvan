# Thủy Vân Học Máy — app Android (Kotlin + WebView)

Trang HTML `thuy-van-hoc-may-thu-nghiem-20.html` chạy nguyên trong app (WebView), thêm các phần native:

- **Huấn luyện từ thư viện ảnh** — tự lấy ngẫu nhiên ảnh trong máy, cắt ô 48×48 ở độ phân giải gốc làm nền huấn luyện thay ảnh tổng hợp (chỉnh tỉ lệ 0–100%, chọn album). Ảnh đã nhúng bởi app (`thuy-van-*`, thư mục `Download/ThuyVanHocMay`) tự bị bỏ qua. App **không có quyền INTERNET**.
- **Chạy ngầm có thông báo** — foreground service giữ WebView/worker chạy khi thoát app hoặc tắt màn hình; thông báo hiện bước, độ chính xác, báo nhầm/mất dấu, nút Dừng; mốc mỗi 10.000 bước. Tuỳ chọn: chỉ khi sạc, tự chạy khi cắm sạc, tự chạy khi mở app.
- **Xuất ONNX** — xem `docs/ONNX.md`.
- **Lưu file thật** (ONNX, .CTM, JPG đã nhúng) vào `Download/ThuyVanHocMay`.
- **Chữ ký cố định** — `keystore/thuyvan-release.p12`; mọi bản build cùng chữ ký, cài đè được.

## Cập nhật file HTML
```bash
python3 tools/patch_html.py source/<file-html-moi>.html app/src/main/assets/index.html
```
Script chỉ sửa 3 chỗ (mỗi mốc neo phải khớp đúng 1 lần, nếu không sẽ báo lỗi rõ ràng).

## `ct-model.js`
Trang gọi `/assets/js/ct-model.js` (thư viện .CTM của Creator Tools). Chép file đó vào `app/src/main/assets/js/ct-model.js` để nút .CTM hoạt động; không có file này thì nút .CTM báo lỗi nhưng mọi thứ khác (kể cả ONNX) vẫn chạy.

## Build
GitHub Actions tự build khi push lên `main` và đăng APK ở mục Releases. Build cục bộ: `gradle assembleRelease` (JDK 17, Gradle 8.10+, Android SDK 35).

## Về khoá ký
`keystore/keystore.properties` chứa mật khẩu khoá ngay trong repo để mọi lần build ra cùng một chữ ký. Nếu repo công khai thì ai cũng ký được app giả bằng khoá này — nên để repo **private**, hoặc chuyển khoá vào GitHub Secrets.
