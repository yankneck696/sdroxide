#!/bin/sh
# Called by the workflow once the emulator is up. $1 is the APK, $2 SDRoxide's program folder.
set -e
here=$(dirname "$0")
station="$RUNNER_TEMP/station"
mkdir -p "$station/sdroxide" pictures
echo '{"backend":"Tci","tci":{"address":"127.0.0.1:50091"}}' > "$station/sdroxide/radio.json"
python3 -u "$here/rig.py" > rig.log 2>&1 &
sleep 2
XDG_CONFIG_HOME="$station" "$2/sdroxide" --server > sdroxide.log 2>&1 &
sleep 8
result=0
python3 -u "$here/smoke.py" "$1" rig.log pictures || result=1
cat rig.log
tail -20 sdroxide.log
exit $result
