"""Builds the data for the app's Project demo page: 13 buses, each a drive video made from TRAQID photos.

    python3 make_demo_fleet.py [--buses 13] [--minutes 6] [--lapse 5] [--out DIR]
    adb push <out>/. /sdcard/Android/data/com.qcom.aistack_objdetect/files/demo/

Photos, sensor values and speeds are real (speed read from the rear dashcam overlay); the routes are not, since
TRAQID has no GPS, so each drive is placed on a real Hyderabad road.
"""
import argparse
import csv
import json
import math
import os
import shutil
import sys
import urllib.request
from multiprocessing import Pool

import cv2
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import make_drive_video as M  # noqa: E402  the video method (flow, blur, blend, overlay kept)

ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
OVERLAY = os.path.join(ROOT, '03_Dataset_TRAQID', 'rear_overlay_speed_26k.csv')
DATA = os.path.expanduser('~/qairt_toolchain/aqi_eval/traqid_full')
OUT = os.path.expanduser('~/qairt_toolchain/aqi_eval/demo_fleet/out')
TEST = os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'test_split.csv')
FPS = 30

PLACES = {
    'Lingampally': (17.4914, 78.3170), 'IIIT': (17.4455, 78.3489), 'Gachibowli': (17.4401, 78.3489),
    'Kondapur': (17.4615, 78.3570), 'Miyapur': (17.4968, 78.3614), 'Hitec City': (17.4504, 78.3810),
    'Madhapur': (17.4483, 78.3915), 'Kukatpally': (17.4948, 78.3996), 'Moosapet': (17.4690, 78.4260),
    'Jubilee Hills': (17.4326, 78.4071), 'Banjara Hills': (17.4150, 78.4380), 'Erragadda': (17.4573, 78.4326),
    'SR Nagar': (17.4416, 78.4420), 'Ameerpet': (17.4375, 78.4483), 'Panjagutta': (17.4262, 78.4512),
    'Khairatabad': (17.4120, 78.4610), 'Begumpet': (17.4447, 78.4664), 'Bowenpally': (17.4700, 78.4800),
    'Kompally': (17.5370, 78.4860), 'Alwal': (17.5030, 78.5100), 'Paradise': (17.4432, 78.4867),
    'Secunderabad': (17.4344, 78.5013), 'Malkajgiri': (17.4530, 78.5280), 'ECIL': (17.4700, 78.5720),
    'Tarnaka': (17.4280, 78.5386), 'Uppal': (17.4018, 78.5602), 'Nagole': (17.3800, 78.5650),
    'LB Nagar': (17.3457, 78.5522), 'Dilsukhnagar': (17.3688, 78.5247), 'Malakpet': (17.3740, 78.5000),
    'Santosh Nagar': (17.3450, 78.5100), 'Koti': (17.3850, 78.4840), 'Abids': (17.3920, 78.4760),
    'Lakdikapul': (17.4040, 78.4650), 'Charminar': (17.3616, 78.4747), 'Falaknuma': (17.3310, 78.4670),
    'Mehdipatnam': (17.3959, 78.4335), 'Tolichowki': (17.3984, 78.4104), 'Attapur': (17.3700, 78.4300),
    'Rajendranagar': (17.3200, 78.4000), 'Nampally': (17.3870, 78.4680),
}
MEMORY_SPOT = 'Panjagutta'
# Routes (through these places, on real roads). The first three pass the memory spot early on.
ROUTES = [
    ['Jubilee Hills', 'Panjagutta', 'Khairatabad', 'Lakdikapul', 'Abids', 'Koti', 'Malakpet', 'Dilsukhnagar'],
    ['Erragadda', 'SR Nagar', 'Ameerpet', 'Panjagutta', 'Banjara Hills', 'Mehdipatnam', 'Attapur'],
    ['Begumpet', 'Panjagutta', 'Ameerpet', 'Erragadda', 'Moosapet', 'Kukatpally', 'Miyapur'],
    ['Lingampally', 'IIIT', 'Gachibowli', 'Hitec City', 'Madhapur', 'Jubilee Hills'],
    ['Miyapur', 'Kondapur', 'Hitec City', 'Madhapur', 'Jubilee Hills', 'Banjara Hills'],
    ['Kompally', 'Bowenpally', 'Paradise', 'Secunderabad', 'Tarnaka'],
    ['Alwal', 'Malkajgiri', 'ECIL', 'Tarnaka', 'Uppal'],
    ['Secunderabad', 'Tarnaka', 'Uppal', 'Nagole', 'LB Nagar'],
    ['LB Nagar', 'Dilsukhnagar', 'Malakpet', 'Koti', 'Abids', 'Nampally'],
    ['Charminar', 'Falaknuma', 'Santosh Nagar', 'Dilsukhnagar'],
    ['Mehdipatnam', 'Tolichowki', 'Gachibowli', 'IIIT'],
    ['Rajendranagar', 'Attapur', 'Mehdipatnam', 'Lakdikapul', 'Nampally', 'Charminar'],
    ['Kukatpally', 'Bowenpally', 'Begumpet', 'Paradise', 'Secunderabad'],
    ['Uppal', 'Tarnaka', 'Secunderabad', 'Paradise', 'Begumpet', 'Ameerpet'],
    ['Koti', 'Charminar', 'Attapur', 'Rajendranagar'],
]
# The first minute of the demo, at the memory spot (video seconds; bus number: when it gets there, its part):
#   buses 2 and 3 (clean days) read it first: the map becomes sure it is Satisfactory
#   bus 1 (the Very Poor day) stops at its signal: a surprise, held back, then confirmed by its next reading
SCENE = {2: (4, 'build'), 3: (9, 'build'), 1: (15, 'surprise')}


def sec12(t):
    h, m, s = map(int, t.split(':'))
    return (h % 12) * 3600 + m * 60 + s


def load():
    meta = {r['Image']: r for r in csv.DictReader(open(os.path.join(DATA, 'TRAQID.csv')))}
    ov = [r for r in csv.DictReader(open(OVERLAY)) if r['speed_kmh'].strip() and r['time'].strip()]
    rows = []
    for r in sorted(ov, key=lambda r: int(r['image'])):
        m = meta.get(r['image'])
        if m and os.path.exists(os.path.join(DATA, 'front', r['image'] + '.png')):
            rows.append(dict(m, clock=r['time'].strip(), kmh=float(r['speed_kmh'])))
    return rows


def sessions(rows):
    """Runs of photos with consecutive ids and a dashcam clock that keeps going (breaks up to 20 min are stops)."""
    out, cur = [], [rows[0]]
    for a, b in zip(rows, rows[1:]):
        d = (sec12(b['clock']) - sec12(a['clock'])) % 43200
        if int(b['Image']) - int(a['Image']) <= 3 and 0 < d <= 1200:
            cur.append(b)
        else:
            out.append(cur)
            cur = [b]
    out.append(cur)
    return out


def gaps(sess):
    """Real seconds each photo lasts: the gap on the dashcam clock to the next photo. A long gap (the dashcam was
    paused, e.g. at a stop) counts as 15 s of standing still."""
    g = []
    for a, b in zip(sess, sess[1:]):
        d = (sec12(b['clock']) - sec12(a['clock'])) % 43200
        g.append((float(d), False) if d <= 40 else (15.0, True))
    return g + [(5.0, False)]


def cut_trips(rows, video_s, lapse):
    trips = []
    for s in sessions(rows):
        g = gaps(s)
        i = 0
        while i < len(s):
            t, j = 0.0, i
            while j < len(s) and t < video_s:
                t += g[j][0] / lapse
                j += 1
            if t < video_s:
                break
            trips.append([(s[k], g[k][0], g[k][1]) for k in range(i, j)])
            i = j
    return trips


def score(trip):
    cats = [r['aqi_cat'] for r, _, _ in trip]
    return len(set(cats)), sum(v for v in [r['kmh'] for r, _, _ in trip]) / len(trip)


def pick(trips, n):
    """n trips: as many different days and kinds of air as possible, moving ones first."""
    trips = [t for t in trips if score(t)[1] >= 8]                     # mostly standing trips make dull buses
    by_day = {}
    for t in trips:
        by_day.setdefault(t[0][0]['created_at'][:10], []).append(t)
    for v in by_day.values():
        v.sort(key=score, reverse=True)
    out = []
    while len(out) < n and any(by_day.values()):
        for d in sorted(by_day):
            if by_day[d] and len(out) < n:
                out.append(by_day[d].pop(0))
    return out


def osrm(names):
    pts = ';'.join('%f,%f' % (PLACES[p][1], PLACES[p][0]) for p in names)
    url = 'https://router.project-osrm.org/route/v1/driving/%s?overview=full&geometries=geojson' % pts
    req = urllib.request.Request(url, headers={'User-Agent': 'IIITH-AQI-demo/1.0 (student project)'})
    j = json.load(urllib.request.urlopen(req, timeout=30))
    coords = [(lat, lon) for lon, lat in j['routes'][0]['geometry']['coordinates']]
    snapped = [(w['location'][1], w['location'][0]) for w in j['waypoints']]
    return coords, snapped


def metres(a, b):
    k = math.cos(math.radians(17.4))
    return math.hypot((b[1] - a[1]) * 111320 * k, (b[0] - a[0]) * 111320)


def along(coords):
    cum = [0.0]
    for a, b in zip(coords, coords[1:]):
        cum.append(cum[-1] + metres(a, b))
    return cum


def point_at(coords, cum, s):
    s = max(0.0, min(cum[-1], s))
    lo, hi = 0, len(cum) - 1
    while hi - lo > 1:
        mid = (lo + hi) // 2
        if cum[mid] <= s: lo = mid
        else: hi = mid
    f = 0 if cum[hi] == cum[lo] else (s - cum[lo]) / (cum[hi] - cum[lo])
    a, b = coords[lo], coords[hi]
    return a[0] + f * (b[0] - a[0]), a[1] + f * (b[1] - a[1])


def nearest_place(lat, lon):
    return min(PLACES, key=lambda p: metres((lat, lon), PLACES[p]))


def build_route(k, trip, lapse, cache):
    """The bus's road (a round trip if its drive is longer than the route) and where along it the drive starts."""
    names = ROUTES[k % len(ROUTES)]
    key = '|'.join(names)
    if key not in cache:
        cache[key] = osrm(names)
    coords, snapped = cache[key]
    dist = sum(r['kmh'] / 3.6 * g for r, g, stop in trip if not stop)
    start = 0.0
    if (k + 1) in SCENE and MEMORY_SPOT in names:
        # start so that the bus reaches the memory spot at its scene time
        cum = along(coords)
        spot = snapped[names.index(MEMORY_SPOT)]
        i = min(range(len(coords)), key=lambda i: metres(coords[i], spot))
        t, s = 0.0, 0.0
        for r, g, stop in trip:
            if t >= SCENE[k + 1][0]: break
            s += 0 if stop else r['kmh'] / 3.6 * g
            t += g / lapse
        start = cum[i] - s
        if start < 0:
            raise SystemExit('route %d is too short before %s' % (k, MEMORY_SPOT))
        coords = coords[:]                    # keep the road from the start point on
    cum = along(coords)
    while cum[-1] - start < dist:             # the bus turns round at the end of its route and comes back
        coords = coords + coords[::-1][1:]
        cum = along(coords)
    return names, coords, cum, start, dist


BASE = 1.10             # every view is cropped a little, so photos can be moved and scaled without empty edges
BLEND = 0.5             # the last half of each photo's time is a dissolve into the next one, lined up on it


def zoom_of(metres):
    """How much bigger the road ahead looks after driving `metres` (a photo 30 m on looks like this one x1.2)."""
    return 1 + min(0.45, metres / 150.0)


def about(s, cx, cy):
    """Scaling by s around (cx, cy), as a 3x3 matrix."""
    return np.array([[s, 0, (1 - s) * cx], [0, s, (1 - s) * cy], [0, 0, 1]], np.float64)


_ORB = {}


def line_up(nxt, cur, side, z):
    """Where the next photo sits in this one: the similarity (scale, turn, shift) that maps the next photo's points onto
    the same road, buildings and lights in this photo (ORB features + RANSAC). If too little matches (dark, a turn, a
    truck in front), it is taken as a plain zoom by the distance driven."""
    w, h = M.SIZE
    vy = h * (0.45 if side == 'front' else 0.5)
    guess = about(1 / z if side == 'front' else z, w / 2, vy)
    if 'orb' not in _ORB:
        _ORB['orb'] = cv2.ORB_create(2000, fastThreshold=10)
        _ORB['bf'] = cv2.BFMatcher(cv2.NORM_HAMMING, crossCheck=True)
    mask = np.full((h, w), 255, np.uint8)
    if side == 'rear':
        mask[M.REAR_OVERLAY_Y - 6:] = 0            # not the dashcam's text
    ka, da = _ORB['orb'].detectAndCompute(cv2.cvtColor(nxt, cv2.COLOR_BGR2GRAY), mask)
    kb, db = _ORB['orb'].detectAndCompute(cv2.cvtColor(cur, cv2.COLOR_BGR2GRAY), mask)
    if da is None or db is None or len(ka) < 30 or len(kb) < 30:
        return guess, False
    m = _ORB['bf'].match(da, db)
    if len(m) < 25:
        return guess, False
    pa = np.float32([ka[x.queryIdx].pt for x in m]); pb = np.float32([kb[x.trainIdx].pt for x in m])
    A, inl = cv2.estimateAffinePartial2D(pa, pb, method=cv2.RANSAC, ransacReprojThreshold=3.0, maxIters=3000)
    if A is None or inl is None or inl.sum() < 25:
        return guess, False
    sc = math.hypot(A[0, 0], A[1, 0]); rot = math.degrees(math.atan2(A[1, 0], A[0, 0]))
    ok = (0.55 < sc < 1.03 if side == 'front' else 0.97 < sc < 1.8) and abs(rot) < 6 and abs(A[0, 2]) < w and abs(A[1, 2]) < h
    if not ok:
        return guess, False
    T = np.vstack([A, [0, 0, 1]]).astype(np.float64)
    # where the next photo lands in this one: it must stay roughly where the road goes
    return T, True


def warp(img, T):
    return cv2.warpAffine(img, T[:2].astype(np.float32), M.SIZE, flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT)


def hyperlapse(photos, zooms, frames, side):
    """One continuous drive from photos 5 s apart, like a dashcam hyperlapse. Each photo keeps moving the way the bus
    drives (front: grows towards the road ahead; rear: shrinks away from it) by as much as the bus really drove, and
    in the second half of its time the next photo dissolves in lined up on it (line_up), so the road and buildings
    flow on and only the traffic changes. Then the view eases back to the plain photo. Speed 0 = no zoom."""
    w, h = M.SIZE
    vy = h * (0.45 if side == 'front' else 0.5)
    base = about(BASE, w / 2, vy)
    P = base.copy()                               # how photo k is shown when its time starts
    matched = 0
    f = 0
    for k, (img, z, n) in enumerate(zip(photos, zooms, frames)):
        nxt = photos[k + 1] if k + 1 < len(photos) else None
        T = None
        if nxt is not None:
            T, good = line_up(nxt, img, side, z)
            matched += good
        for i in range(n):
            u = i / n
            e = u * u * (3 - 2 * u)               # ease the view from where the last photo left it back to plain
            D = (1 - e) * P + e * base
            mot = about(z ** u if side == 'front' else z ** -u, w / 2, vy)
            shake = np.array([[1, 0, 0.6 * math.sin(2 * math.pi * 0.17 * f / FPS)],
                              [0, 1, (0.5 * math.sin(2 * math.pi * 1.6 * f / FPS) + 0.25 * math.sin(2 * math.pi * 4.1 * f / FPS)) if z > 1.001 else 0],
                              [0, 0, 1]])
            V = shake @ D @ mot
            frame = warp(img, V).astype(np.float32)
            a = 0.0
            if T is not None and u > 1 - BLEND:
                t = (u - (1 - BLEND)) / BLEND
                a = t * t * (3 - 2 * t)
                frame = (1 - a) * frame + a * warp(nxt, V @ T).astype(np.float32)
            out = np.clip(frame, 0, 255).astype(np.uint8)
            if side == 'rear':                  # the dashcam's text is burned into the photo: keep it still and sharp
                src = img if (nxt is None or a < 0.5) else nxt
                out[M.REAR_OVERLAY_Y:] = src[M.REAR_OVERLAY_Y:]
            f += 1
            yield out
        if T is not None:                         # the next photo starts exactly where the dissolve left it
            P = base @ about(z if side == 'front' else 1 / z, w / 2, vy) @ T
            # never drift far: keep its scale within 30% of plain
            sc = math.hypot(P[0, 0], P[1, 0]) / BASE
            if not 0.77 < sc < 1.3:
                P = base.copy()
    hyperlapse.matched = matched


def render(job):
    k, out, trip, lapse = job
    cv2.setNumThreads(1)
    d = os.path.join(out, 'bus_%02d' % (k + 1))
    load = lambda side, r: cv2.resize(cv2.imread(os.path.join(DATA, side, r['Image'] + '.png')), M.SIZE)
    frames = [max(1, round(g / lapse * FPS)) for r, g, stop in trip]
    zooms = [1.0 if stop else zoom_of(r['kmh'] / 3.6 * g) for r, g, stop in trip]
    for side in ('front', 'rear'):
        w = cv2.VideoWriter(os.path.join(d, side + '.mp4'), cv2.VideoWriter_fourcc(*'mp4v'), FPS, M.SIZE)
        for frame in hyperlapse([load(side, r) for r, _, _ in trip], zooms, frames, side):
            w.write(frame)
        w.release()
    return k


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--buses', type=int, default=13)
    ap.add_argument('--minutes', type=float, default=6)
    ap.add_argument('--lapse', type=float, default=5)
    ap.add_argument('--out', default=OUT)
    ap.add_argument('--plan', action='store_true')
    ap.add_argument('--videos-only', action='store_true', help='only re-make the videos (drive.csv etc. stay as they are)')
    ap.add_argument('--no-videos', action='store_true', help='only re-make the routes, drive.csv and fleet.json (the videos do not depend on them)')
    ap.add_argument('--jobs', type=int, default=max(1, (os.cpu_count() or 4) - 4))
    args = ap.parse_args()
    video_s = args.minutes * 60
    test_ids = {r['Image'] for r in csv.DictReader(open(TEST))}

    rows = load()
    trips = cut_trips(rows, video_s, args.lapse)
    chosen = pick(trips, args.buses)
    if len(chosen) < args.buses:
        raise SystemExit('only %d trips of %.0f s' % (len(chosen), video_s))
    # the memory scene works best when its buses see different air: put the dirtiest and the cleanest first
    mean_aqi = lambda t: sum(float(r['aqi']) for r, _, _ in t[:60]) / 60
    moving_early = lambda t: sum(r['kmh'] for r, _, _ in t[:50]) / 50
    early = sorted([t for t in chosen if moving_early(t) >= 10], key=mean_aqi)
    if len(early) >= 3:
        firsts = [early[-1], early[0], early[len(early) // 2]]
        chosen = firsts + [t for t in chosen if all(t is not f for f in firsts)]

    cache, buses = {}, []
    for k, trip in enumerate(chosen):
        names, coords, cum, start, dist = build_route(k, trip, args.lapse, cache)
        buses.append((names, coords, cum, start, dist))
        print('bus %2d  %s  %s %s  %d photos  %.1f km  AQI %s  route %s -> %s (%.1f km road)' % (
            k + 1, trip[0][0]['created_at'][:10], trip[0][0]['Season'], trip[0][0]['Day_or_Night'], len(trip),
            dist / 1000, '/'.join(sorted({r['aqi_cat'][:4] for r, _, _ in trip})), names[0], names[-1], cum[-1] / 1000))
    if args.plan:
        return

    if args.videos_only:
        with Pool(args.jobs) as p:
            for k in p.imap_unordered(render, [(k, args.out, t, args.lapse) for k, t in enumerate(chosen)]):
                print('video done: bus %d' % (k + 1), flush=True)
        return
    os.makedirs(args.out, exist_ok=True)
    for side in ('front', 'rear'):
        os.makedirs(os.path.join(args.out, 'photos', side), exist_ok=True)
    fleet = {'lapse': args.lapse, 'video_s': video_s, 'fps': FPS, 'memory_spot': MEMORY_SPOT,
             'memory_latlon': PLACES[MEMORY_SPOT], 'memory_buses': sorted(SCENE),
             'scene': [{'bus': b, 'at_s': t, 'role': r} for b, (t, r) in sorted(SCENE.items(), key=lambda x: x[1][0])],
             'buses': []}
    for k, (trip, (names, coords, cum, start, dist)) in enumerate(zip(chosen, buses)):
        d = os.path.join(args.out, 'bus_%02d' % (k + 1))
        os.makedirs(d, exist_ok=True)
        with open(os.path.join(d, 'route.csv'), 'w', newline='') as f:
            w = csv.writer(f)
            w.writerow(['lat', 'lon', 'm'])
            for (lat, lon), m in zip(coords, cum):
                w.writerow(['%.6f' % lat, '%.6f' % lon, '%.1f' % m])
        with open(os.path.join(d, 'drive.csv'), 'w', newline='') as f:
            w = csv.writer(f)
            w.writerow(['photo', 'video_ms', 'hold_ms', 'real_s', 'created_at', 'image', 'temperature', 'humidity',
                        'season', 'day_or_night', 'pm25', 'pm10', 'aqi', 'aqi_cat', 'in_test', 'dashcam_time',
                        'speed_kmh', 'stop', 'route_m', 'lat', 'lon', 'place'])
            vms, s = 0, start
            for i, (r, g, stop) in enumerate(trip):
                n = max(1, round(g / args.lapse * FPS))
                hold = round(n * 1000 / FPS)
                lat, lon = point_at(coords, cum, s)
                v = 0.0 if stop else r['kmh']
                w.writerow([i, vms, hold, g, r['created_at'], r['Image'], r['Temperature'], r['Humidity'], r['Season'],
                            r['Day_or_Night'], r['PM2.5'], r['PM10'], r['aqi'], r['aqi_cat'], int(r['Image'] in test_ids),
                            r['clock'], v, int(stop), '%.1f' % s, '%.6f' % lat, '%.6f' % lon, nearest_place(lat, lon)])
                vms += hold
                s += v / 3.6 * g
                for side in ('front', 'rear'):
                    dst = os.path.join(args.out, 'photos', side, r['Image'] + '.png')
                    if not os.path.exists(dst):
                        shutil.copyfile(os.path.join(DATA, side, r['Image'] + '.png'), dst)
        fleet['buses'].append({'id': k + 1, 'name': 'Bus %d' % (k + 1), 'from': names[0], 'to': names[-1],
                               'via': names[1:-1], 'drive_day': trip[0][0]['created_at'][:10],
                               'season': trip[0][0]['Season'], 'day_or_night': trip[0][0]['Day_or_Night'],
                               'photos': len(trip), 'km': round(dist / 1000, 2), 'video_ms': vms})
    json.dump(fleet, open(os.path.join(args.out, 'fleet.json'), 'w'), indent=1)

    if args.no_videos:
        print('routes and drive files written (videos kept)')
        return
    with Pool(args.jobs) as p:
        for k in p.imap_unordered(render, [(k, args.out, t, args.lapse) for k, t in enumerate(chosen)]):
            print('video done: bus %d' % (k + 1), flush=True)
    print('push it:\n  adb push %s/. /sdcard/Android/data/com.qcom.aistack_objdetect/files/demo/' % args.out)


if __name__ == '__main__':
    main()
