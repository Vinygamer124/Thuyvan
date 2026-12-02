# Thủy Vân Học Máy — bản Kotlin thuần (Jetpack Compose + Material 3)

Thay bản WebView/HTML. Engine huấn luyện nay là Kotlin chạy thẳng trong **foreground service** (không còn WebView bị hệ thống làm chậm ở nền).

## Cấu trúc
- `engine/` — `K` (hằng số, bố cục tham số y hệt HTML), `Model` (tham số + lưu/nạp nhị phân), `Dsp` (bản đồ cường độ, gấp phần dư, z-margin), `Sim` (mô phỏng tấn công + ảnh nền), `Worker` (gradient song song), `TileBank` (ô ảnh thật từ thư viện), `Trainer` (vòng huấn luyện, Adam, lịch lấy mẫu).
- `ui/` — Compose M3: tab Huấn luyện / Nhóm tấn công / Cài đặt.
- `TrainingService`, `Notifs`, `ChargeWorker`, `PhotoSampler`, `FileSaver` — giữ từ bản cũ (đã bỏ phần cầu nối WebView).

## Đã chuyển (giai đoạn 1)
Nhóm tấn công 0–11 (sạch, crop, màu, giảm phân giải, nhiễu+JPEG, tổ hợp, gamma, xám, che, mờ+giảm bit, xoay/chụp lại, chống dương tính giả); nhúng thích nghi; đầu dò 3 mức mờ; z-margin dương/âm; Adam; ảnh thật từ thư viện (8 phép đối xứng, nạp liên tục); chạy ngầm, chỉ-khi-sạc, tự chạy khi sạc, mốc 10.000 bước; lưu/nạp mô hình.

## Đã chuyển (giai đoạn 2) — `engine/Extra.kt`
Nhóm tấn công 12–22: 12 upscale model thường + làm nét (thu nhỏ 16–40 px rồi phóng + unsharp), 13 mờ chuyển động mạnh (nhân đường thẳng dài 3–16 px, mọi hướng), 14 khử nhiễu/làm mịn kiểu AI (song phương 5×5 1–2 lượt + trộn lọc hộp), 15 vẽ đè/dán vá (khuếch tán, nhân bản, tô màu, nhiễu, nét vẽ), 16 méo ống kính (k1,k2 xuyên tâm), 17 đổi hue/hoán kênh màu (xoay quanh trục xám × hoán vị kênh, gộp vào ma trận màu), 18 codec WebP (4×4) / AVIF (8×8–16×16 + CDEF nhẹ) với chroma 4:2:0, 19 chụp màn hình + moiré + xoay ≤6°, 20 làm nét quá tay, 21 che nhiều mảnh, 22 tự tạo tổ hợp (2–5 phép từ kho 14 loại, độ khó tự tăng theo độ chính xác của chính nhóm 22 — tự sinh, tự giải).
Nhóm 11 (chống dương tính giả) nay lấy một nửa số mẫu âm có tấn công từ 12–22. Đầu dò (3 mức mờ) chọn theo mức mờ ước lượng cộng dồn của các phép trong lượt (`Q.bl`). Mô hình giai đoạn 1 vẫn nạp được (cùng NPAR/NC), nhóm 12–22 bắt đầu từ độ chính xác 0,5.

## Đã chuyển (giai đoạn 3)
- **Nhánh mờ chuyển động (huấn luyện)** — 24 đầu dò riêng = 8 hướng (d·22,5°) × 3 mức dài (<7, <11, ≥11 px; bán kính gấp theo `MHRi`). Mẫu nào có mờ chuyển động (nhóm 13, tổ hợp 22, và âm tính của nhóm 11) dùng đầu dò (hướng, mức dài) tương ứng thay cho đầu dò thường; 35% lệch sang ô hướng kề để chịu sai số ước lượng lúc dò. Adam nay cập nhật cả vùng `[NPAR0, NPAR)`. Nhóm 13 được lấy mẫu gấp đôi. Mô hình cũ nạp được: đầu dò mờ chuyển động khởi động ấm từ đầu dò thường đã học (cờ lưu cuối file).
- **Âm tính mờ chuyển động** — nhóm 11 nay có 25% mẫu là ảnh âm tính khó (sọc, caro, ô lặp…) bị mờ chuyển động, vì vệt mờ có cấu trúc dễ gây báo nhầm.
- **Tab Kiểm tra** — chọn ảnh; **Dò dấu** (gấp ≤64 ô 48×48 rồi lấy trung bình, thử 3 đầu dò mức mờ; nếu z thường dưới ngưỡng và ảnh mờ có hướng — tensor gradient, độ kết dính ≥ 0,22 — thì ước lượng hướng từ chính ảnh, thử 2 ô hướng kề × 3 mức dài = 6 đầu dò, ngưỡng z riêng); **Nhúng & lưu** (nhúng thích nghi từng ô 48×48, JPG 95, tên `thuy-van-*` để bộ lấy mẫu bỏ qua). Ngưỡng z chỉnh trong Cài đặt (mặc định 5,5 / 6,5).

## Không làm
- Xuất ONNX/.CTM/.ctwm: đã xoá hoàn toàn (nút “Xuất mô hình” và `Model.rawBytes()`). Mô hình chỉ lưu nội bộ `model.bin`.
- Perceptual loss: chỉ có tác dụng khi mở khoá pattern/θ (đang đóng băng, PFRZ=1) nên chưa cần.

## Các chỗ đã sửa so với HTML (nguyên nhân huấn luyện tăng chậm — xem phần giải thích trong câu trả lời)
1. Lịch tốc độ học `0,004/(1+bước/6000)` → khởi động 200 bước + `1/(1+bước/40000)` + sàn 40%.
2. Nhóm bị đánh dấu “kẹt” bị ghim trọng số 0,5 → chỉ giảm còn 60% công thức, sàn 0,5.
3. Ngân hàng ảnh thật nạp liên tục (vòng tròn 3000 ô), không dùng tập cố định.
4. Gộp gradient nhiều luồng bằng Double cho chuẩn gradient, vòng tính điểm 256 độ lệch tách đoạn liên tục (nhanh hơn).

## Build
`gradle assembleRelease` (JDK 17, Gradle 8.10+, SDK 35) hoặc đẩy lên `main` để GitHub Actions build. **Chưa được biên dịch thử trong môi trường soạn thảo** (không có Kotlin/Android SDK) — nếu CI báo lỗi cú pháp, gửi log để sửa.

## Cải thiện thuật toán huấn luyện (bản này)
1. **Khai thác mẫu khó** (`Worker`): mẫu dương/âm-lệch đã tách xa (biên > 3) và mẫu âm đã bác bỏ chắc (s < −3) chỉ còn 35% gradient → gradient dồn vào mẫu sát ngưỡng.
2. **AdamW** (`Trainer.adam`): co trọng số tách khỏi gradient (hệ số 0,01·lr, không áp cho độ chệch) → chống quá khớp vào vài kiểu tấn công.
3. **Giảm lr theo bình nguyên**: mỗi 5.000 bước, loss không tốt hơn mốc ≥ 1% thì lr × 0,8 (sàn 0,4); có tiến bộ thì nhích lên ×1,1 (trần 1).
Chưa biên dịch thử — nếu CI báo lỗi, gửi log.

## Nhóm tấn công mới (23–34) — `Extra.kt`
7 phép mới: bộ lọc ảnh (tối góc/tương phản/ngả màu), logo-chữ bán trong suốt đè, mờ theo vùng (xoá phông), giảm bảng màu + dither Bayer, nhiễu muối tiêu + hạt phim, lệch kênh màu, rò sáng/sương mù.
Nhóm: 23 bộ lọc ảnh · 24 logo/chữ đè · 25 xoá phông · 26 nén lặp nhiều lần · 27 giảm bảng màu · 28 muối tiêu + hạt phim · 29 lệch kênh màu · 30 rò sáng/sương mù · 31 ảnh thu nhỏ/xem trước · 32 tương phản cục bộ (HDR) · 33 tổ hợp cực khó (4–6 phép, độ khó 100%) · 34 tổ hợp mở rộng tự thích nghi.
Nhóm 22 nay bốc từ kho 22 phép (trước là 14). Nhóm 11 (chống dương tính giả) lấy âm tính từ cả nhóm 12–34.
**Giáo trình**: nhóm 23–34 có độ khó tự tăng theo độ chính xác của chính nhóm (một nửa số mẫu lấy toàn dải cường độ, nửa còn lại bị chặn bởi độ khó) nên nhóm mới không bị “ngợp” lúc đầu mà vẫn luôn có mẫu khó nhất.
NC = 35. Mô hình cũ 23 nhóm vẫn nạp được: nhóm mới bắt đầu từ độ chính xác 0,5.
