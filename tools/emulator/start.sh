#!/usr/bin/env bash
# Startet einen Emulator in den Maßen des Fairphone 6 und wartet, bis er bereit ist. $1 = API-Level
# Gedacht für Linux mit KVM und vorhandenem Android-SDK, also für GitHub Actions.
set -euo pipefail
api=$1
sdk=${ANDROID_HOME:?}
PATH=$sdk/platform-tools:$PATH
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
    -gpu swiftshader_indirect -camera-back none -timezone Europe/Berlin >emulator.log 2>&1 &
trap 'grep -v "^INFO" emulator.log | tail -20' ERR

# Während des Startens und nach „adb root“ bricht die Verbindung immer wieder kurz ab, deshalb wird überall mehrfach gefragt.
until_shell() { # $1 = Sekunden, $2 = Befehl, $3 = erwartete Antwort
    local end=$((SECONDS + $1))
    until [[ $(timeout 10 adb shell "$2" 2>/dev/null) == "$3" ]]; do
        ((SECONDS < end)) || { echo "Nach $1 Sekunden noch nicht: $2 = $3"; return 1; }
        sleep 1
    done
}
booted() { until_shell "$1" 'getprop sys.boot_completed' 1; }
timeout 60 adb wait-for-device
booted 240
adb root >/dev/null 2>&1 || { sleep 3; adb root; }
until_shell 60 'id -u' 0
# Die Google-Dienste lasten zwei Prozessorkerne minutenlang aus, und Dran braucht sie nicht. Fenster sollen sofort dastehen,
# damit die Prüfungen keine Positionen aus der Bewegung lesen, und Meldungen anderer Apps nicht über Dran liegen.
# Das und die Sprache liest Android nur beim Start seiner Oberfläche.
adb shell 'for name in gms gsf as as.oss googlequicksearchbox youtube apps.youtube.music gm apps.photos apps.maps apps.docs \
        apps.messaging apps.wellbeing calendar projection.gearhead partnersetup tts; do
        pm disable-user --user 0 com.google.android.$name
    done >/dev/null 2>&1
    settings put global hide_error_dialogs 1
    settings put global heads_up_notifications_enabled 0
    settings put global window_animation_scale 0
    settings put global transition_animation_scale 0
    sleep 3
    setprop persist.sys.locale de-DE
    setprop sys.boot_completed 0
    stop
    start'
booted 180
# Danach räumt Android noch eine Weile im Hintergrund auf. Erst wenn der Prozessor dreimal nacheinander Luft hatte, wird geprüft.
calm=0
for _ in {1..40}; do
    idle=$(adb shell 'cpu() { read -r _ a b c d e f g _ </proc/stat; echo "$((a + b + c + d + e + f + g)) $d"; }
        set -- $(cpu); sleep 3; set -- $1 $2 $(cpu); echo $((($4 - $2) * 100 / ($3 - $1)))' || echo 0)
    if ((idle >= 60)); then calm=$((calm + 1)); else calm=0; fi
    ((calm == 3)) && break
done
echo "Bereit nach $SECONDS Sekunden, Prozessor zu $idle % frei"
((calm == 3)) || adb shell top -b -n 1 -m 12 -o %CPU,ARGS
adb shell 'settings put secure show_ime_with_hard_keyboard 1; settings put system screen_off_timeout 1800000; svc power stayon true; input keyevent 82'
adb shell 'getprop ro.build.version.release; getprop ro.build.version.sdk; wm size; wm density; date'
