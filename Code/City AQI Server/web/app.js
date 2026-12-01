// Central AQI server page: the live map the buses build together, and what each bus reports (never its video).
// No libraries. Polls /api/live once a second; buses glide between updates.

const COLORS = ['#22c55e', '#a6d84a', '#ffcc00', '#ff9500', '#ff3b30', '#a2213e'];
const NAMES = ['Good', 'Satisfactory', 'Moderate', 'Poor', 'Very Poor', 'Severe'];
// each bus is its own node: a colour of its own for its ring and trail (the dot's fill stays its AQI class)
const BUS_COLORS = ['#4c8dff', '#ff5fa2', '#00d1c1', '#b57bff', '#ffd23f', '#ff7a45', '#7ee081', '#5ad1ff', '#f0a6ff',
  '#c9a26b', '#ff4d6d', '#9aa5ff', '#3fe0a0', '#ffa94d', '#e0e0e0'];
const busNo = b => parseInt(String(b).replace(/\D/g, '')) || 0;
const busColor = bus => BUS_COLORS[(busNo(bus) + BUS_COLORS.length - 1) % BUS_COLORS.length];
const clsColor = c => (c != null && c >= 0 ? COLORS[c] : '#8b97b5');
const TILE = 256;

const canvas = document.getElementById('map');
const ctx = canvas.getContext('2d');
let view = { lat: 17.4448, lon: 78.3482, zoom: 16 };
let live = null, selected = null, cell = null, selBus = null;
const tiles = new Map();
const shown = new Map();          // bus -> {lat, lon, fromLat, fromLon, at}
const busXY = new Map();          // bus -> where it was last drawn on screen, for clicks
let seenFeed = new Set();

// ---- Web Mercator ----
const wx = (lon, z) => (lon + 180) / 360 * TILE * 2 ** z;
const wy = (lat, z) => { const s = Math.sin(lat * Math.PI / 180); return (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * TILE * 2 ** z; };
const lonOf = (x, z) => x / (TILE * 2 ** z) * 360 - 180;
const latOf = (y, z) => { const n = Math.PI - 2 * Math.PI * y / (TILE * 2 ** z); return 180 / Math.PI * Math.atan(0.5 * (Math.exp(n) - Math.exp(-n))); };
const size = () => ({ w: canvas.clientWidth, h: canvas.clientHeight });
const sx = lon => wx(lon, view.zoom) - wx(view.lon, view.zoom) + size().w / 2;
const sy = lat => wy(lat, view.zoom) - wy(view.lat, view.zoom) + size().h / 2;
// only the blocks a bus drove through: buses drive on roads, so the map follows the roads
const roadCells = () => (live ? live.cells.filter(c => c.n > 0) : []);

function tile(z, x, y) {
  const key = `${z}/${x}/${y}`;
  let t = tiles.get(key);
  if (!t) {
    t = new Image();
    t.src = `https://tile.openstreetmap.org/${key}.png`;
    tiles.set(key, t);
    if (tiles.size > 500) tiles.delete(tiles.keys().next().value);
  }
  return t;
}

function draw() {
  const { w, h } = size(), dpr = window.devicePixelRatio || 1;
  if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) { canvas.width = Math.round(w * dpr); canvas.height = Math.round(h * dpr); }
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.fillStyle = '#1a2235';
  ctx.fillRect(0, 0, w, h);
  // the zoom can be in between levels: draw the tiles of the level below, scaled up
  const z = Math.min(19, Math.floor(view.zoom)), k = 2 ** (view.zoom - z), ts = TILE * k, n = 2 ** z;
  const cx = wx(view.lon, view.zoom), cy = wy(view.lat, view.zoom);
  ctx.save();
  ctx.filter = 'saturate(0.35) brightness(0.92)';
  for (let tx = Math.floor((cx - w / 2) / ts); tx <= Math.floor((cx + w / 2) / ts); tx++)
    for (let ty = Math.floor((cy - h / 2) / ts); ty <= Math.floor((cy + h / 2) / ts); ty++) {
      if (ty < 0 || ty >= n) continue;
      const img = tile(z, ((tx % n) + n) % n, ty);
      if (img.complete && img.naturalWidth) ctx.drawImage(img, Math.floor(tx * ts - cx + w / 2), Math.floor(ty * ts - cy + h / 2), Math.ceil(ts) + 1, Math.ceil(ts) + 1);
    }
  ctx.restore();
  ctx.fillStyle = live && live.buses.length ? 'rgba(11,18,32,0.45)' : 'rgba(11,18,32,0.18)';   // unread city stays dark
  ctx.fillRect(0, 0, w, h);
  if (!live) return;

  // the 100 m blocks: colour = class, how solid = how sure
  for (const c of roadCells()) {
    const x0 = sx(c.sw[1]), x1 = sx(c.ne[1]), y0 = sy(c.ne[0]), y1 = sy(c.sw[0]);
    if (x1 < 0 || x0 > w || y1 < 0 || y0 > h) continue;
    ctx.globalAlpha = 0.45 + 0.5 * c.conf;
    ctx.fillStyle = COLORS[c.cat];
    ctx.fillRect(x0 + 1, y0 + 1, x1 - x0 - 2, y1 - y0 - 2);
    ctx.globalAlpha = 1;
    ctx.strokeStyle = 'rgba(255,255,255,0.5)';
    ctx.lineWidth = 1;
    ctx.strokeRect(x0 + 1.5, y0 + 1.5, x1 - x0 - 3, y1 - y0 - 3);
    if (selected === c.id) {
      ctx.strokeStyle = '#ffffff';
      ctx.lineWidth = 3;
      ctx.strokeRect(x0, y0, x1 - x0, y1 - y0);
    }
  }

  // buses: their own-colour trail, a dot on the road, and a line out to a 'Bus N' box placed where it covers nothing
  const now = performance.now(), pos = [];
  for (const b of live.buses) {
    const s = shown.get(b.bus);
    if (!s) continue;
    const f = Math.min(1, (now - s.at) / 1000);
    const lat = s.fromLat + (s.lat - s.fromLat) * f, lon = s.fromLon + (s.lon - s.fromLon) * f;
    const bc = busColor(b.bus), sel = b.bus === selBus;
    if (b.trail && b.trail.length > 1) {
      ctx.beginPath();
      b.trail.forEach((p, i) => (i ? ctx.lineTo(sx(p[1]), sy(p[0])) : ctx.moveTo(sx(p[1]), sy(p[0]))));
      ctx.lineTo(sx(lon), sy(lat));
      ctx.strokeStyle = bc;
      ctx.globalAlpha = sel ? 0.95 : 0.6;
      ctx.lineWidth = sel ? 4 : 2.5;
      ctx.lineJoin = 'round';
      ctx.stroke();
      ctx.globalAlpha = 1;
    }
    pos.push({ b, x: sx(lon), y: sy(lat), bc, sel });
  }
  ctx.font = 'bold 13px Inter, Segoe UI, Arial';
  const boxes = pos.map(p => ({ x0: p.x - 7, y0: p.y - 7, x1: p.x + 7, y1: p.y + 7 }));   // the dots are taken
  const hit = (r) => boxes.some(q => r.x0 < q.x1 && r.x1 > q.x0 && r.y0 < q.y1 && r.y1 > q.y0);
  for (const p of pos) {
    const tw = ctx.measureText(p.b.bus).width + 18, th = 24;
    const at = k => { const [dx, dy] = LABEL_SPOTS[k]; return { x0: p.x + dx - (dx < 0 ? tw : dx === 0 ? tw / 2 : 0), y0: p.y + dy - th / 2, w: tw }; };
    const box = k => { const o = at(k); return { x0: o.x0 - 3, y0: o.y0 - 3, x1: o.x0 + tw + 3, y1: o.y0 + th + 3 }; };
    let k = labelSpot.get(p.b.bus) ?? 0;                     // keep last frame's spot unless it now covers something
    if (hit(box(k))) { const free = LABEL_SPOTS.findIndex((_, i) => !hit(box(i))); k = free >= 0 ? free : k; }
    labelSpot.set(p.b.bus, k);
    boxes.push(box(k));
    const o = at(k), cx = o.x0 + tw / 2, cy = o.y0 + th / 2;
    const ex = Math.max(o.x0, Math.min(o.x0 + tw, p.x)), ey = Math.max(o.y0, Math.min(o.y0 + th, p.y));   // nearest edge of the box
    p.box = { o, tw, th, cx, cy, ex: cx + (ex - cx) * 0.98, ey: cy + (ey - cy) * 0.98 };
  }
  for (const p of pos) {                                    // leader lines under the boxes
    ctx.globalAlpha = p.b.online ? 1 : 0.4;
    ctx.beginPath(); ctx.moveTo(p.x, p.y); ctx.lineTo(p.box.ex, p.box.ey);
    ctx.strokeStyle = '#ffffff'; ctx.lineWidth = p.sel ? 2.5 : 1.5; ctx.stroke();
  }
  for (const p of pos) {
    const { o, tw, th, cx, cy } = p.box;
    ctx.globalAlpha = p.b.online ? 1 : 0.4;
    ctx.beginPath(); ctx.arc(p.x, p.y, 7, 0, 2 * Math.PI); ctx.fillStyle = '#ffffff'; ctx.fill();          // the bus on the road
    ctx.beginPath(); ctx.arc(p.x, p.y, 4.5, 0, 2 * Math.PI); ctx.fillStyle = p.bc; ctx.fill();
    ctx.shadowColor = 'rgba(0,0,0,0.45)'; ctx.shadowBlur = 6;
    ctx.beginPath(); ctx.roundRect(o.x0, o.y0, tw, th, 6); ctx.fillStyle = '#0b1220'; ctx.fill();
    ctx.shadowBlur = 0;
    ctx.strokeStyle = p.sel ? '#ffffff' : p.bc; ctx.lineWidth = 2; ctx.stroke();
    ctx.fillStyle = p.bc; ctx.beginPath(); ctx.roundRect(o.x0 + 5, o.y0 + 6, 4, th - 12, 2); ctx.fill();
    ctx.fillStyle = '#ffffff'; ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
    ctx.fillText(p.b.bus, cx + 3, cy + 0.5);
    busXY.set(p.b.bus, [cx, cy, tw / 2 + 2, th / 2 + 2, p.x, p.y]);     // the box (centre, half-size) and the dot, for clicks
    ctx.globalAlpha = 1;
  }
}

// where a bus's box can sit, relative to its dot (dx, dy to the box's near edge): out along a short line, as in a callout
const LABEL_SPOTS = [[34, -34], [-34, -34], [34, 34], [-34, 34], [44, 0], [-44, 0], [0, -44], [0, 44],
  [60, -60], [-60, -60], [60, 60], [-60, 60], [80, 0], [-80, 0], [0, -76], [0, 76]];
const labelSpot = new Map();

// the ride: everything the buses drove and read, so the map shows only that part of the city
function rideBounds() {
  const lats = [], lons = [];
  for (const b of live.buses) for (const p of (b.trail || []).concat([[b.lat, b.lon]])) { lats.push(p[0]); lons.push(p[1]); }
  for (const c of roadCells()) { lats.push(c.sw[0], c.ne[0]); lons.push(c.sw[1], c.ne[1]); }
  if (!lats.length) return null;
  return { s: Math.min(...lats), n: Math.max(...lats), w: Math.min(...lons), e: Math.max(...lons) };
}

let follow = true, minZoom = 12;          // follow = keep the whole ride in view until the user moves the map
const zoomFor = (r, f) => { const { w, h } = size(); return Math.log2(Math.min(w * f / Math.max(1e-9, wx(r.e, 0) - wx(r.w, 0)), h * f / Math.max(1e-9, wy(r.s, 0) - wy(r.n, 0)))); };

function fit() {
  const r = live && rideBounds();
  if (!r) return;
  view.lat = (r.s + r.n) / 2;
  view.lon = (r.w + r.e) / 2;
  view.zoom = Math.max(12, Math.min(18, zoomFor(r, 0.88)));
  minZoom = Math.max(12, view.zoom - 1);
}

// keep the map on the ride: no zooming far out and no panning away from it
function clampView() {
  const r = live && rideBounds();
  if (!r) return;
  view.zoom = Math.max(minZoom, Math.min(19, view.zoom));
  const padLat = (r.n - r.s) * 0.5 + 0.003, padLon = (r.e - r.w) * 0.5 + 0.003;
  view.lat = Math.max(r.s - padLat, Math.min(r.n + padLat, view.lat));
  view.lon = Math.max(r.w - padLon, Math.min(r.e + padLon, view.lon));
}

// ---- data ----
async function poll() {
  try {
    const r = await fetch('/api/live', { cache: 'no-store' });
    const d = await r.json();
    const fresh = !live || (d.demo && live.demo && d.demo.started !== live.demo.started);
    if (fresh) { shown.clear(); seenFeed = new Set(); follow = true; closeCell(); }
    live = d;
    if (follow) fit();
    const t = performance.now();
    for (const b of d.buses) {
      const s = shown.get(b.bus);
      if (!s) shown.set(b.bus, { lat: b.lat, lon: b.lon, fromLat: b.lat, fromLon: b.lon, at: t });
      else {
        const f = Math.min(1, (t - s.at) / 1000);
        s.fromLat = s.fromLat + (s.lat - s.fromLat) * f; s.fromLon = s.fromLon + (s.lon - s.fromLon) * f;
        s.lat = b.lat; s.lon = b.lon; s.at = t;
      }
    }
    for (const e of d.feed) {
      const key = e.t + e.bus;
      if (seenFeed.has(key)) continue;
      seenFeed.add(key);
    }
    header(d);
    nodes(d);
    bars(d);
    if (selected) loadCell(selected);
  } catch (e) {
    const c = document.getElementById('conn'); c.className = 'conn off'; c.textContent = 'This page lost the server';
  }
}

// the connection line
function header(d) {
  document.getElementById('waiting').classList.toggle('hide', d.buses.length > 0);
  const c = document.getElementById('conn'), q = d.qidk || {};
  if (q.connected) {
    c.className = 'conn on';
    c.textContent = `● QIDK connected${q.ip ? ' (' + (q.ip === '127.0.0.1' ? 'USB' : q.ip) + ')' : ''} · ${d.stats.buses_online} buses`;
  } else {
    c.className = 'conn off';
    c.textContent = d.buses.length ? '○ QIDK stopped sending' : '○ Waiting for the QIDK';
  }
}

const clock = s => `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, '0')}`;
const fmt = (v, digits = 0, unit = '') => (v == null ? '–' : (+v).toFixed(digits) + unit);

// ---- the nodes on the right: one per bus, click one to open its stats and graphs ----
const nodeEls = new Map();

function nodeEl(bus) {
  let el = nodeEls.get(bus);
  if (el) return el;
  el = document.createElement('div');
  el.className = 'node';
  el.innerHTML = `<div class="nh"><div class="num"></div><div><div class="nname"></div><div class="nsub"></div></div><div class="pill"></div></div>
    <div class="nb"><div class="stats"></div>
      <div class="ng"><h4>Class over time <span>dots = model · line = shown</span></h4><canvas class="cls"></canvas></div>
      <div class="ng"><h4>Jump guard <span class="gl"></span></h4><canvas class="guard"></canvas></div>
      <div class="ng"><h4>Temperature <span><b style="color:#ff4d4f">NPU</b> · <b style="color:#ff9f1a">CPU</b></span></h4><canvas class="temp"></canvas></div>
      <div class="ng"><h4>Speed <span class="sl"></span></h4><canvas class="speed"></canvas></div></div>`;
  el.querySelector('.nh').onclick = () => { selBus = selBus === bus ? null : bus; nodes(live); };
  nodeEls.set(bus, el);
  return el;
}

function nodes(d) {
  const box = document.getElementById('nodes');
  const buses = [...d.buses].sort((a, b) => busNo(a.bus) - busNo(b.bus));
  if (!buses.length) { box.innerHTML = '<div class="muted">No bus yet.</div>'; nodeEls.clear(); return; }
  if (box.querySelector('.muted')) box.innerHTML = '';
  for (const k of [...nodeEls.keys()]) if (!buses.find(b => b.bus === k)) { nodeEls.get(k).remove(); nodeEls.delete(k); }
  buses.forEach((b, i) => {
    const el = nodeEl(b.bus);
    if (box.children[i] !== el) box.insertBefore(el, box.children[i] || null);
    const open = b.bus === selBus;
    el.classList.toggle('open', open);
    const num = el.querySelector('.num');
    num.textContent = busNo(b.bus);
    num.className = 'num' + (b.online ? '' : ' off');
    num.style.background = busColor(b.bus);
    el.querySelector('.nname').textContent = b.bus;
    el.querySelector('.nsub').innerHTML = `<span class="on ${b.online ? '' : 'off'}">${b.online ? 'online' : 'offline'}</span>${Math.round(100 * (b.conf || 0))}% sure`;
    // the class the bus shows (after its jump guard), big and in its colour
    const k = b.shown >= 0 ? b.shown : b.cls, pill = el.querySelector('.pill');
    pill.textContent = k >= 0 ? NAMES[k] : '–';
    pill.style.background = clsColor(k);
    pill.style.color = k >= 4 ? '#ffffff' : '#0b1220';
    if (!open) return;
    el.querySelector('.stats').innerHTML = [
      [Math.round(100 * (b.conf || 0)) + '%', 'how sure'], [(b.readings || 0).toLocaleString(), 'readings sent'],
      [fmt(b.speed, 0, ' km/h'), 'speed'], [fmt(b.npu_c, 1, '°C'), 'NPU'], [fmt(b.cpu_c, 1, '°C'), 'CPU'],
      [fmt(b.npu_fps, 1, ' fps'), 'current f(v)'],
    ].map(([v, k]) => `<div class="stat"><div class="v">${v}</div><div class="k">${k}</div></div>`).join('');
    const st = b.steps || [];                    // (t, model class, shown class, held?, confirmed?)
    classCanvas(el.querySelector('canvas.cls'), st);
    guardCanvas(el.querySelector('canvas.guard'), st);
    el.querySelector('.gl').textContent = `${b.readings || 0} readings · ${b.held_n || 0} held back · ${b.confirmed_n || 0} confirmed`;
    const h = d.bus_hist[b.bus] || [];           // (t, cls, npu_c, cpu_c, speed, conf)
    lineCanvas(el.querySelector('canvas.temp'), [{ pts: h.map(p => [p[0], p[2]]), color: '#ff4d4f' }, { pts: h.map(p => [p[0], p[3]]), color: '#ff9f1a' }], '°C');
    lineCanvas(el.querySelector('canvas.speed'), [{ pts: h.map(p => [p[0], p[4]]), color: '#4c8dff', fill: true }], ' km/h', 0);
    el.querySelector('.sl').textContent = fmt(b.speed, 0, ' km/h');
  });
}

// CPCB class (up) against time (across): a dot for what the model said, a line for what the screen showed
function classCanvas(c, st) {
  const { g, w, h } = surface(c);
  if (!st.length) { empty(g, w, h, 'No readings yet'); return; }
  g.font = '10px Inter, Arial';
  const L = Math.max(...NAMES.map(n => g.measureText(n).width)) + 18, R = 6, T = 6, B = 14;
  const Y = k => T + (h - T - B) * (5 - k) / 5;
  const t0 = st[0][0], t1 = Math.max(t0 + 10, st[st.length - 1][0]);
  const X = t => L + (w - L - R) * (t - t0) / (t1 - t0);
  for (let k = 0; k < 6; k++) {
    g.strokeStyle = '#22304d'; g.lineWidth = 1; g.beginPath(); g.moveTo(L, Y(k)); g.lineTo(w - R, Y(k)); g.stroke();
    g.fillStyle = COLORS[k]; g.fillRect(0, Y(k) - 4, 8, 8);
    g.fillStyle = '#9aa5c4'; g.fillText(NAMES[k], 12, Y(k) + 3);
  }
  timeLabels(g, X, t0, t1, h);
  g.beginPath();
  st.forEach((p, i) => { const x = X(p[0]), y = Y(p[2]); if (i) { g.lineTo(x, Y(st[i - 1][2])); g.lineTo(x, y); } else g.moveTo(x, y); });
  g.strokeStyle = '#ffffff'; g.lineWidth = 2; g.stroke();
  for (const p of st) {
    g.beginPath(); g.arc(X(p[0]), Y(p[1]), 3, 0, 2 * Math.PI); g.fillStyle = COLORS[p[1]]; g.fill();
    if (p[3]) { g.beginPath(); g.arc(X(p[0]), Y(p[1]), 5.5, 0, 2 * Math.PI); g.strokeStyle = '#ff9500'; g.lineWidth = 2; g.stroke(); }
  }
}

// the jump guard as on the QIDK: the last 20 readings, what the model said, what was shown, kept (tick) or held back (cross)
const SHORT = ['G', 'S', 'M', 'P', 'VP', 'Sv'];
function guardCanvas(c, st) {
  const { g, w, h } = surface(c);
  const last = st.slice(-20), L = 46, rowH = (h - 16) / 3, cw = (w - L) / 20;
  g.font = '11px Inter, Arial'; g.fillStyle = '#9aa5c4';
  ['Model', 'Shown', 'Kept'].forEach((n, r) => g.fillText(n, 0, r * rowH + rowH / 2 + 4));
  if (!last.length) { empty(g, w, h, 'No readings yet'); return; }
  g.textAlign = 'center'; g.font = `bold ${Math.min(10, cw * 0.45)}px Inter, Arial`;
  last.forEach((p, i) => {
    const x0 = L + (20 - last.length + i) * cw + 1.5, x1 = x0 + cw - 3, cx = (x0 + x1) / 2;
    [p[1], p[2]].forEach((k, r) => {
      g.fillStyle = COLORS[k]; g.beginPath(); g.roundRect(x0, r * rowH + 2, x1 - x0, rowH - 4, 3); g.fill();
      g.fillStyle = k >= 4 ? '#ffffff' : '#0b1220'; g.fillText(SHORT[k], cx, r * rowH + rowH / 2 + 3);
    });
    if (p[3]) { g.strokeStyle = '#ff9500'; g.lineWidth = 2; g.beginPath(); g.roundRect(x0 - 1, 1, x1 - x0 + 2, rowH - 2, 4); g.stroke(); }
    const my = 2 * rowH + rowH / 2, m = Math.min(4, cw * 0.25);
    g.lineWidth = 2; g.lineCap = 'round';
    if (p[3]) { g.strokeStyle = '#ff4d4f'; g.beginPath(); g.moveTo(cx - m, my - m); g.lineTo(cx + m, my + m); g.moveTo(cx - m, my + m); g.lineTo(cx + m, my - m); g.stroke(); }
    else { g.strokeStyle = '#22c55e'; g.beginPath(); g.moveTo(cx - m, my); g.lineTo(cx - m * 0.3, my + m * 0.8); g.lineTo(cx + m * 1.1, my - m * 0.9); g.stroke(); }
  });
  g.textAlign = 'left'; g.font = '10px Inter, Arial'; g.fillStyle = '#6b7896';
  g.fillText('older ←', L, h - 2); g.textAlign = 'right'; g.fillText('→ newest', w, h - 2); g.textAlign = 'left';
}

function timeLabels(g, X, t0, t1, h) {
  g.fillStyle = '#6b7896'; g.font = '10px Inter, Arial';
  g.textAlign = 'left'; g.fillText(hhmm(t0), X(t0), h - 2);
  g.textAlign = 'right'; g.fillText(hhmm(t1), X(t1), h - 2);
  g.textAlign = 'left';
}

// ---- a small chart kit ----
function surface(c) {
  const g = c.getContext('2d'), dpr = window.devicePixelRatio || 1, w = c.clientWidth, h = c.clientHeight;
  if (c.width !== Math.round(w * dpr) || c.height !== Math.round(h * dpr)) { c.width = Math.round(w * dpr); c.height = Math.round(h * dpr); }
  g.setTransform(dpr, 0, 0, dpr, 0, 0);
  g.clearRect(0, 0, w, h);
  return { g, w, h };
}
const byId = id => document.getElementById(id);
function empty(g, w, h, text = 'Waiting for data…') { g.fillStyle = '#6b7896'; g.font = '12px Inter, Arial'; g.fillText(text, 10, h / 2); }

// a round step for an axis: 1, 2, 2.5 or 5 times a power of ten
function niceStep(range, n) { const raw = range / n, p = 10 ** Math.floor(Math.log10(Math.max(1e-9, raw))); return [1, 2, 2.5, 5, 10].map(m => m * p).find(m => m >= raw); }

// y axis with a labelled line at every round step (with the unit); returns the plot area and the rounded range
function axes(g, w, h, lo, hi, unit, B = 14) {
  g.font = '10px Inter, Arial';
  const n = Math.max(2, Math.min(6, Math.floor((h - B - 6) / 18)));     // a label every ~18 px or more
  const step = niceStep(Math.max(1e-9, hi - lo), n);
  lo = Math.floor(lo / step + 1e-9) * step; hi = Math.ceil(hi / step - 1e-9) * step;
  if (hi <= lo) hi = lo + step;
  const ticks = [];
  for (let v = lo; v <= hi + step / 2; v += step) ticks.push(v);
  const dec = step < 1 ? (step < 0.1 ? 2 : 1) : 0;
  const labels = ticks.map(v => `${v.toFixed(dec)}${unit}`);
  const L = Math.max(...labels.map(t => g.measureText(t).width)) + 6, T = 6;
  g.fillStyle = '#6b7896'; g.strokeStyle = '#22304d'; g.lineWidth = 1;
  ticks.forEach((v, k) => {
    const y = h - B - (h - B - T) * (v - lo) / (hi - lo);
    g.beginPath(); g.moveTo(L, y); g.lineTo(w, y); g.stroke();
    g.fillText(labels[k], 0, y + 3);
  });
  return { L, T, R: w, Bt: h - B, lo, hi };
}

function lineCanvas(c, series, unit = '', lo = null, hi = null, dots = null) {
  const { g, w, h } = surface(c);
  const all = series.flatMap(s => s.pts.map(p => p[1])).concat(dots ? dots.map(p => p.v) : []).filter(v => v != null);
  if (!all.length) { empty(g, w, h); return; }
  if (lo == null) lo = Math.min(...all) - Math.max(1, (Math.max(...all) - Math.min(...all)) * 0.1);
  if (hi == null) hi = Math.max(...all) + Math.max(1, (Math.max(...all) - lo) * 0.1);
  const a = axes(g, w, h, lo, hi, unit);
  lo = a.lo; hi = a.hi;
  const ts = series.flatMap(s => s.pts.map(p => p[0])).concat(dots ? dots.map(p => p.t) : []);
  const t0 = Math.min(...ts), t1 = Math.max(t0 + 10, Math.max(...ts));
  const X = t => a.L + (a.R - a.L) * (t - t0) / (t1 - t0), Y = v => a.Bt - (a.Bt - a.T) * (Math.min(hi, Math.max(lo, v)) - lo) / (hi - lo);
  timeLabels(g, X, t0, t1, h);
  for (const s of series) {
    const p = s.pts.filter(q => q[1] != null);
    if (p.length < 2) continue;
    const path = () => { g.beginPath(); p.forEach((q, i) => (i ? g.lineTo(X(q[0]), Y(q[1])) : g.moveTo(X(q[0]), Y(q[1])))); };
    if (s.fill) {
      path(); g.lineTo(X(p[p.length - 1][0]), a.Bt); g.lineTo(X(p[0][0]), a.Bt); g.closePath();
      const grd = g.createLinearGradient(0, a.T, 0, a.Bt); grd.addColorStop(0, s.color + '55'); grd.addColorStop(1, s.color + '00');
      g.fillStyle = grd; g.fill();
    }
    path(); g.strokeStyle = s.color; g.lineWidth = s.width || 2; g.stroke();
  }
  for (const p of dots || []) {
    g.beginPath(); g.arc(X(p.t), Y(p.v), 4, 0, 2 * Math.PI); g.fillStyle = p.color; g.fill();
    if (p.ring) { g.strokeStyle = p.ring; g.lineWidth = 2; g.stroke(); }
  }
}

// one bar per bus: a labelled y axis, the bus number under each bar
function barCanvas(id, buses, value, unit, color) {
  const { g, w, h } = surface(byId(id));
  const bs = [...buses].sort((a, b) => busNo(a.bus) - busNo(b.bus));
  if (!bs.length) { empty(g, w, h); return; }
  const vals = bs.map(value);
  const a = axes(g, w, h, 0, Math.max(1e-9, ...vals.map(v => v || 0)), unit), hi = a.hi, bw = (a.R - a.L) / bs.length;
  g.font = '10px Inter, Arial'; g.textAlign = 'center';
  bs.forEach((b, k) => {
    const v = vals[k] || 0, bh = (a.Bt - a.T) * v / hi, x = a.L + k * bw;
    g.fillStyle = color(b, v);
    g.globalAlpha = b.bus === selBus || !selBus ? 1 : 0.55;
    g.beginPath(); g.roundRect(x + 1.5, a.Bt - bh, Math.max(2, bw - 3), Math.max(1, bh), 3); g.fill();
    g.globalAlpha = 1;
    g.fillStyle = b.bus === selBus ? '#ffffff' : '#6b7896'; g.fillText(busNo(b.bus), x + bw / 2, h - 2);
  });
  g.textAlign = 'left';
}


function bars(d) {
  barCanvas('b_speed', d.buses, b => b.speed, ' km/h', () => '#4c8dff');
  barCanvas('b_conf', d.buses, b => (b.conf == null ? null : 100 * b.conf), '%', () => '#b57bff');
}

// ---- one block's own page ----
async function loadCell(id) {
  try {
    const r = await fetch('/api/cell?id=' + id, { cache: 'no-store' });
    if (!r.ok) return;
    const d = await r.json();
    if (selected !== id) return;
    cell = d;
    drawCellPage();
  } catch (e) { /* next poll tries again */ }
}

function openCell(id) { selected = id; byId('cellpage').classList.remove('hide'); loadCell(id); }
function closeCell() { selected = null; cell = null; byId('cellpage').classList.add('hide'); }


function drawCellPage() {
  if (!cell) return;
  const c = cell.cell, now = cell.now, v = (c.visits || []).slice().reverse();
  byId('cp_title').innerHTML = `<span style="color:${COLORS[c.cat]}">${NAMES[c.cat]}</span>`;
  byId('cp_sub').innerHTML = `${c.n} readings · ${c.buses.length} buses`
    + ` · <span title="1 − (map's uncertainty now ÷ uncertainty of a block no bus has read). Each reading lowers it, time raises it again.">map ${Math.round(100 * c.conf_now)}% sure ⓘ</span>`;

  const buses = [...new Set(v.map(x => x.bus))].sort((p, q) => busNo(p) - busNo(q));
  classTimeCanvas(byId('cp_mem'), v, buses);
  byId('cp_keys').innerHTML = buses.map(b => `<span><i style="background:${busColor(b)}"></i>${b}</span>`).join('')
    + (v.some(x => x.what === 'held') ? '<span><i class="ring"></i>held back</span>' : '');

  const held = v.filter(x => x.what === 'held').length;
  byId('cp_facts').innerHTML = [
    ['first visit', v.length ? hhmm(v[0].t) : '–'], ['last visit', v.length ? hhmm(v[v.length - 1].t) : '–'],
    ['less than half sure in', c.forget_in_s == null ? 'already' : hms(c.forget_in_s)],
    ['jumps held back', held], ['jumps confirmed', c.events], ['map sure now', Math.round(100 * c.conf_now) + '%'],
  ].map(([k, val]) => `<div><span class="muted">${k}</span><b>${val}</b></div>`).join('');

  // the newest readings with their time
  const WHAT = { ok: 'kept', held: 'held back', event: 'jump confirmed' };
  byId('cp_last').innerHTML = v.slice(-8).reverse().map(x => `<div class="lr"><span class="t">${hhmm(x.t)}.${Math.floor((x.t % 1) * 10)}</span>`
    + `<span class="bl"><i style="background:${busColor(x.bus)}"></i>${x.bus}</span>${sq(x.cat)}<span>${NAMES[x.cat]}</span>`
    + `<span class="muted">${x.conf == null ? '' : Math.round(100 * x.conf) + '% sure'}</span><span class="w ${x.what}">${WHAT[x.what] || x.what}</span></div>`).join('')
    || '<span class="muted">no readings yet</span>';
}

const hms = s => (s >= 3600 ? `${Math.floor(s / 3600)} h ${Math.floor(s % 3600 / 60)} min` : `${Math.floor(s / 60)} min ${s % 60} s`);

// CPCB class (up) against the time each reading was taken (across), one line per bus
function classTimeCanvas(cv, v, buses) {
  const { g, w, h } = surface(cv);
  if (!v.length) { empty(g, w, h, 'No readings yet'); return; }
  const L = 82, R = 10, T = 8, B = 18, rows = 6;
  const Y = k => T + (h - T - B) * (rows - 1 - k) / (rows - 1);
  const t0 = v[0].t, t1 = Math.max(t0 + 10, v[v.length - 1].t);
  const X = t => L + (w - L - R) * (t - t0) / (t1 - t0);
  g.font = '11px Inter, Arial';
  for (let k = 0; k < rows; k++) {
    g.strokeStyle = '#22304d'; g.lineWidth = 1; g.beginPath(); g.moveTo(L, Y(k)); g.lineTo(w - R, Y(k)); g.stroke();
    g.fillStyle = COLORS[k]; g.fillRect(0, Y(k) - 5, 10, 10);
    g.fillStyle = '#c8d1ea'; g.fillText(NAMES[k], 15, Y(k) + 4);
  }
  g.fillStyle = '#6b7896'; g.font = '10px Inter, Arial';
  [0, 0.5, 1].forEach(f => { const t = t0 + (t1 - t0) * f; g.textAlign = f === 0 ? 'left' : f === 1 ? 'right' : 'center'; g.fillText(hhmm(t), X(t), h - 3); });
  g.textAlign = 'left';
  for (const b of buses) {
    const pts = v.filter(x => x.bus === b);
    g.strokeStyle = busColor(b); g.lineWidth = 2; g.globalAlpha = 0.8;
    g.beginPath(); pts.forEach((x, i) => (i ? g.lineTo(X(x.t), Y(x.cat)) : g.moveTo(X(x.t), Y(x.cat)))); g.stroke();
    g.globalAlpha = 1;
    for (const x of pts) {
      g.beginPath(); g.arc(X(x.t), Y(x.cat), 3.5, 0, 2 * Math.PI); g.fillStyle = busColor(b); g.fill();
      if (x.what === 'held') { g.beginPath(); g.arc(X(x.t), Y(x.cat), 6.5, 0, 2 * Math.PI); g.strokeStyle = '#ff9500'; g.lineWidth = 2; g.stroke(); }
    }
  }
}

const hhmm = t => new Date(t * 1000).toLocaleTimeString([], { hour12: false });
const sq = (k, held, t) => `<i class="sq${held ? ' held' : ''}" style="background:${COLORS[k]}" title="${NAMES[k]}${t ? ' · ' + hhmm(t) : ''}"></i>`;

byId('cp_close').onclick = closeCell;
byId('cellpage').addEventListener('click', e => { if (e.target.id === 'cellpage') closeCell(); });
window.addEventListener('keydown', e => { if (e.key === 'Escape') closeCell(); });

// ---- interaction ----
let drag = null;
canvas.addEventListener('mousedown', e => { drag = { x: e.clientX, y: e.clientY, moved: false }; });
window.addEventListener('mouseup', e => {
  if (drag && !drag.moved && live && e.target === canvas) {
    const r = canvas.getBoundingClientRect(), px = e.clientX - r.left, py = e.clientY - r.top;
    const bus = live.buses.slice().reverse().find(b => { const q = busXY.get(b.bus); return q && ((Math.abs(q[0] - px) < q[2] && Math.abs(q[1] - py) < q[3]) || Math.hypot(q[4] - px, q[5] - py) < 10); });
    if (bus) {                                      // a bus: open its node on the right
      selBus = bus.bus; nodes(live); bars(live);
      nodeEls.get(bus.bus)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    } else {
      const hit = roadCells().find(c => px >= sx(c.sw[1]) && px <= sx(c.ne[1]) && py >= sy(c.ne[0]) && py <= sy(c.sw[0]));
      if (hit) openCell(hit.id);
    }
  }
  drag = null;
});
window.addEventListener('mousemove', e => {
  if (!drag) return;
  const dx = e.clientX - drag.x, dy = e.clientY - drag.y;
  if (Math.abs(dx) + Math.abs(dy) > 3) drag.moved = true;
  if (!drag.moved) return;
  follow = false;
  view.lon = lonOf(wx(view.lon, view.zoom) - dx, view.zoom);
  view.lat = latOf(wy(view.lat, view.zoom) - dy, view.zoom);
  clampView();
  drag.x = e.clientX; drag.y = e.clientY;
});

// zoom by a little, keeping the point under (px, py) where it is
function zoomAt(dz, px, py) {
  const { w, h } = size(), z0 = view.zoom;
  const lon = lonOf(wx(view.lon, z0) + px - w / 2, z0), lat = latOf(wy(view.lat, z0) + py - h / 2, z0);
  view.zoom = Math.max(minZoom, Math.min(19, z0 + dz));
  view.lon = lonOf(wx(lon, view.zoom) - (px - w / 2), view.zoom);
  view.lat = latOf(wy(lat, view.zoom) - (py - h / 2), view.zoom);
  follow = false;
  clampView();
}
canvas.addEventListener('wheel', e => {
  e.preventDefault();
  const r = canvas.getBoundingClientRect(), dy = e.deltaMode === 1 ? e.deltaY * 30 : e.deltaY;
  zoomAt(Math.max(-0.5, Math.min(0.5, -dy * 0.002)), e.clientX - r.left, e.clientY - r.top);    // small steps, never a whole level
}, { passive: false });
byId('zin').onclick = () => { const { w, h } = size(); zoomAt(0.5, w / 2, h / 2); };
byId('zout').onclick = () => { const { w, h } = size(); zoomAt(-0.5, w / 2, h / 2); };
byId('zfit').onclick = () => { follow = true; fit(); };

byId('legend').innerHTML = NAMES.slice(0, 5).map((n, k) => `<span class="lg"><i style="background:${COLORS[k]}"></i>${n}</span>`).join('');
byId('addr').textContent = `Server: ${location.host}`;

function frame() { draw(); requestAnimationFrame(frame); }
requestAnimationFrame(frame);
poll();
setInterval(poll, 1000);
