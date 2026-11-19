"""Simulated buses for the demo and for testing the map. The routes and the air are made up (marked sim=true).

    python3 simulate_fleet.py [--speedup 120]       send readings to the server
    python3 simulate_fleet.py --evaluate            no server: 3 simulated hours, report map error
    python3 simulate_fleet.py --drive drive.csv     send a real drive saved by the app
"""
import argparse, csv, json, math, random, time, urllib.request

import cellmap

PLACES = {
    'IIIT': (17.4455, 78.3489), 'Gachibowli': (17.4401, 78.3489), 'Lingampally': (17.4914, 78.3170), 'Miyapur': (17.4968, 78.3614),
    'Hitec City': (17.4504, 78.3810), 'Madhapur': (17.4483, 78.3915), 'Jubilee Hills': (17.4326, 78.4071),
    'Kukatpally': (17.4948, 78.3996), 'Erragadda': (17.4573, 78.4326), 'SR Nagar': (17.4416, 78.4420), 'Ameerpet': (17.4375, 78.4483),
    'Panjagutta': (17.4265, 78.4520), 'Begumpet': (17.4447, 78.4664), 'Paradise': (17.4432, 78.4867), 'Secunderabad': (17.4344, 78.5013),
    'Lakdikapul': (17.4040, 78.4650), 'Mehdipatnam': (17.3959, 78.4335), 'Tolichowki': (17.3984, 78.4104), 'Abids': (17.3920, 78.4760),
    'Koti': (17.3850, 78.4840), 'Charminar': (17.3616, 78.4747), 'Malakpet': (17.3740, 78.5000), 'Dilsukhnagar': (17.3688, 78.5247),
    'LB Nagar': (17.3457, 78.5522), 'Tarnaka': (17.4280, 78.5386), 'Uppal': (17.4018, 78.5602),
}
ROUTES = [
    ['Lingampally', 'IIIT', 'Gachibowli', 'Hitec City', 'Madhapur', 'Jubilee Hills', 'Panjagutta', 'Lakdikapul', 'Koti'],
    ['Miyapur', 'Kukatpally', 'Erragadda', 'SR Nagar', 'Ameerpet', 'Panjagutta', 'Begumpet', 'Paradise', 'Secunderabad'],
    ['Gachibowli', 'Tolichowki', 'Mehdipatnam', 'Lakdikapul', 'Abids', 'Koti', 'Malakpet', 'Dilsukhnagar', 'LB Nagar'],
    ['Secunderabad', 'Tarnaka', 'Uppal', 'Dilsukhnagar', 'Malakpet', 'Charminar'],
    ['Hitec City', 'Madhapur', 'Ameerpet', 'Begumpet', 'Paradise', 'Tarnaka', 'Uppal'],
    ['Charminar', 'Koti', 'Abids', 'Lakdikapul', 'Panjagutta', 'Ameerpet', 'SR Nagar', 'Erragadda', 'Kukatpally'],
]
HOTSPOTS = [('Panjagutta', 110, 700), ('Kukatpally', 90, 900), ('Uppal', 150, 1200), ('Charminar', 80, 600),
            ('Dilsukhnagar', 70, 700), ('Hitec City', 40, 800)]      # place, extra AQI at the centre, size in metres
EVENT = dict(place='Mehdipatnam', extra=220, size=500, start_s=40 * 60, length_s=45 * 60)
START_HOUR = 17.0                                                       # the simulated day starts at 5 pm


def true_aqi(lat, lon, t):
    """The invented air at a place and time (t = seconds since the start)."""
    x, y = cellmap.to_xy(lat, lon)
    hour = (START_HOUR + t / 3600) % 24
    rush = math.exp(-((hour - 9) / 2) ** 2) + math.exp(-((hour - 19) / 2.2) ** 2)      # morning and evening traffic
    aqi = 60 + 45 * rush + 12 * math.sin(x / 2300) + 10 * math.cos(y / 1900)
    for name, extra, size in HOTSPOTS:
        hx, hy = cellmap.to_xy(*PLACES[name])
        aqi += extra * (0.6 + 0.4 * rush) * math.exp(-((x - hx) ** 2 + (y - hy) ** 2) / (2 * size ** 2))
    if EVENT['start_s'] <= t <= EVENT['start_s'] + EVENT['length_s']:
        ex, ey = cellmap.to_xy(*PLACES[EVENT['place']])
        aqi += EVENT['extra'] * math.exp(-((x - ex) ** 2 + (y - ey) ** 2) / (2 * EVENT['size'] ** 2))
    return max(15.0, aqi)


class Bus:
    def __init__(self, name, route, anchor, rng):
        self.name, self.anchor, self.rng = name, anchor, rng
        pts = [cellmap.to_xy(*PLACES[p]) for p in route]
        self.legs = [(pts[i], pts[i + 1], math.dist(pts[i], pts[i + 1])) for i in range(len(pts) - 1)]
        self.length = sum(l[2] for l in self.legs)
        self.pos = rng.uniform(0, self.length)
        self.dir = rng.choice((-1, 1))
        self.kmh = 22.0
        self.next_look = 0.0

    def step(self, t, dt):
        """Moves the bus; returns a reading if one is due (Nyquist rule 0.06 + v / 335)."""
        self.kmh = min(45, max(0, self.kmh + self.rng.gauss(0, 3)))        # stop-and-go traffic
        if self.rng.random() < 0.01:
            self.kmh = 0                                                    # a signal or a stop
        self.pos += self.dir * self.kmh / 3.6 * dt
        if self.pos <= 0 or self.pos >= self.length:
            self.dir, self.pos = -self.dir, min(self.length, max(0, self.pos))
        if t < self.next_look:
            return None
        self.next_look = t + 1 / (0.06 + self.kmh / 335)
        d = self.pos
        for a, b, l in self.legs:
            if d <= l:
                x, y = a[0] + (b[0] - a[0]) * d / l, a[1] + (b[1] - a[1]) * d / l
                break
            d -= l
        else:
            x, y = self.legs[-1][1]
        lat, lon = cellmap.to_latlon(x, y)
        truth = true_aqi(lat, lon, t)
        if self.anchor:                                                     # a PM sensor: small error
            rel = 0.10
            aqi = truth * math.exp(self.rng.gauss(0, rel))
        else:                                                               # the camera model: larger error, rare big mistakes
            rel = 0.30
            aqi = truth * math.exp(self.rng.gauss(0, rel))
            if self.rng.random() < 0.04:
                aqi = truth * self.rng.choice((0.35, 2.6))
        return dict(t=t, lat=round(lat, 6), lon=round(lon, 6), aqi=round(aqi, 1), sd=round(rel * aqi, 1), speed=round(self.kmh, 1), truth=truth)


def fleet(n_buses, seed=1):
    rng = random.Random(seed)
    return [Bus(f'SIM-{i + 1:02d}', ROUTES[i % len(ROUTES)], anchor=(i % 6 == 5), rng=random.Random(rng.random())) for i in range(n_buses)]


def post(url, body):
    req = urllib.request.Request(url, json.dumps(body).encode(), {'Content-Type': 'application/json'})
    return json.loads(urllib.request.urlopen(req, timeout=10).read())


def run_live(a):
    buses = fleet(a.buses)
    t0 = time.time()
    sim_t = 0.0
    print(f'{len(buses)} simulated buses -> {a.server}   (x{a.speedup:g}; Ctrl+C to stop)')
    while a.hours <= 0 or sim_t < a.hours * 3600:
        tick = time.time()
        for _ in range(int(a.speedup)):                                     # 1 simulated second at a time
            for b in buses:
                r = b.step(sim_t, 1.0)
                if r:
                    r.pop('truth')
                    r['t'] = t0 + sim_t                                     # real-looking clock for the website
                    b.out = getattr(b, 'out', []) + [r]
            sim_t += 1
        for b in buses:
            if getattr(b, 'out', None):
                post(a.server + '/api/readings', dict(bus=b.name, sim=True, kind='sensor' if b.anchor else 'camera', readings=b.out))
                b.out = []
        time.sleep(max(0, 1 - (time.time() - tick)))


def evaluate(a):
    """3 simulated hours without a server: how close are different ways of making the map to the invented truth?"""
    buses = fleet(a.buses)
    cmap = cellmap.CityMap()
    last, sums, read_at = {}, {}, {}                                       # two simple maps to compare with
    T = int(3 * 3600)
    err = {k: [] for k in ('filter', 'last reading', 'average so far')}
    event_err = {k: [] for k in err}
    ex, ey = cellmap.to_xy(*PLACES[EVENT['place']])
    for t in range(T):
        for b in buses:
            r = b.step(float(t), 1.0)
            if not r:
                continue
            cmap.add(r['t'], r['lat'], r['lon'], r['aqi'], r['sd'], b.name)
            c = cellmap.cell_of(r['lat'], r['lon'])
            last[c] = r['aqi']
            read_at[c] = t
            s = sums.setdefault(c, [0.0, 0])
            s[0] += math.log(r['aqi']); s[1] += 1
        if t % 300 == 0 and t > 1800:                                      # every 5 minutes, after a warm-up
            s_m = cellmap.PARAMS['cell_m']
            for c, cell in cmap.cells.items():
                if cell.n == 0:
                    continue
                lat, lon = cellmap.to_latlon((c[0] + 0.5) * s_m, (c[1] + 0.5) * s_m)
                truth = math.log(true_aqi(lat, lon, t))
                e = dict([('filter', cell.m - truth), ('last reading', math.log(last[c]) - truth), ('average so far', sums[c][0] / sums[c][1] - truth)])
                x, y = cellmap.to_xy(lat, lon)
                # near the event, while it lasts, and only cells a bus has read since it started (others cannot know)
                near_event = (math.hypot(x - ex, y - ey) < 600 and EVENT['start_s'] <= t <= EVENT['start_s'] + EVENT['length_s']
                              and read_at[c] >= EVENT['start_s'])
                for k, v in e.items():
                    err[k].append(abs(v))
                    if near_event:
                        event_err[k].append(abs(v))
    cat_ok = lambda es: 100 * sum(1 for e in es if e < 0.25) / max(1, len(es))
    print(f'{len(buses)} buses, 3 simulated hours, {cmap.stats["readings"]:,} readings, {sum(c.n > 0 for c in cmap.cells.values())} cells read')
    print(f'{"map made by":18s} {"typical error":>14s} {"within 25%":>11s} {"near the sudden event*":>24s}')
    for k in err:
        med = sorted(err[k])[len(err[k]) // 2]
        ev = sorted(event_err[k])[len(event_err[k]) // 2] if event_err[k] else float('nan')
        print(f'{k:18s} {100 * (math.exp(med) - 1):13.0f}% {cat_ok(err[k]):10.0f}% {100 * (math.exp(ev) - 1):23.0f}%')
    print('* cells within 600 m of the event that a bus has read since it started')
    print('surprises held:', cmap.stats['surprises_held'], '| confirmed as real events:', cmap.stats['events_confirmed'], '| dropped as mistakes:', cmap.stats['dropped'])
    qs = sorted(cellmap.PARAMS['range_var'] / c.q for c in cmap.cells.values() if c.n >= 10)
    if qs:
        print(f'learned time scale per cell (prior {cellmap.PARAMS["tau_s"]:.0f} s): from {qs[0]:.0f} s to {qs[-1]:.0f} s, median {qs[len(qs) // 2]:.0f} s')


def send_drive(a):
    """A real drive saved by the app (drive.csv): the app's own predictions, placed on the map. Not simulated."""
    mid = {'Good': 30, 'Satisfactory': 75, 'Moderate': 150, 'Poor': 250, 'Very Poor': 350, 'Severe': 450}
    rows = [r for r in csv.DictReader(open(a.drive)) if r.get('lat') and r.get('lon') and r.get('pred_cat') in mid]
    if not rows:
        print('no rows with GPS and a prediction in', a.drive)
        return
    out = []
    for r in rows:
        aqi = mid[r['pred_cat']]
        conf = float(r['pred_conf'] or 0.5)
        out.append(dict(t=float(r['epoch_ms']) / 1000, lat=float(r['lat']), lon=float(r['lon']), aqi=aqi,
                        sd=aqi * (0.25 + 0.5 * (1 - conf)), speed=float(r['speed_kmh']) if r.get('speed_kmh') else None))
    for i in range(0, len(out), 200):
        print(post(a.server + '/api/readings', dict(bus=a.bus, sim=False, kind='camera', readings=out[i:i + 200])))


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('--server', default='http://localhost:8765')
    ap.add_argument('--buses', type=int, default=12)
    ap.add_argument('--speedup', type=float, default=60)
    ap.add_argument('--hours', type=float, default=0, help='stop after this many simulated hours (0 = run until stopped)')
    ap.add_argument('--evaluate', action='store_true')
    ap.add_argument('--drive')
    ap.add_argument('--bus', default='QIDK-01')
    a = ap.parse_args()
    if a.evaluate:
        evaluate(a)
    elif a.drive:
        send_drive(a)
    else:
        run_live(a)
