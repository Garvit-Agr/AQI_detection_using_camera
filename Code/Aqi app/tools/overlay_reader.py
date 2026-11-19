"""Reads speed and time from the DDPAI dashcam overlay with per-character template matching (no OCR library).
The overlay is a fixed-width font: character i of the bottom line sits in an 8 px cell starting at x = 8 + 8 i."""
import csv, json, re, sys
import cv2, numpy as np

Y0, Y1, X0, PITCH = 338, 354, 8, 8          # bottom text line, 16 px tall
TIME_CELLS = range(11, 19)                  # "06:06:33"
SPEED_CELL = 23                             # speed starts here: "30.8 km/h"
CHARS = '0123456789.: k'

def gray_line(img_bgr):
    return cv2.cvtColor(img_bgr[Y0 - 1:Y1 + 1, :], cv2.COLOR_BGR2GRAY).astype(np.float32)   # 1 px margin for shifts

def cell(line, i, dx=0, dy=0):
    x = X0 + PITCH * i + dx
    return line[1 + dy:1 + dy + (Y1 - Y0), x:x + PITCH]

def norm(a):
    a = a - a.mean(); n = np.linalg.norm(a)
    return a / n if n > 1e-6 else a

def match(line, i, templates):
    best = (-2, '?')
    for dx in (-1, 0, 1):
        for dy in (-1, 0, 1):
            c = norm(cell(line, i, dx, dy)).ravel()
            for ch, t in templates.items():
                s = float(c @ t)
                if s > best[0]: best = (s, ch)
    return best

def read(img_bgr, templates):
    """-> (speed_kmh or None, 'HH:MM:SS' or None, lowest score)"""
    line = gray_line(img_bgr)
    if line.shape[1] < X0 + PITCH * 30: return None, None, 0
    tm = [match(line, i, templates) for i in TIME_CELLS]
    t = ''.join(c for s, c in tm)
    sp, scores, k_ok = '', [s for s, c in tm], False
    for i in range(SPEED_CELL, SPEED_CELL + 6):
        s, c = match(line, i, templates)
        if c in ' k':
            ks, kc = match(line, i + 1, templates)     # the speed must be followed by " k" of "km/h"
            k_ok = c == ' ' and kc == 'k' and ks > 0.6
            break
        sp += c; scores.append(s)
    lo = min(scores) if scores and k_ok else 0
    ok_t = re.fullmatch(r'\d\d:\d\d:\d\d', t) is not None
    ok_s = re.fullmatch(r'\d{1,3}\.\d', sp) is not None
    return (float(sp) if ok_s and lo > 0.55 else None), (t if ok_t and lo > 0.55 else None), lo

def labels(raw):
    m = re.search(r'(\d{2}:\d{2}:\d{2})\s*[AP]?M?\s+(\d{1,3}\.\d)\s*\.?\s*k', raw)
    return (m.group(1), m.group(2)) if m else None

def build(data, scan_csv, ids):
    acc = {c: [] for c in CHARS}
    raws = {r['image']: r['raw'] for r in csv.DictReader(open(scan_csv))}
    for i in ids:
        lab = labels(raws.get(i, ''))
        if not lab: continue
        img = cv2.imread(f'{data}/New_rear/{i}.png'); line = gray_line(img)
        t, s = lab
        for k, ch in zip(TIME_CELLS, t): acc[ch].append(norm(cell(line, k)))
        for k, ch in enumerate(s + ' k'): acc[ch].append(norm(cell(line, SPEED_CELL + k)))
    return {c: norm(np.mean(v, axis=0)).ravel() for c, v in acc.items() if v}

if __name__ == '__main__':
    data, scan_csv, clean_csv, out_json = sys.argv[1:5]
    clean = {r['image']: float(r['speed_kmh']) for r in csv.DictReader(open(clean_csv))}
    raws = {r['image']: r['raw'] for r in csv.DictReader(open(scan_csv))}
    ids = sorted(clean, key=int)
    train, test = ids[::7][:500], [i for k, i in enumerate(ids) if k % 7]
    T = build(data, scan_csv, train)
    print('templates:', sorted(T))
    ok = wrong = none = tok = 0
    for i in test:
        sp, tm, lo = read(cv2.imread(f'{data}/New_rear/{i}.png'), T)
        lab = labels(raws[i])
        if sp is None: none += 1
        elif abs(sp - clean[i]) < 0.05: ok += 1
        else: wrong += 1
        if lab and tm == lab[0]: tok += 1
    n = len(test)
    print(f'speed on {n} held-out images: correct {ok} ({100*ok/n:.1f}%), wrong {wrong}, not read {none}; time correct {100*tok/n:.1f}%')
    # images WITHOUT overlay should not produce a speed
    nov = [r['image'] for r in csv.DictReader(open(scan_csv)) if not labels(r['raw'])][::40][:300]
    fp = sum(read(cv2.imread(f'{data}/New_rear/{i}.png'), T)[0] is not None for i in nov)
    print(f'false speeds on {len(nov)} images without overlay: {fp}')
    json.dump({'y0': Y0, 'y1': Y1, 'x0': X0, 'pitch': PITCH, 'time_cells': [TIME_CELLS.start, TIME_CELLS.stop],
               'speed_cell': SPEED_CELL, 'h': Y1 - Y0, 'w': PITCH,
               'templates': {c: [round(float(x), 5) for x in v] for c, v in T.items()}}, open(out_json, 'w'))
    print('saved', out_json)
