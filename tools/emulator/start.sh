#!/usr/bin/env bash
# Startet einen Emulator in den Maßen des Fairphone 6 und wartet, bis er bereit ist. $1 = API-Level
# Gedacht für Linux mit KVM und vorhandenem Android-SDK, also für GitHub Actions.
set -euo pipefail
api=$1
sdk=${ANDROID_HOME:?}
sdkmanager=$(ls -d "$sdk"/cmdline-tools/*/bin/sdkmanager | tail -1)

image=$("$sdkmanager" --list 2>/dev/null | grep -oE "system-images;android-$api(\.0)?;google_apis;x86_64" | sort -u | head -1)
echo "Abbild: ${image:?für API $api nicht gefunden}"
"$sdkmanager" --install emulator platform-tools "$image" >/dev/null </dev/null

avd=$HOME/.android/avd
mkdir -p "$avd/dran.avd"
printf 'avd.ini.encoding=UTF-8\npath=%s/dran.avd\npath.rel=avd/dran.avd\ntarget=%s\n' "$avd" "$(cut -d';' -f2 <<<"$image")" >"$avd/dran.ini"
cat >"$avd/dran.avd/config.ini" <<INI
AvdId=dran
abi.type=x86_64
avd.ini.encoding=UTF-8
disk.dataPartition.size=4G
hw.cpu.arch=x86_64
hw.cpu.ncore=$(nproc)
hw.gpu.enabled=yes
hw.keyboard=no
hw.lcd.width=1116
hw.lcd.height=2484
hw.lcd.density=420
hw.mainKeys=no
hw.ramSize=4096
image.sysdir.1=$(tr ';' '/' <<<"$image")/
tag.id=google_apis
vm.heapSize=256
INI

"$sdk/emulator/emulator" -avd dran -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics \
    -gpu swiftshader_indirect -camera-back none -change-locale de-DE -timezone Europe/Berlin >emulator.log 2>&1 &

booted() { timeout "$1" adb shell 'until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 1; done'; }
timeout 120 adb wait-for-device
booted 240
adb root >/dev/null && adb wait-for-device
if ! adb shell 'am get-config 2>/dev/null; getprop persist.sys.locale' | grep -q 'de-rDE\|de-DE'; then
    echo "Sprache umstellen"
    adb shell 'setprop persist.sys.locale de-DE; setprop sys.boot_completed 0; stop; start'
    booted 180
fi
# Meldungen über andere Apps sollen nicht über Dran liegen, die Tastatur soll sich zeigen.
adb shell 'settings put global hide_error_dialogs 1; settings put secure show_ime_with_hard_keyboard 1; settings put system screen_off_timeout 1800000; svc power stayon true; input keyevent 82'
adb shell 'getprop ro.build.version.release; getprop ro.build.version.sdk; wm size; wm density; date'
