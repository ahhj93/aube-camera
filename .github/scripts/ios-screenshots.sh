#!/usr/bin/env bash
# Opens the main screens in the iPhone simulator and takes a screenshot of each.
#
#   ios-screenshots.sh boot                              starts the simulator without waiting for it
#   ios-screenshots.sh <path to Aube.app> <output folder>
set -euo pipefail

bundle=app.aube.camera

device=$(xcrun simctl list devices available -j | python3 -c '
import json, sys
phones = [d for r, l in sorted(json.load(sys.stdin)["devices"].items()) if "iOS" in r for d in l if d["name"].startswith("iPhone")]
print(next((d["udid"] for d in phones if d["name"].endswith("Pro")), phones[-1]["udid"]))')
xcrun simctl boot "$device" 2>/dev/null || true # already started
[ "$1" = boot ] && exit 0

app=$1
out=$2
mkdir -p "$out"
xcrun simctl bootstatus "$device" -b >/dev/null
xcrun simctl install "$device" "$app"
# simctl only allows adding photos, and playback has to read them: turn it into full access (version 2 of the
# permission), in this simulator only.
xcrun simctl privacy "$device" grant photos "$bundle"
permissions="$HOME/Library/Developer/CoreSimulator/Devices/$device/data/Library/TCC/TCC.db"
sqlite3 -cmd '.timeout 5000' "$permissions" "UPDATE access SET auth_value = 2, auth_version = 2 WHERE client = '$bundle' AND service = 'kTCCServicePhotos'"
sqlite3 "$permissions" "SELECT service, auth_value, auth_version FROM access WHERE client = '$bundle'"
xcrun simctl spawn "$device" launchctl kickstart -k system/com.apple.tccd || true

# shoot <name> <seconds to wait> <launch arguments...>: settings can be passed as "-name value".
shoot() {
  local name=$1 wait=$2
  shift 2
  xcrun simctl terminate "$device" "$bundle" 2>/dev/null || true
  xcrun simctl launch "$device" "$bundle" "$@" >/dev/null
  sleep "$wait"
  xcrun simctl io "$device" screenshot --type=png "$out/$name.png" 2>/dev/null
  local running
  running=$(xcrun simctl spawn "$device" launchctl list)
  [[ $running == *"$bundle"* ]] || { echo "::error::The app stopped while showing $name"; failed=1; }
}

failed=0
shoot m 8 -mode M -speedNs 8000000 -mIso 100 -info 1 -demo none
shoot tv-ruler 7 -mode TV -speedNs 2000000 -demo speed
shoot manual-focus 7 -mode P -afOp MF -demo focus
shoot quick 6 -mode P -info 0 -demo set
shoot menu 6 -mode FV -demo menu
shoot modes 6 -mode P -demo mode
shoot photo 9 -mode P -reviewSec 0 -info 0 -demo shoot
shoot playback 9 -mode P -reviewSec 0 -info 0 -demo shoot,mode,mode,play,info
python3 "$(dirname "$0")/raw-sample.py" "$out/sample.dng"
shoot raw 10 -mode P -reviewSec 0 -info 0 -quality RAW_L -rawSample "$(cd "$out" && pwd)/sample.dng" -demo shoot,mode,mode,play,info
rm "$out/sample.dng"
# Each photo is recorded as "identifier|name|bytes|1 with a RAW file". The system writes the settings with some delay.
settings="$(xcrun simctl get_app_container "$device" "$bundle" data)/Library/Preferences/$bundle.plist"
for _ in {1..15}; do
  photos=$(plutil -extract photos json -o - "$settings" || true)
  [[ $photos =~ \.JPG\|[0-9]+\|1 ]] && break
  sleep 2
done
echo "$photos"
[[ $photos =~ \.JPG\|[0-9]+\|1 ]] || { echo "::error::The RAW file was not saved"; failed=1; }
shoot french 6 -mode P -AppleLanguages "(fr)" -demo menu

xcrun simctl spawn "$device" log show --last 5m --style compact --predicate 'process == "Aube" AND eventMessage BEGINSWITH "Aube:"' || true
xcrun simctl spawn "$device" log show --last 5m --style compact --predicate 'process == "Aube" AND messageType >= error' 2>/dev/null | grep -vE "com.apple.locationd|AXLoading|CoreHaptics|hapticd" | tail -15 || true
find ~/Library/Logs/DiagnosticReports -name 'Aube*' -newer "$app" -exec head -c 6000 {} \; 2>/dev/null || true
exit $failed
