"""Reads the dashcam overlay (date, time, speed) from every TRAQID rear image with Tesseract."""
import csv, os, re, subprocess, sys
from multiprocessing import Pool
import cv2

DATA = sys.argv[1]
OUT = sys.argv[2]
LINE = re.compile(r'(\d{2}/\d{2}/\d{4})\s+(\d{2}:\d{2}:\d{2})\s*([AP]M)?\s+(\d{1,3}(?:\.\d)?)\s*km', re.I)

def ocr(img):
    ok, buf = cv2.imencode('.png', img)
    r = subprocess.run(['tesseract', 'stdin', 'stdout', '--psm', '7', '-c', 'tessedit_char_whitelist=0123456789/:.APMkmh '],
                       input=buf.tobytes(), capture_output=True)
    return r.stdout.decode(errors='ignore').strip()

def read(image_id):
    im = cv2.imread(os.path.join(DATA, 'New_rear', image_id + '.png'))
    if im is None:
        return image_id, '', '', '', 'missing'
    line = im[334:356, 0:340]
    big = cv2.resize(line, None, fx=4, fy=4, interpolation=cv2.INTER_CUBIC)
    g = cv2.cvtColor(big, cv2.COLOR_BGR2GRAY)
    for img in (cv2.threshold(g, 170, 255, cv2.THRESH_BINARY_INV)[1], 255 - g):
        t = ocr(img)
        m = LINE.search(t)
        if m:
            return image_id, m.group(1), m.group(2) + (' ' + m.group(3).upper() if m.group(3) else ''), m.group(4), t
    return image_id, '', '', '', t

if __name__ == '__main__':
    ids = [r['Image'] for r in csv.DictReader(open(os.path.join(DATA, 'New_TRAQID.csv')))]
    with Pool(os.cpu_count()) as p, open(OUT, 'w', newline='') as f:
        w = csv.writer(f)
        w.writerow(['image', 'date', 'time', 'speed_kmh', 'raw'])
        for n, row in enumerate(p.imap(read, ids, chunksize=32)):
            w.writerow(row)
            if n % 2000 == 0: print(n, row[:4], flush=True)
