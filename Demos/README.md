# Demos

What the final system looks like on the QIDK and on the laptop. All screenshots were taken from the real app running
on our QIDK.

## Demo video

- End-evaluation demo (QIDK + laptop map): *add the public link to your recording here*

## Screenshots

| Home | Model Testing | Drive mode | Fleet demo |
|---|---|---|---|
| ![Home](images/app_home.jpg) | ![Model Testing](images/model_testing.jpg) | ![Drive mode](images/drive_mode.jpg) | ![Fleet demo](images/fleet_demo.jpg) |
| The system as a tree: server, buses, this QIDK as bus 4, model testing below | The full 1,977-pair test on the NPU: 77.8% at 43 photos/s | Our 19 Nov drive (phone videos), read live and compared with the Air Node | 15 buses, each replaying part of our drive on this NPU |

### The city map on the laptop

![City map website](images/city_map_website.jpg)

Every bus is a labelled dot at the place its footage was filmed. The 100 m blocks along the roads take the class the
buses read there. The side list shows each bus's class, the same as on its screen in the app.

## Run the demo yourself

Follow [`../Code/Final AQI app/setup.md`](<../Code/Final AQI app/setup.md>), then on the QIDK:
1. Model Testing → Transformer + ML → Benchmark → NPU → Full load → Run.
2. Drive mode.
3. Server box → Fleet demo (with `python3 server.py` running on the laptop).
