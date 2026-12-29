#!/usr/bin/env python3
"""Bedient Dran in einem laufenden Emulator und prüft, was Unit-Tests nicht sehen: Tastatur,
Benachrichtigungen, Kachel, Widget, Dateiauswahl und Updates.

Aufruf: pruefen.py <eingeben|bedienen|system|datei|update> <Ordner mit Dran-1.apk, Dran-2.apk, Dran-3.apk> <Ordner für Bilder>
"""

import functools
import hashlib
import http.server
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import threading
import time
import traceback
import xml.etree.ElementTree as ET
from datetime import date, timedelta
from pathlib import Path

ADB = shutil.which("adb") or os.environ["ANDROID_HOME"] + "/platform-tools/adb"
APP = "de.morgy93.dran"
FILES = f"/data/user/0/{APP}/files"
group, apks, out = sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3])
out.mkdir(parents=True, exist_ok=True)
os.environ["TZ"] = "Europe/Berlin"
time.tzset()


# Werkzeug


def adb(*args, timeout=90, check=True, raw=False):
    done = subprocess.run([ADB, *args], capture_output=True, timeout=timeout)
    if check and done.returncode:
        raise RuntimeError(f"adb {' '.join(args)[:120]}: {(done.stderr or done.stdout).decode(errors='replace')[:400]}")
    return done.stdout if raw else done.stdout.decode(errors="replace")


def sh(command, **options):
    return adb("shell", command, **options)


def root():
    """„adb root“ startet den Dienst im Emulator neu, dabei bricht die Verbindung kurz ab."""
    end = time.time() + 60
    while sh("id -u", check=False).strip() != "0":
        assert time.time() < end, "Kein Zugriff als root"
        adb("root", check=False)
        time.sleep(2)


class Node:
    def __init__(self, element):
        self.text = element.get("text", "")
        self.desc = element.get("content-desc", "")
        self.id = element.get("resource-id", "")
        self.kind = element.get("class", "").rsplit(".", 1)[-1]
        self.package = element.get("package", "")
        self.checkable = element.get("checkable") == "true"
        self.left, self.top, self.right, self.bottom = map(int, re.findall(r"-?\d+", element.get("bounds")))

    @property
    def center(self):
        return (self.left + self.right) // 2, (self.top + self.bottom) // 2

    def __repr__(self):
        return f"{self.kind}({self.text or self.desc or self.id!r} @{self.center})"


def screen():
    """Alle sichtbaren Elemente."""
    for _ in range(6):
        xml = adb("exec-out", "uiautomator", "dump", "/dev/tty", check=False)
        end = xml.rfind("</hierarchy>")
        if end > 0:
            nodes = [Node(e) for e in ET.fromstring(xml[xml.index("<?xml"):end + 12]).iter("node")]
            hangs = next((n.text for n in nodes if n.text.endswith("reagiert nicht") and "Dran" not in n.text), None)
            if not hangs:
                return nodes
            # Auf dem langsamen Emulator hängt manchmal Android selbst. Dieselbe Meldung über Dran bliebe stehen und fiele auf.
            print(f"   {hangs}, wird abgewartet")
            tap(next(n for n in nodes if n.text == "Warten"))
        time.sleep(0.4)
    raise RuntimeError(f"Bildschirm nicht lesbar: {xml[:200]}")


def matches(node, text=None, desc=None, part=None, kind=None, id=None, own=False, system=False, checkable=False):
    """[own] sucht nur in Dran, [system] nur außerhalb, also in den Dialogen und Einstellungen von Android."""
    return ((text is None or node.text == text) and (desc is None or node.desc == desc)
            and (part is None or re.search(part, node.text) or re.search(part, node.desc))
            and (kind is None or node.kind == kind) and (id is None or node.id.endswith(id))
            and (not own or node.package == APP) and (not system or node.package != APP)
            and (not checkable or node.checkable))


def find(**what):
    return next((n for n in screen() if matches(n, **what)), None)


def wait(timeout=15, **what):
    end = time.time() + timeout
    while True:
        node = find(**what)
        if node:
            return node
        if time.time() > end:
            raise AssertionError(f"Nicht zu sehen: {what}")


def wait_still(**what):
    """Wartet, bis sich das Element nicht mehr bewegt, etwa weil gerade die Tastatur aufgeht."""
    node = wait(**what)
    for _ in range(8):
        last, node = node, wait(**what)
        if node.center == last.center:
            return node
    raise AssertionError(f"Bewegt sich noch: {what}")


def wait_gone(timeout=10, **what):
    end = time.time() + timeout
    while find(**what):
        if time.time() > end:
            raise AssertionError(f"Immer noch zu sehen: {what}")


def until(what, test, timeout=15):
    end = time.time() + timeout
    while True:
        value = test()
        if value:
            return value
        if time.time() > end:
            raise AssertionError(f"Nicht eingetreten: {what}")
        time.sleep(0.3)


def tap(node=None, **what):
    node = node or wait(**what)
    sh("input tap %d %d" % node.center)
    return node


def hold(node):
    """Lange drücken."""
    sh("input motionevent DOWN {0} {1}; sleep 1; input motionevent UP {0} {1}".format(*node.center))


def drag(start, end, steps=15):
    """Lange drücken und dann ziehen. „input draganddrop“ zieht schon los, bevor das lange Drücken erkannt ist."""
    way = [tuple(a + (b - a) * n // steps for a, b in zip(start, end)) for n in range(1, steps + 1)]
    moves = [f"input motionevent MOVE {x} {y}" for x, y in way]
    sh("; ".join(["input motionevent DOWN %d %d; sleep 0.8" % start, *moves, "sleep 0.4; input motionevent UP %d %d" % end]))


def back():
    sh("input keyevent BACK")


def home():
    sh("input keyevent HOME")


def shoot(name):
    (out / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", raw=True))


def film(name, action, seconds=3):
    """Nimmt auf, was [action] auslöst, und legt die Einzelbilder nebeneinander."""
    path = f"/sdcard/{name}.mp4"
    recorder = subprocess.Popen([ADB, "shell", f"screenrecord --time-limit {seconds} --size 558x1242 --bit-rate 2000000 {path}"])
    time.sleep(0.8)
    action()
    recorder.wait(timeout=seconds + 20)
    adb("pull", path, str(out / f"{name}.mp4"))
    if shutil.which("ffmpeg"):
        subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", str(out / f"{name}.mp4"), "-vf",
                        "mpdecimate,setpts=N/FRAME_RATE/TB,scale=260:-1,tile=9x2", "-frames:v", "1", str(out / f"{name}-film.png")])


def launch():
    sh(f"am start -W -n {APP}/.MainActivity")


def stop():
    sh(f"am force-stop {APP}")


def share(text, subject=None):
    extra = f" --es android.intent.extra.SUBJECT {shlex.quote(subject)}" if subject else ""
    sh(f"am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT {shlex.quote(text)}{extra} -n {APP}/.QuickAddActivity")


def add(text, **more):
    """Trägt über „Teilen“ ein. Anders als „input text“ kann das auch Umlaute."""
    share(text, **more)
    tap(wait_still(desc="Eintragen"))
    wait_gone(desc="Eintragen")


def write_app_file(name, text):
    (out / name).write_text(text)
    adb("push", str(out / name), f"/data/local/tmp/{name}")
    (out / name).unlink()
    sh(f"mkdir -p {FILES} && cp /data/local/tmp/{name} {FILES}/{name} && chown -R $(stat -c %u:%g /data/user/0/{APP}) {FILES} && restorecon -R {FILES}")


def tasks():
    return json.loads(sh(f"cat {FILES}/aufgaben.json 2>/dev/null", check=False).strip() or "[]")


def task(title):
    return next((t for t in tasks() if t["title"] == title), None)


def seed(count=0):
    """Ein gewöhnlicher Tag, auf Wunsch mit vielen weiteren Einträgen."""
    today = date.today()
    day = lambda n: (today + timedelta(days=n)).isoformat()
    rows = [
        dict(id="post", title="Rücksendung zur Post bringen", date=day(0), time="23:30"),
        dict(id="miete", title="Zählerstand ablesen", date=day(-1), section="SPAETER"),
        dict(id="mama", title="Geschenk für Mama überlegen", note="Buch oder Theaterkarten?"),
        dict(id="rechnung", title="Rechnung Zahnarzt überweisen", date=day(3)),
        dict(id="zalando", title="Erstattung Zalando 49,90 €", section="WARTEN", since=day(-12), date=day(10)),
        dict(id="finanzamt", title="Bescheid vom Finanzamt", section="WARTEN", since=day(-37)),
        dict(id="paket", title="Paket von Oma", section="WARTEN", since=day(-1), note="https://www.dhl.de/sendung?nr=0034"),
        dict(id="muell", title="Papiertonne rausstellen", section="SPAETER", date=day(1), time="19:00", repeat=dict(every=2, unit="WEEK", anchor=day(1))),
        dict(id="keller", title="Keller aufräumen", section="SPAETER"),
        dict(id="brot", title="Brot kaufen", doneAt=f"{day(-1)}T10:00:00"),
    ] + [dict(id=f"v{n}", title=f"Eintrag {n} mit etwas längerem Text zum Rollen", section=["DRAN", "WARTEN", "SPAETER"][n % 3], since=day(-n)) for n in range(count)]
    for rank, row in enumerate(rows):
        row.setdefault("since", day(0))
        row.update(rank=rank, reminded=True)
    stop()
    write_app_file("aufgaben.json", json.dumps(rows))


def fresh(version=1, notify=True):
    sh(f"pm uninstall {APP}", check=False)
    adb("install", str(apks / f"Dran-{version}.apk"))
    # Android 17 schützt das lokale Netz, und der Rechner mit den Updates steht dort.
    sh(f"pm grant {APP} android.permission.ACCESS_LOCAL_NETWORK", check=False)
    if notify:
        sh(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")


def compile_app():
    """Übersetzt die App mit dem mitgelieferten Profil. Android macht das nach der Installation von selbst, meist über Nacht."""
    answer = sh(f"am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE -n {APP}/androidx.profileinstaller.ProfileInstallReceiver")
    assert re.search(r"result=[12]\b", answer), "Das Profil fehlt: " + answer
    assert "Success" in sh(f"cmd package compile -m speed-profile -f {APP}")
    state = re.search(rf"\[{APP}\].*?(?=\n  \[|\Z)", sh("dumpsys package dexopt"), re.S)
    assert state and "status=speed-profile" in state.group(0), f"Nicht übersetzt: {state and state.group(0)}"


def version():
    return int(re.search(r"versionCode=(\d+)", sh(f"dumpsys package {APP}")).group(1))


def alarm_set():
    """Steht in Android eine Erinnerung an? Frühere führt es noch im Verlauf, die zählen nicht."""
    return re.search(rf"Alarm\{{[^}}]* {APP}\}}\s+tag=\S*{APP}\.REMIND", sh("dumpsys alarm", check=False))


def keyboard_shown():
    return "mInputShown=true" in sh("dumpsys input_method")


def scroll(package):
    """Rollt kräftig hin und her. Liefert die Zahl der Bilder und mittlere Zeiten je Bild in Millisekunden."""
    sh(f"dumpsys gfxinfo {package} reset")
    for start, end in [(1900, 600)] * 5 + [(700, 2000)] * 5:
        sh(f"input swipe 500 {start} 500 {end} 120")
        time.sleep(0.5)
    head, rows = [], []
    for line in sh(f"dumpsys gfxinfo {package} framestats").splitlines():
        cells = line.strip().rstrip(",").split(",")
        if cells[0] == "Flags":
            head = cells
        elif cells[0] == "0" and len(cells) == len(head):
            rows.append(dict(zip(head, map(int, cells))))
    assert rows, "Keine Messwerte"
    work = sorted((r["SyncQueued"] - r["HandleInputStart"]) / 1e6 for r in rows)
    draw = sorted((r["FrameCompleted"] - r["SyncStart"]) / 1e6 for r in rows)
    return len(rows), work[len(rows) // 2], work[len(rows) * 9 // 10], draw[len(rows) // 2]


def tidy_status_bar():
    """Vorführmodus: feste Uhr und keine fremden Symbole auf den Bildern."""
    sh("settings put global sysui_demo_allowed 1")
    for command in ("enter", "clock -e hhmm 0930", "battery -e level 90 -e plugged false",
                    "network -e wifi show -e level 4 -e fully true", "notifications -e visible false"):
        sh(f"am broadcast -a com.android.systemui.demo -e command {command}", check=False)


def rotate(quarter):
    sh(f"settings put system accelerometer_rotation 0; settings put system user_rotation {quarter}")
    time.sleep(1.5)


checks = []

# Protokolle, die ein Neustart sonst löschen würde
logs = []


def check(name):
    def register(function):
        @functools.wraps(function)
        def run():
            return function()
        checks.append((name, run))
        return run
    return register


# Start, Eingabe, Teilen


def eingeben():
    @check("Kaltstart")
    def _():
        fresh(notify=False)

        def starts(package, activity):
            times = []
            for _ in range(5):
                sh(f"am force-stop {package}")
                time.sleep(1)
                times.append(int(re.search(r"TotalTime: (\d+)", sh(f"am start -W -n {package}/{activity}")).group(1)))
            return sorted(times)

        # Der Emulator ist viel langsamer als ein Handy, aussagekräftig ist nur der Vergleich.
        other, own = starts("com.android.settings", ".Settings"), starts(APP, ".MainActivity")
        compile_app()
        later = starts(APP, ".MainActivity")
        print(f"   Millisekunden bis zum ersten Bild: {own}, übersetzt {later}, Android-Einstellungen: {other}")
        wait(text="Dran")
        shoot("leer")
        assert own[2] < other[2] * 1.5 and later[2] < other[2] * 1.3

    @check("Tippen mit Tastatur")
    def _():
        launch()
        wait(text="Was steht an?")
        film("eingabe", lambda: tap(text="Was steht an?"))
        until("Tastatur offen", keyboard_shown)
        sh("input text 'Milch%skaufen'")
        shoot("eingabe")
        tap(desc="Eintragen")
        until("gespeichert", lambda: task("Milch kaufen"))
        assert find(desc="Neuer Eintrag"), "Die Eingabe soll für den nächsten Eintrag offen bleiben"
        assert keyboard_shown(), "Die Tastatur soll offen bleiben"
        sh("input text 'Warte%sauf%sPaket'")
        time.sleep(0.6)
        shoot("eingabe-warten")
        tap(desc="Eintragen")
        until("gespeichert", lambda: task("Paket"))
        assert task("Paket").get("section") == "WARTEN"
        back()
        wait_gone(desc="Eintragen")
        wait(text="Was steht an?")

    @check("Erster Termin fragt nach Benachrichtigungen")
    def _():
        launch()
        tap(text="Was steht an?")
        until("Tastatur offen", keyboard_shown)
        sh("input text 'Zahnarzt%smorgen%sum%s9'")
        time.sleep(0.6)
        shoot("eingabe-termin")
        tap(desc="Eintragen")
        wait_still(id="permission_allow_button")
        shoot("erlaubnis")

        def allowed():
            # Ein Tippen während der Einblendung verschluckt Android.
            button = find(id="permission_allow_button")
            if button:
                tap(button)
            return "POST_NOTIFICATIONS: granted=true" in sh(f"dumpsys package {APP}")

        until("erlaubt", allowed)
        back()

    @check("Teilen aus anderen Apps")
    def _():
        share("Müll raus jeden Dienstag um 19 Uhr")
        wait(desc="Eintragen")
        until("Tastatur offen", keyboard_shown)
        shoot("teilen")
        tap(desc="Eintragen")
        wait_gone(desc="Eintragen")
        assert until("gespeichert", lambda: task("Müll raus"))["repeat"]["unit"] == "WEEK"
        share("https://www.dhl.de/de/sendung?piececode=0034", "Verfolge deine Sendung")
        wait(desc="Eintragen")
        shoot("teilen-link")
        tap(desc="Eintragen")
        until("gespeichert", lambda: task("Verfolge deine Sendung"))
        assert task("Verfolge deine Sendung")["note"].startswith("https://www.dhl.de")
        add("Einkauf\n◯ Käse\n◯ Nüsse\nGesendet über Microsoft To Do")
        until("Liste übernommen", lambda: task("Käse") and task("Nüsse"))
        assert not any("Gesendet" in t["title"] for t in tasks())


# Abhaken, Wischen, Ziehen, Drehen, Rollen


def bedienen():
    @check("Abhaken und zurücknehmen")
    def _():
        fresh()
        seed()
        launch()
        node = wait(desc="Zählerstand ablesen", kind="CheckBox")
        shoot("start")
        film("abhaken", lambda: tap(node))
        until("erledigt", lambda: task("Zählerstand ablesen").get("doneAt"))
        tap(desc="Geschenk für Mama überlegen", kind="CheckBox")
        tap(text="Zurück", timeout=5)
        until("zurückgenommen", lambda: not task("Geschenk für Mama überlegen").get("doneAt"))
        wait(text="Geschenk für Mama überlegen")

    @check("Wischen")
    def _():
        launch()
        x, y = wait_still(text="Rechnung Zahnarzt überweisen").center
        film("wischen", lambda: sh(f"input swipe 250 {y} 850 {y} 500"))
        until("erledigt", lambda: task("Rechnung Zahnarzt überweisen").get("doneAt"))
        x, y = wait_still(text="Bescheid vom Finanzamt").center
        sh(f"input swipe 850 {y} 250 {y} 300")
        wait(text="Wann nachhaken?")
        time.sleep(0.5)
        shoot("nachhaken")
        tap(text="In einer Woche")
        until("verschoben", lambda: task("Bescheid vom Finanzamt").get("date") == (date.today() + timedelta(days=7)).isoformat())
        wait_gone(text="Wann nachhaken?")
        shoot("nachgehakt")

    @check("Ziehen in einen anderen Abschnitt")
    def _():
        launch()
        start, (x, y) = wait_still(text="Geschenk für Mama überlegen").center, wait(text="Bescheid vom Finanzamt").center
        film("ziehen", lambda: drag(start, (x, y + 60)), seconds=5)
        until("verschoben", lambda: task("Geschenk für Mama überlegen").get("section") == "WARTEN")
        time.sleep(0.8)
        shoot("gezogen")

    @check("Detailansicht mit Tastatur")
    def _():
        launch()
        tap(text="Paket von Oma")
        wait(text="dhl.de öffnen")
        shoot("detail")
        tap(desc="Titel")
        until("Tastatur offen", keyboard_shown)
        sh("input keyevent MOVE_END; input text '%sLeni'")
        time.sleep(1)
        shoot("detail-tastatur")
        back()
        back()
        wait_gone(text="dhl.de öffnen")
        until("umbenannt", lambda: task("Paket von Oma Leni"))
        shoot("detail-zu")

    @check("Drehen, dunkel, große Schrift")
    def _():
        seed()
        launch()
        wait(text="Dran")
        rotate(1)
        shoot("quer")
        tap(text="Was steht an?")
        until("Tastatur offen", keyboard_shown)
        time.sleep(0.8)
        shoot("quer-eingabe")
        back()
        rotate(0)
        sh("cmd uimode night yes")
        time.sleep(1.5)
        shoot("dunkel")
        sh("settings put system font_scale 1.5")
        time.sleep(4)
        shoot("dunkel-gross")
        sh("settings put system font_scale 1.0; cmd uimode night no")
        time.sleep(1)

    @check("Flüssig rollen mit 300 Einträgen")
    def _():
        seed(300)
        launch()
        wait(text="Dran")
        own = scroll(APP)
        shoot("viel")
        compile_app()
        # Neu starten, sonst öffnet Android die Liste dort, wo das Rollen aufgehört hat.
        stop()
        launch()
        wait(text="Dran")
        later = scroll(APP)
        sh("am start -W -n com.android.settings/.Settings")
        other = scroll("com.android.settings")
        # Ohne Grafikkarte dauert das Zeichnen im Emulator lange, aussagekräftig ist die Rechenzeit der App im Vergleich.
        for name, (count, work, slow, draw) in (("Dran", own), ("Dran übersetzt", later), ("Android-Einstellungen", other)):
            print(f"   {name}: {count} Bilder, Rechnen {work:.0f} ms (jedes zehnte über {slow:.0f} ms), Zeichnen {draw:.0f} ms")

    # Stellt die Uhr um und steht deshalb am Schluss.
    @check("Um Mitternacht wird morgen zu heute")
    def _():
        seed()
        sh(f"settings put global auto_time 0; date {date.today():%m%d}2359{date.today():%Y}.30")
        launch()
        wait(text="Dran")
        shoot("vor-mitternacht")

        def moved():
            nodes = screen()
            task_row, waiting = (next((n for n in nodes if n.text == text), None) for text in ("Papiertonne rausstellen", "Warten"))
            return task_row and waiting and task_row.center[1] < waiting.center[1]

        assert not moved(), "Vor Mitternacht gehört es noch nach „Später“"
        until("unter „Dran“", moved, timeout=60)
        shoot("nach-mitternacht")


# Benachrichtigungen, Kachel, Kurzbefehle, Widget, Neustart


def system():
    @check("Erinnerung im Tiefschlaf, Knopf „Erledigt“")
    def _():
        fresh()
        launch()
        wait(text="Dran")
        add("Tee abgießen in 1 Minute")
        due = until("gespeichert", lambda: task("Tee abgießen"))
        print("   fällig", due["date"], due["time"], "· jetzt", sh("date +%T").strip())
        home()
        sh("dumpsys battery unplug; svc power stayon false; input keyevent SLEEP; dumpsys deviceidle force-idle")
        print("   Schlaf:", sh("dumpsys deviceidle get deep").strip())
        until("Benachrichtigung", lambda: "Tee abgießen" in sh("dumpsys notification --noredact"), timeout=100)
        print("   erinnert um", sh("date +%T").strip())
        sh("dumpsys deviceidle unforce; dumpsys battery reset; svc power stayon true; input keyevent WAKEUP; wm dismiss-keyguard")
        time.sleep(1)
        sh("cmd statusbar expand-notifications")
        wait(text="Tee abgießen", timeout=40)
        time.sleep(0.8)
        shoot("benachrichtigung")
        if not find(text="Erledigt"):
            # Zugeklappt: erst aufziehen
            x, y = wait(text="Tee abgießen").center
            sh(f"input swipe {x} {y} {x} {y + 500} 300")
        tap(text="Erledigt")
        until("erledigt", lambda: task("Tee abgießen").get("doneAt"))
        until("weggeräumt", lambda: APP not in sh("cmd notification list"), timeout=8)
        sh("cmd statusbar collapse")

    @check("Kachel")
    def _():
        launch()
        tap(desc="Einstellungen")
        tap(text="Kachel")
        yes = wait(part=r"^(Hinzufügen|Add tile)$", system=True)
        shoot("kachel-frage")
        tap(yes)
        tiles = lambda: sh("settings get secure sysui_qs_tiles").strip().split(",")
        until("Kachel da", lambda: any("QuickAddTile" in t for t in tiles()))

        # Neue Kacheln liegen ganz hinten, vorn ist sie ohne Blättern zu sehen.
        sh(f"cmd statusbar remove-tile {APP}/.QuickAddTile")
        until("Kachel weg", lambda: not any("QuickAddTile" in t for t in tiles()))
        sh(f"cmd statusbar add-tile {APP}/.QuickAddTile")
        until("Kachel vorn", lambda: "QuickAddTile" in tiles()[0])

        def tile():
            home()
            sh("cmd statusbar expand-settings")
            return wait_still(part="^Eintragen", system=True, timeout=40)

        node = tile()
        shoot("kachel")
        tap(node)
        wait(desc="Eintragen", own=True)
        until("Tastatur offen", keyboard_shown)
        sh("input text 'Von%sder'")
        # Mittendrin weg: Was schon dasteht, ist beim nächsten Mal noch da.
        tap(tile())
        wait(text="Von der")
        until("Tastatur offen", keyboard_shown)
        sh("input text '%sKachel'")
        time.sleep(0.5)
        shoot("kachel-eingabe")
        tap(desc="Eintragen")
        time.sleep(0.6)
        shoot("kachel-gespeichert")
        until("gespeichert", lambda: task("Von der Kachel"))

    @check("Kurzbefehle am App-Symbol")
    def _():
        def in_drawer():
            for way in ("input swipe 558 2000 558 700 200", "input keyevent ALL_APPS", "input swipe 558 1700 558 300 400"):
                home()
                time.sleep(1)
                sh(way)
                time.sleep(1)
                icon = find(text="Dran", system=True)
                if icon:
                    return icon

        def menu():
            """Der Startbildschirm ist manchmal noch in Bewegung und verschluckt den langen Druck."""
            if not in_drawer():
                return None
            hold(wait_still(text="Dran", system=True))
            time.sleep(1)
            return find(part="Ich warte auf")

        until("Menü am App-Symbol", menu, timeout=60)
        shoot("kurzbefehle")
        tap(part="Ich warte auf")
        wait(desc="Eintragen")
        until("Tastatur offen", keyboard_shown)
        sh("input text 'Antwort%svom%sAmt'")
        time.sleep(0.5)
        shoot("kurzbefehl-warten")
        tap(desc="Eintragen")
        until("gespeichert", lambda: (task("Antwort vom Amt") or {}).get("section") == "WARTEN")

    @check("Widget anlegen und bedienen")
    def _():
        seed()
        launch()
        tap(desc="Einstellungen")
        time.sleep(1)
        shoot("einstellungen")
        tap(text="Widget")
        button = wait(part=r"(?i)hinzufügen|add to home|automatisch")
        time.sleep(0.5)
        shoot("widget-anlegen")
        buttons = [n for n in screen() if re.search(r"(?i)hinzufügen|add", n.text) and n.kind == "Button"]
        tap(buttons[-1] if buttons else button)
        time.sleep(1)
        home()
        time.sleep(2)
        shoot("startbildschirm")
        film("widget-abhaken", lambda: tap(desc="Zählerstand ablesen abhaken"))
        until("erledigt", lambda: task("Zählerstand ablesen").get("doneAt"))
        wait_gone(text="Zählerstand ablesen")
        shoot("widget-danach")
        assert find(text="Rücksendung zur Post bringen"), "Das Widget soll auf dem Startbildschirm bleiben"
        tap(text="Rücksendung zur Post bringen")
        wait(desc="Titel")
        time.sleep(0.6)
        shoot("widget-detail")
        back()
        home()
        sh("cmd uimode night yes")
        time.sleep(2)
        shoot("startbildschirm-dunkel")
        sh("cmd uimode night no")
        tap(desc="Neuer Eintrag")
        wait(desc="Eintragen")
        back()
        back()

    @check("Wecker nach Neustart")
    def _():
        add("Übermorgen anrufen am 1.2. um 8 Uhr")
        until("Wecker", alarm_set)
        logs.append(adb("logcat", "-d"))
        adb("reboot")
        time.sleep(8)
        adb("wait-for-device", timeout=120)
        until("gestartet", lambda: sh("getprop sys.boot_completed", check=False).strip() == "1", timeout=150)
        root()
        until("Wecker nach Neustart", alarm_set, timeout=60)
        home()
        time.sleep(3)
        shoot("nach-neustart")


# Abgleich mit der Textdatei


def sync_planned():
    """Steht nach einer Änderung noch ein Abgleich an?"""
    return re.search(rf"JOB #\w+/1: \w+ {APP}/", sh(f"dumpsys jobscheduler {APP}"))


def datei():
    @check("Textdatei anlegen, am Rechner ändern, wieder einlesen")
    def _():
        fresh()
        seed()
        launch()
        tap(desc="Einstellungen")
        tap(text="Neue Datei")
        save = wait(part=r"(?i)^(speichern|save)$", timeout=20)
        time.sleep(1)
        shoot("datei-anlegen")
        tap(save)
        wait(part="Abgeglichen", timeout=20)
        shoot("datei-verbunden")
        path = until("Datei da", lambda: sh("find /sdcard/ -name 'Dran*.txt' 2>/dev/null", check=False).strip().split("\n")[0])
        text = sh(f"cat '{path}'")
        (out / "Dran.txt").write_text(text)
        print("   " + path, "·", text.splitlines()[0])
        assert "[ ] Geschenk für Mama überlegen" in text and "    Buch oder Theaterkarten?" in text

        changed = text.replace("DRAN\n", "DRAN\nVom Rechner morgen um 10 Uhr\n").replace("[ ] Paket von Oma", "[x] Paket von Oma")
        (out / "neu.txt").write_text(changed)
        adb("push", str(out / "neu.txt"), "/data/local/tmp/neu.txt")
        sh(f"cat /data/local/tmp/neu.txt > '{path}'")
        home()
        stop()
        launch()
        until("neue Zeile angekommen", lambda: task("Vom Rechner"))
        until("abgehakt", lambda: task("Paket von Oma").get("doneAt"))
        until("Datei nachgezogen", lambda: "[ ] Vom Rechner (" in sh(f"cat '{path}'"))
        print("   danach:", sh(f"head -1 '{path}'").strip())
        time.sleep(1)
        shoot("datei-eingelesen")

        # Und zurück: Eine Änderung am Handy landet von selbst in der Datei.
        add("Vom Handy")
        until("in der Datei", lambda: "[ ] Vom Handy" in sh(f"cat '{path}'"), timeout=20)

        # Danach ist Ruhe, sonst kostet das unterwegs Akku und Daten.
        until("Abgleich fertig", lambda: not sync_planned(), timeout=20)
        for _ in range(12):
            time.sleep(1)
            assert not sync_planned(), "Ohne Änderung steht schon wieder ein Abgleich an"

    @check("Im Funkloch eingetragen, danach von selbst nachgeholt")
    def _():
        path = sh("find /sdcard/ -name 'Dran*.txt' 2>/dev/null", check=False).strip().split("\n")[0]
        sh("cmd connectivity airplane-mode enable")
        try:
            time.sleep(4)
            add("Aus dem Funkloch")
            until("Abgleich steht an", sync_planned)
            time.sleep(4)
            assert "Aus dem Funkloch" not in sh(f"cat '{path}'"), "Ohne Netz sollte der Abgleich warten"
            # Android räumt die App inzwischen weg, der Auftrag bleibt trotzdem stehen.
            home()
            time.sleep(2)
            sh(f"am kill {APP}")
            until("App weggeräumt", lambda: not sh(f"pidof {APP}", check=False).strip())
        finally:
            sh("cmd connectivity airplane-mode disable")
        until("nachgeholt", lambda: "[ ] Aus dem Funkloch" in sh(f"cat '{path}'"), timeout=40)

    @check("Neues Handy: Liste aus der vorhandenen Datei holen")
    def _():
        open_titles = lambda: {t["title"] for t in tasks() if not t.get("doneAt")}
        before = open_titles()
        assert len(before) > 5, before
        fresh()
        launch()
        tap(desc="Einstellungen")
        tap(text="Vorhandene öffnen")
        file = wait(part=r"^Dran.*\.txt$", timeout=20)
        shoot("datei-oeffnen")
        tap(file)
        wait(part="Abgeglichen", timeout=20)
        assert open_titles() == before, open_titles() ^ before
        back()
        wait(text="Vom Rechner")
        time.sleep(2)
        shoot("umgezogen")

    def backup(name, kind, comes_back):
        """Androids eigene Sicherung. Der Emulator legt sie bei sich selbst ab statt bei Google."""
        @check(name)
        def _():
            transport = "com.android.localtransport/.LocalTransport"
            sh("bmgr enable true")
            sh(f"bmgr transport {transport}")
            sh(f"settings put secure backup_local_transport_parameters '{kind}'")
            sh(f"bmgr wipe {transport} {APP}")
            fresh()
            seed()
            launch()
            add("Umzugskartons holen morgen um 9 Uhr")
            home()
            before = until("eingetragen", lambda: task("Umzugskartons holen") and tasks())
            time.sleep(2)
            print("  ", next(line for line in sh(f"bmgr backupnow {APP}").splitlines() if f"{APP} with result" in line))
            # Beim Installieren holt Android die Sicherung von selbst.
            fresh()
            if not comes_back:
                time.sleep(5)
                assert not tasks(), "Die Liste sollte nirgends sonst liegen"
                return
            until("Liste wieder da", lambda: tasks() == before, timeout=30)
            launch()
            wait(text="Rücksendung zur Post bringen")
            until("Erinnerung wieder gestellt", alarm_set)

    backup("Neues Handy: Android zieht die Liste mit um", "is_device_transfer=true", True)
    backup("Sicherung in der Cloud, Ende-zu-Ende-verschlüsselt", "is_encrypted=true", True)
    backup("Ohne Verschlüsselung bleibt alles auf dem Handy", "is_encrypted=false", False)


# Updates, geladen vom Rechner statt von GitHub


def update():
    folder = out / "server"
    folder.mkdir(exist_ok=True)

    class Quiet(http.server.SimpleHTTPRequestHandler):
        def __init__(self, *args):
            super().__init__(*args, directory=str(folder))

        def log_message(self, text, *args):
            print("   Server:", text % args)

    threading.Thread(target=http.server.ThreadingHTTPServer(("127.0.0.1", 8000), Quiet).serve_forever, daemon=True).start()

    def offer(code):
        apk = (apks / f"Dran-{code}.apk").read_bytes()
        (folder / "Dran.apk").write_bytes(apk)
        (folder / "update.json").write_text(json.dumps(dict(
            versionCode=code, versionName=f"0.0.{code}", sha256=hashlib.sha256(apk).hexdigest(), notes="Nur ein Test.")))

    silent = dict(at=0)

    def forget_check():
        """Damit die App beim nächsten Öffnen sofort wieder nachsieht."""
        stop()
        sh(f"rm -f {FILES}/update.json {FILES}/update.json.alt")

    def scroll_to(**what):
        for _ in range(4):
            if node := find(**what):
                return node
            sh("input swipe 500 1900 500 900 300")
            time.sleep(1)
        return wait(**what)

    def daily():
        """Der tägliche Auftrag, während die App ganz zu ist."""
        home()
        time.sleep(2)
        # Beenden ohne „force-stop“, der würde auch den Auftrag löschen. Klappt erst, wenn die App ganz im Hintergrund ist.
        until("App beendet", lambda: not sh(f"am kill {APP}; sleep 0.5; pidof {APP}", check=False).strip(), timeout=30)
        sh(f"rm -f {FILES}/update.json {FILES}/update.json.alt")
        sh(f"cmd jobscheduler run -f {APP} 3")

    install = dict(part=r"(?i)^(aktualisieren|update|installieren|install)$", system=True)
    settings = dict(part=r"(?i)^(einstellungen|settings)$", system=True)

    @check("Erstes Update, Android fragt einmal nach")
    def _():
        offer(2)
        fresh(1)
        launch()
        node = wait(part="Version 0.0.2 installieren", timeout=30)
        shoot("update-da")
        tap(node)
        wait_still(**settings, timeout=40)
        shoot("update-frage")
        # Erst abgebrochen, dann doch noch einmal.
        back()
        wait_gone(**settings)
        tap(wait_still(part="Version 0.0.2 installieren"))
        tap(wait_still(**settings, timeout=40))
        switch = wait_still(checkable=True, system=True)
        shoot("update-erlauben")
        tap(switch)
        # Nach dem Umlegen kommt die Frage von selbst nach vorn.
        button = wait_still(**install, timeout=40)
        shoot("update-bestaetigen")
        tap(button)
        until("Version 2 läuft", lambda: version() == 2, timeout=60)
        until("Hinweis danach", lambda: "ist da" in sh("dumpsys notification --noredact"), timeout=30)
        sh("cmd statusbar expand-notifications")
        wait_still(part="ist da", system=True, timeout=30)
        shoot("update-fertig")
        sh("cmd statusbar collapse")

    @check("Zweites Update, ganz von selbst nach dem Verlassen")
    def _():
        add("Bleibt erhalten")
        offer(3)
        forget_check()
        before = version()
        sh(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
        launch()
        tap(text="Was steht an?")
        until("Tastatur offen", keyboard_shown)
        sh("input text 'Halber%sSatz'")
        back()
        until("Tastatur zu", lambda: not keyboard_shown())
        back()
        wait(text="Halber Satz …")
        tap(desc="Einstellungen")
        scroll_to(part="ist geladen und wird eingespielt")
        shoot("update-bereit")
        assert version() == before, "Solange die App offen ist, soll nichts passieren"
        home()
        time.sleep(3)
        launch()
        time.sleep(6)
        wait(text="Halber Satz …", timeout=2)
        assert version() == before, "Wer gleich zurückkommt, soll vom Update nichts merken"
        home()
        left = time.time()
        until("Version 3 läuft", lambda: version() == 3, timeout=240)
        silent["at"] = time.time()
        print(f"   Eingespielt {silent['at'] - left:.0f} s nach dem Verlassen")
        assert silent["at"] - left > 18, "Erst nach der Pause"
        shoot("update-still")
        launch()
        wait(text="Bleibt erhalten")
        tap(text="Halber Satz …")
        wait(desc="Eintragen")
        wait(text="Halber Satz")
        time.sleep(1)
        shoot("update-danach")

    @check("Drittes Update über den täglichen Auftrag, ohne die App zu öffnen")
    def _():
        offer(1)
        fresh(1)
        sh(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
        launch()
        wait(text="Dran")
        time.sleep(3)
        offer(2)
        # Android spielt still höchstens alle 30 Sekunden etwas ein, sonst will es eine Bestätigung.
        time.sleep(max(0, silent["at"] + 32 - time.time()))
        daily()
        until("Version 2 läuft", lambda: version() == 2, timeout=45)

    @check("Beschädigtes Update wird abgelehnt")
    def _():
        offer(3)
        broken = bytearray((folder / "Dran.apk").read_bytes())
        broken[len(broken) // 2] ^= 1
        (folder / "Dran.apk").write_bytes(broken)
        before = version()
        launch()
        tap(desc="Einstellungen")
        tap(scroll_to(text="Nach Updates suchen"))
        wait(text="Die geladene Datei ist beschädigt.", timeout=30)
        shoot("update-beschaedigt")
        daily()
        time.sleep(10)
        assert version() == before


# Ablauf

{"eingeben": eingeben, "bedienen": bedienen, "system": system, "datei": datei, "update": update}[group]()
root()
tidy_status_bar()
sh("logcat -c", check=False)
failed = []
for name, run in checks:
    started = time.time()
    print(f"▶ {name}", flush=True)
    try:
        run()
        print(f"  ✔ {time.time() - started:.0f} s", flush=True)
    except Exception:
        failed.append(name)
        print(f"  ✘ {time.time() - started:.0f} s", flush=True)
        traceback.print_exc()
        mark = re.sub(r"\W+", "-", name.lower())
        try:
            shoot(f"FEHLER-{mark}")
            (out / f"FEHLER-{mark}.txt").write_text("\n".join(map(repr, screen())))
        except Exception as problem:
            print("  kein Bild:", problem)
        sh("cmd statusbar collapse", check=False)
        home()

log = "".join([*logs, adb("logcat", "-d", check=False)])
(out / "logcat.txt").write_text("".join(line for line in log.splitlines(True) if APP in line or re.search(r" (Dran|AndroidRuntime|PackageInstaller\w*) *: | E ActivityManager: ", line)))
crashes = re.findall(r"(?m)^.*(?:FATAL EXCEPTION|ANR in de\.morgy93).*\n(?:.*\n){0,12}", log)
crashes = [c for c in crashes if APP in c] + re.findall(r"(?m)^.* E Dran +: .*$", log)
for crash in crashes:
    print(crash)
print(f"\n{len(checks) - len(failed)} von {len(checks)} in Ordnung" + (f", fehlgeschlagen: {', '.join(failed)}" if failed else "") + (f", {len(crashes)} Abstürze" if crashes else ""))
sys.exit(1 if failed or crashes else 0)
