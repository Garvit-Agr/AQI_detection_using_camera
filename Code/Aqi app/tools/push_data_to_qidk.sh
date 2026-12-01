#!/bin/bash
# Puts our 19 Nov drive on the QIDK, so the Drive page and the 15-bus Fleet demo play exactly what we showed.
#
#   ./push_data_to_qidk.sh            (QIDK connected over USB, the app installed once)
#
# Needs, in downloads/ (from the repository's Releases page, tag final-app, or made yourself with
# our drive tools):
#   drive_front.mp4, drive_rear.mp4   the two phone videos on the drive's clock (second 0 = 17:43:29)
#   qidk_fleet_demo.zip               fleet.json + 15 buses (clips + plan.csv)
# The per-second table (drive_data/plan.csv) is in git.
set -e
cd "$(dirname "$0")"
RELEASE=https://github.com/ESW-M26/esw-m26-8_primeteam/releases/download/final-app
EXT=/sdcard/Android/data/com.qcom.aistack_objdetect/files
mkdir -p downloads
for f in drive_front.mp4 drive_rear.mp4 qidk_fleet_demo.zip; do
  [ -f "downloads/$f" ] || curl -fL -o "downloads/$f" "$RELEASE/$f" || {
    echo "Could not download $f. Get it from the Releases page (tag final-app) into downloads/ and run again."; exit 1; }
done

adb get-state >/dev/null
adb shell am force-stop com.qcom.aistack_objdetect

echo "== Drive page: phone videos + per-second table"
adb shell mkdir -p $EXT/recorded/evening
adb push downloads/drive_front.mp4 $EXT/recorded/evening/front.mp4
adb push downloads/drive_rear.mp4 $EXT/recorded/evening/rear.mp4
adb push drive_data/plan.csv $EXT/recorded/evening/plan.csv
adb push drive_data/model_scan_transformer_ml.csv $EXT/recorded/evening/

echo "== Fleet demo: 15 buses"
rm -rf downloads/demo && unzip -q downloads/qidk_fleet_demo.zip -d downloads
adb shell rm -rf $EXT/demo && adb shell mkdir -p $EXT/demo
adb push downloads/demo/fleet.json $EXT/demo/
for d in downloads/demo/bus_*; do            # folder by folder: one big push can fail in Android/data
  adb shell mkdir -p $EXT/demo/$(basename "$d")
  adb push "$d"/. $EXT/demo/$(basename "$d")/ >/dev/null
done
echo "== done. Open the app: Home -> Drive mode, or the Server box for the fleet."
