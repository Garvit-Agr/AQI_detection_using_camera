# City AQI Server and Map

A small laptop server that receives readings from every bus (in our demo, the QIDK's 15-bus fleet) and draws a live
air-quality map of the city in 100 m blocks. It uses only the Python standard library, so there's nothing to install.

![The city map website](../../Demos/images/city_map_website.jpg)

## Run it

```bash
python3 server.py                     # map at http://localhost:8765
python3 server.py --no-browser        # don't open the browser when the QIDK starts the fleet
```

Connecting the QIDK:
- **Over USB:** run `adb reverse tcp:8765 tcp:8765`.
- **On Wi-Fi:** put the QIDK on the same network. The server announces itself with a small UDP broadcast every 2 s,
  and the app finds it.

When you open the Fleet page on the QIDK, the server clears the old run and starts a new one.

## What it does with a reading

Every bus sends, about once a second:
- its position, speed and the class its screen shows
- how sure it is and its NPU temperature
- the readings it took since the last message (class, value, GPS and `age_s`, how old the reading is)

The server:
1. **Copies each bus's own jump guard.** The class shown for a bus on the website is exactly the class on that bus's
   screen.
2. **Updates the map, one estimate per 100 m block** (`cellmap.py`):
   - a reading moves a block's estimate by how sure it is
   - it's back-dated by `age_s`, and also updates blocks up to 300 m away
   - between readings a block slowly forgets (time scale 335 s)
   - a reading 3σ away from what the block expects is a **surprise**, and waits for a second bus to agree (within
     600 s or 250 m) before the map changes
3. **Stores every reading** in `readings.sqlite`, so the map comes back after a restart.

## The website (`web/`)

- **The map:** OpenStreetMap, the 100 m blocks along the roads coloured by class (faded where unsure), and each bus
  as a labelled dot.
- **The side list:** each bus with its class and how sure it is.
- **The charts under the map:** speed and how sure, per bus.
- **A block's history:** click a block to see its estimate over time.

## Files

| File | What |
|---|---|
| `server.py` | The web server, the fleet endpoint, the per-bus guard, the UDP beacon |
| `cellmap.py` | The map filter (the same maths as `AreaMap.java` in the app) |
| `web/` | The website (`index.html`, `app.js`, `style.css`) |
| `drive_tool.py` | Lines up a recorded drive and draws its route coloured by class |

## API

| Endpoint | What |
|---|---|
| `POST /api/fleet` | One message from the QIDK fleet |
| `POST /api/demo/start`, `POST /api/demo/stop` | The Fleet page opened or closed |
| `GET /api/live` | Everything the website draws |
| `GET /api/stats` | Health check, used by the QIDK |
| `POST /api/reset` | Empty the map |
