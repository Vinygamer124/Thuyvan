/* onnx-export.js — ghi file .onnx bằng protobuf thuần JS (không cần thư viện, không cần mạng).
 *
 * Đồ thị xuất ra phản ánh đúng phần "mô hình" của Thủy Vân Học Máy (giống đồ thị .CTM):
 *   pattern = signal.raw / (sqrt(mean(signal.raw²)) + 1e-6)                  [3,16,16]
 *   mraw    = exp(clip(feat · mask.theta, -3, 3))                            [N,1]
 *   det{h}  = fold{h} · det{h}.W + det{h}.b          (h = 0..NH-1)           [N,1]
 *   mdet{i} = mfold{i} · mdet{i}.W + mdet{i}.b       (i = 0..NMH-1)          [N,1]   (W đã gộp bộ lọc hướng g⊛W)
 *   scan{h} = fold{h} · scan{h}.W + det{h}.b         (tuỳ chọn)              [N,256] điểm ở mọi độ lệch lưới (dy*16+dx)
 * Phần tiền xử lý (bản đồ cường độ, gấp phần dư thông cao → fold) và hậu xử lý (z-score) nằm ở mã JS của app,
 * được mô tả trong doc_string và metadata_props của file.
 *
 * Dùng: const bytes = ONNXW.build(model, {scan:true});  // Uint8Array
 */
(function (root) {
  'use strict';

  /* ---------- protobuf ---------- */
  function W() { this.b = new Uint8Array(256); this.n = 0; }
  W.prototype._need = function (k) {
    if (this.n + k <= this.b.length) return;
    let m = this.b.length * 2; while (m < this.n + k) m *= 2;
    const nb = new Uint8Array(m); nb.set(this.b.subarray(0, this.n)); this.b = nb;
  };
  W.prototype.byte = function (v) { this._need(1); this.b[this.n++] = v; };
  W.prototype.varint = function (v) {            // v >= 0, tới 2^53
    this._need(10);
    while (v >= 128) { this.b[this.n++] = (v % 128) | 128; v = Math.floor(v / 128); }
    this.b[this.n++] = v;
  };
  W.prototype.tag = function (f, wt) { this.varint(f * 8 + wt); };
  W.prototype.int = function (f, v) { this.tag(f, 0); this.varint(v); };
  W.prototype.raw = function (u8) { this._need(u8.length); this.b.set(u8, this.n); this.n += u8.length; };
  W.prototype.bytes = function (f, u8) { this.tag(f, 2); this.varint(u8.length); this.raw(u8); };
  W.prototype.str = function (f, s) { this.bytes(f, new TextEncoder().encode(s)); };
  W.prototype.msg = function (f, w) { this.bytes(f, w.done()); };
  W.prototype.done = function () { return this.b.subarray(0, this.n); };

  const FLOAT = 1;                                // TensorProto.DataType.FLOAT

  function tensor(name, dims, f32) {              // TensorProto
    const w = new W();
    for (const d of dims) w.int(1, d);
    w.int(2, FLOAT);
    w.str(8, name);
    w.bytes(9, new Uint8Array(f32.buffer, f32.byteOffset, f32.byteLength));   // raw_data, little-endian
    return w;
  }
  function valueInfo(name, dims) {                // ValueInfoProto, dims: số hoặc chuỗi (dim_param)
    const shape = new W();
    for (const d of dims) { const dm = new W(); if (typeof d === 'number') dm.int(1, d); else dm.str(2, d); shape.msg(1, dm); }
    const tt = new W(); tt.int(1, FLOAT); tt.msg(2, shape);
    const ty = new W(); ty.msg(1, tt);
    const vi = new W(); vi.str(1, name); vi.msg(2, ty);
    return vi;
  }
  function node(op, ins, outs, name, attrs) {     // NodeProto
    const w = new W();
    for (const i of ins) w.str(1, i);
    for (const o of outs) w.str(2, o);
    w.str(3, name);
    w.str(4, op);
    for (const a of attrs || []) {                // chỉ cần thuộc tính kiểu INT
      const aw = new W(); aw.str(1, a.name); aw.int(3, a.i); aw.int(20, 2);
      w.msg(5, aw);
    }
    return w;
  }
  const scalar = (name, v) => tensor(name, [], Float32Array.of(v));

  /* ---------- đồ thị ---------- */
  /* model = { pr:Float32Array(D), TH:Float32Array(NF), Wh:[Float32Array(DF)]*NH, Bd:Float32Array(NH),
   *           Wm:[...]*NMH (đã là trọng số hiệu dụng), Bm:Float32Array(NMH), meta:{...}, doc:string,
   *           T, NB }  */
  function build(model, opt) {
    opt = opt || {};
    const T = model.T || 16, TT = T * T, NB = model.NB || 2, D = 3 * TT, DF = NB * D;
    const NH = model.Wh.length, NMH = model.Wm.length, NF = model.TH.length;
    const nodes = [], inits = [], ins = [], outs = [];
    const need = (a, n, what) => { if (!a || a.length !== n) throw new Error('Sai kích thước ' + what + ': ' + (a && a.length) + ' ≠ ' + n); for (let i = 0; i < n; i++) if (!isFinite(a[i])) throw new Error('Giá trị không hợp lệ trong ' + what); };

    need(model.pr, D, 'signal.raw'); need(model.TH, NF, 'mask.theta');

    /* mẫu tín hiệu chuẩn hoá rms = 1 */
    inits.push(tensor('signal.raw', [3, T, T], Float32Array.from(model.pr)));
    inits.push(tensor('eps', [1], Float32Array.of(1e-6)));
    nodes.push(node('Mul', ['signal.raw', 'signal.raw'], ['sq'], 'sq'));
    nodes.push(node('ReduceMean', ['sq'], ['ms'], 'ms', [{ name: 'keepdims', i: 0 }]));
    nodes.push(node('Sqrt', ['ms'], ['rms'], 'rms'));
    nodes.push(node('Add', ['rms', 'eps'], ['den'], 'den'));
    nodes.push(node('Div', ['signal.raw', 'den'], ['pattern'], 'pattern'));
    outs.push(valueInfo('pattern', [3, T, T]));

    /* bản đồ cường độ thích nghi */
    ins.push(valueInfo('feat', ['N', NF]));
    inits.push(tensor('mask.theta', [NF, 1], Float32Array.from(model.TH)));
    inits.push(scalar('clip.min', -3)); inits.push(scalar('clip.max', 3));
    nodes.push(node('MatMul', ['feat', 'mask.theta'], ['mlin'], 'mlin'));
    nodes.push(node('Clip', ['mlin', 'clip.min', 'clip.max'], ['mclip'], 'mclip'));
    nodes.push(node('Exp', ['mclip'], ['mraw'], 'mraw'));
    outs.push(valueInfo('mraw', ['N', 1]));

    /* đầu dò thường */
    for (let h = 0; h < NH; h++) {
      need(model.Wh[h], DF, 'det' + h + '.W');
      ins.push(valueInfo('fold' + h, ['N', DF]));
      inits.push(tensor('det' + h + '.W', [DF, 1], Float32Array.from(model.Wh[h])));
      inits.push(tensor('det' + h + '.b', [1], Float32Array.of(model.Bd[h])));
      nodes.push(node('MatMul', ['fold' + h, 'det' + h + '.W'], ['det' + h + '.mm'], 'det' + h + '.mm'));
      nodes.push(node('Add', ['det' + h + '.mm', 'det' + h + '.b'], ['det' + h], 'det' + h));
      outs.push(valueInfo('det' + h, ['N', 1]));
    }
    /* đầu dò mờ chuyển động */
    for (let i = 0; i < NMH; i++) {
      need(model.Wm[i], DF, 'mdet' + i + '.W');
      ins.push(valueInfo('mfold' + i, ['N', DF]));
      inits.push(tensor('mdet' + i + '.W', [DF, 1], Float32Array.from(model.Wm[i])));
      inits.push(tensor('mdet' + i + '.b', [1], Float32Array.of(model.Bm[i])));
      nodes.push(node('MatMul', ['mfold' + i, 'mdet' + i + '.W'], ['mdet' + i + '.mm'], 'mdet' + i + '.mm'));
      nodes.push(node('Add', ['mdet' + i + '.mm', 'mdet' + i + '.b'], ['mdet' + i], 'mdet' + i));
      outs.push(valueInfo('mdet' + i, ['N', 1]));
    }
    /* quét 256 độ lệch lưới: ma trận tuần hoàn Wc[j, dy*16+dx] = W[b,c, (v+dy)&15, (u+dx)&15] */
    if (opt.scan) {
      for (let h = 0; h < NH; h++) {
        const Wd = model.Wh[h], Wc = new Float32Array(DF * TT);
        for (let b = 0; b < NB; b++) for (let c = 0; c < 3; c++) for (let v = 0; v < T; v++) for (let u = 0; u < T; u++) {
          const j = b * D + c * TT + v * T + u, row = j * TT;
          for (let dy = 0; dy < T; dy++) { const rj = b * D + c * TT + ((v + dy) & (T - 1)) * T; for (let dx = 0; dx < T; dx++) Wc[row + dy * T + dx] = Wd[rj + ((u + dx) & (T - 1))]; }
        }
        inits.push(tensor('scan' + h + '.W', [DF, TT], Wc));
        nodes.push(node('MatMul', ['fold' + h, 'scan' + h + '.W'], ['scan' + h + '.mm'], 'scan' + h + '.mm'));
        nodes.push(node('Add', ['scan' + h + '.mm', 'det' + h + '.b'], ['scan' + h], 'scan' + h));
        outs.push(valueInfo('scan' + h, ['N', TT]));
      }
    }

    const g = new W();
    for (const n of nodes) g.msg(1, n);
    g.str(2, 'thuy-van-hoc-may');
    for (const t of inits) g.msg(5, t);
    g.str(10, model.doc || '');
    for (const v of ins) g.msg(11, v);
    for (const v of outs) g.msg(12, v);

    const m = new W();
    m.int(1, 8);                                   // ir_version 8
    m.str(2, 'thuy-van-hoc-may');                  // producer_name
    m.str(3, String(model.version || '1'));
    m.str(6, model.doc || '');
    m.msg(7, g);
    const op = new W(); op.str(1, ''); op.int(2, 13); m.msg(8, op);   // opset 13 (ai.onnx)
    const meta = model.meta || {};
    for (const k of Object.keys(meta)) {
      const kv = new W(); kv.str(1, k); kv.str(2, typeof meta[k] === 'string' ? meta[k] : JSON.stringify(meta[k]));
      m.msg(14, kv);
    }
    return m.done().slice();
  }

  root.ONNXW = { build: build };
})(typeof window !== 'undefined' ? window : globalThis);
