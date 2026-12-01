#!/usr/bin/env python3
"""Vá file HTML gốc "Thủy Vân Học Máy" thành bản chạy trong app Android.

    python3 tools/patch_html.py thuy-van-hoc-may-thu-nghiem-XX.html app/src/main/assets/index.html

Chỉ có 3 chỗ sửa trực tiếp trong HTML (mọi thứ khác nằm ở js/android-bridge.js và js/onnx-export.js):
  1. CORE: thêm ngân hàng ô ảnh thật `RB` và cho genHost() lấy ô ảnh thật thay cho ảnh tổng hợp.
  2. WJS (mã worker): nhận ngân hàng ảnh từ luồng chính.
  3. Nạp thêm 2 file JS (onnx-export.js, android-bridge.js) ngay sau ct-model.js.

Mỗi mốc neo phải xuất hiện ĐÚNG 1 lần; nếu bản HTML mới đổi cấu trúc, script dừng và báo rõ mốc nào hỏng.
Chạy lại script này mỗi khi bạn cập nhật file HTML gốc.
"""
import sys

RB_CODE = r"""/* [ANDROID] Ngân hàng ô ảnh thật từ thư viện ảnh: mỗi ô 48×48, 3 kênh planar uint8 (cùng bố cục hostA/hostQ).
   Nằm trong CORE nên cả luồng chính lẫn worker đều dùng được. frac = xác suất dùng ảnh thật thay cho ảnh tổng hợp.
   Mỗi lần lấy còn lật/xoay ngẫu nhiên (8 phép đối xứng) để tăng độ đa dạng của nền. */
const RB={n:0,buf:null,frac:0,
 set(b,n,f){this.buf=new Uint8Array(b);this.n=n;this.frac=f},
 take(h){if(!this.n||Math.random()>=this.frac)return false;
  const o=((Math.random()*this.n)|0)*3*NP,b=this.buf,g=(Math.random()*8)|0,M=S-1;
  if(g===0){for(let i=0;i<3*NP;i++)h[i]=b[o+i];return true}
  for(let c=0;c<3;c++){const co=o+c*NP,ho=c*NP;
   for(let y=0;y<S;y++)for(let x=0;x<S;x++){let sy,sx;
    switch(g){case 1:sy=y;sx=M-x;break;case 2:sy=M-y;sx=x;break;case 3:sy=M-y;sx=M-x;break;case 4:sy=x;sx=y;break;case 5:sy=x;sx=M-y;break;case 6:sy=M-x;sx=y;break;default:sy=M-x;sx=M-y}
    h[ho+y*S+x]=b[co+sy*S+sx]}}
  return true}};
"""

PATCHES = [
    (
        "function genHost(h){",
        RB_CODE + "function genHost(h){if(RB.take(h)){hostQ.set(h);return}",
        "CORE: genHost()",
    ),
    (
        "onmessage=e=>{const m=e.data;if(m.prev)wantPrev=true;",
        "onmessage=e=>{const m=e.data;if(m.bank||m.bf!==undefined){if(m.bank)RB.set(m.bank,m.bn,m.bf);else RB.frac=m.bf;return}if(m.prev)wantPrev=true;",
        "WJS: nhận ngân hàng ảnh",
    ),
    (
        '<script src="/assets/js/ct-model.js"></script>',
        '<script src="/assets/js/ct-model.js"></script>\n'
        '<script src="/assets/js/onnx-export.js"></script>\n'
        '<script src="/assets/js/android-bridge.js"></script>',
        "nạp onnx-export.js + android-bridge.js",
    ),
]


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    src, dst = sys.argv[1], sys.argv[2]
    html = open(src, encoding="utf-8").read()
    for old, new, label in PATCHES:
        n = html.count(old)
        if n != 1:
            sys.exit(f'[LỖI] mốc neo "{label}" xuất hiện {n} lần (cần đúng 1). '
                     f"HTML đã đổi cấu trúc — cập nhật mốc trong tools/patch_html.py.")
        html = html.replace(old, new)
    marker = "<!-- Bản đã vá cho app Android bởi tools/patch_html.py — đừng sửa tay, hãy sửa file gốc rồi chạy lại script -->\n"
    html = html.replace("<!DOCTYPE html>\n", "<!DOCTYPE html>\n" + marker, 1)
    open(dst, "w", encoding="utf-8").write(html)
    print(f"OK: {src} -> {dst}  ({len(html):,} ký tự, {len(PATCHES)} chỗ vá)")


if __name__ == "__main__":
    main()
