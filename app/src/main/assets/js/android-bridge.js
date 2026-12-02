/* android-bridge.js — cầu nối giữa trang HTML "Thủy Vân Học Máy" và app Android (Kotlin).
 *
 * Được nạp NGAY SAU ct-model.js, TRƯỚC script chính của trang, nên phần trên cùng chạy trước `load()` của trang.
 * Phần giao diện chạy ở sự kiện window.load (khi mọi biến/hàm của trang đã có).
 * Mở file HTML trực tiếp trên trình duyệt (không có window.Android) vẫn chạy: chỉ bật phần "Xuất ONNX".
 */
(function () {
  'use strict';
  const A = window.Android || null;
  const NATIVE = !!(A && A.isNative && A.isNative());
  const PB = 3 * 48 * 48;                              // byte / ô ảnh: 3 kênh planar × 48×48
  const KEYS = ['ctWM4', 'ctWM4a', 'ctWM4z', 'ctWMw', 'ctWMzw', 'ctWMfz', 'ctWMpw'];
  const $q = (s) => document.querySelector(s);

  /* ===== 0. setTimeout(0) không bị WebView kìm 1 giây khi chạy nền (trang dùng setTimeout(loop,0) khi không có worker) ===== */
  if (NATIVE) {
    const st = window.setTimeout.bind(window), ch = new MessageChannel(), q = [];
    ch.port1.onmessage = () => { const f = q.shift(); if (f) f(); };
    window.setTimeout = function (fn, d) {
      if (typeof fn === 'function' && (d === undefined || d <= 1)) {
        const extra = Array.prototype.slice.call(arguments, 2);
        q.push(() => fn.apply(null, extra)); ch.port2.postMessage(0); return 1;
      }
      return st.apply(null, arguments);
    };
  }

  /* ===== 1. Bản sao mô hình trong bộ nhớ app (phòng khi WebView bị xoá dữ liệu); khôi phục TRƯỚC khi trang gọi load() ===== */
  if (NATIVE) {
    try { for (const k of KEYS) if (localStorage.getItem(k) == null) { const v = A.restore(k); if (v) localStorage.setItem(k, v); } } catch (e) { }
    const si = Storage.prototype.setItem, ri = Storage.prototype.removeItem;
    Storage.prototype.setItem = function (k, v) {
      si.call(this, k, v);
      if (this === window.localStorage && KEYS.indexOf(k) >= 0) { try { A.persist(k, String(v)); } catch (e) { } }
    };
    Storage.prototype.removeItem = function (k) {
      ri.call(this, k);
      if (this === window.localStorage && KEYS.indexOf(k) >= 0) { try { A.persist(k, ''); } catch (e) { } }
    };
  }

  /* ===== 2. Lưu file thật vào Download/ThuyVanHocMay (WebView không tự xử lý blob:) ===== */
  function b64(u8) {
    let s = ''; const n = u8.length;
    for (let i = 0; i < n; i += 0x8000) s += String.fromCharCode.apply(null, u8.subarray(i, i + 0x8000));
    return btoa(s);
  }
  let toastEl = null, toastT = 0;
  function toast(msg) {
    if (!toastEl) {
      toastEl = document.createElement('div');
      toastEl.style.cssText = 'position:fixed;left:12px;right:12px;bottom:calc(18px + env(safe-area-inset-bottom));z-index:99;padding:10px 12px;border-radius:12px;background:#16130f;border:1px solid #d4a24c;color:#ece4d6;font-size:13px;text-align:center;display:none';
      document.body.appendChild(toastEl);
    }
    toastEl.textContent = msg; toastEl.style.display = 'block';
    clearTimeout(toastT); toastT = setTimeout(() => { toastEl.style.display = 'none'; }, 4500);
  }
  function saveBytes(name, mime, u8) {
    if (NATIVE) {
      const r = String(A.saveFile(name, mime, b64(u8)));
      return r.indexOf('OK:') === 0 ? 'Đã lưu: ' + r.slice(3) : 'Không lưu được: ' + r.replace(/^ERR:/, '');
    }
    const url = URL.createObjectURL(new Blob([u8], { type: mime })), a = document.createElement('a');
    a.href = url; a.download = name; document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 4000);
    return 'Đã tải ' + name;
  }
  if (NATIVE) {
    const origClick = HTMLAnchorElement.prototype.click;
    const grab = async (a) => {
      try {
        const blob = await (await fetch(a.href)).blob(), u8 = new Uint8Array(await blob.arrayBuffer());
        toast(saveBytes(a.download || 'file', blob.type || 'application/octet-stream', u8));
      } catch (e) { toast('Không lưu được: ' + (e && e.message || e)); }
    };
    HTMLAnchorElement.prototype.click = function () {
      if (this.download && /^blob:/.test(this.href)) { grab(this); return; }
      return origClick.call(this);
    };
    document.addEventListener('click', (e) => {
      const a = e.target && e.target.closest && e.target.closest('a[download]');
      if (a && /^blob:/.test(a.href)) { e.preventDefault(); grab(a); }
    }, true);
  }

  /* ===== 3. Ngân hàng ô ảnh thật ===== */
  const CAP = 1536, FIRST = 512, STEP = 192, EVERY = 30000;
  const ring = new Uint8Array(CAP * PB);
  let nIn = 0, pos = 0, busy = false, fails = 0, last = null, usedTotal = 0, again = 0;
  const cfg = { useReal: true, realFrac: 85, autoBg: true, onlyCharging: false, autoCharge: false, autoStart: false };
  if (NATIVE) { try { Object.assign(cfg, JSON.parse(A.getSettings())); } catch (e) { } }
  const frac = () => (cfg.useReal ? cfg.realFrac / 100 : 0);

  function sendAll() {
    if (!last) return;
    for (const w of pool) { try { w.postMessage({ bank: last.ab, bn: last.n, bf: last.f }); } catch (e) { } }
  }
  function publish() {
    const ab = nIn ? ring.buffer.slice(0, nIn * PB) : new ArrayBuffer(0);
    last = { ab: ab, n: nIn, f: frac() };
    RB.set(ab, nIn, last.f);
    sendAll();
  }
  function sendFrac() {
    const f = frac(); RB.frac = f; if (last) last.f = f;
    for (const w of pool) { try { w.postMessage({ bf: f }); } catch (e) { } }
  }
  async function pull(count) {
    if (!NATIVE || !cfg.useReal) return 0;
    if (busy) { again = Math.max(again, count); return 0; }
    busy = true;
    try {
      const r = await fetch('/bank/' + count, { cache: 'no-store' });
      const u8 = new Uint8Array(await r.arrayBuffer()), k = Math.floor(u8.length / PB);
      if (!k) { fails++; return 0; }
      fails = 0;
      for (let i = 0; i < k; i++) { ring.set(u8.subarray(i * PB, (i + 1) * PB), pos * PB); pos = (pos + 1) % CAP; if (nIn < CAP) nIn++; }
      usedTotal += k; publish(); return k;
    } catch (e) { fails++; return 0; }
    finally { busy = false; renderBank(); if (again) { const c = again; again = 0; pull(c); } }
  }
  function reloadBank() { nIn = 0; pos = 0; publish(); renderBank(); return pull(FIRST); }
  window.__ctRB = { reload: reloadBank };

  /* worker mới tạo → gửi ngay ngân hàng hiện có (tin nhắn được xếp hàng tới khi worker sẵn sàng) */
  function wrapSetPool() {
    const sp0 = window.setPool;
    if (typeof sp0 !== 'function') return;
    window.setPool = function () { const r = sp0.apply(this, arguments); sendAll(); return r; };
  }

  /* ===== 4. Giao diện ===== */
  const fmt = (n) => (n == null ? '–' : Number(n).toLocaleString('vi-VN'));
  function renderBank() {
    const el = $q('#rbInfo'); if (!el) return;
    let st = {}; try { st = JSON.parse(A.bankStats()); } catch (e) { }
    $q('#rbLib').textContent = fmt(st.library); $q('#rbUsed').textContent = fmt(st.used); $q('#rbBank').textContent = fmt(nIn);
    $q('#rbOn').checked = !!cfg.useReal;
    const perm = st.perm || 'denied';
    $q('#rbPerm').style.display = perm === 'granted' ? 'none' : '';
    let msg = '';
    if (!cfg.useReal) msg = 'Đang tắt — huấn luyện bằng ảnh tổng hợp như bản gốc.';
    else if (perm === 'denied') msg = '<span class="er">Chưa có quyền đọc ảnh.</span> Bấm “Cấp quyền ảnh” để dùng thư viện của bạn.';
    else if (perm === 'partial') msg = '<span class="er">Chỉ truy cập một phần ảnh</span> (bạn đã chọn ảnh giới hạn). Cấp toàn bộ để học đa dạng hơn.';
    else if (!st.library) msg = 'Không thấy ảnh nào' + (st.albums ? ' trong ' + st.albums + ' album đã chọn' : '') + '.';
    else if (!nIn) msg = (fails ? '<span class="er">Chưa lấy được mẫu — đang thử lại.</span>' : 'Đang lấy mẫu từ thư viện…');
    else msg = '<span class="ok">Đang dùng ảnh thật</span> · ' + (st.albums ? st.albums + ' album' : 'tất cả album') + ' · ảnh nhúng của app (thuy-van-*) tự được bỏ qua.';
    el.innerHTML = msg;
  }
  function renderBg() {
    const go = $q('#bgGo'); if (!go) return;
    let on = false; try { on = !!A.isBackground(); } catch (e) { }
    go.textContent = on ? '⏹ Dừng chạy ngầm' : '▶ Chạy ngầm có thông báo';
    go.classList.toggle('o', on);
    let bat = true; try { bat = !!A.isIgnoringBattery(); } catch (e) { }
    $q('#bgBat').style.display = bat ? 'none' : '';
    $q('#bgInfo').innerHTML = on ? '<span class="ok">Đang chạy ngầm</span> — có thể thoát app, tiến độ hiện trên thanh thông báo.'
      : 'Giữ huấn luyện chạy khi thoát app hoặc tắt màn hình, kèm thông báo tiến độ và nút Dừng.';
  }
  const chk = (id, label) => '<label class="note" style="display:block;margin-top:6px"><input type="checkbox" id="' + id + '"> ' + label + '</label>';
  function buildUI() {
    const first = $q('#train > .card');
    if (NATIVE && first) {
      const c1 = document.createElement('div'); c1.className = 'card'; c1.id = 'rbCard';
      c1.innerHTML = '<h3>ẢNH THẬT TỪ THƯ VIỆN</h3>'
        + '<div class="note" style="margin:0 0 8px">Nền huấn luyện là ô ảnh 48×48 cắt từ ảnh của bạn ở độ phân giải gốc (thu về tối đa 2560px như lúc nhúng). Ảnh chỉ xử lý trong máy, app không có quyền mạng.</div>'
        + '<label class="note"><input type="checkbox" id="rbOn"> Dùng ảnh thật từ thư viện</label>'
        + '<div class="note" style="margin-top:8px">Tỉ lệ ảnh thật: <b id="rbFv">85</b>% <input type="range" id="rbF" min="0" max="100" step="5" value="85"></div>'
        + '<div class="kv" style="margin-top:8px"><div><b id="rbLib">–</b><span>ảnh trong thư viện</span></div><div><b id="rbUsed">–</b><span>mẫu đã lấy</span></div><div><b id="rbBank">0</b><span>ô trong ngân hàng</span></div></div>'
        + '<div class="note" id="rbInfo" style="margin-top:8px"></div>'
        + '<div class="row" style="margin-top:8px"><button class="btn o" id="rbPerm">Cấp quyền ảnh</button><button class="btn o" id="rbAlb">Chọn album…</button><button class="btn o" id="rbRef">Làm mới mẫu</button></div>';
      const c2 = document.createElement('div'); c2.className = 'card'; c2.id = 'bgCard';
      c2.innerHTML = '<h3>CHẠY NGẦM &amp; THÔNG BÁO</h3>'
        + '<div class="row"><button class="btn" id="bgGo">▶ Chạy ngầm có thông báo</button></div>'
        + '<div class="note" id="bgInfo" style="margin-top:8px"></div>'
        + chk('bgLeave', 'Tự chuyển sang chạy ngầm khi thoát app lúc đang huấn luyện')
        + chk('bgChg', 'Chỉ huấn luyện khi đang sạc (tự dừng khi rút sạc / pin yếu)')
        + chk('bgAuto', 'Tự chạy khi cắm sạc (kiểm tra định kỳ, cần tắt tối ưu pin)')
        + chk('bgOpen', 'Tự bắt đầu huấn luyện mỗi khi mở app')
        + '<div class="row" style="margin-top:8px"><button class="btn o" id="bgBat">Tắt tối ưu pin cho app</button></div>'
        + '<div class="note" style="margin-top:6px">Máy Xiaomi/Oppo/Vivo/Samsung đôi khi cần thêm “Tự khởi động” hoặc “Không hạn chế nền” trong Cài đặt → Ứng dụng.</div>';
      first.after(c1, c2);

      $q('#rbOn').onchange = (e) => { cfg.useReal = e.target.checked; A.setSetting('useReal', String(cfg.useReal)); if (cfg.useReal && !nIn) reloadBank(); else { sendFrac(); renderBank(); } };
      let ft = 0;
      $q('#rbF').value = cfg.realFrac; $q('#rbFv').textContent = cfg.realFrac;
      $q('#rbF').oninput = (e) => { cfg.realFrac = +e.target.value; $q('#rbFv').textContent = cfg.realFrac; clearTimeout(ft); ft = setTimeout(() => { A.setSetting('realFrac', String(cfg.realFrac)); sendFrac(); }, 300); };
      $q('#rbPerm').onclick = () => A.requestPhotoPermission();
      $q('#rbAlb').onclick = () => A.pickAlbums();
      $q('#rbRef').onclick = () => reloadBank();
      $q('#bgGo').onclick = () => { let on = false; try { on = !!A.isBackground(); } catch (e) { } if (on) A.stopBackground(); else A.startBackground(); setTimeout(renderBg, 400); };
      $q('#bgBat').onclick = () => A.requestIgnoreBattery();
      const bind = (id, key) => { const el = $q(id); el.checked = !!cfg[key]; el.onchange = (e) => { cfg[key] = e.target.checked; A.setSetting(key, String(cfg[key])); }; };
      bind('#bgLeave', 'autoBg'); bind('#bgChg', 'onlyCharging'); bind('#bgAuto', 'autoCharge'); bind('#bgOpen', 'autoStart');
    }
    /* Xuất ONNX: gắn vào khung "Mô hình" có sẵn */
    const det = Array.prototype.slice.call(document.querySelectorAll('details.card')).find((d) => /Mô hình/.test((d.querySelector('summary') || {}).textContent || ''));
    if (det) {
      const box = document.createElement('div');
      box.style.cssText = 'margin-top:10px;border-top:1px solid var(--b);padding-top:10px';
      box.innerHTML = '<div class="row"><button class="btn" id="oDown">⬇ Xuất ONNX</button><label class="note"><input type="checkbox" id="oScan" checked> Gồm quét 256 độ lệch (+4,7 MB)</label></div>'
        + '<div class="note" id="oInfo" style="margin-top:8px">ONNX chứa mẫu tín hiệu, bản đồ cường độ và các đầu dò đã huấn luyện (suy luận). Muốn huấn luyện tiếp thì dùng .CTM.</div>';
      det.appendChild(box);
      $q('#oDown').onclick = exportOnnx;
    }
  }

  /* ===== 5. Xuất ONNX ===== */
  const ONNX_DOC = 'Thủy Vân Học Máy — phần mô hình đã huấn luyện (chỉ suy luận).\n'
    + 'Đầu ra: pattern[3,16,16] = mẫu tín hiệu chuẩn hoá rms=1; mraw = exp(clip(feat·theta,-3,3)).\n'
    + 'feat (NF=4 cột) tại mỗi điểm ảnh: [ln(1+σ5x5/3)-1, ln(1+|∇|/3)-1, (L-128)/128, ((L-128)/128)²-0.33] với L là độ sáng; bản đồ m = min(MMAX, mraw/ν), mean(mraw²·V)=ν².\n'
    + 'fold{h}: vector DF=2×768 do app gấp phần dư thông cao (ảnh − box blur bán kính HR[h]) có trọng số m theo ô 16×16 (khối 0 tuyến tính, khối 1 bị chặn mềm); det{h} = fold{h}·W + b.\n'
    + 'scan{h} (nếu có): điểm tại mọi 256 độ lệch lưới, chỉ số dy*16+dx. z = (s[k]-mean)/std với k = argmax; mean/std tính trên 256 ô trừ ô 3×3 quanh đỉnh (khoảng cách vòng). Có thủy vân nếu z ≥ ngưỡng (xem metadata zthr/zgeo/zsyn/...).\n'
    + 'mdet{i}: đầu dò mờ chuyển động (i = nhóm hướng·ML + nhóm độ dài); trọng số đã gộp bộ lọc hướng (g⊛W) nên nhận fold thường.\n'
    + 'Chưa gồm: 8 phép đối xứng (lật/xoay 90°) của đầu dò — hoán vị chỉ số W theo ô 16×16; bước dò xoay/tỉ lệ. Mã tham chiếu: hàm maskMap/detPrep/foldHead/analyse trong index.html.';
  async function exportOnnx() {
    const info = $q('#oInfo'), btn = $q('#oDown');
    btn.disabled = true; info.textContent = 'Đang đóng gói…';
    await new Promise((r) => setTimeout(r, 30));
    try {
      const eff = [];
      for (let i = 0; i < NMH; i++) { const a = new Float32Array(DF); mbEff(Wm[i], i, a); eff.push(a); }
      const model = {
        pr: pr, TH: TH, Wh: Wh, Bd: Bd, Wm: eff, Bm: Bm, T: T, NB: NB, version: '1', doc: ONNX_DOC,
        meta: {
          app: 'thuy-van-hoc-may', format: 'inference', layout: 3, T: T, D: D, NB: NB, NH: NH, HR: HR, AL: AL, MMAX: MMAX, NF: NF,
          NMH: NMH, MD: MD, ML: ML, MLB: MLB, MLR: MLR, MHRi: MHRi, steps: steps, acc: Array.from(acc), cats: CATS,
          zthr: ZTHR, zgeo: ZGEO, zsyn: ZSYN, zl1: ZL1, zsy2: ZSY2, zl2: ZL2, zmb: ZMB,
          feat_order: 'ln(1+sd5x5/3)-1, ln(1+grad/3)-1, (L-128)/128, ((L-128)/128)^2-0.33',
          motion_weights: 'effective (direction filter g (*) W already folded in)', savedAt: new Date().toISOString()
        }
      };
      const bytes = ONNXW.build(model, { scan: $q('#oScan').checked });
      const msg = saveBytes('thuy-van-hoc-may-' + steps + '.onnx', 'application/octet-stream', bytes);
      info.innerHTML = '<b>' + (bytes.length / 1048576).toFixed(2) + ' MB</b> · ' + steps + ' bước · ' + msg; toast(msg);
    } catch (e) { info.textContent = 'Lỗi khi xuất ONNX: ' + (e && e.message || e); }
    btn.disabled = false;
  }

  /* ===== 6. Tiến độ → thông báo, điều khiển từ native ===== */
  let lastPush = 0, lastMile = 0, lastBgPull = 0;
  function status() {
    const rs = (typeof rateStat === 'function') ? rateStat() : null;
    return {
      steps: steps, ma: meanAcc(), acc: rs ? rs.acc : null, fp: rs ? rs.fp : null, fn: rs ? rs.fn : null,
      speed: +($q('#vSpeed') || {}).textContent || 0, running: !!running, real: nIn, frac: Math.round(frac() * 100)
    };
  }
  window.__ctBg = {
    start: function () { if (!running) $q('#bRun').click(); return !!running; },
    stop: function () { if (running) $q('#bRun').click(); try { save(); } catch (e) { } return !!running; },
    status: function () { return JSON.stringify(status()); }
  };
  window.__ctUI = { refresh: function () { renderBank(); renderBg(); } };
  /* Trang ẩn (chạy nền): bỏ vẽ giao diện để luồng chính dành cho gộp gradient; hiện lại thì vẽ bù */
  function wrapBackgroundUI() {
    const ui0 = window.ui;
    if (typeof ui0 !== 'function') return;
    window.ui = function () { if (document.hidden) return; return ui0.apply(this, arguments); };
    document.addEventListener('visibilitychange', function () { if (!document.hidden) { try { ui0(); renderBank(); } catch (e) { } } });
  }
  function wrapTick() {
    const t0 = window.tick;
    if (!NATIVE || typeof t0 !== 'function') return;
    window.tick = function () {
      t0.apply(this, arguments);
      const now = Date.now();
      if (document.hidden) {
        /* chạy nền: không dựng ảnh xem trước (worker 0 làm thêm -> cả vòng phải chờ) */
        try { wantPrev = false; } catch (e) { }
        /* setInterval bị kìm khi trang ẩn -> nạp ảnh thật ngay từ nhịp huấn luyện */
        if (cfg.useReal && running && now - lastBgPull > EVERY) { lastBgPull = now; pull(nIn ? STEP : FIRST); }
      }
      if (now - lastPush > 2000) {
        lastPush = now;
        try {
          A.progress(JSON.stringify(status()));
          const m = Math.floor(steps / 10000);
          if (m > lastMile) { if (lastMile > 0) A.milestone('Đã huấn luyện ' + fmt(m * 10000) + ' bước · độ chính xác TB ' + Math.round(meanAcc() * 100) + '%'); lastMile = m; }
        } catch (e) { }
      }
    };
    lastMile = Math.floor(steps / 10000);
  }

  /* ===== khởi động ===== */
  window.addEventListener('load', function () {
    try { buildUI(); } catch (e) { console.log('bridge UI: ' + e); }
    if (!NATIVE) return;
    wrapSetPool(); wrapTick(); wrapBackgroundUI();
    const run = $q('#bRun');
    if (run) run.addEventListener('click', () => { try { A.trainState(!!running); } catch (e) { } });
    renderBank(); renderBg();
    setInterval(() => { renderBg(); if (!cfg.useReal) return; if (!nIn) pull(FIRST); else if (running) pull(STEP); else renderBank(); }, EVERY);
    setInterval(renderBg, 3000);
    if (cfg.useReal) pull(FIRST);
    if (cfg.autoStart && !running) setTimeout(() => { if (!running && $q('#bRun')) $q('#bRun').click(); }, 3000);
    try { A.pageReady(); } catch (e) { }
  });
})();
