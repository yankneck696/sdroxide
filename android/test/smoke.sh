#!/bin/sh
# Called by the workflow once the emulator is up. $1 is the APK, $2 SDRoxide's program folder.
set -e
here=$(dirname "$0")
export HOME="$RUNNER_TEMP/station"
export XDG_CONFIG_HOME="$HOME/.config"
mkdir -p "$HOME/.config/sdroxide" pictures
echo '{"backend":"Tci","tci":{"address":"127.0.0.1:50091"}}' > "$HOME/.config/sdroxide/radio.json"
python3 -u "$here/rig.py" > rig.log 2>&1 &
sleep 2
"$2/sdroxide" --server > sdroxide.log 2>&1 &
sleep 8
result=0
python3 -u "$here/smoke.py" "$1" rig.log pictures || result=1
tail -20 sdroxide.log
exit $result
