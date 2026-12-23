#!/usr/bin/env python3
"""Klickt Piks auf einem Android-Emulator durch (GitHub Actions). Ergebnis: <ordner>/BERICHT.md + Bildschirmfotos.
Aufruf: python3 tools/uitest.py <ordner> <apk>"""
import os, re, subprocess, sys, time, traceback
import xml.etree.ElementTree as ET

PKG = "de.gansklebrig.piks"; OUT, APK = sys.argv[1], sys.argv[2]
HIER = os.path.dirname(os.path.abspath(__file__)); os.makedirs(OUT, exist_ok=True)
erg, fotos = [], []

def run(c, t=60):
    try: return subprocess.run(c, shell=True, capture_output=True, text=True, errors="replace", timeout=t).stdout
    except subprocess.TimeoutExpired: return ""
def adb(c, t=60): return run(f"adb shell {c}", t)
def foto(n):
    p = f"{len(fotos)+1:02d}_{n}.png"; run(f"adb exec-out screencap -p > '{OUT}/{p}'", 30); run(f"mogrify -resize 540x '{OUT}/{p}'"); fotos.append((n, p))
def knoten():
    for _ in range(4):
        adb("rm -f /sdcard/ui.xml"); adb("uiautomator dump /sdcard/ui.xml", 40); x = adb("cat /sdcard/ui.xml")
        if "<hierarchy" in x:
            try: w = ET.fromstring(x[x.index("<hierarchy"):])
            except ET.ParseError: continue
            o = []
            for e in w.iter("node"):
                b = list(map(int, re.findall(r"-?\d+", e.get("bounds") or "[0,0][0,0]")))
                if b[2] > b[0] and b[3] > b[1]: o.append((e.get("text") or "", e.get("content-desc") or "", b, e.get("package") or ""))
            for t, d, b, p in o:
                if ("isn't responding" in t or "keeps stopping" in t) and "piks" not in t.lower():
                    k = next((q for q in o if q[0] in ("Wait", "Close app")), None)
                    if k: tippen(k[2]); time.sleep(1); break
            else: return o
        time.sleep(1)
    return []
def tippen(b): adb(f"input tap {(b[0]+b[2])//2} {(b[1]+b[3])//2}")
def finde(s, genau=False, t=8, nr=0):
    ende = time.time() + t; s = s.casefold()
    while True:
        h = [k for k in knoten() if any((x.casefold() == s) if genau else (s in x.casefold()) for x in k[:2])]
        if len(h) > nr: return h[-1 - nr]   # zuletzt gezeichnet = oben
        if time.time() > ende: return None
        time.sleep(.6)
def tipp(s, genau=False, t=8, nr=0, muss=True):
    k = finde(s, genau, t, nr)
    if not k:
        if muss: raise RuntimeError(f"nicht gefunden: „{s}“ – sichtbar: " + ", ".join((a or d)[:24] for a, d, _, _ in knoten() if a or d)[:500])
        return False
    tippen(k[2]); time.sleep(1); return True
def da(s, t=4): return finde(s, t=t) is not None
def braucht(s, t=8):
    if not da(s, t): raise RuntimeError(f"fehlt: „{s}“ – sichtbar: " + ", ".join((a or d)[:24] for a, d, _, _ in knoten() if a or d)[:500])
def zurueck(n=1):
    for _ in range(n): adb("input keyevent BACK"); time.sleep(.9)
def runter(s, n=6):
    """rollt, bis der Text klar über der unteren Leiste steht"""
    W, H = groesse()
    for _ in range(n):
        k = finde(s, t=1)
        if k and k[2][3] < H * .9: return
        wisch(.5, .7, .5, .35, 400)
    raise RuntimeError(f"beim Rollen nicht gefunden: „{s}“")
def lebt(): return adb(f"pidof {PKG}").strip() != ""
def start(): adb(f"am start -W -n {PKG}/.MainActivity"); time.sleep(3)
def neu(): adb(f"am force-stop {PKG}"); start()
def groesse(): return map(int, re.search(r"(\d+)x(\d+)", adb("wm size")).groups())
def wisch(x1, y1, x2, y2, ms=200): W, H = groesse(); adb(f"input swipe {int(W*x1)} {int(H*y1)} {int(W*x2)} {int(H*y2)} {ms}"); time.sleep(1)
def mitte(): W, H = groesse(); adb(f"input tap {W//2} {int(H*.45)}"); time.sleep(1.3)
def erlauben():
    """Android-Rückfrage beim Löschen/Verschieben bestätigen"""
    for w in ("Allow", "Move to trash", "Delete", "Restore", "Modify"):
        k = finde(w, True, 3 if w == "Allow" else 1)
        if k: tippen(k[2]); time.sleep(1.5); return True
    return False

def schritt(name):
    def deco(f):
        run("adb logcat -b crash -c"); t0 = time.time()
        try: h, s = f() or "", "OK"
        except Exception as e: h, s = str(e) or repr(e), "FEHLER"
        c = run("adb logcat -b crash -d", 30)
        if PKG in c: s = "ABSTURZ"; h = "\n".join(z.split(": ", 1)[-1] for z in c.splitlines() if "Exception" in z or "Error" in z or "piks" in z or "Caused" in z)[:900] + " | " + h
        erg.append((name, s, h)); print(f"[{s}] {name} ({time.time()-t0:.0f}s) {h[:300]}", flush=True)
        if s != "OK":
            foto("fehler_" + re.sub(r"\W+", "_", name)[:30]); neu()
        return f
    return deco

def bestand():
    d = "/tmp/m"; run(f"rm -rf {d}; mkdir -p {d}/kam {d}/wa {d}/sc {d}/eig")
    T = f"{HIER}/testbilder"; tag = {"lichter": "2026:12:22 18:10:00", "beleg": "2026:12:22 11:00:00", "handpan": "2026:12:22 10:00:00", "feuer1": "2026:12:19 21:52:00", "feuer2": "2026:12:19 21:47:00", "konzert": "2026:12:19 22:30:00", "mond": "2026:12:19 23:04:00",
        "nebel": "2026:11:13 08:20:00", "wald": "2026:11:13 09:41:00", "berge": "2026:09:13 18:10:00", "see": "2026:07:03 20:25:00", "sterne": "2025:08:12 23:51:00", "herbst": "2024:10:04 14:02:00", "duene": "2019:06:04 14:02:00"}
    for n, t in tag.items():
        z = "wa" if n in ("lichter", "herbst") else "kam"; run(f"cp {T}/{n}.jpg {d}/{z}/{n}.jpg")
        gps = "-GPSLatitude=47.42 -GPSLatitudeRef=N -GPSLongitude=10.98 -GPSLongitudeRef=E" if n in ("berge", "see", "nebel") else "-GPSLatitude=48.13 -GPSLatitudeRef=N -GPSLongitude=11.58 -GPSLongitudeRef=E" if n.startswith("feuer") else ""
        run(f"exiftool -q -overwrite_original '-DateTimeOriginal={t}' -Make=Sony '-Model=XQ-EC54' -FNumber=1.9 -ISO=400 -ExposureTime=0.01 {gps} {d}/{z}/{n}.jpg")
    # Personen: amtliche Porträts (gemeinfrei) aus den Beispielen von face_recognition, nur für diesen Testlauf geladen
    for i, n in enumerate(("obama.jpg", "obama2.jpg", "two_people.jpg", "biden.jpg")): run(f"curl -sSL -o {d}/kam/p{i}.jpg https://raw.githubusercontent.com/ageitgey/face_recognition/master/examples/{n}"); run(f"exiftool -q -overwrite_original '-DateTimeOriginal=2023:05:0{i+1} 12:00:00' {d}/kam/p{i}.jpg")
    run(f"convert {d}/kam/feuer1.jpg -rotate 90 {d}/sc/Screenshot_1.png"); run(f"convert -size 300x300 plasma:orange-black plasma:gold-black plasma:red-black -delay 30 -loop 0 {d}/wa/party.gif")
    run(f"ffmpeg -y -loglevel error -f lavfi -i testsrc=size=1280x720:rate=30:duration=20 -f lavfi -i sine=frequency=330:duration=20 -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time=2026-12-20T15:00:00Z {d}/kam/video.mp4", 120)
    run(f"ffmpeg -y -loglevel error -f lavfi -i testsrc=size=320x180:rate=15:duration=240 -c:v libx264 -g 30 -pix_fmt yuv420p -metadata creation_time=2018-03-01T15:00:00Z {d}/kam/lang.mp4", 120)
    run(f"for i in $(seq 1 90); do convert {d}/kam/$(ls {d}/kam | grep jpg | sed -n \"$((i % 14 + 1))p\") -resize 500x -modulate $((70 + i % 50)) {d}/eig/e$i.jpg; exiftool -q -overwrite_original \"-DateTimeOriginal=202$((i % 6)):0$((i % 9 + 1)):1$((i % 9)) 10:00:00\" {d}/eig/e$i.jpg; done", 300)
    for a, b in (("kam", "DCIM/Camera"), ("wa", "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images"), ("sc", "Pictures/Screenshots"), ("eig", "Pictures/Urlaub")):
        adb(f"mkdir -p '\"/sdcard/{b}\"'"); run(f"adb push {d}/{a}/. '/sdcard/{b}/'", 240)
    adb("content call --method scan_volume --uri content://media --arg external_primary", 120); time.sleep(4)

def saettigung(muster, video=False):
    """Farbigkeit der neuesten passenden Datei auf dem Handy, 0 = grau"""
    f = adb(f"ls -t {muster}").splitlines()
    if not f or "No such" in f[0]: raise RuntimeError("Datei fehlt: " + muster)
    run("rm -f /tmp/x.*"); e = "mp4" if video else "jpg"; run(f"adb pull '{f[0].strip()}' /tmp/x.{e}", 60)
    if video: run("ffmpeg -y -loglevel error -ss 1 -i /tmp/x.mp4 -frames:v 1 /tmp/x.jpg")
    w = run("convert /tmp/x.jpg -resize 100x100 -colorspace HSL -channel G -separate -format '%[fx:mean]' info:").strip()
    if not w: raise RuntimeError("Datei nicht lesbar: " + f[0])
    return float(w), (run("ffprobe -v error -show_entries stream=codec_type,duration -of csv=p=0 /tmp/x.mp4").split() if video else f[0])
def filterwahl(n):
    tipp("Filter", True); time.sleep(1.5); b = finde("Filter Ohne")[2]; y = (b[1]+b[3])//2
    for _ in range(4):
        k = finde("Filter " + n, True, 1)
        if k and k[2][2] < 1040: tippen(k[2]); time.sleep(1.2); return
        adb(f"input swipe 900 {y} 350 {y} 400"); time.sleep(.8)
    raise RuntimeError("Filter nicht gefunden: " + n)

def main():
    run("adb wait-for-device", 300); print(run(f"adb install -r '{APK}' 2>&1", 300)); bestand()
    for a in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"): adb(f"settings put global {a} 0")
    adb("settings put secure immersive_mode_confirmations confirmed"); adb("input keyevent WAKEUP"); adb("wm dismiss-keyguard"); run("adb logcat -c")

    @schritt("Erster Start: Design wählen, Zugriff erlauben")
    def _():
        start(); braucht("Willkommen", 20); foto("willkommen"); tipp("Weiter", True); time.sleep(1.5)
        k = finde("Allow all", t=6) or finde("Allow", t=3); foto("android_frage")
        if not k: raise RuntimeError("Android fragt nicht nach Zugriff")
        tippen(k[2]); time.sleep(8); braucht("Bild 1,", 15); foto("A_galerie"); braucht("19. Dezember")
    @schritt("Tipp = nur Bild, zweiter Tipp = Knöpfe")
    def _():
        tipp("Bild 4,"); time.sleep(1.5); foto("A_vollbild")
        if da("Teilen", 1): raise RuntimeError("Knöpfe sind schon beim ersten Tipp da")
        mitte(); braucht("Teilen"); braucht("Bearbeiten"); foto("A_knoepfe"); mitte()
        if da("Bearbeiten", 1): raise RuntimeError("Knöpfe gehen nicht wieder weg")
    @schritt("Blättern mit Wischen")
    def _():
        a = finde("im Vollbild"); wisch(.85, .5, .15, .5); b = finde("im Vollbild"); wisch(.85, .5, .15, .5); c = finde("im Vollbild"); wisch(.15, .5, .85, .5); d = finde("im Vollbild")
        if not (a and b and c and d): raise RuntimeError("Vollbild verschwunden")
        if a[1] == b[1] or b[1] == c[1] or d[1] != b[1]: raise RuntimeError(f"Blättern falsch: {a[1]} / {b[1]} / {c[1]} / {d[1]}")
        wisch(.15, .5, .85, .5)
    @schritt("Favorit, Einzelheiten")
    def _():
        mitte(); tipp("Favorit", True); braucht("Favorit entfernen"); tipp("Details", True); time.sleep(1.5); foto("A_details"); braucht("Megapixel"); zurueck()
    @schritt("Mehr-Menü und Schließen nach unten")
    def _():
        braucht("Mehr"); tipp("Mehr", True); braucht("Tresor"); foto("A_mehr"); zurueck(); wisch(.5, .35, .5, .8, 250); time.sleep(1); braucht("Bild 1,")
    @schritt("Bearbeiten: Zuschneiden, Licht, Filter, Zeichnen, Speichern")
    def _():
        tipp("Bild 4,"); time.sleep(1); mitte(); tipp("Bearbeiten", True); time.sleep(2.5); foto("A_schneiden"); tipp("1:1", True); tipp("Spiegeln", True); tipp("Drehen", True); foto("A_schneiden2")
        k = finde("Drehregler"); tipp("Licht", True); k = finde("Drehregler"); b = k[2]; y = (b[1]+b[3])//2; x = (b[0]+b[2])//2
        adb(f"input swipe {x} {y} {x+180} {y} 400"); time.sleep(.6); v = finde("Drehregler")[1]; foto("A_licht")
        if "+" not in v: raise RuntimeError("Drehregler dreht nicht: " + v)
        adb(f"input tap {x} {y}"); time.sleep(.6); v2 = finde("Drehregler")[1]
        if not v2.endswith(" 0"): raise RuntimeError("Antippen setzt nicht zurück: " + v2)
        adb(f"input swipe {x} {y} {x+180} {y} 400"); tipp("Filter", True); time.sleep(.5); tipp("Filter Gold"); foto("A_filter"); tipp("Zeichnen", True); wisch(.3, .3, .7, .45, 500); foto("A_zeichnen"); tipp("Rückgängig", True); wisch(.3, .4, .7, .4, 400)
        tipp("Speichern", True); braucht("Bearbeiten", 15); foto("A_gespeichert"); f = adb("ls /sdcard/DCIM/Camera /sdcard/Pictures/Urlaub")
        if "_bearbeitet" not in f: raise RuntimeError("keine bearbeitete Kopie: " + f[-200:])
        return v + " → " + v2
    @schritt("Bearbeitung weiterführen und zurück zum Original")
    def _():
        if not da("Teilen", 2): mitte()
        tipp("Bearbeiten", True); time.sleep(2.5); foto("A_weiterbearbeiten"); tipp("Abbrechen", True); time.sleep(1); tipp("Mehr", True); tipp("Zurück zum Original"); tipp("Zurücksetzen", True); time.sleep(1); erlauben(); time.sleep(2); tipp("So lassen", True, 3, muss=False); foto("A_original"); neu()
    @schritt("Foto: Einzelfarben, Schwarzweiß wird wirklich gespeichert")
    def _():
        neu(); tipp("Bild 4,"); time.sleep(1); mitte(); tipp("Bearbeiten", True); time.sleep(2.5); tipp("Farbe", True); foto("A_farbe"); tipp("Orange", True); b = finde("Drehregler")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2
        adb(f"input swipe {x} {y} {x-300} {y} 500"); time.sleep(1.5); foto("A_farbe_orange"); v = finde("Drehregler")[1]
        if "Sättigung: -" not in v: raise RuntimeError("Einzelfarbe ändert sich nicht: " + v)
        filterwahl("Schwarzweiß"); foto("A_schwarzweiss"); tipp("Speichern", True); braucht("Teilen", 15); time.sleep(2); s, f = saettigung("/sdcard/DCIM/Camera/*_bearbeitet*.jpg")
        if s > .02: raise RuntimeError(f"gespeichertes Bild ist nicht schwarzweiß ({s:.3f}) {f}")
        tipp("Mehr", True); tipp("Zurück zum Original"); tipp("Zurücksetzen", True); time.sleep(1); erlauben(); time.sleep(1); neu(); return f"Farbigkeit {s:.3f}"
    @schritt("Video: Farben ändern und neu berechnen")
    def _():
        tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); tipp("Video 1,"); time.sleep(1.5); mitte(); time.sleep(1); mitte(); tipp("Bearbeiten", True, 20); time.sleep(3); foto("A_video_kuerzen")
        tipp("Farbe", True); foto("A_video_farbe"); filterwahl("Schwarzweiß"); foto("A_video_sw"); tipp("Speichern", True); time.sleep(3); foto("A_video_rechnet"); braucht("neues Video", 240); time.sleep(2)
        s, sp = saettigung("/sdcard/DCIM/Camera/*_bearbeitet*.mp4", True)
        if s > .03: raise RuntimeError(f"Video ist nicht schwarzweiß ({s:.3f})")
        if not any("audio" in x for x in sp) or not any("video" in x for x in sp): raise RuntimeError("Spur fehlt: " + str(sp))
        neu(); return f"Farbigkeit {s:.3f}, {sp}"
    @schritt("Video: abspielen, kürzen")
    def _():
        tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); k = finde("Video ")   # das letzte = das lange von 2018
        tippen(k[2]); time.sleep(1.5); foto("A_video"); W, H = groesse(); adb(f"input tap {W//2} {int(H*.75)}"); time.sleep(1.5); foto("A_video_laeuft")
        if da("Teilen", 1): raise RuntimeError("zweiter Tipp zeigt Knöpfe, statt das Video zu starten")
        mitte(); foto("A_video_knoepfe"); adb(f"input tap {int(W*.075)} {int(H*.872)}"); time.sleep(1.5);   # Pause; solange etwas läuft, lässt sich der Bildschirm nicht auslesen
        braucht("Weiter abspielen", 10); zurueck(); time.sleep(1); tipp("Video 1,"); time.sleep(1.5); mitte(); time.sleep(1); mitte(); tipp("Bearbeiten", True, 20); time.sleep(3); foto("A_schnitt")
        b = finde("Video-Ausschnitt")[2]; y = (b[1]+b[3])//2; adb(f"input swipe {b[0]+20} {y} {b[0]+(b[2]-b[0])//3} {y} 500"); time.sleep(.7); foto("A_schnitt2"); tipp("Einzelbild", True); braucht("Einzelbild gespeichert", 12); tipp("Speichern", True); braucht("neues Video", 25)
        f = adb("ls /sdcard/DCIM/Camera"); neu()
        if "gek" not in f: raise RuntimeError("gekürztes Video fehlt: " + f)
    @schritt("Mehrere auswählen, neues Album")
    def _():
        b = finde("Bild 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); braucht("1 ausgewählt"); tipp("Bild 2,"); tipp("Bild 3,"); braucht("3 ausgewählt"); foto("A_auswahl"); tipp("Album", True); tipp("Neues Album"); time.sleep(1); adb("input text Feuerinsel"); foto("album_name"); tipp("Anlegen", True); time.sleep(1.5)
    @schritt("Seiten wischen: Alben und Ordner")
    def _():
        wisch(.8, .5, .1, .5, 350); time.sleep(2); braucht("Feuerinsel"); braucht("Ordner WhatsApp"); braucht("Ordner Kamera"); foto("A_alben"); tipp("Feuerinsel"); time.sleep(1.5); braucht("Bild 3,"); foto("A_album"); zurueck()
    @schritt("Ordner öffnen, verschieben")
    def _():
        tipp("Ordner WhatsApp"); time.sleep(1.5); foto("A_ordner"); b = finde("Bild 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Verschieben", True); foto("verschieben"); tipp("Urlaub", True); time.sleep(1.5); erlauben(); time.sleep(3); tipp("So lassen", True, 2, muss=False)
        f = adb("ls /sdcard/Pictures/Urlaub"); foto("verschoben"); zurueck()
        if not any(n in f for n in ("lichter", "herbst", "party")): raise RuntimeError("Datei nicht umgezogen: " + f[-200:])
    @schritt("Personen & Dinge")
    def _():
        neu(); tipp("Personen & Dinge", True); ende = time.time() + 240
        while time.time() < ende and da("schaut sich deine Bilder", 1): time.sleep(8)
        time.sleep(3); foto("A_dinge"); n = [a or d for a, d, _, _ in knoten() if a or d]
        if not any("Name?" in x for x in n): raise RuntimeError("keine Person erkannt: " + ", ".join(n)[:400])
        tipp("Name?"); time.sleep(1.5); foto("person"); tipp("Menü", True); tipp("Namen geben"); time.sleep(1); adb("input text Barack"); tipp("Speichern", True); time.sleep(1.5); zurueck(); time.sleep(1.5); braucht("Barack"); wisch(.5, .8, .5, .25); foto("A_dinge2"); return ", ".join(n)[:300]
    @schritt("Suche, Album das sich selbst füllt")
    def _():
        neu(); tipp("Suchen", True); time.sleep(1); foto("suche_ideen"); adb("input text 'whatsapp'"); time.sleep(2); foto("suche"); braucht("Treffer"); tipp("Als Album behalten"); time.sleep(1); tipp("Behalten", True); time.sleep(1); zurueck(); neu(); tipp("Suchen", True); time.sleep(1); adb("input text 'Summe'"); time.sleep(2); foto("suche_text"); k = finde("Treffer")
        if k[0].startswith("0"): raise RuntimeError("Text im Bild nicht gefunden")
        zurueck(2); return k[0]
    @schritt("Karte")
    def _():
        neu(); tipp("Personen & Dinge", True); time.sleep(2)
        runter("Alle Bilder auf der")
        tipp("Alle Bilder auf der"); time.sleep(8); foto("karte"); zurueck()
    @schritt("Löschen, Rückgängig, Papierkorb")
    def _():
        neu(); tipp("Bild 2,"); time.sleep(1); mitte(); tipp("Löschen", True); erlauben(); time.sleep(1); foto("geloescht"); tipp("So lassen", True, 3, muss=False); neu(); tipp("Alben", True); time.sleep(2)
        runter("Gelöschtes bleibt")
        tipp("Gelöschtes bleibt"); time.sleep(2); foto("papierkorb"); braucht("Bild 1,"); tipp("Bild 1,"); tipp("Wiederherstellen"); erlauben(); time.sleep(2); foto("papierkorb_leer"); zurueck()
    @schritt("Tresor: hinein, öffnen, heraus")
    def _():
        adb("locksettings set-pin 1234"); neu(); tipp("Bild 1,"); time.sleep(1); mitte(); tipp("Mehr", True); tipp("In den Tresor"); tipp("Verstanden", True); time.sleep(3); erlauben(); time.sleep(3); neu(); tipp("Alben", True); time.sleep(2)
        runter("Gelöschtes bleibt")
        tipp("Fingerabdruck"); time.sleep(2.5); foto("tresor_pin"); adb("input text 1234"); adb("input keyevent ENTER"); time.sleep(3); braucht("Bild 1,"); n = finde("Bild 1,")[1]; tipp("Bild 1,"); time.sleep(1); mitte(); tipp("Herausholen", True); time.sleep(3); zurueck(); adb("locksettings clear --old 1234"); return n
    @schritt("Design B")
    def _():
        neu(); tipp("Menü", True); tipp("Einstellungen", True); time.sleep(1); foto("einstellungen"); tipp("Design Passepartout"); time.sleep(4); foto("B_einstellungen"); zurueck(); time.sleep(2); foto("B_galerie"); tipp("Bild 2,"); time.sleep(1); foto("B_vollbild"); mitte(); time.sleep(1); foto("B_rahmen"); zurueck(); time.sleep(1); tipp("Alben", True); time.sleep(2); foto("B_wand"); wisch(.5, .8, .5, .2); foto("B_ordner"); tipp("Personen & Dinge", True); time.sleep(3); foto("B_dinge"); braucht("Barack")
    @schritt("Menü: Größe, Diashow, Handgriffe")
    def _():
        neu(); tipp("Menü", True); tipp("Größe der Bilder"); foto("B_drei"); tipp("Menü", True); tipp("Diashow", True); time.sleep(6); foto("diashow"); mitte(); zurueck(); neu(); tipp("Menü", True); tipp("Einstellungen", True); wisch(.5, .8, .5, .3); tipp("Alle Handgriffe"); foto("handgriffe"); zurueck(2)
    @schritt("Aus anderer App öffnen und auswählen")
    def _():
        i = re.search(r"_id=(\d+)", adb("content query --uri content://media/external/images/media --projection _id --sort '\"_id DESC\"'")).group(1)
        adb(f"am force-stop {PKG}"); adb(f"am start -W -a android.intent.action.VIEW -d content://media/external/images/media/{i} -t image/jpeg -n {PKG}/.MainActivity"); time.sleep(3); foto("von_aussen"); braucht("im Vollbild"); adb(f"am force-stop {PKG}"); adb(f"am start -W -a android.intent.action.GET_CONTENT -t 'image/*' -n {PKG}/.MainActivity"); time.sleep(3); braucht("Bild wählen"); tipp("Bild 2,"); time.sleep(1)
    @schritt("Querformat")
    def _():
        neu(); adb("settings put system accelerometer_rotation 0"); adb("settings put system user_rotation 1"); time.sleep(3); foto("quer"); tipp("Bild 1,"); time.sleep(1); mitte(); foto("quer_knoepfe"); adb("settings put system user_rotation 0"); time.sleep(2); foto("wieder_hoch")
    @schritt("Affentest")
    def _():
        neu(); adb(f"monkey -p {PKG} --pct-syskeys 0 --pct-appswitch 0 --throttle 40 -s 7 4000", 400); time.sleep(2)
        l = run("adb logcat -d -s ActivityManager:E", 30)
        if f"ANR in {PKG}" in l: raise RuntimeError("App hat nicht mehr reagiert (ANR)")

    ok = sum(e[1] == "OK" for e in erg)
    with open(f"{OUT}/BERICHT.md", "w") as f:
        f.write(f"# Piks – Testbericht\n\n**{ok} von {len(erg)} Schritten in Ordnung**\n\n| Schritt | Ergebnis | Hinweis |\n|---|---|---|\n")
        for n, s, h in erg: f.write(f"| {n} | {s} | {h.replace(chr(10), '<br>').replace('|', '/')[:700]} |\n")
        for n, p in fotos: f.write(f"\n**{n}**\n\n![{n}]({p})\n")
    open(f"{OUT}/log.txt", "w").write(run("adb logcat -d -v brief piks:V AndroidRuntime:E '*:S'", 60)[-40000:])
    for n, s, h in erg:
        if s != "OK": print(f"::error title={s} – {n}::" + h.replace("\n", " / ")[:900])
    return 0 if ok == len(erg) else 1

if __name__ == "__main__":
    try: sys.exit(main())
    except Exception: traceback.print_exc(); print("::error title=Test abgebrochen::" + traceback.format_exc()[-600:].replace("\n", " / ")); sys.exit(1)
