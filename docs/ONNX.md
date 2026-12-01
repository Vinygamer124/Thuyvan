# File ONNX xuất từ app

Nút **⬇ Xuất ONNX** (tab Huấn luyện → khung “Mô hình”) lưu vào `Download/ThuyVanHocMay/thuy-van-hoc-may-<số bước>.onnx`.

ONNX chứa phần **mô hình đã huấn luyện** (suy luận). Tiền xử lý/hậu xử lý nằm trong mã JS của app (`maskMap`, `detPrep`, `foldHead`, `analyse` trong `index.html`).

| Tên | Hình dạng | Ý nghĩa |
|---|---|---|
| `pattern` (đầu ra) | `[3,16,16]` | mẫu tín hiệu chuẩn hoá rms = 1 |
| `feat` → `mraw` | `[N,4]` → `[N,1]` | bản đồ cường độ: `exp(clip(feat·θ, −3, 3))` |
| `fold{h}` → `det{h}` | `[N,1536]` → `[N,1]` | đầu dò thường h = 0..2 (bán kính thông cao `HR[h]`) |
| `fold{h}` → `scan{h}` | `[N,1536]` → `[N,256]` | điểm ở mọi độ lệch lưới, chỉ số `dy*16+dx` (tuỳ chọn, +4,7 MB) |
| `mfold{i}` → `mdet{i}` | `[N,1536]` → `[N,1]` | đầu dò mờ chuyển động i = 0..23 (đã gộp bộ lọc hướng) |

Metadata (`metadata_props`) giữ `HR, AL, MMAX, MD, ML, MLB, MLR, MHRi`, các ngưỡng `zthr/zgeo/zsyn/...`, số bước và độ chính xác từng nhóm.

Chưa nằm trong ONNX: 8 phép đối xứng (lật/xoay 90°) của đầu dò và bước dò xoay/tỉ lệ. Muốn huấn luyện tiếp thì dùng `.CTM`.

## Chạy thử bằng Python

```python
import numpy as np, onnxruntime as ort
s = ort.InferenceSession("thuy-van-hoc-may-30000.onnx")
print(s.get_modelmeta().custom_metadata_map["zthr"])

fold0 = np.random.randn(1, 1536).astype(np.float32)   # thực tế: vector gấp do app tính từ ảnh
scores = s.run(["scan0"], {"fold0": fold0})[0][0]      # 256 điểm
k = int(scores.argmax()); ky, kx = divmod(k, 16)
mask = np.ones((16, 16), bool)
for dy in (-1, 0, 1):
    for dx in (-1, 0, 1):
        mask[(ky + dy) % 16, (kx + dx) % 16] = False
rest = scores.reshape(16, 16)[mask]
z = (scores[k] - rest.mean()) / rest.std()
print("z =", z)       # có thủy vân nếu z >= ngưỡng zthr
```
