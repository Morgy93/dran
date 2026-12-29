# Dran

Eine schnelle To-do-App für Android. Sie beantwortet drei Fragen: Was ist dran, worauf warte ich, was hat Zeit?

<p>
  <img src="docs/start.webp" width="24%" alt="Startbildschirm mit den drei Abschnitten Dran, Warten und Später">
  <img src="docs/eingabe.webp" width="24%" alt="Eingabe, die Datum und Uhrzeit aus dem Text erkennt">
  <img src="docs/detail.webp" width="24%" alt="Ein Eintrag im Detail">
  <img src="docs/widget.webp" width="24%" alt="Widget auf dem Startbildschirm">
</p>

## Installieren

<img src="docs/qr.svg" width="140" align="right" alt="QR-Code zum Download">

1. Auf dem Handy den QR-Code scannen oder **[Dran.apk](https://github.com/Morgy93/dran/releases/latest/download/Dran.apk)** laden.
2. Die Datei öffnen. Android fragt einmal, ob der Browser Apps installieren darf.

Dran braucht Android 14 oder neuer.

Neue Versionen holt sich die App selbst. Beim ersten Mal fragt Android, ob Dran das darf, danach passiert es im Hintergrund, während die App zu ist.

## Eintragen

Einfach hinschreiben, Datum und Uhrzeit versteht die App im Text:

| Eingabe | Ergebnis |
| --- | --- |
| `Milch kaufen` | steht unter „Dran“ |
| `Zahnarzt morgen um 9` | morgen, mit Erinnerung um 9:00 |
| `Müll raus jeden Dienstag um 19 Uhr` | kommt jede Woche wieder |
| `Warte auf Erstattung, nachhaken in 2 Wochen` | steht unter „Warten“, meldet sich in zwei Wochen |
| `Warte auf Geld seit 12.12.` | zeigt, wie viele Tage das schon dauert |
| `Irgendwann Keller aufräumen` | steht unter „Später“ |

Ohne die App zu öffnen geht es über die Kachel in den Schnelleinstellungen, das Widget, einen langen Druck auf das App-Symbol oder „Teilen“ aus einer anderen App. Geteilte Listen, etwa aus Microsoft To Do, werden Zeile für Zeile übernommen.

Abhaken: Kreis antippen oder nach rechts wischen. Nach links wischen verschiebt, langes Drücken sortiert um.

## Am Rechner

Alles liegt auf dem Handy, ein Konto gibt es nicht. Androids eigene Sicherung nimmt die Liste mit auf ein neues Gerät, in die Cloud nur Ende-zu-Ende-verschlüsselt. Wer will, verbindet in den Einstellungen eine Textdatei, zum Beispiel in kDrive, Nextcloud oder Google Drive. Dran hält sie aktuell und übernimmt, was dort jemand ändert:

```
Dran · Stand 29.12.2026, 18:30 · Nr. 12

DRAN
[ ] Rücksendung zur Post bringen (Di 29.12.2026 18:00)
[ ] Geschenk für Mama überlegen

WARTEN
[ ] Erstattung Zalando 49,90 € (seit 17.12.2026, nachhaken Fr 8.1.2027)
    Bestellnummer 1024
```

Eine neue Zeile wird ein neuer Eintrag, ein `x` hakt ab, eine gelöschte Zeile landet unter „Erledigt“.

## Entwickeln

Kotlin und Jetpack Compose. Auf dem Rechner braucht es nur Docker:

```bash
docker build -t dran-bau tools/docker
docker run --rm -it -v "$PWD":/src -v dran-gradle:/home/gradle/.gradle dran-bau gradle testDebugUnitTest assembleDebug
```

GitHub baut jeden Stand, lässt die Tests laufen und bedient die App danach in Emulatoren mit Android 16 und 17 (`tools/emulator`).

### Veröffentlichen

`dran.version` in `gradle.properties` erhöhen, pushen, den Lauf auf GitHub abwarten, dann:

```bash
tools/release.sh "Was ist neu?"
```

Das Skript signiert den Bau von GitHub mit dem Schlüssel aus `~/.config/dran` und lädt ihn als Release hoch. Der Schlüssel gehört in eine Sicherung: Ohne ihn nimmt kein Handy mehr ein Update an. Entstanden ist er so:

```bash
mkdir -p -m 700 ~/.config/dran && (umask 077; openssl rand -base64 33 > ~/.config/dran/passwort)
docker run --rm -v ~/.config/dran:/keys dran-bau keytool -genkeypair -alias dran -keyalg RSA -keysize 4096 -validity 36500 -storetype PKCS12 -keystore /keys/dran.p12 -storepass:file /keys/passwort -dname CN=Dran
```

## Schrift

[Bricolage Grotesque](https://github.com/ateliertriay/bricolage) von Mathieu Triay unter der SIL Open Font License. Alle Lizenzen stehen in der App unter Einstellungen.
