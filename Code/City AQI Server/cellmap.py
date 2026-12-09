"""
The city AQI map: one estimate per area (cell) with its uncertainty, updated reading by reading.

Each cell holds, for the logarithm of the AQI:
    m   the estimate            P   how unsure it is (variance)
    q   how fast this cell goes stale (variance added per second): LEARNED per cell, not fixed

A reading z with its own variance R does three things:
  1. the cell's P is first grown for the time since its last reading (see Cell.var_at)
  2. the estimate moves towards the reading by K = P / (P + R): far if the cell is unsure or the reading sure
  3. q is corrected: if readings keep landing further from the estimate than P + R predicts, the cell is more
     changeable than assumed and q grows; if they land closer, q shrinks
A reading that is a surprise (more than 3 standard deviations from the estimate) is held back until a second reading
agrees with it: then it is a real event and the cell jumps to it at once; otherwise it is dropped as a mistake.
A reading also tells something about the cells around it: it is applied to neighbours with extra variance
RANGE * (1 - exp(-distance / L)), i.e. what the measured variogram says two places that far apart differ by.

Starting values come from the TRAQID drives (Look_Rate/results/m_and_c.json): time scale 335 s, distance scale 1485 m,
range 0.139. They are only priors: q is learned per cell here, and PARAMS can be re-estimated from the readings.
"""
import math

REF_LAT, REF_LON = 17.385, 78.4867          # Hyderabad; cells are counted in metres from here
M_PER_DEG = 111_320.0

PARAMS = dict(
    cell_m=100.0,           # cell size, metres
    tau_s=335.0,            # how long the air stays alike in one place (prior)
    length_m=1485.0,        # how far the air stays alike along a road (prior)
    range_var=0.139,        # how different log AQI gets between far-apart readings of one drive (prior)
    prior_var=0.35,         # an unread cell: AQI known only within a factor of about 2
    share_m=300.0,          # a reading is also applied to cells up to this far away
    surprise_sd=3.0,        # further than this from the estimate = a surprise, needs a second reading
    confirm_s=600.0,        # the second reading must come within this time
    min_reads_for_gate=3,   # a cell with fewer readings takes everything (it has no opinion yet)
    learn_rate=0.15,        # how fast q follows the evidence
    forget_s=12 * 3600.0,   # after about this long an old reading says nothing any more (assumed; no data yet)
)
Q0 = PARAMS['range_var'] / PARAMS['tau_s']                  # prior staleness rate (variance per second)
Q_MIN, Q_MAX = Q0 / 20, Q0 * 20

CATEGORIES = ['Good', 'Satisfactory', 'Moderate', 'Poor', 'Very Poor', 'Severe']


def category(aqi):
    return 0 if aqi <= 50 else 1 if aqi <= 100 else 2 if aqi <= 200 else 3 if aqi <= 300 else 4 if aqi <= 400 else 5


def to_xy(lat, lon):
    """Metres east and north of the reference point."""
    return ((lon - REF_LON) * M_PER_DEG * math.cos(math.radians(REF_LAT)), (lat - REF_LAT) * M_PER_DEG)


def to_latlon(x, y):
    return (REF_LAT + y / M_PER_DEG, REF_LON + x / (M_PER_DEG * math.cos(math.radians(REF_LAT))))


def cell_of(lat, lon):
    x, y = to_xy(lat, lon)
    s = PARAMS['cell_m']
    return (math.floor(x / s), math.floor(y / s))


class Cell:
    __slots__ = ('ix', 'iy', 'm', 'P', 'q', 't', 'n', 'buses', 'pending', 'events', 'history')

    def __init__(self, ix, iy):
        self.ix, self.iy = ix, iy
        self.m = None                 # no estimate yet
        self.P = PARAMS['prior_var']
        self.q = Q0
        self.t = None                 # time of the last update (direct or from a neighbour)
        self.n = 0                    # direct readings taken in this cell
        self.buses = set()
        self.pending = None           # (z, R, t): a surprise waiting for a second reading
        self.events = 0               # confirmed surprises (real sudden changes)
        self.history = []             # (t, aqi estimate, sd, reading aqi or None, kind)

    def var_at(self, t):
        """
        Uncertainty now: the stored one, grown for the time since the last update. It does not grow without limit:
        in the drives the difference between two readings of a place levels off at RANGE (an old reading still says
        what the area is roughly like). It rises towards that with this cell's own time scale (RANGE / q), and then
        creeps on slowly, so that after about half a day nothing is left of an old reading.
        """
        if self.t is None:
            return PARAMS['prior_var']
        dt = max(0.0, t - self.t)
        r = PARAMS['range_var']
        grown = r * (1 - math.exp(-self.q * dt / r)) + (PARAMS['prior_var'] - r) * dt / PARAMS['forget_s']
        return min(PARAMS['prior_var'], self.P + grown)


class CityMap:
    def __init__(self):
        self.cells = {}
        self.now = 0.0                # the newest reading time seen: the map's clock
        self.stats = dict(readings=0, surprises_held=0, events_confirmed=0, dropped=0)
        self.held = []                # recent surprises still waiting: (t, x, y, z, R, cell)

    def cell(self, ix, iy):
        c = self.cells.get((ix, iy))
        if c is None:
            c = self.cells[(ix, iy)] = Cell(ix, iy)
        return c

    # ---- one reading --------------------------------------------------------------------------

    def add(self, t, lat, lon, aqi, sd, bus=''):
        """aqi: the reading; sd: its own uncertainty in AQI points. Returns what happened: 'ok', 'held', 'event'."""
        aqi = max(1.0, float(aqi))
        z = math.log(aqi)
        R = max(0.004, (float(sd) / aqi) ** 2)            # variance in log space
        self.now = max(self.now, t)
        self.stats['readings'] += 1
        ix, iy = cell_of(lat, lon)
        c = self.cell(ix, iy)
        c.n += 1
        if bus:
            c.buses.add(bus)
        what = self._update(c, t, z, R, direct=True)
        if what == 'held':
            what = self._confirm_nearby(c, t, z, R, to_xy(lat, lon))
        if what != 'held':
            self._share(ix, iy, t, z, R, to_xy(lat, lon))
        c.history.append((t, math.exp(c.m) if c.m is not None else aqi, self._sd(c, t), aqi, what))
        if len(c.history) > 400:
            del c.history[:100]
        return what

    def _update(self, c, t, z, R, direct):
        if c.m is None:                                    # the first word on this cell
            c.m, c.P, c.t = z, min(PARAMS['prior_var'], R), t
            return 'ok'
        P = c.var_at(t)
        v, S = z - c.m, P + R
        if direct and c.n > PARAMS['min_reads_for_gate'] and abs(v) > PARAMS['surprise_sd'] * math.sqrt(S):
            p = c.pending
            if p is not None and t - p[2] <= PARAMS['confirm_s'] and abs(z - p[0]) <= 2 * math.sqrt(R + p[1]):
                # a second reading agrees: the air really changed. Jump to the two readings together.
                w1, w2 = 1 / p[1], 1 / R
                c.m, c.P, c.t = (p[0] * w1 + z * w2) / (w1 + w2), 1 / (w1 + w2), t
                c.q = min(Q_MAX, c.q * 2)                  # and this place has shown it can change fast
                c.pending = None
                c.events += 1
                self.stats['events_confirmed'] += 1
                return 'event'
            if p is not None:
                self.stats['dropped'] += 1                 # the earlier surprise was never confirmed
            c.pending = (z, R, t)
            self.stats['surprises_held'] += 1
            return 'held'
        if direct and c.pending is not None:
            c.pending = None                               # back to normal: the surprise was a mistake
            self.stats['dropped'] += 1
        K = P / S
        c.m += K * v
        c.P = (1 - K) * P
        c.t = t
        if direct:                                         # learn how changeable this cell is
            nis = min(9.0, v * v / S)                      # 1 on average if q is right
            c.q = min(Q_MAX, max(Q_MIN, c.q * math.exp(PARAMS['learn_rate'] * (nis - 1))))
        return 'ok'

    def _confirm_nearby(self, c, t, z, R, xy):
        """
        A moving bus is in the next cell by its next reading. So a surprise is also confirmed by another recent
        surprise close by (within 250 m) that says the same: then both cells jump to their readings.
        """
        self.held = [h for h in self.held if t - h[0] <= PARAMS['confirm_s']]
        for h in self.held:
            if h[5] is not c and math.hypot(h[1] - xy[0], h[2] - xy[1]) <= 250 and abs(z - h[3]) <= 2 * math.sqrt(R + h[4]):
                for cell, zz, RR in ((h[5], h[3], h[4]), (c, z, R)):
                    cell.m, cell.P, cell.t = zz, RR, t
                    cell.q = min(Q_MAX, cell.q * 2)
                    cell.pending = None
                    cell.events += 1
                self.held.remove(h)
                self.stats['events_confirmed'] += 1
                return 'event'
        self.held.append((t, xy[0], xy[1], z, R, c))
        return 'held'

    def _share(self, ix, iy, t, z, R, xy):
        """The reading also says something about nearby cells, less with distance."""
        s, reach = PARAMS['cell_m'], PARAMS['share_m']
        k = int(reach // s) + 1
        for dx in range(-k, k + 1):
            for dy in range(-k, k + 1):
                if dx == 0 and dy == 0:
                    continue
                cx, cy = (ix + dx + 0.5) * s, (iy + dy + 0.5) * s
                d = math.hypot(cx - xy[0], cy - xy[1])
                if d > reach:
                    continue
                extra = PARAMS['range_var'] * (1 - math.exp(-d / PARAMS['length_m']))
                self._update(self.cell(ix + dx, iy + dy), t, z, R + extra + 0.02, direct=False)

    # ---- reading the map ------------------------------------------------------------------------

    def _sd(self, c, t):
        return math.exp(c.m) * math.sqrt(c.var_at(t)) if c.m is not None else None

    def estimate(self, lat, lon, t=None):
        """(aqi, sd) for a place, or None if nothing is known there."""
        c = self.cells.get(cell_of(lat, lon))
        if c is None or c.m is None:
            return None
        return math.exp(c.m), self._sd(c, self.now if t is None else t)

    def snapshot(self, t=None, min_conf=0.02):
        """All cells with something to say, for the website and the buses."""
        t = self.now if t is None else t
        s = PARAMS['cell_m']
        out = []
        for c in self.cells.values():
            if c.m is None:
                continue
            var = c.var_at(t)
            conf = max(0.0, 1 - var / PARAMS['prior_var'])        # 0 = knows nothing, 1 = certain
            if conf < min_conf:
                continue
            aqi = math.exp(c.m)
            sw, ne = to_latlon(c.ix * s, c.iy * s), to_latlon((c.ix + 1) * s, (c.iy + 1) * s)
            out.append(dict(id=f'{c.ix}_{c.iy}', sw=[round(sw[0], 6), round(sw[1], 6)], ne=[round(ne[0], 6), round(ne[1], 6)],
                            aqi=round(aqi, 1), sd=round(aqi * math.sqrt(var), 1), cat=category(aqi), conf=round(conf, 3),
                            n=c.n, buses=len(c.buses), age_s=round(t - c.t, 1), events=c.events,
                            stale_s=round(PARAMS['range_var'] / c.q)))    # this cell's own time scale, learned
        return out

    @staticmethod
    def conf_of(c, t):
        """How sure the map is about a cell: 1 - its uncertainty / the uncertainty of an unread cell."""
        return max(0.0, 1 - c.var_at(t) / PARAMS['prior_var'])

    def forget_in(self, c, t, below=0.5):
        """Seconds from t until the cell is less than half sure (None if it already is)."""
        if self.conf_of(c, t) < below:
            return None
        lo, hi = 0.0, 60.0
        while self.conf_of(c, t + hi) >= below and hi < 7 * 86400:
            lo, hi = hi, hi * 2
        for _ in range(40):
            mid = (lo + hi) / 2
            lo, hi = (mid, hi) if self.conf_of(c, t + mid) >= below else (lo, mid)
        return round(hi)

    def cell_detail(self, cell_id, t=None):
        try:
            ix, iy = (int(v) for v in cell_id.split('_'))
        except ValueError:
            return None
        c = self.cells.get((ix, iy))
        if c is None or c.m is None:
            return None
        t = self.now if t is None else t
        aqi = math.exp(c.m)
        return dict(conf_now=round(self.conf_of(c, t), 3), forget_in_s=self.forget_in(c, t), id=cell_id, aqi=round(aqi, 1), sd=round(self._sd(c, t), 1), cat=category(aqi), n=c.n, buses=sorted(c.buses),
                    age_s=round(t - c.t, 1), events=c.events, stale_s=round(PARAMS['range_var'] / c.q),
                    waiting=c.pending is not None,
                    history=[dict(t=h[0], aqi=round(h[1], 1), sd=round(h[2], 1) if h[2] else None, reading=round(h[3], 1), kind=h[4])
                             for h in c.history[-200:]])
