#!/usr/bin/env python3
"""Bedient Dran in einem laufenden Emulator und prüft, was Unit-Tests nicht sehen: Tastatur,
Benachrichtigungen, Kachel, Widget, Dateiauswahl und Updates.

Aufruf: pruefen.py <bedienen|system|daten> <Ordner mit Dran-1.apk, Dran-2.apk, Dran-3.apk> <Ordner für Bilder>
"""

import functools
import hashlib
import http.server
import json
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

APP = "de.morgy93.dran"
FILES = f"/data/user/0/{APP}/files"
group, apks, out = sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3])
out.mkdir(parents=True, exist_ok=True)


# Werkzeug


def adb(*args, timeout=90, check=True, raw=False):
    done = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    if check and done.returncode:
        raise RuntimeError(f"adb {' '.join(args)[:120]}: {(done.stderr or done.stdout).decode(errors='replace')[:400]}")
    return done.stdout if raw else done.stdout.decode(errors="replace")


def sh(command, **options):
    return adb("shell", command, **options)


class Node:
    def __init__(self, element):
        self.text = element.get("text", "")
        self.desc = element.get("content-desc", "")
        self.id = element.get("resource-id", "")
        self.kind = element.get("class", "").rsplit(".", 1)[-1]
        self.package = element.get("package", "")
        self.checked = element.get("checked") == "true"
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
            return [Node(e) for e in ET.fromstring(xml[xml.index("<?xml"):end + 12]).iter("node")]
        time.sleep(0.4)
    raise RuntimeError(f"Bildschirm nicht lesbar: {xml[:200]}")


def matches(node, text=None, desc=None, part=None, kind=None, id=None):
    return ((text is None or node.text == text) and (desc is None or node.desc == desc)
            and (part is None or re.search(part, node.text) or re.search(part, node.desc))
            and (kind is None or node.kind == kind) and (id is None or node.id.endswith(id)))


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


def back():
    sh("input keyevent BACK")


def home():
    sh("input keyevent HOME")


def shoot(name):
    (out / f"{name}.png").write_bytes(adb("exec-out", "screencap", "-p", raw=True))


def film(name, action, seconds=3):
    """Nimmt auf, was [action] auslöst, und legt die Einzelbilder nebeneinander."""
    path = f"/sdcard/{name}.mp4"
    recorder = subprocess.Popen(["adb", "shell", f"screenrecord --time-limit {seconds} --size 558x1242 {path}"])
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
    tap(desc="Eintragen")
    wait_gone(desc="Eintragen")


def write_app_file(name, text):
    (out / name).write_text(text)
    adb("push", str(out / name), f"/data/local/tmp/{name}")
    (out / name).unlink()
    sh(f"mkdir -p {FILES} && cp /data/local/tmp/{name} {FILES}/{name} && chown -R $(stat -c %u:%g /data/user/0/{APP}) {FILES} && restorecon -R {FILES}")


def tasks():
    return json.loads(sh(f"cat {FILES}/aufgaben.json"))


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
    if notify:
        sh(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")


def version():
    return int(re.search(r"versionCode=(\d+)", sh(f"dumpsys package {APP}")).group(1))


def keyboard_shown():
    return "mInputShown=true" in sh("dumpsys input_method")


def rotate(quarter):
    sh(f"settings put system accelerometer_rotation 0; settings put system user_rotation {quarter}")
    time.sleep(1.5)


checks = []


def check(name):
    def register(function):
        @functools.wraps(function)
        def run():
            return function()
        checks.append((name, run))
        return run
    return register


# Bedienen: Eingabe, Abhaken, Wischen, Ziehen


def bedienen():
    @check("Kaltstart")
    def _():
        fresh(notify=False)
        state = re.search(rf"\[{APP}\].*?(?=\n  \[|\Z)", sh("dumpsys package dexopt"), re.S)
        print("   übersetzt:", " ".join(re.findall(r"status=\S+|reason=\S+", state.group(0) if state else "?")[:2]))
        times = []
        for _ in range(6):
            stop()
            time.sleep(1)
            times.append(int(re.search(r"TotalTime: (\d+)", sh(f"am start -W -n {APP}/.MainActivity")).group(1)))
        print("   Millisekunden bis zum ersten Bild:", times)
        wait(text="Dran")
        shoot("leer")
        assert min(times) < 2500, times

    @check("Tippen mit Tastatur")
    def _():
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
        assert task("Paket")["section"] == "WARTEN"
        back()
        wait_gone(desc="Eintragen")
        wait(text="Was steht an?")

    @check("Erster Termin fragt nach Benachrichtigungen")
    def _():
        tap(text="Was steht an?")
        until("Tastatur offen", keyboard_shown)
        sh("input text 'Zahnarzt%smorgen%sum%s9'")
        time.sleep(0.6)
        shoot("eingabe-termin")
        tap(desc="Eintragen")
        wait(id="permission_allow_button")
        shoot("erlaubnis")
        tap(id="permission_allow_button")
        until("erlaubt", lambda: "POST_NOTIFICATIONS: granted=true" in sh(f"dumpsys package {APP}"))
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

    @check("Abhaken und zurücknehmen")
    def _():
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
        x, y = wait(text="Rechnung Zahnarzt überweisen").center
        film("wischen", lambda: sh(f"input swipe 250 {y} 850 {y} 500"))
        until("erledigt", lambda: task("Rechnung Zahnarzt überweisen").get("doneAt"))
        x, y = wait(text="Bescheid vom Finanzamt").center
        sh(f"input swipe 850 {y} 250 {y} 300")
        wait(text="Wann nachhaken?")
        time.sleep(0.5)
        shoot("nachhaken")
        tap(text="In einer Woche")
        until("verschoben", lambda: task("Bescheid vom Finanzamt").get("date") == (date.today() + timedelta(days=7)).isoformat())
        shoot("nachgehakt")

    @check("Ziehen in einen anderen Abschnitt")
    def _():
        start, target = wait(text="Geschenk für Mama überlegen"), wait(text="Bescheid vom Finanzamt")
        sh("input draganddrop %d %d %d %d 1200" % (*start.center, target.center[0], target.center[1] + 60))
        until("verschoben", lambda: task("Geschenk für Mama überlegen")["section"] == "WARTEN")
        time.sleep(0.8)
        shoot("gezogen")

    @check("Detailansicht mit Tastatur")
    def _():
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

    @check("Mitternacht, Drehen, dunkel, große Schrift")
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
        time.sleep(1.5)
        shoot("dunkel-gross")
        sh("settings put system font_scale 1.0; cmd uimode night no")
        time.sleep(1)

    @check("Flüssig rollen mit 300 Einträgen")
    def _():
        seed(300)
        launch()
        wait(text="Dran")
        sh(f"dumpsys gfxinfo {APP} reset")
        for _ in range(5):
            sh("input swipe 500 1900 500 600 120")
            time.sleep(0.5)
        for _ in range(5):
            sh("input swipe 500 700 500 2000 120")
            time.sleep(0.5)
        shoot("viel")
        stats = sh(f"dumpsys gfxinfo {APP}")
        print("   " + " · ".join(re.findall(r"(?:Total frames rendered|Janky frames|50th percentile|90th percentile|95th percentile|99th percentile): .*", stats)[:6]))


# System: Benachrichtigungen, Kachel, Kurzbefehle, Widget, Neustart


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
        wait(text="Tee abgießen")
        time.sleep(0.8)
        shoot("benachrichtigung")
        if not find(text="Erledigt"):
            # Zugeklappt: erst aufziehen
            x, y = wait(text="Tee abgießen").center
            sh(f"input swipe {x} {y} {x} {y + 500} 300")
        tap(text="Erledigt")
        until("erledigt", lambda: task("Tee abgießen").get("doneAt"))
        until("weggeräumt", lambda: "Tee abgießen" not in re.sub(r"(?s)Notification List.*?Archive|mArchive.*", "", sh("dumpsys notification --noredact").split("mArchive")[0]), timeout=8)
        sh("cmd statusbar collapse")

    @check("Kachel")
    def _():
        tile = f"{APP}/{APP}.QuickAddTile"
        sh(f"cmd statusbar add-tile {tile}")
        time.sleep(1)
        sh("cmd statusbar expand-settings")
        time.sleep(2)
        shoot("kachel")
        sh("cmd statusbar collapse")
        time.sleep(1)
        sh(f"cmd statusbar click-tile {tile}")
        wait(desc="Eintragen")
        until("Tastatur offen", keyboard_shown)
        sh("input text 'Von%sder%sKachel'")
        time.sleep(0.5)
        shoot("kachel-eingabe")
        tap(desc="Eintragen")
        time.sleep(0.6)
        shoot("kachel-gespeichert")
        until("gespeichert", lambda: task("Von der Kachel"))

    @check("Kurzbefehle am App-Symbol")
    def _():
        home()
        time.sleep(1)
        sh("input swipe 558 2000 558 700 200")
        icon = wait(text="Dran")
        sh("input swipe %d %d %d %d 900" % (*icon.center, *icon.center))
        wait(part="Ich warte auf")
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
        until("Wecker", lambda: APP + ".REMIND" in sh("dumpsys alarm"))
        adb("reboot")
        time.sleep(8)
        adb("wait-for-device", timeout=120)
        until("gestartet", lambda: sh("getprop sys.boot_completed", check=False).strip() == "1", timeout=150)
        adb("root")
        adb("wait-for-device")
        until("Wecker nach Neustart", lambda: APP + ".REMIND" in sh("dumpsys alarm", check=False), timeout=60)
        home()
        time.sleep(3)
        shoot("nach-neustart")


# Daten: Textdatei und Updates


def daten():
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

    def forget_check():
        """Damit die App beim nächsten Öffnen sofort wieder nachsieht."""
        stop()
        sh(f"rm -f {FILES}/update.json {FILES}/update.json.alt")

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
        until("in der Datei", lambda: "[ ] Vom Handy" in sh(f"cat '{path}'"), timeout=60)

    @check("Erstes Update, Android fragt einmal nach")
    def _():
        offer(2)
        fresh(1)
        launch()
        node = wait(part="Version 0.0.2 installieren", timeout=30)
        shoot("update-da")
        tap(node)
        time.sleep(3)
        shoot("update-frage")
        settings = find(part=r"(?i)^(einstellungen|settings)$")
        if settings and settings.package != APP:
            tap(settings)
            switch = wait(kind="Switch")
            shoot("update-erlauben")
            tap(switch)
            time.sleep(1)
            back()
        button = wait(part=r"(?i)^(aktualisieren|update|installieren|install)$", timeout=20)
        shoot("update-bestaetigen")
        tap(button)
        until("Version 2 läuft", lambda: version() == 2, timeout=60)
        until("Hinweis danach", lambda: "ist da" in sh("dumpsys notification --noredact"), timeout=30)
        sh("cmd statusbar expand-notifications")
        time.sleep(1.5)
        shoot("update-fertig")
        sh("cmd statusbar collapse")

    @check("Zweites Update, ganz von selbst beim Verlassen")
    def _():
        offer(3)
        forget_check()
        sh(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
        launch()
        tap(desc="Einstellungen")
        for _ in range(4):
            if find(part="ist geladen und wird eingespielt"):
                break
            sh("input swipe 500 1900 500 900 300")
            time.sleep(1)
        shoot("update-bereit")
        assert version() == 2, "Solange die App offen ist, soll nichts passieren"
        home()
        until("Version 3 läuft", lambda: version() == 3, timeout=45)
        shoot("update-still")
        launch()
        wait(text="Dran")

    @check("Update im Hintergrund, ohne die App zu öffnen")
    def _():
        fresh(1)
        sh(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
        offer(1)
        launch()
        wait(text="Dran")
        home()
        time.sleep(3)
        offer(2)
        forget_check()
        launch()
        home()
        until("Version 2 läuft", lambda: version() == 2, timeout=45)
        # Und einmal über den täglichen Auftrag
        until("Auftrag steht", lambda: f"{APP}/.update.UpdateJob" in sh(f"dumpsys jobscheduler {APP}"), timeout=20)

    @check("Beschädigtes Update wird abgelehnt")
    def _():
        offer(3)
        broken = bytearray((folder / "Dran.apk").read_bytes())
        broken[len(broken) // 2] ^= 1
        (folder / "Dran.apk").write_bytes(broken)
        before = version()
        forget_check()
        launch()
        time.sleep(6)
        home()
        time.sleep(6)
        assert version() == before


# Ablauf

{"bedienen": bedienen, "system": system, "daten": daten}[group]()
adb("root")
adb("wait-for-device")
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

log = adb("logcat", "-d", check=False)
(out / "logcat.txt").write_text(log)
crashes = re.findall(r"(?m)^.*(?:FATAL EXCEPTION|ANR in de\.morgy93).*\n(?:.*\n){0,12}", log)
crashes = [c for c in crashes if APP in c]
for crash in crashes:
    print(crash)
print(f"\n{len(checks) - len(failed)} von {len(checks)} in Ordnung" + (f", fehlgeschlagen: {', '.join(failed)}" if failed else "") + (f", {len(crashes)} Abstürze" if crashes else ""))
sys.exit(1 if failed or crashes else 0)
