# City AQI map server

Server, website and fleet simulator for the city AQI map. Python 3 standard library only.

| File | What |
|---|---|
| `cellmap.py` | One AQI estimate per 100 m cell with its uncertainty, updated reading by reading |
| `server.py` | Receives readings from buses, keeps the map, serves it to the website and the buses |
| `web/` | Map page (OpenStreetMap tiles), cells coloured by class and faded where unsure |
| `simulate_fleet.py` | Simulated buses (made-up routes and air, marked `sim`) |
| `drive_tool.py` | Turns a recorded dashcam drive + GPS + sensor log into a plan for the QIDK, and maps the results |

## Run

```bash
python3 server.py                          # then open http://localhost:8765
python3 simulate_fleet.py --speedup 60     # simulated buses
python3 simulate_fleet.py --evaluate       # no server: 3 simulated hours, map error
```

`curl -X POST localhost:8765/api/reset` empties the map. Readings are kept in `readings.sqlite`.

## QIDK as a bus

The app's Live pipeline page sends every reading here and shows the cells around it.

```bash
adb reverse tcp:8765 tcp:8765              # over USB
```

or set `http://<laptop address>:8765` on the page when both are on the same Wi-Fi.

## Recorded drive

```bash
python3 drive_tool.py prepare <dashcam folder> --gps <gps files> --sensor AQ_Latest.csv --offset <seconds>
# push the folder to files/recorded/<name>/ on the QIDK and run the Recorded drive page
python3 drive_tool.py map readings.csv
```

## API

| Method | Path | |
|---|---|---|
| POST | `/api/readings` | `{"bus", "sim", "kind", "readings": [{"t", "lat", "lon", "aqi", "sd", "speed"}]}` |
| GET | `/api/map` | all cells; `?lat=&lon=&r=800` for cells near a point |
| GET | `/api/cell?id=` | one cell with its history |
| GET | `/api/buses` | last position and reading of every bus |
| GET | `/api/stats`, `/api/params` | totals, and the values the buses need |
| POST | `/api/reset` | clear the map |
