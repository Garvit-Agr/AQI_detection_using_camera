"""Builds the pre-recorded drive used by Drive mode from one continuous stretch of TRAQID.

    python3 make_drive_video.py [--minutes 6] [--lapse 10]
    adb push drive/. /sdcard/Android/data/com.qcom.aistack_objdetect/files/drive/

Writes drive/front.mp4, drive/rear.mp4 and drive/drive.csv (one row per photo: timing, sensor values, test-split
flag, dashcam time and speed).
"""
import argparse
import csv
import datetime as dt
import math
import os
import random

import cv2
import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
DATA = os.path.join(ROOT, '03_Dataset_TRAQID')
TEST = os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'test_split.csv')
OVERLAY = os.path.join(DATA, 'rear_overlay_speed.csv')
OUT = os.path.join(HERE, 'drive')
FPS = 30
MAX_GAP_S = 90           # photos closer than this in time count as one continuous stretch
THREE = {'Good': 0, 'Satisfactory': 0, 'Moderate': 1, 'Poor': 2, 'Very Poor': 2, 'Severe': 2}

# Scripted drive, as (fraction of the drive, speed km/h). Straight lines in between, plus a little wobble.
SPEED_PLAN = [(0.00, 0), (0.08, 0), (0.17, 35), (0.33, 35), (0.42, 100), (0.58, 100), (0.67, 300),
              (0.83, 300), (0.92, 40), (0.96, 0), (1.00, 0)]


def load_rows():
    rows = list(csv.DictReader(open(os.path.join(DATA, 'New_TRAQID.csv'))))
    rows = [r for r in rows if os.path.exists(os.path.join(DATA, 'New_front', r['Image'] + '.png'))
            and os.path.exists(os.path.join(DATA, 'New_rear', r['Image'] + '.png'))]
    rows.sort(key=lambda r: (r['created_at'], int(r['Image'])))
    return rows


def stretches(rows, key='created_at', max_gap=MAX_GAP_S):
    """Splits the rows into continuous stretches (no gap longer than max_gap seconds)."""
    out, cur = [], [rows[0]]
    for a, b in zip(rows, rows[1:]):
        gap = (dt.datetime.fromisoformat(b[key]) - dt.datetime.fromisoformat(a[key])).total_seconds()
        if gap <= max_gap:
            cur.append(b)
        else:
            out.append(cur)
            cur = [b]
    out.append(cur)
    return out


def best_window(rows, photos, test_ids, overlay=False):
    """The window of up to `photos` continuous photos where the AQI changes most (3 classes), then most test photos.
    overlay=True: only photos with a dashcam speed, continuous on the dashcam clock (gaps up to 30 s)."""
    best, best_score = None, None
    groups = stretches(rows, 'dashcam_time', 30) if overlay else stretches(rows)
    for s in groups:
        n = min(photos, len(s)) if overlay else photos
        if len(s) < n or n < 12:
            continue
        for start in range(0, len(s) - n + 1, 10):
            w = s[start:start + n]
            cats = [THREE[r['aqi_cat']] for r in w]
            # count lasting changes (the class holds for 5+ photos), not one-photo flickers
            runs, changes, prev, n = [], 0, cats[0], 1
            for c in cats[1:]:
                if c == prev:
                    n += 1
                else:
                    if n >= 5:
                        runs.append(prev)
                    prev, n = c, 1
            runs.append(prev)
            changes = sum(1 for a, b in zip(runs, runs[1:]) if a != b)
            score = (min(changes, 6), len(set(cats)), len(w) if overlay else 0, sum(r['Image'] in test_ids for r in w))
            if best_score is None or score > best_score:
                best, best_score = w, score
    return best, best_score


def speed_at(f):
    for (f0, v0), (f1, v1) in zip(SPEED_PLAN, SPEED_PLAN[1:]):
        if f0 <= f <= f1:
            v = v0 + (v1 - v0) * (f - f0) / max(f1 - f0, 1e-9)
            return v
    return 0


REAR_OVERLAY_Y = 322        # rear photos: rows from here down hold the dashcam's text, never moved
SIZE = (640, 360)


def view(img, zoom, cx, cy, dx=0.0, dy=0.0):
    """Zooms into (cx, cy) by `zoom` and shifts by (dx, dy) pixels; output is the same size."""
    w, h = SIZE
    m = np.float32([[zoom, 0, (1 - zoom) * cx + dx], [0, zoom, (1 - zoom) * cy + dy]])
    return cv2.warpAffine(img, m, SIZE, flags=cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT)


_GRID = {}


def flow(img, c, cx, cy, dx=0.0, dy=0.0):
    """Driving forward through a still photo: every pixel moves out from the vanishing point (cx, cy), and the farther
    it is from it, the faster (the near road and the roadside stream past, the horizon barely moves).
    Magnification at distance r (0 = vanishing point, 1 = image corner) is 1 + c * (0.25 + r)."""
    w, h = SIZE
    if not _GRID:                                       # one pixel grid, shared by every frame
        _GRID['xy'] = np.meshgrid(np.arange(w, dtype=np.float32), np.arange(h, dtype=np.float32))
    x, y = _GRID['xy']
    ox, oy = x - np.float32(cx), y - np.float32(cy)
    R = math.hypot(max(cx, w - cx), max(cy, h - cy))
    r = np.sqrt(ox * ox + oy * oy) / np.float32(R)
    m = 1 + c * (0.25 + r)
    return cv2.remap(img, (cx + dx + ox / m).astype(np.float32), (cy + dy + oy / m).astype(np.float32),
                     cv2.INTER_LINEAR, borderMode=cv2.BORDER_REFLECT)


def drive_frames(imgs, nxt, seconds, kmh, side, k, metres=None, blend_s=0.7, taps=4):
    """Frames for one photo shown in real time. Front: the scene flows out of the vanishing point as the car drives
    into it; rear: it flows back into it. As much flow as the car drives in that time (speed x time), motion blur
    along the flow (more when faster), a slow sway of the heading, road shake, and a blend into the next photo
    over the last 0.7 s."""
    n = max(1, round(seconds * FPS))
    metres = kmh / 3.6 * seconds if metres is None else metres
    cmax = min(0.45, metres / 200.0)                    # 83 m at 30 km/h for 10 s -> horizon x1.1, corners x1.5
    step = cmax / n                                     # flow per frame: sets the motion blur
    cx0, cy = SIZE[0] / 2, SIZE[1] * (0.45 if side == 'front' else 0.5)   # roughly where the road vanishes
    blend = min(n, round(blend_s * FPS)) if nxt is not None else 0
    taps = 1 if kmh <= 1 else taps
    for i in range(n):
        t = i / n
        c = cmax * t if side == 'front' else cmax * (1 - t)
        moving = kmh > 1
        dy = (1.3 * math.sin(2 * math.pi * (1.7 * i / FPS) + k) + 0.5 * math.sin(2 * math.pi * 4.3 * i / FPS)) if moving else 0.25 * math.sin(i / 9)
        dx = 0.6 * math.sin(2 * math.pi * 0.9 * i / FPS + 2 * k) if moving else 0
        cx = cx0 + (6 * math.sin(2 * math.pi * i / (FPS * 7.0) + k) if moving else 0)     # the heading sways a little
        # motion blur: average a few positions along this frame's flow (about 3 frames' worth)
        frame = np.mean([flow(imgs, max(0.0, c - 3 * step * j / max(1, taps - 1) * (1 if side == 'front' else -1)), cx, cy, dx, dy)
                         .astype(np.float32) for j in range(taps)], axis=0).astype(np.uint8)
        j = i - (n - blend)
        if blend and j >= 0:                            # blend into the next photo (at its start position)
            a = (j + 1) / (blend + 1)
            start = 0.0 if side == 'front' else cmax
            frame = cv2.addWeighted(frame, 1 - a, flow(nxt, start, cx, cy), a, 0)
        if side == 'rear':                              # the dashcam's text is burned into the image: keep it still
            src = imgs if not (blend and j >= 0 and (j + 1) / (blend + 1) > 0.5) else nxt
            frame[REAR_OVERLAY_Y:] = src[REAR_OVERLAY_Y:]
        yield frame                                     # one at a time: a 30-s photo is 900 frames


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--photos', type=int, default=360)
    ap.add_argument('--minutes', type=float, default=6, help='length of the video')
    ap.add_argument('--lapse', type=float, default=10, help='time-lapse: real seconds per video second (1 = real time)')
    ap.add_argument('--slideshow', action='store_true', help='old mode: each photo held still for --hold seconds')
    ap.add_argument('--hold', type=float, default=1.0, help='slideshow mode: seconds each photo stays on screen')
    ap.add_argument('--start-id', type=int, help='start at this TRAQID image id instead of picking the best stretch')
    ap.add_argument('--scripted-speed', action='store_true', help='use the made-up speed plan instead of the dashcam speed')
    ap.add_argument('--out', default=OUT, help='output folder')
    ap.add_argument('--limit', type=int, help='only the first N photos (quick test)')
    args = ap.parse_args()
    cv2.setNumThreads(2)                                # leave the computer usable while it renders

    test_ids = {r['Image'] for r in csv.DictReader(open(TEST))}
    rows = load_rows()
    use_overlay = not args.scripted_speed
    if use_overlay:
        ov = {r['image']: r for r in csv.DictReader(open(OVERLAY))}
        rows = [dict(r, dashcam_time=ov[r['Image']]['dashcam_time'], overlay_kmh=ov[r['Image']]['speed_kmh'])
                for r in rows if r['Image'] in ov]
        rows.sort(key=lambda r: r['dashcam_time'])
    realtime = use_overlay and not args.slideshow
    if realtime:
        args.photos = max(12, round(args.minutes * 60 * args.lapse / 10))    # photos are ~10 s apart on the dashcam clock
    if args.start_id is not None:
        i = next(k for k, r in enumerate(rows) if int(r['Image']) == args.start_id)
        window = rows[i:i + args.photos]
    else:
        window, score = best_window(rows, args.photos, test_ids, use_overlay)
        print('picked stretch: lasting AQI changes %d, classes %d, photos %d, test photos %d' % score)
    if args.limit: window = window[:args.limit]
    os.makedirs(args.out, exist_ok=True)

    size = SIZE
    writers = {side: cv2.VideoWriter(os.path.join(args.out, side + '.mp4'), cv2.VideoWriter_fourcc(*'mp4v'), FPS, size)
               for side in ('front', 'rear')}
    rnd = random.Random(7)
    if realtime:   # each photo lasts its real gap on the dashcam clock (the last one: the usual 10 s)
        t = [dt.datetime.fromisoformat(r['dashcam_time']) for r in window]
        real_gaps = [min(30.0, max(4.0, (b - a).total_seconds())) for a, b in zip(t, t[1:])] + [10.0]
        gaps = [g / args.lapse for g in real_gaps]
    else:
        gaps = [max(1, round(args.hold * FPS)) / FPS] * len(window)
    video_ms = 0
    load = lambda folder, r: cv2.resize(cv2.imread(os.path.join(DATA, folder, r['Image'] + '.png')), size)
    with open(os.path.join(args.out, 'drive.csv'), 'w', newline='') as f:
        w = csv.writer(f)
        w.writerow(['photo', 'video_ms', 'hold_ms', 'created_at', 'image', 'temperature', 'humidity', 'season',
                    'day_or_night', 'pm25', 'pm10', 'aqi', 'aqi_cat', 'in_test', 'dashcam_time', 'speed_source', 'speed_kmh'])
        for k, r in enumerate(window):
            if use_overlay:
                v = float(r['overlay_kmh'])
            else:
                frac = k / max(1, len(window) - 1)
                v = speed_at(frac)
                if v > 0:
                    v = max(0, v * (1 + 0.04 * math.sin(k / 3.0)) + rnd.uniform(-2, 2))
            n_frames = max(1, round(gaps[k] * FPS))
            for side, folder in (('front', 'New_front'), ('rear', 'New_rear')):
                img = load(folder, r)
                if realtime:
                    nxt = load(folder, window[k + 1]) if k + 1 < len(window) else None
                    # zoom by as much road as the car really drove in this gap; with a time-lapse, a quick blend
                    fast = args.lapse > 1
                    for frame in drive_frames(img, nxt, n_frames / FPS, v, side, k, metres=v / 3.6 * real_gaps[k],
                                              blend_s=0.15 if fast else 0.7, taps=2 if fast else 4):
                        writers[side].write(frame)
                else:
                    for _ in range(n_frames):
                        writers[side].write(img)
            hold_ms = round(n_frames * 1000 / FPS)
            w.writerow([k, video_ms, hold_ms, r['created_at'], r['Image'],
                        r['Temperature'], r['Humidity'], r['Season'], r['Day_or_Night'], r['PM2.5'], r['PM10'], r['aqi'],
                        r['aqi_cat'], int(r['Image'] in test_ids), r.get('dashcam_time', ''),
                        'dashcam overlay' if use_overlay else 'scripted', round(v, 1)])
            video_ms += hold_ms
    for v in writers.values():
        v.release()
    cats = [r['aqi_cat'] for r in window]
    print('wrote %d photos (%.0f s of video at %d fps%s) to %s' % (len(window), video_ms / 1000, FPS,
          (', time-lapse x%g' % args.lapse) if realtime else '', args.out))
    print('from %s to %s; test photos: %d' % (window[0]['created_at'], window[-1]['created_at'],
                                               sum(r['Image'] in test_ids for r in window)))
    print('AQI categories:', {c: cats.count(c) for c in dict.fromkeys(cats)})


if __name__ == '__main__':
    main()
