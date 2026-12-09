"""A drive recorded with the car's dashcam, from the SD card to the map.

The QIDK takes one camera, so a drive is recorded on the dashcam (front + rear), with a GPS app on a phone and the
sensor node logging temperature, humidity and PM. Then:

    1. prepare   python3 drive_tool.py prepare <dashcam folder> --gps <gps file(s)> [--sensor <log>] [--offset S]
                 Writes plan.csv into the dashcam folder: every moment to read (default once a second of video), with
                 its true time, position and speed (GPS), and the weather and PM at that moment (sensor node).
    2. QIDK      push the folder and process it on the "Recorded drive" page (the model on the NPU, front + rear from
                 memory); it writes readings.csv next to plan.csv. Pull it back.
    3. map       python3 drive_tool.py map <readings.csv> [--out DIR] [--server http://localhost:8765]
                 Draws the drive coloured by AQI class on the street map, builds the 100 m map, compares the sampling
                 rules on the same drive, and can send the readings to the city server (shown on the website).

Times: the dashcam names its clips by its own clock (e.g. 20261116_183000_F.MP4, local time). --offset is how many
seconds to add to the dashcam's clock to get the true time; film a phone's clock with the dashcam before driving and
read it off. GPS files (GPX, KML, NMEA, or CSV with time / latitude / longitude columns) carry true time.
Sensor log: CSV with a time column and temperature / humidity (and PM2.5 / PM10) columns, or the ESP32's
"AQ,temp,hum,pm25,pm10" lines with a time in front.
"""
import argparse
import bisect
import csv
import datetime as dt
import json
import math
import os
import re
import sys
import time
import urllib.request
import xml.etree.ElementTree as ET
from zoneinfo import ZoneInfo

import cellmap

CATS = cellmap.CATEGORIES
COLORS = ['#34C759', '#A6D84A', '#FFCC00', '#FF9500', '#FF3B30', '#A2213E']
VIDEO = ('.mp4', '.mov', '.ts', '.avi', '.mkv')


# ---------------------------------------------------------------------------------------------------------------------
# Time
# ---------------------------------------------------------------------------------------------------------------------

def parse_time(s, tz):
    """A time from a log: epoch seconds / ms, ISO 8601 (with or without zone), 'YYYY-MM-DD HH:MM:SS'. -> epoch s."""
    s = str(s).strip()
    if not s:
        return None
    if re.fullmatch(r'\d{9,10}(\.\d+)?', s):
        return float(s)
    if re.fullmatch(r'\d{12,13}', s):
        return int(s) / 1000.0
    t = s.replace('Z', '+00:00').replace('/', '-')
    for fmt in (None, '%Y-%m-%d %H:%M:%S.%f', '%Y-%m-%d %H:%M:%S', '%d-%m-%Y %H:%M:%S', '%Y-%m-%dT%H:%M:%S'):
        try:
            d = dt.datetime.fromisoformat(t) if fmt is None else dt.datetime.strptime(t, fmt)
            if d.tzinfo is None:
                d = d.replace(tzinfo=tz)
            return d.timestamp()
        except ValueError:
            continue
    return None


def clip_start(name, tz):
    """The start time written in a dashcam clip's name, e.g. 20261116_183000_F.MP4 or 2026_1116_183000."""
    m = re.search(r'(20\d{2})\D?(\d{2})\D?(\d{2})\D?(\d{2})\D?(\d{2})\D?(\d{2})', name)
    if not m:
        return None
    y, mo, d, h, mi, s = map(int, m.groups())
    try:
        return dt.datetime(y, mo, d, h, mi, s, tzinfo=tz).timestamp()
    except ValueError:
        return None


def season_of(month):
    return 'Summer' if 3 <= month <= 6 else 'Monsoon' if 7 <= month <= 10 else 'Winter'       # as LiveWeather.java


# ---------------------------------------------------------------------------------------------------------------------
# GPS and sensor logs
# ---------------------------------------------------------------------------------------------------------------------

def read_gps(paths, tz):
    """[(t, lat, lon, speed_kmh or None)] sorted by time, from GPX / KML / NMEA / CSV files."""
    pts = []
    for p in paths:
        low = p.lower()
        text = open(p, encoding='utf-8', errors='ignore').read()
        if low.endswith('.gpx') or '<gpx' in text[:500]:
            root = ET.fromstring(text)
            for el in root.iter():
                if el.tag.endswith('trkpt') or el.tag.endswith('wpt'):
                    t = sp = None
                    for ch in el:
                        if ch.tag.endswith('time'):
                            t = parse_time(ch.text, tz)
                        elif ch.tag.endswith('speed'):
                            sp = float(ch.text) * 3.6
                        elif ch.tag.endswith('extensions'):
                            for e in ch.iter():
                                if e.tag.endswith('speed') and e.text:
                                    sp = float(e.text) * 3.6
                    if t is not None:
                        pts.append((t, float(el.get('lat')), float(el.get('lon')), sp))
        elif low.endswith('.kml') or '<kml' in text[:500]:
            root = ET.fromstring(text)
            whens = [parse_time(e.text, tz) for e in root.iter() if e.tag.endswith('when')]
            coords = [e.text.split() for e in root.iter() if e.tag.endswith('coord')]
            for t, c in zip(whens, coords):
                pts.append((t, float(c[1]), float(c[0]), None))
        elif '$GPRMC' in text or '$GNRMC' in text:
            for line in text.splitlines():
                f = line.split(',')
                if len(f) > 9 and f[0][3:] == 'RMC' and f[2] == 'A':
                    hh, mm, ss = f[1][0:2], f[1][2:4], f[1][4:]
                    dd, mo, yy = f[9][0:2], f[9][2:4], f[9][4:6]
                    t = dt.datetime(2000 + int(yy), int(mo), int(dd), int(hh), int(mm), int(float(ss)), tzinfo=dt.timezone.utc).timestamp()
                    lat = int(f[3][:2]) + float(f[3][2:]) / 60 * (1 if f[4] == 'N' else -1)
                    lon = int(f[5][:3]) + float(f[5][3:]) / 60 * (1 if f[6] == 'E' else -1)
                    pts.append((t, lat, lon, float(f[7]) * 1.852 if f[7] else None))
        else:
            rows = list(csv.DictReader(open(p, encoding='utf-8', errors='ignore')))
            if not rows:
                continue
            keys = {k.lower().strip(): k for k in rows[0]}
            pick = lambda *names: next((keys[k] for k in keys for n in names if n in k), None)
            kt, ka, ko = pick('time', 'date'), pick('lat'), pick('lon', 'lng')
            ks = pick('speed')
            if not (kt and ka and ko):
                print(f'  {p}: no time / latitude / longitude columns found, skipped')
                continue
            for r in rows:
                t = parse_time(r[kt], tz)
                try:
                    lat, lon = float(r[ka]), float(r[ko])
                except ValueError:
                    continue
                sp = None
                if ks and r[ks]:
                    try:
                        sp = float(r[ks]) * (3.6 if 'm/s' in ks.lower() or 'mps' in ks.lower() else 1)
                    except ValueError:
                        pass
                if t is not None:
                    pts.append((t, lat, lon, sp))
        print(f'  {p}: {len(pts)} GPS points so far')
    pts.sort()
    return pts


def metres(a, b):
    k = math.cos(math.radians(a[0]))
    return math.hypot((b[0] - a[0]) * 111320, (b[1] - a[1]) * 111320 * k)


def gps_at(pts, times, t):
    """(lat, lon, speed km/h) at time t, interpolated; None outside the log (more than 10 s away)."""
    if not pts:
        return None
    i = bisect.bisect_left(times, t)
    if i == 0:
        return (pts[0][1], pts[0][2], pts[0][3] or 0.0) if times[0] - t <= 10 else None
    if i >= len(pts):
        return (pts[-1][1], pts[-1][2], pts[-1][3] or 0.0) if t - times[-1] <= 10 else None
    a, b = pts[i - 1], pts[i]
    f = 0 if b[0] == a[0] else (t - a[0]) / (b[0] - a[0])
    lat, lon = a[1] + f * (b[1] - a[1]), a[2] + f * (b[2] - a[2])
    sp = a[3] if a[3] is not None else None
    if sp is None:                                      # from the track: distance over about 10 s
        j0, j1 = bisect.bisect_left(times, t - 5), min(len(pts) - 1, bisect.bisect_left(times, t + 5))
        j0 = min(j0, j1 - 1) if j1 > 0 else 0
        d = sum(metres(pts[k][1:3], pts[k + 1][1:3]) for k in range(j0, j1))
        span = max(1.0, times[j1] - times[j0])
        sp = d / span * 3.6
    return lat, lon, sp


AIR_NODE = re.compile(r'\[DATA\]\s*(\S+ \S+)\s*\|\s*T\s*(\S+)\s*\|\s*RH\s*(\S+)\s*\|\s*PM2\.5\s*(.*?)\s*\|'
                      r'\s*PM10\s*(.*?)\s*\|\s*CO2\s*(.*?)(\s+\(.*)?$')


LOGGED = re.compile(r'^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2} ')
BLOCK_TIME = re.compile(r'^Time\s*:\s*(.+)$')
BLOCK_TEMP = re.compile(r'^Temp\s*:\s*(\S+)\s*C\s+Humidity\s*:\s*(\S+)')
BLOCK_PM = re.compile(r'^PM2\.5\s*:\s*(\S+).*?PM10\s*:\s*(\S+)')


def num(x):
    x = (x or '').strip()
    if '->' in x:                                       # "40.1 -> 48.1": the calibrated value
        x = x.split('->')[1].strip()
    try:
        return float(x) if x not in ('', 'NA', 'nan') else float('nan')
    except ValueError:
        return float('nan')


def read_sensor(path, tz):
    """[(t, temp, hum, pm25, pm10)] from a sensor log. Understood formats:
    - the Air Node's SD card file AQ_Latest.csv (timestamp, temperature_C, humidity_percent, pm25_raw, pm25_cal, ...,
      time_valid): calibrated PM, rows with time_valid=0 left out
    - the Air Node's UART log from the QIDK (air_node_uart.sh) or the laptop (air_node_laptop.py), either firmware:
      15-s blocks ("Time : dd-mm-yyyy hh:mm:ss", "Temp : .. C Humidity: .. %", "PM2.5 : .. PM10: ..", "CO2 : .."),
      or "[DATA] <node time> | T .. | RH .. | .." lines. The node's own clock is used (the logger's when it is not set)
    - any CSV with time / temperature / humidity / PM columns, or ESP32 "AQ,temp,hum,pm25,pm10" lines."""
    out = []
    lines = open(path, encoding='utf-8', errors='ignore').read().splitlines()
    body = [LOGGED.sub('', l).strip() for l in lines]          # without the logger's own time in front
    if any(BLOCK_TIME.match(l) for l in body):
        # the node's 15-s blocks: "Time : 16-11-2026 23:11:21", "Temp : 29.15 C Humidity: 41.79 %",
        # "PM2.5 : 35.4 ug/m3 PM10: 62.1 ug/m3", "CO2 : 717 ppm"
        cur = None
        for l in body + ['Time : end']:
            m = BLOCK_TIME.match(l)
            if m:
                if cur and cur[0] is not None:
                    out.append(tuple(cur))
                cur = [parse_time(m.group(1), tz), float('nan'), float('nan'), float('nan'), float('nan')]
                continue
            if cur is None:
                continue
            if (m := BLOCK_TEMP.match(l)):
                cur[1], cur[2] = num(m.group(1)), num(m.group(2))
            elif (m := BLOCK_PM.match(l)):
                cur[3], cur[4] = num(m.group(1)), num(m.group(2))
    elif any('[DATA]' in l for l in lines):
        for l in lines:
            m = AIR_NODE.search(l)
            if not m:
                continue
            t = parse_time(m.group(1), tz) if not m.group(1).startswith('0000') else None
            if t is None:                                # node clock not set: the QIDK's time in front
                t = parse_time(l[:19], tz)
            if t is not None:
                out.append((t, num(m.group(2)), num(m.group(3)), num(m.group(4)), num(m.group(5))))
    elif any('AQ,' in l for l in lines[:50]):            # "<time> AQ,temp,hum,pm25,pm10" (our ESP32 format)
        for l in lines:
            k = l.find('AQ,')
            if k < 0:
                continue
            t = parse_time(l[:k].strip(' ,;\t'), tz)
            f = l[k:].split(',')
            if t is not None and len(f) >= 3:
                out.append((t, num(f[1]), num(f[2]), num(f[3]) if len(f) > 3 else float('nan'), num(f[4]) if len(f) > 4 else float('nan')))
    else:
        rows = list(csv.DictReader(lines))
        if rows:
            keys = [k for k in rows[0] if k]
            low = {k: k.lower().strip() for k in keys}
            def pick(*names, prefer=None):
                cands = [k for k in keys for n in names if n in low[k]]
                if prefer:                               # e.g. the calibrated column over the raw one
                    best = [k for k in cands if prefer in low[k]]
                    if best:
                        return best[0]
                return cands[0] if cands else None
            kt, kT, kH = pick('timestamp', 'time', 'date'), pick('temp'), pick('hum', 'rh')
            k25, k10 = pick('pm2.5', 'pm25', 'pm2_5', prefer='cal'), pick('pm10', prefer='cal')
            kv = pick('time_valid', 'valid')
            for r in rows:
                if kv and r.get(kv, '1').strip() == '0':
                    continue                             # the node's clock was not set
                t = parse_time(r[kt], tz) if kt else None
                if t is not None:
                    out.append((t, num(r.get(kT)), num(r.get(kH)), num(r.get(k25)), num(r.get(k10))))
    out.sort()
    print(f'  {path}: {len(out)} sensor rows')
    return out


def cpcb_class(pm25, pm10):
    """CPCB AQI class from PM2.5 / PM10 (as SensorLink.java), -1 without PM."""
    def sub(c, br):
        steps = [0, 50, 100, 200, 300, 400, 500]
        if c <= 0:
            return 0
        for i in range(1, len(br)):
            if c <= br[i]:
                return steps[i - 1] + (c - br[i - 1]) * (steps[i] - steps[i - 1]) / (br[i] - br[i - 1])
        return 500
    a = sub(pm25, [0, 30, 60, 90, 120, 250, 380]) if not math.isnan(pm25) else -1
    b = sub(pm10, [0, 50, 100, 250, 350, 430, 510]) if not math.isnan(pm10) else -1
    return -1 if max(a, b) < 0 else cellmap.category(max(a, b))


# ---------------------------------------------------------------------------------------------------------------------
# 1. prepare
# ---------------------------------------------------------------------------------------------------------------------

def video_length_s(path):
    import cv2
    v = cv2.VideoCapture(path)
    n, fps = v.get(cv2.CAP_PROP_FRAME_COUNT), v.get(cv2.CAP_PROP_FPS)
    v.release()
    return n / fps if fps and n else 0.0


def is_rear(path):
    parent = os.path.basename(os.path.dirname(path)).lower()
    base = os.path.splitext(os.path.basename(path))[0]
    return 'rear' in parent or 'back' in parent or base.endswith('R') or base.lower().endswith('rear')


def prepare(args):
    tz = ZoneInfo(args.tz)
    root = os.path.abspath(args.dashcam)
    clips = []
    for d, _, files in os.walk(root):
        for f in files:
            if f.lower().endswith(VIDEO):
                clips.append(os.path.join(d, f))
    clips.sort()
    fronts = [c for c in clips if not is_rear(c)]
    print(f'{len(fronts)} front clips, {len(clips) - len(fronts)} rear clips in {root}')
    gps = read_gps(args.gps, tz) if args.gps else []
    gtimes = [p[0] for p in gps]
    sensor = read_sensor(args.sensor, tz) if args.sensor else []
    stimes = [s[0] for s in sensor]
    rows, skipped, nogps = [], 0, 0
    for f in fronts:
        start = clip_start(os.path.basename(f), tz)
        if start is None:
            print(f'  {os.path.basename(f)}: no time in its name, skipped (rename it or add the time)')
            skipped += 1
            continue
        base, ext = os.path.splitext(os.path.basename(f))
        rear = None
        for c in clips:
            if c != f and is_rear(c):
                cb = os.path.splitext(os.path.basename(c))[0]
                if (base.endswith('F') and cb == base[:-1] + 'R') or cb == base:
                    rear = c
                    break
        length = video_length_s(f)
        step = 1.0 / args.rate
        t = step / 2
        while t < length:
            true = start + args.offset + t
            local = dt.datetime.fromtimestamp(true, tz)
            pos = gps_at(gps, gtimes, true) if gps else None
            nogps += pos is None
            temp, hum, pm25, pm10 = args.temp, args.hum, float('nan'), float('nan')
            if sensor:
                i = bisect.bisect_left(stimes, true)
                best = min((j for j in (i - 1, i) if 0 <= j < len(sensor)), key=lambda j: abs(stimes[j] - true))
                if abs(stimes[best] - true) <= 120:
                    s = sensor[best]
                    temp = s[1] if not math.isnan(s[1]) else temp
                    hum = s[2] if not math.isnan(s[2]) else hum
                    pm25, pm10 = s[3], s[4]
            truth = cpcb_class(pm25, pm10)
            rows.append([len(rows), os.path.relpath(f, root), os.path.relpath(rear, root) if rear else '', int(t * 1000),
                         local.strftime('%Y-%m-%d %H:%M:%S'), f'{true:.1f}',
                         f'{pos[0]:.6f}' if pos else '', f'{pos[1]:.6f}' if pos else '', f'{pos[2]:.1f}' if pos else '',
                         f'{temp:.2f}', f'{hum:.1f}', season_of(local.month), int(local.hour < 6 or local.hour >= 18),
                         '' if math.isnan(pm25) else f'{pm25:.1f}', '' if math.isnan(pm10) else f'{pm10:.1f}',
                         CATS[truth] if truth >= 0 else ''])
            t += step
    out = os.path.join(root, 'plan.csv')
    with open(out, 'w', newline='') as fh:
        w = csv.writer(fh)
        w.writerow(['sample', 'clip_front', 'clip_rear', 'video_ms', 'time_local', 'epoch_s', 'lat', 'lon', 'speed_kmh',
                    'temp_c', 'hum_pct', 'season', 'night', 'pm25', 'pm10', 'truth_class'])
        w.writerows(rows)
    print(f'plan.csv: {len(rows)} moments ({args.rate:g} per second of video), {nogps} without a GPS position, '
          f'{skipped} clips skipped')
    if gps and rows:
        print(f'  GPS log {dt.datetime.fromtimestamp(gtimes[0], tz):%H:%M:%S}–{dt.datetime.fromtimestamp(gtimes[-1], tz):%H:%M:%S}, '
              f'dashcam {rows[0][4][11:]}–{rows[-1][4][11:]} (after the offset of {args.offset:+g} s)')
    name = os.path.basename(root.rstrip('/'))
    print(f'push it:\n  adb shell mkdir -p /sdcard/Android/data/com.qcom.aistack_objdetect/files/recorded/{name}\n'
          f'  adb push "{root}/." /sdcard/Android/data/com.qcom.aistack_objdetect/files/recorded/{name}/')


# ---------------------------------------------------------------------------------------------------------------------
# 3. map: sampling rules, the map, plots, upload
# ---------------------------------------------------------------------------------------------------------------------

def load_readings(path):
    rows = []
    for r in csv.DictReader(open(path)):
        try:
            x = dict(t=float(r['epoch_s']) if r.get('epoch_s') else None, cat=int(r['pred_index']), conf=float(r['confidence']),
                     value=float(r['value']), sd=float(r['sd']), speed=float(r['speed_kmh']) if r.get('speed_kmh') else float('nan'),
                     lat=float(r['lat']) if r.get('lat') else None, lon=float(r['lon']) if r.get('lon') else None,
                     truth=CATS.index(r['truth_class']) if r.get('truth_class') in CATS else -1,
                     npu_ms=float(r.get('npu_ms') or 'nan'), total_ms=float(r.get('total_ms') or 'nan'),
                     decode_ms=float(r.get('decode_ms') or 'nan'), clip=r.get('clip_front', ''), video_ms=int(r.get('video_ms') or 0))
        except (KeyError, ValueError):
            continue
        rows.append(x)
    rows.sort(key=lambda r: (r['t'] if r['t'] is not None else 0, r['clip'], r['video_ms']))
    return rows


def strategy_rates(dense_rate, fixed_every):
    return [
        ('every sample', None),
        (f'fixed, every {fixed_every:g} s', lambda r, st: 1.0 / fixed_every),
        ('speed rule 0.1 + v/90', lambda r, st: 0.1 + max(0, r['speed']) / 90),
        ('Nyquist 0.06 + v/335', lambda r, st: 0.06 + max(0, r['speed']) / 335),
        ('dynamic (map + confidence)', 'dynamic'),
    ]


def run_strategy(rows, rate_fn, dense_rate):
    """The readings a sampling rule would have taken from the dense ones, and the map they make."""
    m = cellmap.CityMap()
    taken = []
    phase, last_t, last_conf = 1.0, None, None
    for r in rows:
        if r['lat'] is None:
            continue
        dt_s = 1.0 / dense_rate if last_t is None else max(0.0, r['t'] - last_t)
        last_t = r['t']
        if rate_fn is None:                             # every sample: all of them
            m.add(r['t'], r['lat'], r['lon'], r['value'], r['sd'], 'drive')
            taken.append(r)
            last_conf = r['conf']
            continue
        if rate_fn == 'dynamic':
            floor = 0.06 + max(0, r['speed']) / 335
            unsure = 1.0 if last_conf is None else min(1, max(0, (0.75 - last_conf) / 0.35))
            est = m.cells.get(cellmap.cell_of(r['lat'], r['lon']))
            conf = 0.0 if est is None or est.m is None else max(0.0, 1 - est.var_at(r['t']) / cellmap.PARAMS['prior_var'])
            need = max(unsure * (1 - conf), 1 - conf)
            rate = floor + (dense_rate - floor) * need
        else:
            rate = rate_fn(r, None)
        phase += min(rate, dense_rate) * dt_s
        if phase >= 1.0:
            phase -= 1.0
            m.add(r['t'], r['lat'], r['lon'], r['value'], r['sd'], 'drive')
            taken.append(r)
            last_conf = r['conf']
    return taken, m


def km_of(rows):
    pts = [(r['lat'], r['lon']) for r in rows if r['lat'] is not None]
    return sum(metres(a, b) for a, b in zip(pts, pts[1:])) / 1000.0


# ---- the street map ----

def tile_xy(lat, lon, z):
    n = 2 ** z
    return (lon + 180) / 360 * n, (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n


def basemap(lat0, lat1, lon0, lon1, max_px=1400):
    """An OpenStreetMap picture covering the box (tiles cached in ~/.cache/aqi_osm_tiles) and a lat/lon → pixel map."""
    import cv2
    import numpy as np
    pad_lat, pad_lon = (lat1 - lat0) * 0.08 + 0.002, (lon1 - lon0) * 0.08 + 0.002
    lat0, lat1, lon0, lon1 = lat0 - pad_lat, lat1 + pad_lat, lon0 - pad_lon, lon1 + pad_lon
    z = 18
    while z > 10:
        x0, y0 = tile_xy(lat1, lon0, z)
        x1, y1 = tile_xy(lat0, lon1, z)
        if max(x1 - x0, y1 - y0) * 256 <= max_px:
            break
        z -= 1
    x0, y0 = tile_xy(lat1, lon0, z)
    x1, y1 = tile_xy(lat0, lon1, z)
    cache = os.path.expanduser('~/.cache/aqi_osm_tiles')
    os.makedirs(cache, exist_ok=True)
    rows = []
    for ty in range(int(y0), int(y1) + 1):
        row = []
        for tx in range(int(x0), int(x1) + 1):
            p = os.path.join(cache, f'{z}_{tx}_{ty}.png')
            if not os.path.exists(p):
                req = urllib.request.Request(f'https://tile.openstreetmap.org/{z}/{tx}/{ty}.png',
                                             headers={'User-Agent': 'IIITH-AQI-student-project/1.0'})
                try:
                    open(p, 'wb').write(urllib.request.urlopen(req, timeout=30).read())
                    time.sleep(0.2)
                except Exception as e:
                    print('  tile', z, tx, ty, 'not fetched:', e)
            im = cv2.imread(p)
            row.append(im if im is not None else np.full((256, 256, 3), 235, np.uint8))
        rows.append(np.hstack(row))
    img = np.vstack(rows)
    ox, oy = int(x0) * 256, int(y0) * 256
    to_px = lambda lat, lon: (int(tile_xy(lat, lon, z)[0] * 256 - ox), int(tile_xy(lat, lon, z)[1] * 256 - oy))
    # crop to the padded box
    cx0, cy0 = to_px(lat1, lon0)
    cx1, cy1 = to_px(lat0, lon1)
    img = img[max(0, cy0):cy1, max(0, cx0):cx1].copy()
    img = cv2.addWeighted(img, 0.8, np.full_like(img, 255), 0.2, 0)           # paler, so the colours stand out
    return img, (lambda lat, lon: (to_px(lat, lon)[0] - max(0, cx0), to_px(lat, lon)[1] - max(0, cy0))), z


def bgr(hexcol):
    h = hexcol.lstrip('#')
    return int(h[4:6], 16), int(h[2:4], 16), int(h[0:2], 16)


def legend(img, x, y, entries):
    import cv2
    for k, (name, col) in enumerate(entries):
        cv2.rectangle(img, (x, y + k * 26), (x + 18, y + k * 26 + 18), col, -1)
        cv2.rectangle(img, (x, y + k * 26), (x + 18, y + k * 26 + 18), (60, 60, 60), 1)
        cv2.putText(img, name, (x + 26, y + k * 26 + 15), cv2.FONT_HERSHEY_SIMPLEX, 0.55, (30, 30, 30), 1, cv2.LINE_AA)


def credits(img):
    import cv2
    h, w = img.shape[:2]
    cv2.putText(img, '(c) OpenStreetMap contributors', (w - 300, h - 10), cv2.FONT_HERSHEY_SIMPLEX, 0.45, (60, 60, 60), 1, cv2.LINE_AA)


def draw_route(rows, path, title):
    import cv2
    pts = [r for r in rows if r['lat'] is not None]
    lats, lons = [r['lat'] for r in pts], [r['lon'] for r in pts]
    img, px, z = basemap(min(lats), max(lats), min(lons), max(lons))
    for a, b in zip(pts, pts[1:]):
        cv2.line(img, px(a['lat'], a['lon']), px(b['lat'], b['lon']), (255, 255, 255), 9, cv2.LINE_AA)
    for a, b in zip(pts, pts[1:]):
        cv2.line(img, px(a['lat'], a['lon']), px(b['lat'], b['lon']), bgr(COLORS[a['cat']]), 6, cv2.LINE_AA)
    cv2.circle(img, px(lats[0], lons[0]), 9, (0, 0, 0), -1)
    cv2.putText(img, 'start', (px(lats[0], lons[0])[0] + 12, px(lats[0], lons[0])[1] + 5), cv2.FONT_HERSHEY_SIMPLEX, 0.6, (0, 0, 0), 2, cv2.LINE_AA)
    legend(img, 15, 50, [(c, bgr(COLORS[k])) for k, c in enumerate(CATS)])
    cv2.putText(img, title, (15, 30), cv2.FONT_HERSHEY_SIMPLEX, 0.8, (0, 0, 0), 2, cv2.LINE_AA)
    credits(img)
    cv2.imwrite(path, img)


def draw_cells(m, rows, path, title):
    import cv2
    import numpy as np
    pts = [r for r in rows if r['lat'] is not None]
    lats, lons = [r['lat'] for r in pts], [r['lon'] for r in pts]
    img, px, z = basemap(min(lats), max(lats), min(lons), max(lons))
    cells = m.snapshot(min_conf=0.15)
    # areas only estimated from readings nearby: faint; areas the car read itself: solid
    for read, alpha in ((False, 0.22), (True, 0.72)):
        over = img.copy()
        for c in cells:
            if (c['n'] > 0) != read:
                continue
            a, b = px(c['ne'][0], c['sw'][1]), px(c['sw'][0], c['ne'][1])
            cv2.rectangle(over, a, b, bgr(COLORS[c['cat']]), -1)
        img = cv2.addWeighted(over, alpha, img, 1 - alpha, 0)
    for c in cells:
        a, b = px(c['ne'][0], c['sw'][1]), px(c['sw'][0], c['ne'][1])
        if c['n'] > 0:                                   # read by the bus itself (the others: from readings nearby)
            cv2.rectangle(img, a, b, (40, 40, 40), 1)
    for a, b in zip(pts, pts[1:]):
        cv2.line(img, px(a['lat'], a['lon']), px(b['lat'], b['lon']), (0, 0, 0), 1, cv2.LINE_AA)
    legend(img, 15, 50, [(c, bgr(COLORS[k])) for k, c in enumerate(CATS)])
    cv2.putText(img, title, (15, 30), cv2.FONT_HERSHEY_SIMPLEX, 0.8, (0, 0, 0), 2, cv2.LINE_AA)
    cv2.putText(img, 'solid, outlined = read by the car   faint = estimated from readings nearby', (15, img.shape[0] - 34),
                cv2.FONT_HERSHEY_SIMPLEX, 0.5, (30, 30, 30), 1, cv2.LINE_AA)
    credits(img)
    cv2.imwrite(path, img)


def plot_strategies(results, path):
    import matplotlib
    matplotlib.use('Agg')
    import matplotlib.pyplot as plt
    names = [r['name'] for r in results]
    fig, ax = plt.subplots(1, 2, figsize=(12, 4.2))
    ax[0].barh(names, [r['readings'] for r in results], color='#3B6FD8')
    ax[0].set_title('Readings taken')
    ax[0].invert_yaxis()
    for i, r in enumerate(results):
        ax[0].text(r['readings'], i, f"  {r['readings']}", va='center')
    ax[1].barh(names, [r['agree_pct'] for r in results], color='#2E9E5B')
    ax[1].set_title('Areas with the same class as the full map (%)')
    ax[1].set_xlim(0, 105)
    ax[1].invert_yaxis()
    ax[1].set_yticklabels([])
    for i, r in enumerate(results):
        ax[1].text(r['agree_pct'], i, f"  {r['agree_pct']:.0f}%", va='center')
    for a in ax:
        a.spines[['top', 'right']].set_visible(False)
    fig.tight_layout()
    fig.savefig(path, dpi=130)
    plt.close(fig)


def plot_timeline(rows, path):
    import matplotlib
    matplotlib.use('Agg')
    import matplotlib.pyplot as plt
    t0 = rows[0]['t']
    t = [(r['t'] - t0) / 60 for r in rows]
    fig, ax = plt.subplots(2, 1, figsize=(12, 5), sharex=True, gridspec_kw=dict(height_ratios=[2, 1]))
    ax[0].scatter(t, [r['cat'] for r in rows], c=[COLORS[r['cat']] for r in rows], s=12, label='model (QIDK)', zorder=3)
    tr = [(x, r['truth']) for x, r in zip(t, rows) if r['truth'] >= 0]
    if tr:
        ax[0].plot([a for a, _ in tr], [b for _, b in tr], color='black', lw=1.2, label='sensor node (PM)')
    ax[0].set_yticks(range(6))
    ax[0].set_yticklabels(CATS)
    ax[0].set_title('AQI class along the drive')
    ax[0].legend(loc='upper right', frameon=False)
    ax[1].plot(t, [r['speed'] for r in rows], color='#555555', lw=1)
    ax[1].set_ylabel('km/h')
    ax[1].set_xlabel('minutes into the drive')
    for a in ax:
        a.spines[['top', 'right']].set_visible(False)
    fig.tight_layout()
    fig.savefig(path, dpi=130)
    plt.close(fig)


def upload(server, bus, rows):
    sent = 0
    batch = [dict(t=r['t'], lat=r['lat'], lon=r['lon'], aqi=round(r['value'], 1), sd=round(r['sd'], 1),
                  speed=None if math.isnan(r['speed']) else round(r['speed'], 1)) for r in rows if r['lat'] is not None]
    for k in range(0, len(batch), 200):
        body = json.dumps(dict(bus=bus, test=False, kind='camera', readings=batch[k:k + 200])).encode()
        req = urllib.request.Request(server.rstrip('/') + '/api/readings', data=body, headers={'Content-Type': 'application/json'})
        urllib.request.urlopen(req, timeout=10).read()
        sent += len(batch[k:k + 200])
    print(f'sent {sent} readings to {server} as "{bus}"')


def make_map(args):
    rows = [r for r in load_readings(args.readings) if r['t'] is not None]
    if not rows:
        sys.exit('no readings with a time in ' + args.readings)
    out = args.out or os.path.join(os.path.dirname(os.path.abspath(args.readings)), 'map')
    os.makedirs(out, exist_ok=True)
    placed = [r for r in rows if r['lat'] is not None]
    span = rows[-1]['t'] - rows[0]['t']
    dense_rate = max(0.05, (len(rows) - 1) / span) if span > 0 else 1.0
    print(f'{len(rows)} readings over {span / 60:.1f} min ({dense_rate:.2f} per second), {len(placed)} with a position, '
          f'{km_of(rows):.1f} km')
    truth = [r for r in rows if r['truth'] >= 0]
    model_acc = 100.0 * sum(r['cat'] == r['truth'] for r in truth) / len(truth) if truth else float('nan')
    within1 = 100.0 * sum(abs(r['cat'] - r['truth']) <= 1 for r in truth) / len(truth) if truth else float('nan')
    if truth:
        print(f'model against the sensor node: {model_acc:.1f}% exact, {within1:.1f}% within one class ({len(truth)} readings)')

    results = []
    dense_map = None
    for name, fn in strategy_rates(dense_rate, args.fixed_every):
        taken, m = run_strategy(rows, fn, dense_rate)
        if dense_map is None:
            dense_map = m
        ref = {(c['id']): c['cat'] for c in dense_map.snapshot() if c['n'] > 0}
        mine = {(c['id']): c['cat'] for c in m.snapshot()}
        agree = 100.0 * sum(mine.get(k) == v for k, v in ref.items()) / max(1, len(ref))
        tk = [r for r in taken if r['truth'] >= 0]
        results.append(dict(name=name, readings=len(taken), per_km=len(taken) / max(0.01, km_of(rows)),
                            agree_pct=agree, areas_read=sum(1 for c in m.snapshot() if c['n'] > 0),
                            areas_known=len(m.snapshot()),
                            acc_vs_sensor=100.0 * sum(r['cat'] == r['truth'] for r in tk) / len(tk) if tk else None))
    print(f"{'rule':30s} {'readings':>8s} {'per km':>7s} {'areas read':>10s} {'same class as full map':>23s}")
    for r in results:
        print(f"{r['name']:30s} {r['readings']:8d} {r['per_km']:7.1f} {r['areas_read']:10d} {r['agree_pct']:22.1f}%")

    day = dt.datetime.fromtimestamp(rows[0]['t'], ZoneInfo(args.tz)).strftime('%d %b %Y %H:%M')
    if placed:
        draw_route(placed, os.path.join(out, 'route_map.png'), f'Drive {day}: AQI class from the QIDK')
        draw_cells(dense_map, placed, os.path.join(out, 'cells_map.png'), f'Drive {day}: one estimate per 100 m area')
    plot_strategies(results, os.path.join(out, 'strategies.png'))
    plot_timeline(rows, os.path.join(out, 'timeline.png'))
    lat = [r['total_ms'] for r in rows if not math.isnan(r['total_ms'])]
    summary = dict(readings=len(rows), with_position=len(placed), km=round(km_of(rows), 2), minutes=round(span / 60, 1),
                   model_vs_sensor_pct=None if math.isnan(model_acc) else round(model_acc, 1),
                   within_one_class_pct=None if math.isnan(within1) else round(within1, 1),
                   ms_per_reading_median=round(sorted(lat)[len(lat) // 2], 1) if lat else None,
                   strategies=results)
    json.dump(summary, open(os.path.join(out, 'summary.json'), 'w'), indent=1)
    print('wrote', ', '.join(sorted(os.listdir(out))), 'in', out)
    if args.server:
        upload(args.server, args.bus or f'Drive {day}', placed)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest='cmd', required=True)
    p = sub.add_parser('prepare', help='dashcam folder + GPS + sensor log -> plan.csv for the QIDK')
    p.add_argument('dashcam')
    p.add_argument('--gps', nargs='*', default=[])
    p.add_argument('--sensor')
    p.add_argument('--offset', type=float, default=0.0, help='seconds to add to the dashcam clock to get the true time')
    p.add_argument('--tz', default='Asia/Kolkata', help='time zone of the dashcam clock and of logs without a zone')
    p.add_argument('--rate', type=float, default=1.0, help='moments to read per second of video')
    p.add_argument('--temp', type=float, default=28.0, help='temperature when there is no sensor value')
    p.add_argument('--hum', type=float, default=50.0, help='humidity when there is no sensor value')
    m = sub.add_parser('map', help='readings.csv from the QIDK -> maps, sampling rules, upload')
    m.add_argument('readings')
    m.add_argument('--out')
    m.add_argument('--fixed-every', type=float, default=5.0, help='the fixed rule: one reading every this many seconds')
    m.add_argument('--server', help='send the readings to the city server, e.g. http://localhost:8765')
    m.add_argument('--bus', help='name of the bus on the server')
    m.add_argument('--tz', default='Asia/Kolkata')
    a = ap.parse_args()
    prepare(a) if a.cmd == 'prepare' else make_map(a)


if __name__ == '__main__':
    main()
