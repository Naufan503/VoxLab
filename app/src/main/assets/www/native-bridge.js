// Jembatan WebView <-> Android: error log, simpan file (blob), panel Voice Conversion.
(() => {
  const A = window.Android; if (!A) return;
  addEventListener('error', e => A.jsError(e.message + ' @' + (e.filename || '') + ':' + e.lineno));
  addEventListener('unhandledrejection', e => A.jsError('Promise: ' + ((e.reason && e.reason.stack) || e.reason)));

  // <a download> dari blob tidak jalan di WebView -> simpan lewat native ke Download/VoxLab
  const origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (this.download && this.href.startsWith('blob:')) { saveBlob(this.href, this.download); return; }
    return origClick.call(this);
  };
  async function saveBlob(url, name) {
    try {
      const b = await (await fetch(url)).blob(); const S = 786432;
      A.beginSave(name, b.type || 'application/octet-stream');
      for (let i = 0; i < b.size; i += S)
        A.chunk(await new Promise(r => { const f = new FileReader(); f.onload = () => r(f.result.split(',')[1]); f.readAsDataURL(b.slice(i, i + S)); }));
      A.endSave();
    } catch (e) { A.jsError('saveBlob ' + e); }
  }

  const st = document.createElement('style');
  st.textContent = `.vxb{position:fixed;right:8px;z-index:99998;border:0;border-radius:20px;padding:8px 12px;background:#222d;color:#fff;font:600 12px sans-serif}
  #vxp{position:fixed;inset:0;z-index:99999;background:#000c;display:none;overflow:auto;padding:16px;color:#eee;font:14px sans-serif}
  #vxp .c{max-width:480px;margin:auto;background:#1b1b22;border-radius:14px;padding:16px}
  #vxp button,#vxp select,#vxp input{font:inherit;padding:8px;border-radius:8px;border:1px solid #555;background:#2a2a33;color:#eee}
  #vxp .r{display:flex;gap:8px;align-items:center;margin:10px 0;flex-wrap:wrap} #vxp small{opacity:.7}
  #vxp progress{width:100%}`;
  document.head.appendChild(st);

  const btn = document.createElement('button'); btn.className = 'vxb'; btn.style.top = '45%'; btn.textContent = '🎙 VC';
  const bug = document.createElement('button'); bug.className = 'vxb'; bug.style.top = '52%'; bug.textContent = '🐞'; bug.onclick = () => A.openCrash();
  const pan = document.createElement('div'); pan.id = 'vxp';
  pan.innerHTML = `<div class="c"><b>Voice Conversion (RVC · offline)</b>
  <div class="r"><button id="vxH">Import HuBERT/ContentVec .onnx</button><small id="vxHs"></small></div>
  <div class="r"><button id="vxV">Import model suara RVC .onnx</button><small id="vxVs"></small></div>
  <div class="r">Sample rate model <select id="vxSr"><option>32000</option><option selected>40000</option><option>48000</option></select>
  Pitch (st) <input id="vxSt" type="number" value="0" step="1" style="width:70px"></div>
  <div class="r"><button id="vxS">Pilih audio sumber (vokal bersih)</button><small id="vxSs"></small></div>
  <div class="r"><button id="vxGo">Konversi</button><button id="vxX">Tutup</button></div>
  <progress id="vxP" max="100" value="0"></progress><div id="vxM"><small>Sumber harus vokal bersih (tanpa musik/reverb) untuk hasil terbaik.</small></div></div>`;
  document.body.append(btn, bug, pan);
  const $ = id => pan.querySelector('#' + id);
  const mb = n => n ? (n / 1048576).toFixed(0) + ' MB ✓' : 'belum ada';
  function refresh() { const s = JSON.parse(A.status()); $('vxHs').textContent = mb(s.hubert); $('vxVs').textContent = mb(s.voice); $('vxSs').textContent = s.src || 'belum dipilih'; bug.style.display = A.hasCrash() ? '' : 'none'; }
  btn.onclick = () => { refresh(); pan.style.display = 'block'; };
  $('vxX').onclick = () => pan.style.display = 'none';
  $('vxH').onclick = () => A.importModel('hubert'); $('vxV').onclick = () => A.importModel('voice'); $('vxS').onclick = () => A.pickSource();
  $('vxGo').onclick = () => { $('vxM').textContent = 'Memulai…'; A.convert(parseFloat($('vxSt').value) || 0, parseInt($('vxSr').value)); };
  window.__vc = { ev(t, m) {
    if (t === 'progress') { const [p, x] = m.split('|'); $('vxP').value = +p; $('vxM').textContent = x; }
    else if (t === 'done') { $('vxP').value = 100; $('vxM').textContent = 'Selesai → ' + m; }
    else if (t === 'error') { $('vxM').textContent = '⚠ ' + m; bug.style.display = ''; }
    else refresh();
  } };
  refresh();
})();
