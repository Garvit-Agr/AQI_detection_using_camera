#!/bin/bash
# Copies the data the app reads at run time onto a QIDK (after the APK is installed).
#
#   ./push_qidk_data.sh <TRAQID folder> [demo fleet folder]
#
# <TRAQID folder> must contain New_front/ and New_rear/ (the benchmark uses the 1,977 test pairs listed in
# app/src/main/assets/test_split.csv). The demo fleet folder is the output of make_demo_fleet.py.
set -e
PKG=com.qcom.aistack_objdetect
HERE="$(cd "$(dirname "$0")" && pwd)"
TRAQID="$1"
FLEET="$2"
EXT=/sdcard/Android/data/$PKG/files
INT=/data/data/$PKG/files

if [ -z "$TRAQID" ] || [ ! -d "$TRAQID/New_front" ]; then
  echo "usage: $0 <TRAQID folder with New_front/ New_rear/> [demo fleet folder]"
  exit 1
fi

echo "== drive mode video"
adb shell mkdir -p $EXT/drive
adb push "$HERE/../qidk-data/drive/." $EXT/drive/

echo "== benchmark test photos"
TMP=$(mktemp -d)
mkdir -p "$TMP/New_front" "$TMP/New_rear"
tail -n +2 "$HERE/../app/src/main/assets/test_split.csv" | cut -d, -f2 | while read -r id; do
  cp "$TRAQID/New_front/$id.png" "$TMP/New_front/"
  cp "$TRAQID/New_rear/$id.png" "$TMP/New_rear/"
done
adb root >/dev/null
sleep 2
adb shell mkdir -p $INT
adb push "$TMP/New_front" "$TMP/New_rear" $INT/
adb shell chmod -R a+rX $INT/New_front $INT/New_rear
rm -rf "$TMP"

if [ -n "$FLEET" ]; then
  echo "== project demo fleet"
  adb shell mkdir -p $EXT/demo
  adb push "$FLEET/." $EXT/demo/
fi
echo "done"
