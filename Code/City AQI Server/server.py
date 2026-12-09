"""
Central server of the city AQI map. Python standard library only (no installs).

    python3 server.py [--port 8765] [--db readings.sqlite]

Buses send readings; the server keeps one estimate per area (cellmap.py) and serves the map to the website and
back to the buses.

    POST /api/readings   {"bus": "TS09-1234", "test": false, "kind": "camera",
                          "readings": [{"t": 1794.., "lat": 17.44, "lon": 78.35, "aqi": 142, "sd": 35, "speed": 31}, ...]}
                         kind: "camera" (the model) or "sensor" (a PM sensor on an anchor bus)
    GET  /api/map        every cell: place, AQI, uncertainty, category, confidence, readings, buses, age
                         ?lat=&lon=&r=800 gives only the cells within r metres of a place (what a bus asks for)
    GET  /api/cell?id=   one cell with its history
    GET  /api/buses      last position and reading of every bus
    GET  /api/stats      totals
    GET  /api/params     the values the buses need (cell size, time and distance scales, ...)
    POST /api/reset      forget everything (for demos)
    GET  /               the website (web/)

Every reading is stored in SQLite, so the map is rebuilt as it was when the server restarts.
"""
import argparse, collections, json, math, os, socket, sqlite3, threading, time, webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import cellmap

HERE = os.path.dirname(os.path.abspath(__file__))
WEB = os.path.join(HERE, 'web')
TYPES = {'.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
         '.json': 'application/json', '.png': 'image/png', '.svg': 'image/svg+xml'}


def km_between(a, b):
    """Distance between two (lat, lon) points in km."""
    p1, p2 = math.radians(a[0]), math.radians(b[0])
    h = math.sin((p2 - p1) / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(math.radians(b[1] - a[1]) / 2) ** 2
    return 12742 * math.asin(math.sqrt(h))


BIG_JUMP = 2          # classes at once that need a second reading to agree (same rule as AqiSmoother on the QIDK)
GUARD_GAP_S = 120.0   # after this long without a reading, the old class no longer guards


def jump_guard(g, said, t):
    """One reading through a bus's jump guard. Returns (class shown, held back?, confirmed a held jump?)."""
    card, held = g['card'], g['held']
    if card < 0 or t - g['last'] >= GUARD_GAP_S or abs(said - card) < BIG_JUMP:
        g['card'], g['held'], out = said, -1, (said, False, False)
    elif held >= 0 and abs(said - held) < BIG_JUMP:
        g['card'], g['held'], out = said, -1, (said, False, True)       # a second reading agrees: the jump is real
    else:
        g['held'], out = said, (card, True, False)                      # hold the big jump back for one reading
    g['last'] = t
    return out


class State:
    def __init__(self, db_path):
        self.lock = threading.Lock()
        self.db = sqlite3.connect(db_path, check_same_thread=False)
        self.db.execute('CREATE TABLE IF NOT EXISTS readings (t REAL, bus TEXT, kind TEXT, test INTEGER, lat REAL, lon REAL, '
                        'aqi REAL, sd REAL, speed REAL)')
        self.db.commit()
        self._fresh()
        rows = self.db.execute('SELECT t, bus, kind, test, lat, lon, aqi, sd, speed FROM readings ORDER BY rowid').fetchall()
        for r in rows:
            self._apply(*r)
        if rows:
            print(f'rebuilt the map from {len(rows)} stored readings')

    def _fresh(self):
        self.map = cellmap.CityMap()
        self.buses = {}
        self.test_readings = self.real_readings = 0
        self.status = {}                                    # live status of each bus (what it last reported)
        self.feed = collections.deque(maxlen=60)            # what just happened, for the website
        self.reading_times = collections.deque(maxlen=400)
        self.demo = dict(running=False, started=0, device='', buses=0)
        self.hist = collections.deque(maxlen=600)          # one fleet snapshot per second, for the charts
        self.confs = collections.deque(maxlen=400)         # how sure the recent readings were
        self.bus_hist = {}                                  # bus -> deque of (t, cls, npu_c, cpu_c, speed, conf)
        self.qidk = dict(ip=None, seen=0)                   # who is sending the fleet, and when it last did
        self.visits = {}                                    # cell id -> its last readings: which bus, when, what
        self.guards = {}                                    # bus -> its jump guard (what its screen shows)

    def _apply(self, t, bus, kind, test, lat, lon, aqi, sd, speed, conf=None):
        what = self.map.add(t, lat, lon, aqi, sd, bus)
        cell = cellmap.cell_of(lat, lon)
        self.visits.setdefault(f'{cell[0]}_{cell[1]}', collections.deque(maxlen=300)).append(
            dict(t=round(t, 2), bus=bus, aqi=round(aqi, 1), cat=cellmap.category(aqi), conf=conf, speed=speed, what=what))
        est = self.map.estimate(lat, lon, t)
        b = self.buses.setdefault(bus, dict(bus=bus, kind=kind, test=bool(test), readings=0, trail=[]))
        b.update(t=t, lat=lat, lon=lon, aqi=round(aqi, 1), speed=speed, kind=kind, test=bool(test),
                 area_aqi=round(est[0], 1) if est else None, last=what)
        b['readings'] += 1
        b['trail'].append([round(lat, 5), round(lon, 5)])
        del b['trail'][:-40]
        if test:
            self.test_readings += 1
        else:
            self.real_readings += 1
        return what

    def add(self, body):
        bus = str(body.get('bus', 'unknown'))[:40]
        kind = 'sensor' if body.get('kind') == 'sensor' else 'camera'
        test = 1 if body.get('test') else 0
        out = dict(ok=0, held=0, event=0, bad=0)
        with self.lock:
            for r in body.get('readings', []):
                try:
                    t, lat, lon, aqi = float(r['t']), float(r['lat']), float(r['lon']), float(r['aqi'])
                    sd = float(r.get('sd') or 0.3 * aqi)
                    speed = r.get('speed')
                    speed = None if speed is None else float(speed)
                    if not (-90 <= lat <= 90 and -180 <= lon <= 180 and 0 < aqi < 2000):
                        raise ValueError
                except (KeyError, TypeError, ValueError):
                    out['bad'] += 1
                    continue
                self.db.execute('INSERT INTO readings VALUES (?,?,?,?,?,?,?,?,?)', (t, bus, kind, test, lat, lon, aqi, sd, speed))
                out[self._apply(t, bus, kind, test, lat, lon, aqi, sd, speed)] += 1
            self.db.commit()
        return out

    def fleet(self, body, ip=None):
        """One message from the QIDK fleet: every bus's status, plus the readings each bus took since the last one."""
        now = time.time()
        out = dict(ok=0, held=0, event=0, bad=0)
        with self.lock:
            self.qidk = dict(ip=ip, seen=now)
            for b in body.get('buses', []):
                try:
                    bus = str(b['bus'])[:40]
                    lat, lon = float(b['lat']), float(b['lon'])
                except (KeyError, TypeError, ValueError):
                    out['bad'] += 1
                    continue
                st = self.status.setdefault(bus, dict(bus=bus, readings=0, trail=[], km=0.0, steps=[], shown=-1, held_n=0, confirmed_n=0))
                guard = self.guards.setdefault(bus, dict(card=-1, held=-1, last=0.0))
                st.update({k: b[k] for k in ('lat', 'lon', 'speed', 'cls', 'conf', 'npu_c', 'cpu_c', 'npu_fps', 'looks_s', 'profile')
                           if k in b})
                if isinstance(b.get('cls'), int) and 0 <= b['cls'] <= 5:
                    st['shown'] = b['cls']                  # what this bus's screen shows right now: the list shows the same
                st['seen'] = now
                if st['trail']:
                    step = km_between(st['trail'][-1], (lat, lon))
                    if step < 0.5:                          # skip a jump (a new route), count only driving
                        st['km'] += step
                st['trail'].append([round(lat, 5), round(lon, 5)])
                del st['trail'][:-3600]                     # the whole run: an hour at one point a second
                for r in b.get('readings', []):
                    try:
                        aqi, sd = float(r['aqi']), float(r.get('sd') or 0.3 * float(r['aqi']))
                        rlat, rlon = float(r.get('lat', lat)), float(r.get('lon', lon))
                        rt = now - min(120.0, max(0.0, float(r.get('age_s') or 0)))   # when it was taken, not when it arrived
                    except (KeyError, TypeError, ValueError):
                        out['bad'] += 1
                        continue
                    self.db.execute('INSERT INTO readings VALUES (?,?,?,?,?,?,?,?,?)',
                                    (rt, bus, 'camera', 1, rlat, rlon, aqi, sd, b.get('speed')))
                    what = self._apply(rt, bus, 'camera', 1, rlat, rlon, aqi, sd, b.get('speed'), r.get('conf'))
                    out[what] += 1
                    st['readings'] += 1
                    if 'shown' in r and 'said' in r:        # the bus's own jump guard decided: copy it, never re-decide
                        said, shown = int(r['said']), int(r['shown'])
                        held, confirmed = bool(r.get('held')), bool(r.get('confirmed'))
                    else:                                   # an older client: run the same guard here
                        said = cellmap.category(aqi)
                        shown, held, confirmed = jump_guard(guard, said, rt)
                    if 'cls' not in b:
                        st['shown'] = shown                 # else the bus's current class (set above) wins
                    st['held_n'] += held
                    st['confirmed_n'] += confirmed
                    st['steps'].append([round(rt, 2), said, shown, int(held), int(confirmed)])
                    del st['steps'][:-300]
                    self.reading_times.append(now)
                    if r.get('conf') is not None:
                        self.confs.append(float(r['conf']))
                    cell = cellmap.cell_of(rlat, rlon)
                    self.feed.appendleft(dict(t=now, bus=bus, cat=shown, what=what, cell=f'{cell[0]}_{cell[1]}',
                                              conf=r.get('conf')))
            self.db.commit()
        return out

    def demo_start(self, body):
        with self.lock:
            self.db.execute('DELETE FROM readings')
            self.db.commit()
            self._fresh()
            self.demo = dict(running=True, started=time.time(), device=str(body.get('device', 'QIDK'))[:40],
                             buses=int(body.get('buses', 0)))

    def sample(self):
        """Once a second while buses are reporting: the fleet's numbers, kept for the charts."""
        now = time.time()
        with self.lock:
            online = [st for st in self.status.values() if now - st.get('seen', 0) < 6]
            if not online:
                return
            cells = self.map.snapshot(now)
            mix = [0] * 6
            for c in cells:
                if c['conf'] >= 0.3:
                    mix[c['cat']] += 1
            temps = [st['npu_c'] for st in online if st.get('npu_c') is not None]
            self.hist.append(dict(
                t=round(now, 1), per_s=sum(1 for t in self.reading_times if now - t <= 5) / 5.0,
                read=sum(1 for c in self.map.cells.values() if c.n > 0), known=len(cells), mix=mix,
                conf=round(sum(c['conf'] for c in cells) / len(cells), 3) if cells else 0,
                npu_min=min(temps) if temps else None, npu_max=max(temps) if temps else None,
                npu_avg=round(sum(temps) / len(temps), 1) if temps else None, online=len(online)))
            for st in online:
                h = self.bus_hist.setdefault(st['bus'], collections.deque(maxlen=600))
                h.append((round(now, 1), st.get('cls', -1), st.get('npu_c'), st.get('cpu_c'), st.get('speed'), st.get('conf')))

    def live(self):
        """Everything the website draws, in one answer."""
        now = time.time()
        with self.lock:
            cells = self.map.snapshot(now)
            read = [c for c in self.map.cells.values() if c.n > 0]
            mix = [0] * 6
            for c in cells:
                if c['conf'] >= 0.3:
                    mix[c['cat']] += 1
            buses = []
            for st in self.status.values():
                d = {k: v for k, v in st.items()}
                d['steps'] = st['steps'][-120:]
                d['online'] = now - st.get('seen', 0) < 6
                buses.append(d)
            rate = sum(1 for t in self.reading_times if now - t <= 10) / 10.0
            bus_hist = {b: [list(x) for x in list(h)[-180:]] for b, h in self.bus_hist.items()}
            hist = list(self.hist)[-300:]
            confs = list(self.confs)
            return dict(now=now, demo=self.demo, cells=cells, buses=buses, feed=list(self.feed)[:25],
                        hist=hist, bus_hist=bus_hist, confs=confs,
                        stats=dict(cells_read=len(read), cells_known=len(cells), readings=self.test_readings + self.real_readings,
                                   per_s=round(rate, 2), held=self.map.stats.get('surprises_held', 0), events=self.map.stats.get('events_confirmed', 0),
                                   buses_online=sum(1 for b in buses if b['online']),
                                   km=round(sum(b.get('km', 0) for b in buses), 2)),
                        qidk=dict(ip=self.qidk['ip'], connected=now - self.qidk['seen'] < 6),
                        mix=mix, categories=cellmap.CATEGORIES)

    def reset(self):
        with self.lock:
            self.db.execute('DELETE FROM readings')
            self.db.commit()
            self._fresh()


class Handler(BaseHTTPRequestHandler):
    state = None
    server_version = 'CityAQI/1'

    def log_message(self, *a):          # quiet: one line per request is too much with many buses
        pass

    def _json(self, obj, code=200):
        data = json.dumps(obj, separators=(',', ':')).encode()
        self.send_response(code)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(data)))
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        u = urlparse(self.path)
        q = parse_qs(u.query)
        s = self.state
        if u.path == '/api/map':
            with s.lock:
                cells = s.map.snapshot()
                now = s.map.now
            if 'lat' in q and 'lon' in q:                 # a bus asks only for the cells around it
                try:
                    x, y = cellmap.to_xy(float(q['lat'][0]), float(q['lon'][0]))
                    r = float(q.get('r', ['800'])[0])
                    half = cellmap.PARAMS['cell_m'] / 2
                    def near(c):
                        cx, cy = cellmap.to_xy(c['sw'][0], c['sw'][1])
                        return abs(cx + half - x) <= r and abs(cy + half - y) <= r
                    cells = [c for c in cells if near(c)]
                except ValueError:
                    return self._json(dict(error='lat, lon and r must be numbers'), 400)
            return self._json(dict(now=now, cells=cells, categories=cellmap.CATEGORIES))
        if u.path == '/api/cell':
            with s.lock:
                cid = q.get('id', [''])[0]
                d = s.map.cell_detail(cid, max(s.map.now, time.time()))
                if d:
                    for h in d['history']:                  # how sure the map was about this block after each reading
                        h['conf'] = round(max(0.0, 1 - (h['sd'] / h['aqi']) ** 2 / cellmap.PARAMS['prior_var']), 3) if h['sd'] else None
                    d['visits'] = list(s.visits.get(cid, []))[::-1]
                    d['center'] = [round(v, 6) for v in cellmap.to_latlon((int(cid.split('_')[0]) + 0.5) * cellmap.PARAMS['cell_m'],
                                                                         (int(cid.split('_')[1]) + 0.5) * cellmap.PARAMS['cell_m'])]
                now = time.time()
            return self._json(dict(now=now, cell=d), 200 if d else 404)
        if u.path == '/api/buses':
            with s.lock:
                return self._json(dict(now=s.map.now, buses=list(s.buses.values())))
        if u.path == '/api/stats':
            with s.lock:
                read = [c for c in s.map.cells.values() if c.n > 0]
                return self._json(dict(now=s.map.now, cells_read=len(read), cells_known=sum(c.m is not None for c in s.map.cells.values()),
                                       buses=len(s.buses), test_readings=s.test_readings, real_readings=s.real_readings, **s.map.stats))
        if u.path == '/api/live':
            return self._json(s.live())
        if u.path == '/api/params':
            return self._json(dict(cellmap.PARAMS, ref_lat=cellmap.REF_LAT, ref_lon=cellmap.REF_LON))
        # the website
        rel = 'index.html' if u.path in ('/', '') else u.path.lstrip('/')
        path = os.path.normpath(os.path.join(WEB, rel))
        if not path.startswith(WEB) or not os.path.isfile(path):
            return self._json(dict(error='not found'), 404)
        data = open(path, 'rb').read()
        self.send_response(200)
        self.send_header('Content-Type', TYPES.get(os.path.splitext(path)[1], 'application/octet-stream'))
        self.send_header('Content-Length', str(len(data)))
        self.send_header('Cache-Control', 'no-store')
        self.end_headers()
        self.wfile.write(data)

    def do_POST(self):
        u = urlparse(self.path)
        try:
            n = int(self.headers.get('Content-Length', 0))
            body = json.loads(self.rfile.read(n) or b'{}') if n < 5_000_000 else None
        except (ValueError, json.JSONDecodeError):
            body = None
        if u.path == '/api/readings':
            if not isinstance(body, dict):
                return self._json(dict(error='send JSON: {"bus": ..., "readings": [...]}'), 400)
            return self._json(self.state.add(body))
        if u.path == '/api/reset':
            self.state.reset()
            return self._json(dict(ok=True))
        if u.path == '/api/fleet':
            if not isinstance(body, dict):
                return self._json(dict(error='send JSON: {"buses": [...]}'), 400)
            return self._json(self.state.fleet(body, self.client_address[0]))
        if u.path == '/api/demo/start':
            self.state.demo_start(body if isinstance(body, dict) else {})
            if OPEN_BROWSER:
                threading.Thread(target=open_site, daemon=True).start()
            return self._json(dict(ok=True))
        if u.path == '/api/demo/stop':
            with self.state.lock:
                self.state.demo['running'] = False
            return self._json(dict(ok=True))
        self._json(dict(error='not found'), 404)


OPEN_BROWSER = True
PORT = 8765
_opened = [0.0]


def open_site():
    """Brings the website up on the laptop when the QIDK starts the demo (at most once a minute)."""
    if time.time() - _opened[0] < 60:
        return
    _opened[0] = time.time()
    webbrowser.open(f'http://localhost:{PORT}/')


def lan_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(('10.255.255.255', 1))
        return s.getsockname()[0]
    except OSError:
        return '127.0.0.1'
    finally:
        s.close()


def beacon(port):
    """Tells the QIDK where the server is: a small UDP broadcast every 2 s on the local network."""
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
    while True:
        try:
            s.sendto(f'CITYAQI {lan_ip()} {port}'.encode(), ('255.255.255.255', 8766))
        except OSError:
            pass
        time.sleep(2)


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('--port', type=int, default=8765)
    ap.add_argument('--db', default=os.path.join(HERE, 'readings.sqlite'))
    ap.add_argument('--no-browser', action='store_true', help='do not open the website when the QIDK starts the demo')
    a = ap.parse_args()
    PORT, OPEN_BROWSER = a.port, not a.no_browser
    Handler.state = State(a.db)
    threading.Thread(target=beacon, args=(a.port,), daemon=True).start()

    def sampler():
        while True:
            time.sleep(1)
            try:
                Handler.state.sample()
            except Exception as e:      # never stop sampling
                print('sample failed:', e)
    threading.Thread(target=sampler, daemon=True).start()
    print(f'city AQI server: http://localhost:{a.port}   (on the network: http://{lan_ip()}:{a.port})')
    print('waiting for the QIDK fleet ...')
    ThreadingHTTPServer(('0.0.0.0', a.port), Handler).serve_forever()
