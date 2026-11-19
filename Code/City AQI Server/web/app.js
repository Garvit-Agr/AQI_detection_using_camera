// The AQI map page: a small slippy map (OpenStreetMap tiles) with the server's cells drawn on top.
// No libraries. Works without internet too: then only the cells show, on a plain background.

const COLORS = ['#34C759', '#A6D84A', '#FFCC00', '#FF9500', '#FF3B30', '#A2213E'];
const NAMES = ['Good', 'Satisfactory', 'Moderate', 'Poor', 'Very Poor', 'Severe'];
const RANGES = ['0–50', '51–100', '101–200', '201–300', '301–400', '401+'];
const TILE = 256;

const canvas = document.getElementById('map');
const ctx = canvas.getContext('2d');
let view = { lat: 17.425, lon: 78.44, zoom: 12 };
let cells = [], buses = [], now = 0, selected = null, detail = null;
const tiles = new Map();

// ---- Web Mercator: world pixels at a zoom level ----
const wx = (lon, z) => (lon + 180) / 360 * TILE * 2 ** z;
const wy = (lat, z) => { const s = Math.sin(lat * Math.PI / 180); return (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * TILE * 2 ** z; };
const lonOf = (x, z) => x / (TILE * 2 ** z) * 360 - 180;
const latOf = (y, z) => { const n = Math.PI - 2 * Math.PI * y / (TILE * 2 ** z); return 180 / Math.PI * Math.atan(0.5 * (Math.exp(n) - Math.exp(-n))); };
const size = () => ({ w: canvas.clientWidth, h: canvas.clientHeight });
const sx = lon => wx(lon, view.zoom) - wx(view.lon, view.zoom) + size().w / 2;
const sy = lat => wy(lat, view.zoom) - wy(view.lat, view.zoom) + size().h / 2;

function tile(z, x, y) {
  const key = `${z}/${x}/${y}`;
  let t = tiles.get(key);
  if (!t) {
    t = new Image();
    t.onload = draw;
    t.src = `https://tile.openstreetmap.org/${key}.png`;
    tiles.set(key, t);
    if (tiles.size > 400) tiles.delete(tiles.keys().next().value);
  }
  return t;
}

function draw() {
  const { w, h } = size(), dpr = window.devicePixelRatio || 1;
  if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) { canvas.width = Math.round(w * dpr); canvas.height = Math.round(h * dpr); }
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  ctx.fillStyle = '#e5e5ea';
  ctx.fillRect(0, 0, w, h);

  // street map, toned down so the AQI colours stand out
  const z = view.zoom, cx = wx(view.lon, z), cy = wy(view.lat, z), n = 2 ** z;
  ctx.save();
  ctx.filter = 'grayscale(1) brightness(1.05)';
  ctx.globalAlpha = 0.75;
  for (let tx = Math.floor((cx - w / 2) / TILE); tx <= Math.floor((cx + w / 2) / TILE); tx++)
    for (let ty = Math.floor((cy - h / 2) / TILE); ty <= Math.floor((cy + h / 2) / TILE); ty++) {
      if (ty < 0 || ty >= n) continue;
      const img = tile(z, ((tx % n) + n) % n, ty);
      if (img.complete && img.naturalWidth) ctx.drawImage(img, Math.round(tx * TILE - cx + w / 2), Math.round(ty * TILE - cy + h / 2), TILE, TILE);
    }
  ctx.restore();

  // cells: colour = category, how solid = how sure
  for (const c of cells) {
    const x0 = sx(c.sw[1]), x1 = sx(c.ne[1]), y0 = sy(c.ne[0]), y1 = sy(c.sw[0]);
    if (x1 < 0 || x0 > w || y1 < 0 || y0 > h) continue;
    ctx.globalAlpha = 0.12 + 0.73 * c.conf;
    ctx.fillStyle = COLORS[c.cat];
    ctx.fillRect(x0, y0, Math.max(1, x1 - x0), Math.max(1, y1 - y0));
  }
  ctx.globalAlpha = 1;
  if (selected) {
    const c = cells.find(c => c.id === selected);
    if (c) { ctx.strokeStyle = '#000'; ctx.lineWidth = 2; ctx.strokeRect(sx(c.sw[1]), sy(c.ne[0]), sx(c.ne[1]) - sx(c.sw[1]), sy(c.sw[0]) - sy(c.ne[0])); }
  }

  // buses: a short trail and a dot (ring = carries a PM sensor)
  for (const b of buses) {
    if (b.trail && b.trail.length > 1) {
      ctx.beginPath();
      b.trail.forEach((p, i) => i ? ctx.lineTo(sx(p[1]), sy(p[0])) : ctx.moveTo(sx(p[1]), sy(p[0])));
      ctx.strokeStyle = 'rgba(0,0,0,.35)'; ctx.lineWidth = 1.5; ctx.stroke();
    }
    const x = sx(b.lon), y = sy(b.lat);
    ctx.beginPath(); ctx.arc(x, y, 6, 0, 2 * Math.PI);
    ctx.fillStyle = b.sim ? '#1c1c1e' : '#007aff'; ctx.fill();
    ctx.strokeStyle = '#fff'; ctx.lineWidth = 2; ctx.stroke();
    if (b.kind === 'sensor') { ctx.beginPath(); ctx.arc(x, y, 10, 0, 2 * Math.PI); ctx.strokeStyle = '#1c1c1e'; ctx.lineWidth = 1.5; ctx.stroke(); }
    if (!b.sim) { ctx.fillStyle = '#007aff'; ctx.font = '600 12px system-ui'; ctx.fillText(b.bus, x + 10, y + 4); }
  }
}

// ---- pan, zoom, click ----
let drag = null;
canvas.addEventListener('pointerdown', e => { drag = { x: e.clientX, y: e.clientY, lon: view.lon, lat: view.lat, moved: false }; canvas.setPointerCapture(e.pointerId); canvas.classList.add('drag'); });
canvas.addEventListener('pointermove', e => {
  if (!drag) return;
  const dx = e.clientX - drag.x, dy = e.clientY - drag.y;
  if (Math.abs(dx) + Math.abs(dy) > 4) drag.moved = true;
  view.lon = lonOf(wx(drag.lon, view.zoom) - dx, view.zoom);
  view.lat = latOf(wy(drag.lat, view.zoom) - dy, view.zoom);
  draw();
});
canvas.addEventListener('pointerup', e => {
  canvas.classList.remove('drag');
  if (drag && !drag.moved) pick(e);
  drag = null;
});
function zoomBy(d, px, py) {
  const { w, h } = size(), z = Math.max(10, Math.min(17, view.zoom + d));
  if (z === view.zoom) return;
  px = px ?? w / 2; py = py ?? h / 2;
  const lon = lonOf(wx(view.lon, view.zoom) + px - w / 2, view.zoom), lat = latOf(wy(view.lat, view.zoom) + py - h / 2, view.zoom);
  view.zoom = z;                                    // keep the point under the cursor where it is
  view.lon = lonOf(wx(lon, z) - (px - w / 2), z);
  view.lat = latOf(wy(lat, z) - (py - h / 2), z);
  draw();
}
canvas.addEventListener('wheel', e => { e.preventDefault(); const r = canvas.getBoundingClientRect(); zoomBy(e.deltaY < 0 ? 1 : -1, e.clientX - r.left, e.clientY - r.top); }, { passive: false });
document.getElementById('zin').onclick = () => zoomBy(1);
document.getElementById('zout').onclick = () => zoomBy(-1);
window.addEventListener('resize', draw);

function pick(e) {
  const r = canvas.getBoundingClientRect(), x = e.clientX - r.left, y = e.clientY - r.top;
  const c = cells.find(c => x >= sx(c.sw[1]) && x <= sx(c.ne[1]) && y >= sy(c.ne[0]) && y <= sy(c.sw[0]));
  select(c ? c.id : null);
}
function select(id) { selected = id; detail = null; draw(); loadCell(); }

// ---- side panel ----
const $ = id => document.getElementById(id);
const esc = s => String(s).replace(/[&<>"]/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' }[c]));
const ago = s => s < 90 ? `${Math.round(s)} s ago` : s < 5400 ? `${Math.round(s / 60)} min ago` : `${(s / 3600).toFixed(1)} h ago`;
const span = s => s < 90 ? `${Math.round(s)} s` : s < 5400 ? `${Math.round(s / 60)} min` : `${(s / 3600).toFixed(1)} h`;
$('legend').innerHTML = NAMES.map((n, i) => `<div><span class="sw" style="background:${COLORS[i]}"></span>${n} <span class="muted">${RANGES[i]}</span></div>`).join('');

async function loadCell() {
  if (!selected) { $('cell').className = 'card muted'; $('cell').textContent = 'Click an area on the map.'; return; }
  try {
    const r = await fetch('/api/cell?id=' + encodeURIComponent(selected));
    if (!r.ok) throw 0;
    detail = (await r.json()).cell;
  } catch { detail = null; }
  renderCell();
}

const catOf = v => v <= 50 ? 0 : v <= 100 ? 1 : v <= 200 ? 2 : v <= 300 ? 3 : v <= 400 ? 4 : 5;

function renderCell() {
  const el = $('cell');
  if (!detail) { el.className = 'card muted'; el.textContent = selected ? 'Nothing known about this area yet.' : 'Click an area on the map.'; return; }
  const d = detail;
  el.className = 'card';
  el.innerHTML = `
    <div class="big"><span class="sw" style="background:${COLORS[d.cat]};width:14px;height:14px"></span>${NAMES[d.cat]}</div>
    <div>${d.waiting ? ' · <b style="color:var(--red)">a surprising reading is waiting for a second one</b>' : ''}</div>
    <div class="row" style="margin-top:8px"><span>Readings here</span><span>${d.n} from ${d.buses.length} bus${d.buses.length === 1 ? '' : 'es'}</span></div>
    <div class="row"><span>Last updated</span><span>${ago(d.age_s)}</span></div>
    <div class="row"><span>Goes stale in about</span><span>${span(d.stale_s)} (learned for this area)</span></div>
    <div class="row"><span>Sudden changes seen</span><span>${d.events}</span></div>
    <canvas id="hist"></canvas>
    <div class="note">Line = the area's estimate, band = how unsure. Dots = single readings: grey used, red held back as a surprise, black confirmed as a real sudden change.</div>`;
  drawHistory(d.history);
}

function drawHistory(hist) {
  const c = $('hist');
  if (!c || !hist.length) return;
  const dpr = window.devicePixelRatio || 1, w = c.clientWidth, h = c.clientHeight, g = c.getContext('2d');
  c.width = w * dpr; c.height = h * dpr; g.setTransform(dpr, 0, 0, dpr, 0, 0);
  const t0 = hist[0].t, t1 = Math.max(hist[hist.length - 1].t, t0 + 1);
  // the six classes as equal bands (we predict the class, not a number)
  const EDGE = [0, 50, 100, 200, 300, 400, 500], SHORT = ['Good', 'Satisf.', 'Moderate', 'Poor', 'V. Poor', 'Severe'];
  const band = v => { v = Math.max(0, Math.min(499.9, v)); for (let k = 0; k < 6; k++) if (v < EDGE[k + 1]) return k + (v - EDGE[k]) / (EDGE[k + 1] - EDGE[k]); return 6; };
  let rows = 3;
  for (const p of hist) rows = Math.max(rows, Math.ceil(band(Math.max(p.reading, p.aqi + (p.sd || 0))) + 0.01));
  rows = Math.min(6, rows);
  const L = 58, X = t => L + (w - L - 4) * (t - t0) / (t1 - t0), Y = v => h - 16 - (h - 24) * Math.min(band(v), rows) / rows;
  g.font = '11px system-ui'; g.textAlign = 'right';
  for (let k = 0; k < rows; k++) {
    const y0 = h - 16 - (h - 24) * (k + 1) / rows, y1 = h - 16 - (h - 24) * k / rows;
    g.globalAlpha = 0.12; g.fillStyle = COLORS[k]; g.fillRect(L, y0, w - L, y1 - y0); g.globalAlpha = 1;
    g.fillStyle = '#3c3c43'; g.fillText(SHORT[k], L - 4, (y0 + y1) / 2 + 4);
  }
  g.textAlign = 'left';
  g.fillText(span(t1 - t0) + ' of history', L, h - 3);
  g.beginPath();                                                      // uncertainty band
  hist.forEach((p, i) => g[i ? 'lineTo' : 'moveTo'](X(p.t), Y(p.aqi + (p.sd || 0))));
  for (let i = hist.length - 1; i >= 0; i--) g.lineTo(X(hist[i].t), Y(Math.max(0, hist[i].aqi - (hist[i].sd || 0))));
  g.closePath(); g.fillStyle = 'rgba(0,122,255,.15)'; g.fill();
  g.beginPath(); hist.forEach((p, i) => g[i ? 'lineTo' : 'moveTo'](X(p.t), Y(p.aqi)));
  g.strokeStyle = '#007aff'; g.lineWidth = 2; g.stroke();
  for (const p of hist) {
    g.beginPath(); g.arc(X(p.t), Y(p.reading), p.kind === 'ok' ? 2 : 3.5, 0, 2 * Math.PI);
    g.fillStyle = p.kind === 'held' ? '#ff3b30' : p.kind === 'event' ? '#000' : 'rgba(60,60,67,.45)'; g.fill();
  }
}

function renderLists() {
  const hot = cells.filter(c => c.conf >= 0.5 && c.n > 0).sort((a, b) => b.aqi - a.aqi).slice(0, 6);
  $('hot').className = hot.length ? 'card' : 'card muted';
  $('hot').innerHTML = hot.length ? hot.map(c => `<div class="item" data-id="${c.id}"><span><span class="sw" style="background:${COLORS[c.cat]}"></span>${NAMES[c.cat]}</span><span class="r">${Math.round(100 * c.conf)}% sure · ${ago(c.age_s)}</span></div>`).join('') : 'No area known well enough yet.';
  $('hot').querySelectorAll('.item').forEach(el => el.onclick = () => {
    const c = cells.find(c => c.id === el.dataset.id);
    if (c) { view.lat = (c.sw[0] + c.ne[0]) / 2; view.lon = (c.sw[1] + c.ne[1]) / 2; view.zoom = Math.max(view.zoom, 15); select(c.id); }
  });
  const list = [...buses].sort((a, b) => (a.sim - b.sim) || a.bus.localeCompare(b.bus));
  $('buses').className = list.length ? 'card' : 'card muted';
  $('buses').innerHTML = list.length ? list.map(b => `<div class="item" data-bus="${esc(b.bus)}"><span><b>${esc(b.bus)}</b> <span class="muted">${b.kind === 'sensor' ? 'PM sensor' : 'camera'}${b.sim ? ' · simulated' : ''}</span></span><span class="r">${b.speed == null ? '' : Math.round(b.speed) + ' km/h · '}read ${NAMES[catOf(b.aqi)]}${b.last === 'held' ? ' <b style="color:var(--red)">(held)</b>' : b.last === 'event' ? ' <b>(sudden change)</b>' : ''}</span></div>`).join('') : 'No bus has sent a reading yet.';
  $('buses').querySelectorAll('.item').forEach(el => el.onclick = () => {
    const b = buses.find(b => b.bus === el.dataset.bus);
    if (b) { view.lat = b.lat; view.lon = b.lon; view.zoom = Math.max(view.zoom, 14); draw(); }
  });
}

async function refresh() {
  try {
    const [m, b, s] = await Promise.all(['/api/map', '/api/buses', '/api/stats'].map(u => fetch(u).then(r => r.json())));
    cells = m.cells; buses = b.buses; now = m.now;
    $('s_buses').textContent = s.buses;
    $('s_cells').textContent = s.cells_read.toLocaleString();
    $('s_readings').textContent = s.readings.toLocaleString();
    $('s_events').textContent = s.events_confirmed;
    $('s_time').textContent = now ? `Map time ${new Date(now * 1000).toLocaleTimeString()} · ${s.surprises_held} surprising readings held back, ${s.dropped} dropped as mistakes`
                                  : 'No readings yet. Start a bus or the simulator.';
    $('simbadge').hidden = !(s.sim_readings > 0);
    $('simbadge').textContent = s.real_readings > 0 ? 'Black dots are simulated buses (made-up routes and air). Blue = real.' : 'Simulated buses: routes and air are made up';
    draw(); renderLists();
    if (selected) loadCell();
  } catch { $('s_time').textContent = 'Cannot reach the server.'; }
}
draw();
refresh();
setInterval(refresh, 2000);
