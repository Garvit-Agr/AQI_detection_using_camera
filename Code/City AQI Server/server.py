"""City AQI map server (standard library only).

    python3 server.py [--port 8765] [--db readings.sqlite]

Buses POST readings to /api/readings; the map is served at /api/map and the website at /.
Endpoints are listed in README.md. Readings are stored in SQLite so the map survives a restart.
"""
import argparse, json, os, sqlite3, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import cellmap

HERE = os.path.dirname(os.path.abspath(__file__))
WEB = os.path.join(HERE, 'web')
TYPES = {'.html': 'text/html; charset=utf-8', '.js': 'application/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8',
         '.json': 'application/json', '.png': 'image/png', '.svg': 'image/svg+xml'}


class State:
    def __init__(self, db_path):
        self.lock = threading.Lock()
        self.db = sqlite3.connect(db_path, check_same_thread=False)
        self.db.execute('CREATE TABLE IF NOT EXISTS readings (t REAL, bus TEXT, kind TEXT, sim INTEGER, lat REAL, lon REAL, '
                        'aqi REAL, sd REAL, speed REAL)')
        self.db.commit()
        self._fresh()
        rows = self.db.execute('SELECT t, bus, kind, sim, lat, lon, aqi, sd, speed FROM readings ORDER BY rowid').fetchall()
        for r in rows:
            self._apply(*r)
        if rows:
            print(f'rebuilt the map from {len(rows)} stored readings')

    def _fresh(self):
        self.map = cellmap.CityMap()
        self.buses = {}
        self.sim_readings = self.real_readings = 0

    def _apply(self, t, bus, kind, sim, lat, lon, aqi, sd, speed):
        what = self.map.add(t, lat, lon, aqi, sd, bus)
        est = self.map.estimate(lat, lon, t)
        b = self.buses.setdefault(bus, dict(bus=bus, kind=kind, sim=bool(sim), readings=0, trail=[]))
        b.update(t=t, lat=lat, lon=lon, aqi=round(aqi, 1), speed=speed, kind=kind, sim=bool(sim),
                 area_aqi=round(est[0], 1) if est else None, last=what)
        b['readings'] += 1
        b['trail'].append([round(lat, 5), round(lon, 5)])
        del b['trail'][:-40]
        if sim:
            self.sim_readings += 1
        else:
            self.real_readings += 1
        return what

    def add(self, body):
        bus = str(body.get('bus', 'unknown'))[:40]
        kind = 'sensor' if body.get('kind') == 'sensor' else 'camera'
        sim = 1 if body.get('sim') else 0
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
                self.db.execute('INSERT INTO readings VALUES (?,?,?,?,?,?,?,?,?)', (t, bus, kind, sim, lat, lon, aqi, sd, speed))
                out[self._apply(t, bus, kind, sim, lat, lon, aqi, sd, speed)] += 1
            self.db.commit()
        return out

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
                d = s.map.cell_detail(q.get('id', [''])[0])
                now = s.map.now
            return self._json(dict(now=now, cell=d), 200 if d else 404)
        if u.path == '/api/buses':
            with s.lock:
                return self._json(dict(now=s.map.now, buses=list(s.buses.values())))
        if u.path == '/api/stats':
            with s.lock:
                read = [c for c in s.map.cells.values() if c.n > 0]
                return self._json(dict(now=s.map.now, cells_read=len(read), cells_known=sum(c.m is not None for c in s.map.cells.values()),
                                       buses=len(s.buses), sim_readings=s.sim_readings, real_readings=s.real_readings, **s.map.stats))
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
        self._json(dict(error='not found'), 404)


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('--port', type=int, default=8765)
    ap.add_argument('--db', default=os.path.join(HERE, 'readings.sqlite'))
    a = ap.parse_args()
    Handler.state = State(a.db)
    print(f'city AQI map: http://localhost:{a.port}   (readings in {a.db})')
    ThreadingHTTPServer(('0.0.0.0', a.port), Handler).serve_forever()
