#!/usr/bin/env python3
"""Klickt Piks auf einem Android-Emulator durch (GitHub Actions). Ergebnis: <ordner>/BERICHT.md + Bildschirmfotos.
Aufruf: python3 tools/uitest.py <ordner> <apk>"""
import os, re, subprocess, sys, time, traceback
import xml.etree.ElementTree as ET

PKG = "de.gansklebrig.piks"; OUT, APK = sys.argv[1], sys.argv[2]
HIER = os.path.dirname(os.path.abspath(__file__)); os.makedirs(OUT, exist_ok=True)
erg, fotos, nochmal = [], [], []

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
        h = [k for k in knoten() if any((x.casefold() == s) if genau else (s in x.casefold()) for x in k[:2]) and (s.startswith("teilen") or not k[1].startswith("Teilen: ")) and ("klapp" in s or not k[1].startswith(("Aufklappen: ", "Zuklappen: ")))]   # sonst träfe ein Liedname das Teilen-Zeichen in seiner Zeile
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
def gemeldet(s, t=20):
    """Meldungen verschwinden schnell; im Emulator-Bau stehen sie auch im Protokoll. Vorher run("adb logcat -c")"""
    ende = time.time() + t
    while time.time() < ende:
        if "Meldung: " + s in run("adb logcat -d -s piks:I", 30): return
        time.sleep(1)
    raise RuntimeError(f"nicht gemeldet: „{s}“")
def zurueck(n=1):
    for _ in range(n): adb("input keyevent BACK"); time.sleep(.9)
def runter(s, n=6):
    """rollt, bis der Text klar über der unteren Leiste steht"""
    W, H = groesse()
    for _ in range(n):
        k = finde(s, t=1)
        if k and k[2][3] < H * .9: return
        wisch(.5, .7, .5, .35, 400)
    if finde(s, t=1): return   # letzte Zeile: weiter nach oben geht es nicht
    for _ in range(n):   # Seiten merken sich ihre Stelle: Dann steht das Gesuchte weiter oben
        wisch(.5, .62, .5, .85, 400)
        if finde(s, t=1): return
    raise RuntimeError(f"beim Rollen nicht gefunden: „{s}“")
def chip(ziel, *reihe):
    """Knopf in einer waagerechten Reihe: schiebt sie, bis er da ist. [reihe] = Knöpfe, an denen die Reihe zu erkennen ist"""
    W, H = groesse()
    for weg in (0, -1, -1, -1, 1, 1, 1, 1):
        if weg:
            k = next((k for k in (finde(r, t=1) for r in reihe) if k), None)
            if not k: raise RuntimeError(f"Reihe nicht gefunden: {reihe}")
            y = (k[2][1] + k[2][3]) // 2; adb(f"input swipe {W // 2} {y} {W // 2 + int(weg * W * .4)} {y} 400"); time.sleep(.9)
        k = finde(ziel, t=1)
        if k and k[2][0] > W * .02 and k[2][2] < W * .98: tippen(k[2]); time.sleep(1); return
    raise RuntimeError(f"in der Reihe nicht gefunden: „{ziel}“")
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

def teil(name):
    """Welcher der drei Emulatoren macht diesen Schritt? 1 = Galerie, OneDrive, Design B · 2 = Video und Film von Hand · 3 = Autoschnitt, Collage, Neues"""
    if name.startswith(("Lichtspur", "Video-Tempo", "Film", "Video beruhigen", "Guter Ton", "Musik von Hand", "Lied wechseln", "Cuts", "Bedienung", "Effekte:", "Medien", "Hauptvideo", "Autoschnitt auf mehrere", "Autoschnitt: Profil nimmt")): return "2"
    return "3" if name.startswith(("Autoschnitt", "Videocollage", "Ränder", "Lied aus", "Medien", "Bearbeiten 1", "Bearbeiten 2", "Bearbeiten 3", "Mixer", "Bildschirm", "Musikauswahl", "Ganzes Album")) else "1"
bereit = []
def schritt(name):
    def deco(f):
        if os.environ.get("TEIL") and teil(name) != os.environ["TEIL"] and not name.startswith("Erster Start"): return f
        nur = re.search(r"\[nur: (.+?)\]", os.environ.get("NUR", ""))   # Schnelltest auf dem Zweig probe
        if nur and not any(x in name for x in nur.group(1).split("|")) and not name.startswith("Erster Start"): return f
        if not name.startswith("Erster Start") and not bereit and (nur or os.environ.get("TEIL", "1") != "1"):
            bereit.append(1); erlauben()
            neu(); tipp("Personen & Dinge", True); ende = time.time() + 240
            while time.time() < ende and da("schaut sich deine Bilder an", 1): time.sleep(5)
        # Die Frage nach Benachrichtigungen prüfen die Teile 2 und 3; hier käme sie mitten in andere Schritte
        if os.environ.get("TEIL") == "1" and name.startswith("OneDrive"): adb(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
        run("adb logcat -b crash -c"); t0 = time.time()
        try: h, s = f() or "", "OK"
        except Exception as e: h, s = str(e) or repr(e), "FEHLER"
        c = run("adb logcat -b crash -d", 30)
        if PKG in c: s = "ABSTURZ"; h = "\n".join(z.split(": ", 1)[-1] for z in c.splitlines() if "Exception" in z or "Error" in z or "piks" in z or "Caused" in z)[:900] + " | " + h
        erg.append((name, s, h)); print(f"[{s}] {name} ({time.time()-t0:.0f}s) {h[:300]}", flush=True)
        if s != "OK":
            foto("fehler_" + re.sub(r"\W+", "_", name)[:30]); adb("rm -f /sdcard/DCIM/Camera/legvideo*.mp4"); scan(); neu()   # liegen gebliebene Aufnahmen brächten die nächsten Schritte durcheinander
            if s == "FEHLER" and not name.startswith("Erster Start"): nochmal.append((len(erg) - 1, f))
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
    for i, n in enumerate(("obama.jpg", "obama2.jpg", "two_people.jpg", "biden.jpg")):
        z = f"{d}/kam/p{i}.jpg"; wege = ("https://raw.githubusercontent.com/ageitgey/face_recognition/master/examples/", "https://cdn.jsdelivr.net/gh/ageitgey/face_recognition@master/examples/")
        for weg in wege * 4:   # drei Emulatoren laden zugleich; manchmal weist GitHub einen ab, dann fehlten die Personen in allen Schritten
            run(f"rm -f {z}; curl -fsSL -m 40 -o {z} {weg}{n}")
            if run(f"identify -format '%m' {z}").strip() == "JPEG": break
            time.sleep(8)
        else: raise RuntimeError("Testbild lässt sich nicht laden: " + n)
        run(f"exiftool -q -overwrite_original '-DateTimeOriginal=2023:05:0{i+1} 12:00:00' {z}")
    run(f"convert {d}/kam/feuer1.jpg -rotate 90 {d}/sc/Screenshot_1.png"); run(f"convert -size 300x300 plasma:orange-black plasma:gold-black plasma:red-black -delay 30 -loop 0 {d}/wa/party.gif")
    run(f"ffmpeg -y -loglevel error -f lavfi -i testsrc=size=1280x720:rate=30:duration=20 -f lavfi -i sine=frequency=330:duration=20 -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time=2026-12-20T15:00:00Z {d}/kam/video.mp4", 120)
    run(f"ffmpeg -y -loglevel error -f lavfi -i testsrc=size=320x180:rate=15:duration=240 -c:v libx264 -g 30 -pix_fmt yuv420p -metadata creation_time=2018-03-01T15:00:00Z {d}/kam/lang.mp4", 120)
    run(f"for i in $(seq 1 90); do convert {d}/kam/$(ls {d}/kam | grep jpg | sed -n \"$((i % 14 + 1))p\") -resize 500x -modulate $((70 + i % 50)) {d}/eig/e$i.jpg; exiftool -q -overwrite_original \"-DateTimeOriginal=202$((i % 6)):0$((i % 9 + 1)):1$((i % 9)) 10:00:00\" {d}/eig/e$i.jpg; done", 300)
    # Rückblick: genau heute vor zwei Jahren · Aufräumen: dreimal dasselbe (scharf, unscharf, leicht verschoben)
    h = time.localtime(); w = 28 if (h.tm_mon, h.tm_mday) == (2, 29) else h.tm_mday
    run(f"convert {T}/wald.jpg -flop {d}/kam/rueck.jpg; convert {T}/see.jpg -flop {d}/kam/serie1.jpg; convert {d}/kam/serie1.jpg -blur 0x8 {d}/kam/serie2.jpg; convert {d}/kam/serie1.jpg -crop 888x1184+6+8 +repage -blur 0x2 {d}/kam/serie3.jpg")
    for n, t in [("rueck", f"{h.tm_year-2}:{h.tm_mon:02d}:{w:02d} 13:00:00")] + [(f"serie{i}", f"2022:03:03 12:00:0{i}") for i in (1, 2, 3)]: run(f"exiftool -q -overwrite_original '-DateTimeOriginal={t}' {d}/kam/{n}.jpg")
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

def waehle(n, ab=0):
    """n Fotos im Raster auswählen (Videos und GIFs auslassen)"""
    W, H = groesse(); l = sorted({k[1]: k for k in knoten() if re.match(r"Bild \d+,", k[1]) and k[2][3] < H * .88 and k[2][1] > H * .12}.values(), key=lambda k: int(re.search(r"\d+", k[1]).group()))[ab:ab + n]
    if len(l) < n: raise RuntimeError(f"nur {len(l)} Fotos sichtbar")
    b = l[0][2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); braucht("1 ausgewählt")
    for k in l[1:]: tippen(k[2]); time.sleep(.5)
    braucht(f"{n} ausgewählt")
def neues_video(t):
    """fertig, wenn die Meldung kommt oder sich die Seite geschlossen hat (die Meldung ist schnell wieder weg)"""
    ende = time.time() + t
    while time.time() < ende:
        w = [a or d for a, d, _, _ in knoten()]
        if any("neues Video" in x for x in w): return
        if len(w) > 5 and not any(x == "Speichern" or re.fullmatch(r"\d+ %", x) for x in w): return
        time.sleep(1)
    raise RuntimeError("Video nicht gespeichert, sichtbar: " + ", ".join(w)[:300])
def video1():
    neu(); tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); tipp("Video 1,"); time.sleep(1.5); mitte(); time.sleep(1); mitte(); tipp("Bearbeiten", True, 20); time.sleep(3)
def bild():
    """erstes Foto im Raster antippen (oben können Videos stehen)"""
    k = next((x for x in knoten() if re.match(r"Bild \d+,", x[1])), None)
    if not k: raise RuntimeError("kein Foto im Raster")
    tippen(k[2]); time.sleep(1)
def lied(datei, bpm, erster, dauer, drop=0):
    """Bassdrum auf jedem Schlag, tiefer Ton auf jeder Eins – als MP3 mit wechselnder Bitrate, wie echte Musik"""
    import array, math, wave
    R = 44100; p = [0.0] * int(R * dauer); i = 0
    while erster + i * 60 / bpm < dauer - .5:
        a = int((erster + i * 60 / bpm) * R)
        if i < drop:
            for k in range(900): p[a + k] += .03 * math.sin(k * 1.1) * math.exp(-k / 250)   # vor dem Drop nur ein leises Ticken
            i += 1; continue
        for k in range(int(.2 * R)): t = k / R; p[a + k] += .7 * math.sin(2 * math.pi * (55 * t + 5 * (1 - math.exp(-t * 35)))) * math.exp(-t * 22)
        if i % 4 == 0:
            for k in range(int(.18 * R)): p[a + k] += .25 * math.sin(2 * math.pi * 82 * k / R) * math.exp(-k / R * 14)
        i += 1
    with wave.open("/tmp/lied.wav", "wb") as w: w.setnchannels(1); w.setsampwidth(2); w.setframerate(R); w.writeframes(array.array("h", [max(-32000, min(32000, int(x * 30000))) for x in p]).tobytes())
    run(f"ffmpeg -y -loglevel error -i /tmp/lied.wav -c:a libmp3lame -q:a 5 '{datei}'", 60)
def schnitte(f):
    """Zeiten der Farbwechsel und der Bassdrum-Einsätze im fertigen Film"""
    import array
    z = [float(x.strip(",")) for x in run(f"ffprobe -v error -select_streams v -show_entries frame=best_effort_timestamp_time -of csv=p=0 {f}").split()]
    b = subprocess.run(f"ffmpeg -loglevel error -i {f} -map 0:v -vf scale=1:1 -vsync passthrough -f rawvideo -pix_fmt rgb24 -", shell=True, capture_output=True).stdout
    c = [tuple(b[i:i+3]) for i in range(0, len(b), 3)]; w = [z[i] for i in range(1, min(len(c), len(z))) if sum(abs(x - y) for x, y in zip(c[i], c[i-1])) > 90]
    a = array.array("h", subprocess.run(f"ffmpeg -loglevel error -i {f} -map 0:a -ac 1 -ar 16000 -f s16le -", shell=True, capture_output=True).stdout); g = max(abs(x) for x in a) * .12; o = []; still = 9999
    for i, x in enumerate(a):
        if abs(x) > g:
            if still > 1200: o.append(i / 16000)
            still = 0
        else: still += 1
    return w, o, z
def farbvideo(name, farbe, sek, minuten): run(f"ffmpeg -y -loglevel error -f lavfi -i color={farbe}:size=640x360:rate=30:duration={sek} -c:v libx264 -g 30 -pix_fmt yuv420p -metadata creation_time={vor(minuten)} /tmp/{name}.mp4; adb push /tmp/{name}.mp4 /sdcard/DCIM/Camera/{name}.mp4", 60)
def wlan():
    """Der Emulator verliert manchmal sein WLAN; dann wartet Piks beim Hochladen zu Recht darauf"""
    for _ in range(12):
        if "NOT_METERED" in run("adb shell dumpsys connectivity | grep -m3 'WIFI.*VALIDATED\\|WIFI.*NOT_METERED'"): return True
        adb("svc wifi enable"); adb("cmd wifi connect-network AndroidWifi open"); time.sleep(5)
    print("kein WLAN im Emulator", flush=True); return False
def videos_waehlen(n, was="Film schneiden"):
    neu(); tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); b = finde("Video 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); braucht("1 ausgewählt")
    for i in range(2, n + 1): tipp(f"Video {i},")
    braucht(f"{n} ausgewählt"); tipp("Mehr", True); tipp(was); time.sleep(4)
def lied_an(name):
    """Lied in der Musikauswahl antippen: bei wenigen Liedern gleich auf der ersten Seite, sonst unter „Alle Lieder“"""
    if not da(name, 2) and da("Alle Lieder auf dem Handy", 1): tipp("Alle Lieder auf dem Handy"); time.sleep(1)
    runter(name, 8); tipp(name)
def weiter():
    """den zuletzt bearbeiteten Film aus den Entwürfen wieder öffnen"""
    neu(); tipp("Alben", True); time.sleep(1.5); runter("Angefangene Filme"); tipp("Angefangene Filme"); time.sleep(1.5); k = next(k for k in knoten() if k[0].startswith("Film vom")); tippen(k[2]); time.sleep(3)
def bilder(n, was="Bild", rollen=4):
    """tippt im Raster die ersten n Bilder an, egal an welcher Stelle sie stehen"""
    l = []
    for k in knoten():
        w = k[1] or k[0]
        if re.match(was + r" \d+, ", w) and w not in [x[0] for x in l]: l.append((w, k[2]))
    if len(l) < n and rollen > 0: wisch(.5, .7, .5, .35, 400); return bilder(n, was, rollen - 1)   # oben stehen noch Videos aus früheren Schritten
    if len(l) < n: raise RuntimeError(f"nur {len(l)} {was} im Raster")
    for _, b in l[:n]: tippen(b); time.sleep(.4)
def schieben(was, anteil):
    """Schieber auf einen Anteil 0..1 stellen"""
    b = finde(was, True)[2]; adb(f"input tap {int(b[0] + (b[2] - b[0]) * (.05 + .9 * anteil))} {(b[1] + b[3]) // 2}"); time.sleep(.7)
def hart():
    """harte Schnitte, kein Auf- und Abblenden: dann lässt sich der Film auf das Bild genau messen"""
    tipp("Effekte", True); tipp("Hart", True); tipp("Hart", True); runter("Film weich beginnen"); tipp("Film weich beginnen")
def film_holen(ziel, warte=300, gross=None):
    alt = set(adb("ls /sdcard/Movies/Piks/").split()); tipp("Speichern", True); time.sleep(.8); gross and tipp(gross, True); tipp("Film speichern", True, nr=0); erlauben(); ende = time.time() + warte; f = []   # die Meldung ist bei kurzen Filmen schnell wieder weg
    while not f and time.time() < ende: time.sleep(2); f = [x for x in adb("ls /sdcard/Movies/Piks/").split() if x.startswith("Film_") and x not in alt]
    if not f: raise RuntimeError("Film nicht gespeichert")
    time.sleep(1); run(f"adb pull '/sdcard/Movies/Piks/{f[0]}' {ziel}", 120)
def mono(f, ab=0):
    import numpy as np
    return np.frombuffer(subprocess.run(f"ffmpeg -loglevel error -ss {ab} -i '{f}' -map 0:a -ac 1 -ar 48000 -f s16le -", shell=True, capture_output=True).stdout, np.int16).astype(float)
def lage(kurz, lang):
    """Wo liegt [kurz] in [lang]? (Sekunden, Ähnlichkeit)"""
    import numpy as np
    n = 1 << int(np.ceil(np.log2(len(kurz) + len(lang)))); c = np.fft.irfft(np.fft.rfft(lang, n) * np.conj(np.fft.rfft(kurz, n)), n)[:len(lang)]; i = int(np.argmax(np.abs(c))); q = lang[i:i + len(kurz)]
    return i / 48000, abs(c[i]) / (np.linalg.norm(kurz[:len(q)]) * np.linalg.norm(q) + 1)
def roter_punkt(bild):
    """Mitte des roten Flecks auf einem Bildschirmfoto, in Bildschirmpunkten"""
    b = subprocess.run(f"convert '{bild}' -resize 200x -depth 8 rgb:-", shell=True, capture_output=True).stdout; p = [(i % 200, i // 200) for i in range(len(b) // 3) if b[i*3] > 170 and b[i*3+1] < 75 and b[i*3+2] < 75]
    if len(p) < 6: raise RuntimeError("roter Punkt nicht zu sehen")
    W, _ = groesse(); return sum(a for a, _ in p) / len(p) * W / 200, sum(c for _, c in p) / len(p) * W / 200
def scan(): adb("content call --method scan_volume --uri content://media --arg external_primary", 120); time.sleep(3)
def vor(minuten): return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(time.time() - minuten * 60))
def hell(f): return float(run(f"convert '{f}' -resize 100x100! -colorspace Gray -format '%[fx:mean]' info:") or 0)

def main():
    run("adb wait-for-device", 300); print(run(f"adb install -r '{APK}' 2>&1", 300)); bestand()
    for a in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"): adb(f"settings put global {a} 0")
    [adb(f"pm disable-user --user 0 {x}") for x in ("com.google.android.googlequicksearchbox", "com.android.vending", "com.google.android.youtube")]   # die laden sonst mitten im Test ihre Updates
    adb("settings put secure immersive_mode_confirmations confirmed"); adb("input keyevent WAKEUP"); adb("wm dismiss-keyguard"); adb(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS"); run("adb logcat -c")

    @schritt("Erster Start: Design wählen, Zugriff erlauben")
    def _():
        start(); braucht("Willkommen", 20); foto("willkommen"); tipp("Weiter", True); time.sleep(1.5)
        k = finde("Allow all", t=6) or finde("Allow", t=3); foto("android_frage")
        if not k: raise RuntimeError("Android fragt nicht nach Zugriff")
        tippen(k[2]); time.sleep(8); braucht("Bild 1,", 15); foto("A_galerie"); braucht("19. Dezember")
    @schritt("Rückblick: Leiste über der Galerie")
    def _():
        braucht("Heute vor 2 Jahren"); tipp("Rückblick: Heute"); time.sleep(1.5); foto("rueckblick"); braucht("Bild 1,"); zurueck(); time.sleep(1)
        if da("Heute vor 2 Jahren", 1): raise RuntimeError("Leiste bleibt nach dem Öffnen stehen")
        braucht("Bild 1,")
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
        braucht("Mehr"); tipp("Mehr", True); foto("A_mehr"); runter("In den Tresor"); braucht("Tresor"); zurueck(); wisch(.5, .35, .5, .8, 250); time.sleep(1); braucht("Bild 1,")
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
        tipp("Farbe", True); foto("A_video_farbe"); filterwahl("Schwarzweiß"); foto("A_video_sw"); tipp("Speichern", True); time.sleep(3); foto("A_video_rechnet"); neues_video(240); time.sleep(2)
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
        b = finde("Video-Ausschnitt")[2]; y = (b[1]+b[3])//2; adb(f"input swipe {b[0]+20} {y} {b[0]+(b[2]-b[0])//3} {y} 500"); time.sleep(.7); foto("A_schnitt2"); tipp("Einzelbild", True); braucht("Einzelbild gespeichert", 12); tipp("Speichern", True); neues_video(25)
        f = adb("ls /sdcard/DCIM/Camera"); neu()
        if "gek" not in f: raise RuntimeError("gekürztes Video fehlt: " + f)
    @schritt("Bildschirm bleibt beim Video an, auch ohne Berührung")
    def _():
        alt = adb("settings get system screen_off_timeout").strip() or "60000"
        def wach(): return "mWakefulness=Awake" in adb("dumpsys power")
        try:
            tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); tippen(finde("Video ")[2]); time.sleep(1.5); adb("'svc power stayon false; dumpsys battery unplug; settings put system screen_off_timeout 15000'"); run("adb logcat -c")
            W, H = groesse(); adb(f"input tap {W//2} {int(H*.75)}"); time.sleep(32); lief = wach(); foto("wach"); l = run("adb logcat -d -s piks:I", 30)
            if not lief: raise RuntimeError("Bildschirm ging beim Abspielen aus: " + l[-400:])
            mitte(); adb(f"input tap {int(W*.075)} {int(H*.872)}"); time.sleep(1.5); braucht("Weiter abspielen", 10); time.sleep(24)
            if wach(): raise RuntimeError("Bildschirm bleibt an, obwohl das Video angehalten ist")
            return "32 s ohne Berührung an, nach dem Anhalten geht er aus"
        finally: adb(f"'dumpsys battery reset; settings put system screen_off_timeout {alt}; svc power stayon true; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard'"); time.sleep(1.5); neu()
    @schritt("Bildschirm und Sprung: doppelt tippen springt 10 Sekunden")
    def _():
        farbvideo("sprung", "0x907040", 90, 0); scan(); neu()
        tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); v = [k for k in knoten() if re.match(r"Video \d+, ", k[1] or k[0]) and "1:30" in (k[1] or k[0])]
        if not v: raise RuntimeError("langes Video fehlt: " + "; ".join((k[1] or k[0]) for k in knoten())[:400])
        tippen(v[0][2]); time.sleep(1.5); W, H = groesse(); mitte(); run("adb logcat -c")
        def tippe(x, n): adb("'" + "; ".join([f"input tap {int(W*x)} {int(H*.55)}"] * n) + "'"); time.sleep(.35); foto(f"sprung_{'vor' if x > .5 else 'zurueck'}"); time.sleep(1.2)
        mitte(); time.sleep(2.5)
        def spruenge(): return [int(x) for x in re.findall(r"Sprung nach (\d+)", run("adb logcat -d -s piks:I", 30))]
        for x, n in ((.8, 2), (.8, 3), (.2, 2)):
            for _ in range(5):   # unter Last kommen zwei Tipps im Emulator manchmal zu weit auseinander
                vorher = len(spruenge()); tippe(x, n)
                if len(spruenge()) >= vorher + n - 1: break
        l = spruenge()
        if len(l) < 4: raise RuntimeError(f"zu wenig Sprünge: {l}")
        d = [b - a for a, b in zip(l, l[1:])]
        if l[0] < 9000 or not any(9000 < x < 14000 for x in d) or not -10500 < d[-1] < -5000: raise RuntimeError(f"Sprünge falsch: {l}")
        zurueck(); neu(); return f"Sprünge nach {l} ms"
    @schritt("Mehrere auswählen, neues Album")
    def _():
        b = finde("Bild 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); braucht("1 ausgewählt"); tipp("Bild 2,"); tipp("Bild 3,"); braucht("3 ausgewählt"); foto("A_auswahl"); tipp("Album", True); tipp("Neues Album"); time.sleep(1); adb("input text Feuerinsel"); foto("album_name"); tipp("Anlegen", True); time.sleep(1.5)
    @schritt("Seiten wischen: Alben und Ordner")
    def _():
        wisch(.8, .5, .1, .5, 350); time.sleep(2); eins = da("Ordner WhatsApp")
        if not eins: foto("wisch_verloren"); wisch(.8, .5, .1, .5, 350); time.sleep(2)   # der Emulator verschluckt selten einen Wisch; zweimal hintereinander wäre ein Fehler der App
        braucht("Feuerinsel"); braucht("Ordner WhatsApp"); braucht("Ordner Kamera"); foto("A_alben"); tipp("Feuerinsel"); time.sleep(1.5); braucht("Bild 3,"); foto("A_album"); zurueck(); return "" if eins else "erst der zweite Wisch kam an"
    @schritt("Ordner öffnen, verschieben")
    def _():
        if not da("Ordner WhatsApp"): tipp("Alben", True); time.sleep(1.5)
        tipp("Ordner WhatsApp"); time.sleep(1.5); foto("A_ordner"); b = finde("Bild 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Verschieben", True); foto("verschieben"); tipp("Urlaub", True); time.sleep(1.5); erlauben(); time.sleep(3); tipp("So lassen", True, 2, muss=False)
        f = adb("ls /sdcard/Pictures/Urlaub"); foto("verschoben"); zurueck()
        if not any(n in f for n in ("lichter", "herbst", "party")): raise RuntimeError("Datei nicht umgezogen: " + f[-200:])
    @schritt("Personen & Dinge")
    def _():
        neu(); tipp("Personen & Dinge", True); ende = time.time() + 240
        while time.time() < ende and da("schaut sich deine Bilder", 1): time.sleep(8)
        time.sleep(3); foto("A_dinge"); n = [a or d for a, d, _, _ in knoten() if a or d]
        if not any("Name?" in x for x in n): raise RuntimeError("keine Person erkannt: " + ", ".join(n)[:400])
        tipp("Name?"); time.sleep(1.5); foto("person"); tipp("Menü", True); tipp("Namen geben"); time.sleep(1); adb("input text Barack"); tipp("Speichern", True); time.sleep(1.5); zurueck(); time.sleep(1.5); braucht("Barack"); b = finde("Name?")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); braucht("Wer ist das?"); time.sleep(.7); foto("person_halten"); adb("input keyevent 4"); time.sleep(.7); tipp("Abbrechen", True); tipp("Personen benennen"); time.sleep(1.5); foto("namensrunde"); adb("input text barack"); time.sleep(.5); tipp("Speichern", True); braucht("Ist das auch Barack?"); time.sleep(1.5); foto("nachfrage")
        if "mInputShown=true" in adb("dumpsys input_method"): raise RuntimeError("Nachfrage liegt hinter der Tastatur")
        tipp("Nein", True); braucht("Person 1 von 1"); time.sleep(.5)
        if "zusammenlegen" in os.environ.get("NUR", ""):   # nur im Schnelltest: danach gibt es bloß noch eine Person
            tipp("Barack", True); braucht("Ist das auch Barack?"); tipp("Ja, zusammenlegen", True); braucht("1 Person benannt"); time.sleep(3); foto("zusammengelegt")
            if da("Name?", 1) or da("Personen benennen", 1) or not da("Barack, 7", 5): raise RuntimeError("nicht zusammengelegt: " + str([k[1] for k in knoten() if "Barack" in k[1]]))
            return "zusammengelegt"
        e = next(k for k in knoten() if k[0] == "barack"); tippen(e[2]); time.sleep(1); adb("input keyevent KEYCODE_MOVE_END"); [adb("input keyevent 67") for _ in range(8)]; adb("input text Joe"); time.sleep(.5); tipp("Speichern", True); braucht("1 Person benannt"); time.sleep(2); braucht("Joe"); wisch(.5, .8, .5, .25); foto("A_dinge2"); return ", ".join(n)[:300]
    @schritt("Personenleiste bleibt stehen")
    def _():
        adb("wm density 860")   # so groß, dass schon zwei Porträts nicht nebeneinander passen
        try:
            time.sleep(4); neu(); time.sleep(3); tipp("Personen & Dinge", True); time.sleep(3); b = finde("Barack")[2] if da("Barack", 3) else finde("Joe")[2]; y = (b[1] + b[3]) // 2; adb(f"input swipe 900 {y} 200 {y} 500"); time.sleep(1.5); foto("leiste_vorher"); k = sorted([x for x in knoten() if re.match(r"(Barack|Joe), ", x[1])], key=lambda x: -x[2][2])[0]; n = k[1].split(",")[0]; x = (k[2][0] + k[2][2]) // 2; v = k[2]
            adb(f"input swipe {x} {y} {x} {y} 800"); braucht("Wer ist das?"); time.sleep(1); adb("input keyevent KEYCODE_MOVE_END"); adb("input text X"); adb("input keyevent 4"); time.sleep(1); tipp("Speichern", True); time.sleep(3); foto("leiste_nachher"); w = finde(n + "X,")[2]
            if v[2] - v[0] == w[2] - w[0] and abs(v[0] - w[0]) > 6: raise RuntimeError(f"gesprungen: {v} → {w}")
            adb(f"input swipe {x} {y} {x} {y} 800"); braucht("Wer ist das?"); time.sleep(1); adb("input keyevent KEYCODE_MOVE_END"); adb("input keyevent 67"); adb("input keyevent 4"); time.sleep(1); tipp("Speichern", True); time.sleep(2); return f"{n}: {v} → {w}"
        finally: adb("wm density reset"); time.sleep(4); neu()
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
    @schritt("Look merken und auf mehrere Fotos anwenden")
    def _():
        neu(); tipp("Bild 4,"); time.sleep(1); mitte(); tipp("Bearbeiten", True); time.sleep(2.5); filterwahl("Schwarzweiß"); tipp("Diesen Look merken"); time.sleep(1); adb("input text Kohle"); tipp("Merken", True); time.sleep(2); braucht("Look Kohle"); foto("look_gemerkt")
        tipp("Abbrechen", True); tipp("Verwerfen", True); time.sleep(1); neu(); wisch(.5, .7, .5, .45, 500); waehle(3); tipp("Mehr", True); foto("auswahl_mehr"); tipp("Look anwenden"); time.sleep(1); foto("look_wahl"); tipp("Kohle", True); braucht("3 Fotos fertig", 90); time.sleep(2); foto("look_fertig")
        s, f = saettigung("/sdcard/DCIM/Camera/*_bearbeitet*.jpg /sdcard/Pictures/Urlaub/*_bearbeitet*.jpg"); n = adb("ls /sdcard/DCIM/Camera /sdcard/Pictures/Urlaub").count("_bearbeitet")
        if s > .02 or n < 3: raise RuntimeError(f"Look nicht angewendet: Farbigkeit {s:.3f}, {n} Kopien")
        return f"{n} Kopien, Farbigkeit {s:.3f}"
    @schritt("Gesichter verpixeln, Text ins Bild")
    def _():
        neu(); tipp("Personen & Dinge", True); time.sleep(2); tipp("Barack"); time.sleep(1.5); tipp("Bild 1,"); time.sleep(1); mitte(); tipp("Bearbeiten", True); time.sleep(2.5); tipp("Zeichnen", True); tipp("Verpixeln", True); foto("verpixeln_leer"); tipp("Alle Gesichter"); braucht("verpixelt.", 30); foto("verpixelt")
        tipp("Text", True); tipp("Neuer Text", True); time.sleep(1); adb("input text Feuerinsel"); tipp("Fertig", True); time.sleep(1); foto("text"); wisch(.5, .38, .5, .55, 500); foto("text_verschoben"); tipp("Zuschneiden", True); tipp("Drehen", True); time.sleep(1); foto("text_gedreht"); tipp("Speichern", True); braucht("Teilen", 20); time.sleep(4); foto("text_gespeichert"); f = adb("ls -t /sdcard/Pictures/Urlaub/*_bearbeitet* /sdcard/DCIM/Camera/*_bearbeitet*").split(); run(f"adb pull '{f[0]}' '{OUT}/verpixelt.jpg'")
        g = run(f"identify -format '%w %h' '{OUT}/verpixelt.jpg'").split()
        if len(g) != 2 or int(g[0]) >= int(g[1]): raise RuntimeError(f"gespeichertes Bild ist nicht gedreht: {g}")
    @schritt("Lichtspur aus einem Video")
    def _():
        run(f"cp {HIER}/testbilder/feuer.mp4 /tmp/spur0.mp4; ffmpeg -y -loglevel error -i /tmp/spur0.mp4 -c copy -metadata creation_time=2026-12-22T20:00:00Z /tmp/spurfilm.mp4; ffmpeg -y -loglevel error -i /tmp/spurfilm.mp4 -frames:v 1 /tmp/spur0.png; adb push /tmp/spurfilm.mp4 /sdcard/DCIM/Camera/spurfilm.mp4"); adb("content call --method scan_volume --uri content://media --arg external_primary", 120); time.sleep(3)
        video1(); foto("video_werkzeuge"); tipp("Lichtspur", True); time.sleep(2); ende = time.time() + 90
        while time.time() < ende and da("entsteht", 1): time.sleep(2)
        foto("lichtspur"); tipp("Auch Schwächeres"); time.sleep(2)
        while time.time() < ende and da("entsteht", 1): time.sleep(2)
        foto("lichtspur2"); tipp("Nur Feuer"); time.sleep(3)
        while time.time() < ende and da("entsteht", 1): time.sleep(2)
        tipp("Speichern", True); braucht("Lichtspur als neues", 20); f = adb("ls /sdcard/Pictures/Piks/*Lichtspur*").split()
        run(f"adb pull '{f[0]}' /tmp/spur1.jpg"); a, b = hell("/tmp/spur0.png"), hell("/tmp/spur1.jpg")
        if b < a * 1.3: raise RuntimeError(f"keine Spur zu sehen: {a:.3f} → {b:.3f}")
        return f"Helligkeit {a:.3f} → {b:.3f}"
    @schritt("Video-Tempo: Zeitlupe und Zeitraffer")
    def _():
        o = []
        for w, soll, n in (("½×", 6, "Zeitlupe"), ("4×", .75, "Zeitraffer")):
            neu(); tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); tipp("Video 1," if not o else "Video 2,"); time.sleep(1.5); mitte(); time.sleep(1); mitte(); tipp("Bearbeiten", True, 20); time.sleep(3)
            tipp("Bewegung", True); tipp(w, True); time.sleep(1); foto("tempo_" + n); tipp("Speichern", True); neues_video(120); time.sleep(1); f = adb(f"ls /sdcard/DCIM/Camera/*{n}*").split(); run(f"adb pull '{f[0]}' /tmp/t.mp4"); p = run("ffprobe -v error -show_entries stream=codec_type,duration,nb_frames -of csv=p=0 /tmp/t.mp4").split()
            l = float(p[0].split(",")[1]); o.append(f"{n}: {p}")
            if "audio" in str(p) or abs(l - soll) > .25 * soll + .1: raise RuntimeError(f"{n}: erwartet {soll} s stumm, ist {p}")
        return " ".join(o)
    @schritt("Collage im goldenen Rahmen")
    def _():
        neu(); waehle(4); tipp("Mehr", True); tipp("Collage im"); time.sleep(3); foto("collage"); tipp("Anordnung 2"); foto("collage2"); tipp("Passepartout", True); tipp("4:5", True); foto("collage_passepartout"); tipp("Goldrahmen", True); tipp("Speichern", True); braucht("Collage gespeichert", 30); time.sleep(1); foto("collage_fertig"); f = adb("ls /sdcard/Pictures/Piks/").split(); g = [x for x in f if x.startswith("Collage")]
        if not g: raise RuntimeError("Datei fehlt: " + str(f))
        run(f"adb pull /sdcard/Pictures/Piks/{g[0]} '{OUT}/collage.jpg'"); run(f"mogrify -resize 900x '{OUT}/collage.jpg'")
    @schritt("Aufräumen: Serie finden, bestes behalten")
    def _():
        neu(); tipp("Alben", True); time.sleep(2); runter("fast gleiche und unscharfe"); tipp("fast gleiche und unscharfe"); ende = time.time() + 120; time.sleep(1)
        while time.time() < ende and da("deine Bilder durch", 1): time.sleep(2)
        time.sleep(1); foto("aufraeumen"); tipp("Fast gleiche Bilder", True); time.sleep(2); foto("aehnlich"); tipp("Überall nur das beste"); time.sleep(1); foto("aehnlich_markiert"); k = next((x for x in knoten() if re.fullmatch(r"\d+ löschen", x[0])), None)
        if not k: raise RuntimeError("nichts markiert")
        tippen(k[2]); time.sleep(1); tipp("In den Papierkorb", True); erlauben(); time.sleep(2); tipp("So lassen", True, 2, muss=False); foto("aehnlich_danach"); f = adb("ls /sdcard/DCIM/Camera").split()
        if "serie1.jpg" not in f or "serie2.jpg" in f or "serie3.jpg" in f: raise RuntimeError(f"falsches Bild behalten ({k[0]}): " + str([x for x in f if "serie" in x]))
        zurueck(); foto("aufraeumen2"); return k[0]
    @schritt("Aufräumen: doppelte Dateien, eine bleibt")
    def _():
        o = "/sdcard/Pictures/Doppelt"; k = "/sdcard/DCIM/Camera"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=90).stdout; geraet(f"mkdir -p {o}; cp {k}/feuer1.jpg '{o}/feuer1 (1).jpg'; cp {k}/lang.mp4 {o}/lang-kopie.mp4"); run(f"convert {HIER}/testbilder/nebel.jpg -resize 50% /tmp/IMG-WA7.jpg; adb push /tmp/IMG-WA7.jpg {o}/"); scan(); time.sleep(5)
        neu(); tipp("Alben", True); time.sleep(2); runter("fast gleiche und unscharfe"); tipp("fast gleiche und unscharfe"); ende = time.time() + 180; time.sleep(1)
        while time.time() < ende and da("deine Bilder durch", 1): time.sleep(2)
        time.sleep(1); foto("doppelt_aufraeumen"); tipp("Doppelte Bilder und Videos", True); time.sleep(2); foto("doppelt"); klein = da("Dasselbe Foto", 2)
        for _ in range(6):
            if klein: break
            wisch(.5, .8, .5, .35, 500); klein = da("Dasselbe Foto", 1)
        foto("doppelt_klein"); [wisch(.5, .35, .5, .85, 300) for _ in range(5)]; time.sleep(1)   # nur die zwei Gruppen gleicher Dateien ganz oben: der Testbestand enthält 90 kleinere Fassungen, die spätere Schritte brauchen
        for i in (0, 1): k2 = [q for q in knoten() if q[0] == "Nur eins"][i]; tippen(k2[2]); time.sleep(.8)
        time.sleep(.5); foto("doppelt_markiert"); x = next((x for x in knoten() if re.fullmatch(r"\d+ löschen", x[0])), None)
        if not x: raise RuntimeError("nichts markiert")
        tippen(x[2]); time.sleep(1); foto("doppelt_frage"); tipp("In den Papierkorb", True); time.sleep(3); erlauben(); time.sleep(3); tipp("So lassen", True, 2, muss=False); foto("doppelt_danach"); a = adb(f"ls {k} {o}")
        gut = {"Original Bild": "\nfeuer1.jpg" in a, "Original Video": "\nlang.mp4" in a, "Kopie Bild weg": "feuer1 (1)" not in a, "Kopie Video weg": "lang-kopie" not in a, "kleine Fassung unberührt": "IMG-WA7.jpg" in a, "große Fassung bleibt": "\nnebel.jpg" in a, "kleine Fassung gezeigt": klein}
        if x[0] != "2 löschen" or not all(gut.values()): raise RuntimeError(f"{x[0]}: {gut}")
        tipp("Überall nur eins"); time.sleep(1.2); y = next((q[0] for q in knoten() if re.fullmatch(r"\d+ löschen", q[0])), "nichts"); foto("doppelt_ueberall")   # nur markieren
        if y == "nichts": raise RuntimeError("„Überall nur eins“ lässt Fotos in anderer Qualität aus")
        return f"{x[0]}, überall: {y}"
    @schritt("Doppelte nur in einem Ordner: gleiche Videos ja, ähnliche nie")
    def _():
        o = "/sdcard/Pictures/Zwillinge"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=90).stdout
        try:
            # zwei Videos, die sich nur in einem kleinen Fleck im letzten Bild unterscheiden, und eine Kopie mit anderem Namen und Datum
            for n, f in (("eins", ""), ("fast", ",drawbox=x=20:y=20:w=8:h=8:color=white:t=fill:enable='gte(n,58)'")): run(f'ffmpeg -y -loglevel error -f lavfi -i "color=0x705030:size=320x240:rate=30:duration=2{f}" -c:v libx264 -pix_fmt yuv420p /tmp/{n}.mp4', 60)
            geraet(f"mkdir -p {o}/tief"); run(f"cp /tmp/eins.mp4 /tmp/kopie.mp4; adb push /tmp/eins.mp4 {o}/eins.mp4; adb push /tmp/fast.mp4 {o}/fast.mp4; adb push /tmp/kopie.mp4 {o}/tief/urlaub-ganz-anders.mp4"); geraet(f"touch -d 2021-03-04T05:06:07 {o}/tief/urlaub-ganz-anders.mp4"); run(f"ffmpeg -y -loglevel error -f lavfi -i mandelbrot=s=1200x900 -frames:v 1 -q:v 2 /tmp/scharf.jpg; ffmpeg -y -loglevel error -i /tmp/scharf.jpg -q:v 28 /tmp/matsch.jpg; adb push /tmp/scharf.jpg {o}/scharf.jpg; adb push /tmp/matsch.jpg {o}/tief/matsch.jpg", 60); geraet(f"touch -d 2022-03-04T05:06:07 {o}/tief/matsch.jpg"); scan(); time.sleep(3)
            neu(); tipp("Alben", True); time.sleep(2); tipp("Album oder Ordner finden"); adb("input text zwillinge"); time.sleep(1.8); braucht("Ordner Zwillinge"); b = finde("Ordner Zwillinge")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); time.sleep(1); runter("Doppelte in diesem Ordner suchen"); tipp("Doppelte in diesem Ordner suchen"); braucht("2-mal", 30); foto("doppelt_ordner")
            if sum("-mal, " in k[0] for k in knoten()) != 1: raise RuntimeError("Mehr als eine Gruppe gefunden")
            braucht("Dasselbe Foto, 1200 × 900")
            tipp("Überall nur eins"); time.sleep(1); tipp("2 löschen", True); time.sleep(1); tipp("In den Papierkorb", True); time.sleep(3); erlauben(); time.sleep(3); a = adb(f"ls {o} {o}/tief"); da2 = [n for n in ("eins.mp4", "urlaub-ganz-anders.mp4") if "\n" + n in a]
            if len(da2) != 1 or "\nfast.mp4" not in a: raise RuntimeError("Falsches gelöscht: " + a)
            if "\nscharf.jpg" not in a or "\nmatsch.jpg" in a: raise RuntimeError("Nicht das bessere Foto behalten: " + a)
            return "eine Kopie weg, das ähnliche Video und das bessere Foto bleiben"
        finally: geraet(f"rm -rf {o}"); scan(); neu()
    @schritt("Zurück aus einem Ordner: die Liste steht, wo sie war")
    def _():
        o = "/sdcard/Pictures/Stelle"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=90).stdout
        try:
            run("mkdir -p /tmp/st; for i in $(seq -w 1 24); do ffmpeg -y -loglevel error -f lavfi -i color=0x8060$i:s=320x240 -frames:v 1 /tmp/st/$i.jpg; done", 90); geraet(f"for i in $(seq -w 1 24); do mkdir -p /sdcard/Pictures/Stelle$i; done")
            run("for i in $(seq -w 1 24); do adb push /tmp/st/$i.jpg /sdcard/Pictures/Stelle$i/$i.jpg; done", 120); scan(); time.sleep(3); neu(); tipp("Alben", True); time.sleep(2); runter("Ordner Stelle14", 14); time.sleep(1.2)
            def wo(): b = finde("Ordner Stelle14"); return b[2][1] if b else None
            vor = wo(); tipp("Ordner Stelle14"); time.sleep(2); foto("stelle_drin"); zurueck(); time.sleep(1.5); nach = wo(); h = f"vorher {vor}, nachher {nach}"
            if nach is None or abs(nach - vor) > 4: raise RuntimeError("Liste gesprungen: " + h)
            # im Ordner ein Bild mit Herz versehen: die Übersicht baut sich dabei neu
            tipp("Ordner Stelle14"); time.sleep(1.5); bild(); time.sleep(1); zurueck(2); time.sleep(1.5); adb("input keyevent HOME"); time.sleep(1); geraet("mkdir -p /sdcard/Pictures/Stelle99; cp /sdcard/Pictures/Stelle01/01.jpg /sdcard/Pictures/Stelle99/a.jpg"); scan(); adb(f"am start -W -n {PKG}/.MainActivity"); time.sleep(4); foto("stelle_nachher"); nach = wo()
            if nach is None or abs(nach - vor) > 4: raise RuntimeError(f"Mit einem neuen Ordner darüber gesprungen: vorher {vor}, nachher {nach}")
            return h + f", nach Wiederkommen {nach}"
        finally: geraet("rm -rf /sdcard/Pictures/Stelle*"); scan(); neu()
    @schritt("Widget auf dem Startbildschirm")
    def _():
        neu(); tipp("Menü", True); tipp("Einstellungen", True); time.sleep(1); runter("Rückblick auf den Startbildschirm"); tipp("Rückblick auf den Startbildschirm"); time.sleep(2.5); foto("widget_frage"); k = next((x for x in knoten() if re.search(r"add (to|auto)", x[0], re.I)), None)
        if not k: zurueck(3); return "Startbildschirm im Emulator bietet kein Anheften an"
        tippen(k[2]); time.sleep(3); adb("input keyevent HOME"); time.sleep(4); foto("widget"); t = finde("vor 2 Jahren", t=5); 
        if not t: return "angeheftet, aber nicht auf der sichtbaren Seite"
        tippen(t[2]); time.sleep(5); foto("widget_geoeffnet"); braucht("Heute vor 2 Jahren"); return "angezeigt und antippbar"
    @schritt("Zauberstab mit schiefem Horizont, Vorher/Nachher")
    def _():
        run(f"convert {HIER}/testbilder/wald.jpg -rotate 4 -gravity center -crop 62%x62%+0+0 +repage /tmp/schief.jpg; exiftool -q -overwrite_original '-DateTimeOriginal=2012:05:05 12:00:00' /tmp/schief.jpg"); adb("mkdir -p /sdcard/Pictures/Schief"); run("adb push /tmp/schief.jpg /sdcard/Pictures/Schief/schief.jpg"); scan()
        neu(); tipp("Alben", True); time.sleep(2); runter("Ordner Schief"); tipp("Ordner Schief"); time.sleep(1.5); tipp("Bild 1,"); time.sleep(1); mitte(); tipp("Bearbeiten", True); time.sleep(3); foto("zauber_vorher")
        tipp("Zauberstab"); k = finde("verbessert", t=12); foto("zauber")
        if not k: raise RuntimeError("keine Rückmeldung vom Zauberstab")
        t = k[0] or k[1]
        if "gerade gerückt" not in t: raise RuntimeError("Horizont nicht erkannt: " + t)
        tipp("Licht", True); time.sleep(1); W, H = groesse(); p = subprocess.Popen(f"adb shell input swipe {int(W*.25)} {int(H*.4)} {int(W*.7)} {int(H*.4)} 3500", shell=True); time.sleep(2); foto("vergleich"); p.wait(); time.sleep(.5)
        tipp("Speichern", True); braucht("Bearbeiten", 20); f = adb("ls /sdcard/Pictures/Schief").split()
        n = [x for x in f if "bearbeitet" in x]
        if not n: raise RuntimeError("nicht gespeichert: " + str(f))
        run(f"adb pull /sdcard/Pictures/Schief/{n[0]} '{OUT}/zauber.jpg'"); run(f"convert /tmp/schief.jpg '{OUT}/zauber.jpg' -resize 600x +append '{OUT}/zauber.jpg'"); return t
    @schritt("Lichtspur als Video mit Schweif")
    def _():
        run(f"ffmpeg -y -loglevel error -i {HIER}/testbilder/feuer.mp4 -c copy -metadata creation_time={vor(40)} /tmp/spur2.mp4; adb push /tmp/spur2.mp4 /sdcard/DCIM/Camera/spur2.mp4"); scan()
        video1(); tipp("Lichtspur", True); time.sleep(2); ende = time.time() + 90
        while time.time() < ende and da("entsteht", 1): time.sleep(2)
        tipp("Als Video", True); foto("spur_video_wahl"); tipp("Langer Schweif"); braucht("Lichtspur als neues Video", 150); foto("spur_video"); f = adb("ls -t /sdcard/Movies/Piks/*Lichtspur*.mp4").split()
        run(f"adb pull '{f[0]}' /tmp/sv.mp4"); p = run("ffprobe -v error -show_entries stream=codec_type,duration -of csv=p=0 /tmp/sv.mp4").split(); run(f"ffmpeg -y -loglevel error -ss 2.4 -i /tmp/sv.mp4 -frames:v 1 '{OUT}/spurvideo.jpg'; ffmpeg -y -loglevel error -ss 2.4 -i /tmp/spur2.mp4 -frames:v 1 /tmp/sq.jpg")
        a, b = hell("/tmp/sq.jpg"), hell(f"{OUT}/spurvideo.jpg"); d = float(p[0].split(",")[1])
        if not 2.3 < d < 3.6 or b < a * 1.1: raise RuntimeError(f"Länge {d}, Helligkeit {a:.3f} → {b:.3f}")
        zurueck(); return f"{p}, Helligkeit bei 2,4 s: {a:.3f} → {b:.3f}"
    @schritt("Film schneiden: zwei Videos, ein Foto, Musik")
    def _():
        run(f"ffmpeg -y -loglevel error -f lavfi -i color=red:size=320x360:rate=30:duration=4 -f lavfi -i color=green:size=320x360:rate=30:duration=4 -f lavfi -i sine=frequency=440:duration=4 -filter_complex hstack -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac /tmp/dreh0.mp4", 120)
        run(f"ffmpeg -y -loglevel error -display_rotation 90 -i /tmp/dreh0.mp4 -c copy -metadata creation_time={vor(10)} /tmp/dreh.mp4; ffmpeg -y -loglevel error -f lavfi -i testsrc2=size=640x360:rate=30:duration=3 -f lavfi -i sine=frequency=880:duration=3 -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time={vor(20)} /tmp/quer.mp4; ffmpeg -y -loglevel error -f lavfi -i sine=frequency=220:duration=40 -c:a aac /tmp/Testlied.m4a", 120)
        adb("mkdir -p /sdcard/Music"); run("adb push /tmp/dreh.mp4 /sdcard/DCIM/Camera/dreh.mp4; adb push /tmp/quer.mp4 /sdcard/DCIM/Camera/quer.mp4; adb push /tmp/Testlied.m4a /sdcard/Music/Testlied.m4a"); scan()
        neu(); tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); b = finde("Video 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); braucht("1 ausgewählt"); tipp("Video 2,"); braucht("2 ausgewählt")
        tipp("Mehr", True); foto("film_menue"); tipp("Film schneiden"); time.sleep(4); foto("film"); braucht("Stück 1 von 2")
        k = finde("Anfang und Ende des Stücks")[2]; y = (k[1]+k[3])//2; adb(f"input swipe {k[2]-14} {y} {(k[0]+k[2])//2} {y} 800"); time.sleep(1.5); t = finde("Stück 1 von 2")[0]; foto("film_gekuerzt")
        if "Länge 3,0" in t: raise RuntimeError("Kürzen wirkt nicht: " + t)
        tipp("Stück hinzufügen", True); time.sleep(1.5); bilder(1); tipp("Hinzufügen", True); time.sleep(1); tipp("Hinter Stück 1", True); time.sleep(2); braucht("von 3"); foto("film_foto"); tipp("Musik", True); tipp("Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2.5); foto("musikwahl"); lied_an("Testlied"); time.sleep(2); braucht("Musik beginnt bei"); foto("film_musik")
        tipp("Format", True); tipp("Hoch 9:16"); time.sleep(1); foto("film_hoch"); tipp("Quer 16:9"); time.sleep(1); tipp("Schnitt", True); tipp("Film-Vorschau"); time.sleep(3); foto("film_vorschau"); tipp("Film-Vorschau"); time.sleep(1)
        tipp("Speichern", True); time.sleep(1); foto("film_groesse"); tipp("Full HD", True); run("adb logcat -c"); tipp("Film speichern", True); time.sleep(1.5); erlauben(); foto("film_rechnet"); gemeldet("Film gespeichert", 300); foto("film_fertig"); f = adb("ls -t /sdcard/Movies/Piks/Film_*.mp4").split(); run(f"adb pull '{f[0]}' /tmp/film.mp4", 120)
        p = run("ffprobe -v error -show_entries stream=codec_type,duration,width,height -of csv=p=0 /tmp/film.mp4").split(); d = float(run("ffprobe -v error -show_entries format=duration -of csv=p=0 /tmp/film.mp4") or 0)
        for i, z in enumerate((.9, 3.2, d - 2)): run(f"ffmpeg -y -loglevel error -ss {z:.2f} -i /tmp/film.mp4 -frames:v 1 -vf scale=640:-1 '{OUT}/film{i+1}.jpg'")
        run("ffmpeg -y -loglevel error -i /tmp/dreh.mp4 -frames:v 1 /tmp/drehq.png"); laut = re.search(r"mean_volume: (-?[\d.]+)", subprocess.run("ffmpeg -i /tmp/film.mp4 -af volumedetect -f null - 2>&1", shell=True, capture_output=True, text=True).stdout)
        def rot(f): return float(run(f"convert '{f}' -gravity north -crop 20%x25%+0+0 +repage -resize 1x1! -format '%[fx:r-g]' info:") or 0) - float(run(f"convert '{f}' -gravity south -crop 20%x25%+0+0 +repage -resize 1x1! -format '%[fx:r-g]' info:") or 0)
        a, b = rot("/tmp/drehq.png"), rot(f"{OUT}/film3.jpg"); h = f"{p}, {d:.1f} s, Ton {laut.group(1) if laut else '?'} dB, Drehung {a:.2f}/{b:.2f}, {t}"
        if not any(x.startswith("video,1920,1080") for x in p) or not any(x.startswith("audio") for x in p): raise RuntimeError("Spuren falsch: " + h)
        if not 6.5 < d < 11.5: raise RuntimeError("Länge falsch: " + h)
        if not laut or float(laut.group(1)) < -45: raise RuntimeError("Film ist stumm: " + h)
        if abs(a) < .3 or abs(b) < .3 or a * b < 0: raise RuntimeError("Hochkant-Video falsch gedreht: " + h)
        return h
    def strecken():
        adb("rm -f /sdcard/DCIM/Camera/str*.mp4"); [farbvideo(f"str{i}", f, 4, -300 - i) for i, f in enumerate(("0xA01818", "0x187818"))]
        lied("/tmp/Strecklied.mp3", 120, .4, 21); run("adb push /tmp/Strecklied.mp3 /sdcard/Music/Strecklied.mp3"); scan(); videos_waehlen(2); tipp("Musik", True); tipp("Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2.5); lied_an("Strecklied"); time.sleep(2); braucht("Musik beginnt bei")
        def an(art=""):
            runter("Film auf die Länge der Musik"); tipp("Film auf die Länge der Musik"); time.sleep(1); foto("strecken")
            if art: tipp(art, True); time.sleep(.5)
            tipp("Anpassen", True); braucht("Der Film ist jetzt 0:21", 8); time.sleep(1.5); tipp("Schnitt", True); time.sleep(1); return finde("Stück 1 von ")[0]
        a = an(); foto("strecken_danach"); tipp("Rückgängig"); time.sleep(1.5); braucht("Stück 1 von 2"); time.sleep(6); tipp("Musik", True); time.sleep(.8); b = an("Wiederholen")
        if "von 2" in b: raise RuntimeError("Wiederholen hat nichts angehängt: " + b)
        tipp("Speichern", True); time.sleep(1); tipp("Full HD", True); run("adb logcat -c"); tipp("Film speichern", True); time.sleep(1.5); erlauben(); gemeldet("Film gespeichert", 400); f = adb("ls -t /sdcard/Movies/Piks/Film_*.mp4").split(); run(f"adb pull '{f[0]}' /tmp/streck.mp4", 120)
        d = float(run("ffprobe -v error -show_entries format=duration -of csv=p=0 /tmp/streck.mp4") or 0)
        if not 20.7 < d < 21.4: raise RuntimeError(f"Länge falsch: {d}")
        return f"{a} / {b} / {d:.2f} s"
    @schritt("Film auf die Länge der Musik: von selbst, Rückgängig, Wiederholen")
    def _():
        try: return strecken()
        finally: adb("rm -f /sdcard/DCIM/Camera/str*.mp4 /sdcard/Music/Strecklied.mp3"); scan()
    @schritt("Film im Takt: Schnitte auf dem Schlag, ein Takt ausgesetzt")
    def _():
        for i, f in enumerate(("0xD02020", "0x20A020", "0xD0D0D0")): farbvideo(f"takt{i}", f, 8, -20 - i)
        lied("/tmp/Taktlied.mp3", 124, .37, 60); run("adb push /tmp/Taktlied.mp3 /sdcard/Music/Taktlied.mp3"); scan(); videos_waehlen(3); tipp("Takt", True); foto("takt_leer"); tipp("Erst Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Taktlied"); braucht("Mit Klick anhören", 90); time.sleep(1); foto("takt")
        runter("Schläge pro Minute"); t = finde("Schläge pro Minute")[0]; m = float(re.search(r"([\d,]+) Schläge", t).group(1).replace(",", "."))
        if min(abs(m - 124), abs(m - 62)) > .05: raise RuntimeError("falsches Tempo: " + t)
        if m < 100: tipp("Einstellen"); runter("Doppeltes Tempo"); tipp("Doppeltes Tempo")
        wisch(.5, .66, .5, .82, 400); time.sleep(1); tipp("Takt aussetzen"); da("2 Takte,", 4) or wisch(.5, .66, .5, .8, 500); braucht("2 Takte,"); foto("takt_ausgesetzt"); tipp("Mit Klick anhören"); time.sleep(4); foto("takt_klick"); tipp("Stopp", muss=False, t=2); runter("Passt der Klick"); tipp("Passt der Klick"); time.sleep(1); wisch(.5, .82, .5, .66, 500); foto("takt_fein"); tipp("Film-Vorschau"); time.sleep(3); foto("takt_vorschau"); tipp("Film-Vorschau"); hart(); film_holen("/tmp/takt.mp4")
        run(f"cp /tmp/takt.mp4 '{OUT}/takt.mp4'"); w, o, z = schnitte("/tmp/takt.mp4"); p = 60 / 124; soll = [8 * p, 12 * p]; d = [min(abs(x - y) for y in o) * 1000 for x in w]; h = f"{t}; Schnitte {[round(x, 3) for x in w]}, erwartet {[round(x, 3) for x in soll]}, Abstand zum Schlag {[round(x, 1) for x in d]} ms, erster Schlag {o[0] * 1000:.0f} ms, Länge {z[-1]:.2f}"
        if len(w) != 2 or max(abs(a - b) for a, b in zip(w, soll)) > .012: raise RuntimeError("Schnitte sitzen falsch: " + h)
        if o[0] > .03: raise RuntimeError("erster Anschlag fehlt: " + h)
        if max(d) > 8: raise RuntimeError("Ton und Bild liegen auseinander: " + h)
        weiter(); tipp("Takt", True); braucht("Mit Klick anhören", 60); run("adb logcat -c"); runter("Zufällig nimmt"); tipp("Zufällig", True); gemeldet("Kurz und lang gemischt"); foto("takt_zufall"); runter("Zufällig mit 1 Schlag"); tipp("Zufällig mit 1 Schlag"); braucht("Zufällig mit 1 Schlag: aus"); run("adb logcat -c"); tipp("Zufällig", True); gemeldet("Kurz und lang gemischt"); foto("takt_laengen"); tipp("Zufällig mit 1 Schlag"); braucht("Zufällig mit 1 Schlag: an"); return h
    @schritt("Film: Text, Titelkarte, Zeitlupe, Entwurf wieder öffnen")
    def _():
        videos_waehlen(2); tipp("Text", True); time.sleep(1); adb("input text Feuerinsel"); time.sleep(.5); foto("text_tastatur"); adb("input keyevent 4"); time.sleep(1); foto("text_blatt"); tipp("Ganzes Stück"); tipp("Übernehmen", True); time.sleep(1); foto("film_text"); tipp("Tempo", True); foto("film_tempo"); tipp("½×", True); time.sleep(1); braucht("½×")
        tipp("Stück 2,"); time.sleep(1); tipp("Text", True); time.sleep(1); adb("input text Ende"); time.sleep(.5); adb("input keyevent 4"); time.sleep(1); tipp("Als eigene Titelkarte davor"); time.sleep(1.5); braucht("Stück 2 von 3"); foto("titelkarte"); time.sleep(2); tipp("Schließen", True); foto("film_behalten"); tipp("Als Entwurf behalten"); time.sleep(1.5); neu(); tipp("Alben", True); time.sleep(2); runter("Angefangene Filme"); tipp("Angefangene Filme"); time.sleep(1.5); foto("entwuerfe"); l = [k for k in knoten() if "3 Stücke" in k[0] + k[1]]; tippen(l[0][2]); time.sleep(4)
        braucht("Stück 1 von 3"); foto("entwurf_offen"); braucht("½×"); film_holen("/tmp/titel.mp4")
        d = float(run("ffprobe -v error -show_entries format=duration -of csv=p=0 /tmp/titel.mp4") or 0)
        for i, t in enumerate((3, 17.5)): run(f"ffmpeg -y -loglevel error -ss {t} -i /tmp/titel.mp4 -frames:v 1 -vf scale=640:-1 '{OUT}/titel{i+1}.jpg'")
        if abs(d - 27.5) > .4: raise RuntimeError(f"Länge {d}, erwartet 27,5 (16 + 3,5 + 8)")
        return f"{d:.2f} s"
    @schritt("Video beruhigen")
    def _():
        run(f"convert {HIER}/testbilder/berge.jpg -resize '1600x1200^' -gravity center -extent 1600x1200 /tmp/berg.png; ffmpeg -y -loglevel error -loop 1 -i /tmp/berg.png -t 3 -r 30 -vf \"crop=960:540:x='300+n*2+14*sin(n*1.9)+9*sin(n*0.83)':y='300+12*sin(n*2.3)+8*cos(n*1.1)'\" -c:v libx264 -g 30 -pix_fmt yuv420p -metadata creation_time={vor(-40)} /tmp/wackel.mp4; adb push /tmp/wackel.mp4 /sdcard/DCIM/Camera/wackel.mp4", 120); scan(); video1(); tipp("Bewegung", True); tipp("Sanft beruhigen"); foto("beruhigen"); tipp("Speichern", True); neues_video(200); f = adb("ls /sdcard/DCIM/Camera/*ruhig*").split(); run(f"adb pull '{f[0]}' '{OUT}/ruhig.mp4'; cp /tmp/wackel.mp4 '{OUT}/wackel.mp4'"); l = re.findall(r"Ruck ([\d.E-]+) -> ([\d.E-]+)", adb("logcat -d -s piks:I"))
        if not l or float(l[-1][1]) > float(l[-1][0]) * .15: raise RuntimeError(f"nicht ruhiger: {l}")
        return f"Ruck {l[-1][0]} → {l[-1][1]}, " + run(f"ffprobe -v error -show_entries stream=duration,width,height -of csv=p=0 '{OUT}/ruhig.mp4'").strip()
    @schritt("Störendes entfernen")
    def _():
        run(f"convert {HIER}/testbilder/see.jpg -resize 1500x -fill '#d02020' -draw 'circle 700,500 760,500' -quality 95 /tmp/fleck.jpg; exiftool -q -overwrite_original '-DateTimeOriginal=2012:06:06 12:00:00' /tmp/fleck.jpg"); adb("mkdir -p /sdcard/Pictures/Fleck"); run("adb push /tmp/fleck.jpg /sdcard/Pictures/Fleck/fleck.jpg"); scan(); neu(); tipp("Alben", True); time.sleep(2); runter("Ordner Fleck"); tipp("Ordner Fleck"); time.sleep(1.5); tipp("Bild 1,"); time.sleep(1); mitte(); tipp("Bearbeiten", True); time.sleep(3); tipp("Zeichnen", True); tipp("Entfernen", True); tipp("Dick", True); time.sleep(4); run("adb exec-out screencap -p > /tmp/punkt.png"); foto("entfernen_vorher"); x, y = roter_punkt("/tmp/punkt.png")
        adb(f"input swipe {int(x-45)} {int(y)} {int(x+45)} {int(y)} 500"); braucht("Entfernt.", 60); foto("entfernen_nachher"); tipp("Rückgängig", True); time.sleep(5); run("adb exec-out screencap -p > /tmp/punkt.png"); roter_punkt("/tmp/punkt.png"); adb(f"input swipe {int(x-45)} {int(y)} {int(x+45)} {int(y)} 500"); time.sleep(1); braucht("Entfernt.", 60); time.sleep(4); tipp("Speichern", True); braucht("Teilen", 25); f = [q for q in adb("ls /sdcard/Pictures/Fleck").split() if "bearbeitet" in q]; run(f"adb pull /sdcard/Pictures/Fleck/{f[0]} '{OUT}/fleck.jpg'")
        q = run(f"convert '{OUT}/fleck.jpg' -crop 110x110+645+445 +repage -resize 1x1! -format '%[fx:r-(g+b)/2]' info:"); m = run(f"identify -format '%w %h' '{OUT}/fleck.jpg'")
        if float(q) > .45 or not m.startswith("1500"): raise RuntimeError(f"Fleck noch da: Rot {q}, {m}")
        return f"Rot {q}, {m}"
    @schritt("Drehen ohne Verlust: Foto mit und ohne Vermerk, Video")
    def _():
        run(f"rm -rf /tmp/dr; mkdir /tmp/dr; convert {HIER}/testbilder/berge.jpg -strip /tmp/dr/ohne.jpg; cp {HIER}/testbilder/see.jpg /tmp/dr/mit.jpg; exiftool -q -n -overwrite_original '-DateTimeOriginal=2012:07:07 12:00:00' -Orientation=6 -Make=Sony -GPSLatitude=48.1 -GPSLatitudeRef=N -GPSLongitude=11.5 -GPSLongitudeRef=E /tmp/dr/mit.jpg; ffmpeg -y -loglevel error -f lavfi -i testsrc2=size=320x180:duration=2 -pix_fmt yuv420p -metadata creation_time=2012-07-07T10:00:00Z /tmp/dr/film.mp4"); adb("mkdir -p /sdcard/Pictures/Dreh"); run("adb push /tmp/dr/. /sdcard/Pictures/Dreh/"); scan()
        def pix(f): return run(f"jpegtran -copy none {f} | md5sum") if f.endswith("jpg") else run(f"ffmpeg -loglevel error -i {f} -c copy -f md5 -")
        neu(); tipp("Alben", True); time.sleep(2); runter("Ordner Dreh"); tipp("Ordner Dreh"); time.sleep(1.5); foto("drehen_vorher"); k = next(x for x in knoten() if re.match(r"(Bild|Video) 1,", x[1])); b = k[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Alle", True); braucht("3 ausgewählt"); tipp("Mehr", True); time.sleep(.5); foto("mehr_blatt")
        if not finde("Drehen ohne Verlust", t=2): wisch(.5, .85, .5, .6, 400)
        tipp("Drehen ohne Verlust"); foto("drehen_blatt"); tipp("Nach rechts"); time.sleep(1.5); erlauben(); braucht("3 gedreht, ohne Verlust", 20); time.sleep(2); foto("drehen_nachher"); run("rm -rf /tmp/dn; adb pull /sdcard/Pictures/Dreh /tmp/dn"); o = {n: run(f"exiftool -s3 -n -Orientation /tmp/dn/{n}.jpg").strip() for n in ("mit", "ohne")}; v = run("ffprobe -v error -show_entries stream_side_data=rotation -of csv=p=0 /tmp/dn/film.mp4").strip(); g = run("exiftool -s3 -n -GPSLatitude /tmp/dn/mit.jpg").strip()
        for n in ("mit.jpg", "ohne.jpg", "film.mp4"):
            if pix(f"/tmp/dr/{n}") != pix(f"/tmp/dn/{n}"): raise RuntimeError("Bilddaten verändert: " + n)
        if o != {"mit": "3", "ohne": "6"} or v not in ("-90", "270") or not g.startswith("48.1"): raise RuntimeError(f"Vermerk falsch: {o}, Video {v}, Ort {g}")
        w = [z for z in adb("content query --uri content://media/external/images/media --projection _display_name:orientation").splitlines() if "=ohne.jpg" in z]
        if not w or "orientation=90" not in w[0]: raise RuntimeError(f"Android kennt die neue Lage nicht: {w}")
        return f"{o}, Video {v}, Bilddaten gleich"
    @schritt("Film: Drop und Tempo-Rampe")
    def _():
        farbvideo("drop0", "0xD02020", 8, -60); run(f"ffmpeg -y -loglevel error -f lavfi -i color=gray:size=640x360:rate=60:duration=8 -vf \"geq=lum='if(lt(X,W*T/8),235,16)':cb=128:cr=128\" -c:v libx264 -crf 12 -g 30 -pix_fmt yuv420p -metadata creation_time={vor(-61)} /tmp/drop1.mp4; adb push /tmp/drop1.mp4 /sdcard/DCIM/Camera/drop1.mp4", 120)
        lied("/tmp/Droplied.mp3", 124, .37, 60, 48); run("adb push /tmp/Droplied.mp3 /sdcard/Music/Droplied.mp3"); scan(); videos_waehlen(2); tipp("Stück 2,"); time.sleep(1); tipp("Takt", True); tipp("Erst Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Droplied"); braucht("Mit Klick anhören", 90); time.sleep(1)
        runter("Auf den Drop legen"); tipp("Auf den Drop legen"); braucht("Drop bei 0:23", 20); foto("drop"); t = finde("Drop bei 0:23")[0]; time.sleep(7); tipp("Drop bei 0:23"); foto("drop_blatt"); zurueck(); wisch(.5, .66, .5, .9, 400); tipp("Takt aussetzen"); braucht("2 Takte,"); tipp("Mit Klick anhören"); time.sleep(3.5); foto("drop_klick"); tipp("Stopp", muss=False, t=2)
        tipp("Schnitt", True); tipp("Tempo", True); time.sleep(.7); foto("rampe_blatt"); tipp("Schnell, langsam, schnell"); time.sleep(.7); braucht("Schnell, langsam"); foto("rampe"); tipp("Film-Vorschau"); time.sleep(3); foto("rampe_vorschau"); tipp("Film-Vorschau"); time.sleep(5); hart(); film_holen("/tmp/drop.mp4"); run(f"cp /tmp/drop.mp4 '{OUT}/drop.mp4'")
        import numpy as np
        w, o, z = schnitte("/tmp/drop.mp4"); p = 60 / 124; b = subprocess.run("ffmpeg -loglevel error -i /tmp/drop.mp4 -map 0:v -vsync passthrough -vf scale=64:36,format=gray -f rawvideo -", shell=True, capture_output=True).stdout; y = np.frombuffer(b, np.uint8).reshape(-1, 36 * 64).mean(1); x = (np.array(z[:len(y)]) - 4 * p) / (8 * p); y = y[x > .01]; x = x[x > .01]   # der Balken wächst gleichmäßig, seine Breite verrät die Videostelle
        n = np.linspace(0, 1, 1001); q = np.clip((abs(n - .5) - .1) / .2, 0, 1); q = 1 - q * q * (3 - 2 * q); v = 1.8 - 1.45 * q; S = np.concatenate([[0], np.cumsum((v[1:] + v[:-1]) / 2000)]) * 8 * p; soll = np.interp(x, n, S); k = np.polyfit(soll, y, 1); ab = (y - np.polyval(k, soll)) / k[0]
        h = f"{t}; Schnitt {[round(q, 3) for q in w]}, erwartet {4*p:.3f}, erster Bassschlag {o[0]:.3f}; Rampe weicht höchstens {abs(ab).max()*1000:.0f} ms von der Sollkurve ab, Länge {z[-1]:.2f}"
        if not w or abs(w[0] - 4 * p) > .012 or abs(o[0] - 4 * p) > .012: raise RuntimeError("Stück beginnt nicht auf dem Drop: " + h)
        if abs(ab).max() > .06: raise RuntimeError("Rampe stimmt nicht: " + h)
        return h
    @schritt("Guter Ton: Stelle finden, Ton tauschen, mehrere auf einmal")
    def _():
        import numpy as np
        R = 44100; zu = np.random.default_rng(5); q = np.zeros(R * 90); a = 0.0
        while a < 88:
            l = .4 + zu.random(); t = np.arange(int(l * R)) / R; f = 110 * 2 ** (zu.integers(30) / 12); k = int(a * R); n = min(len(t), len(q) - k); q[k:k+n] += (.1 + .2 * zu.random()) * ((np.sin(2*np.pi*f*t) + .5 * np.sin(2*np.pi*f*2.01*t)) * np.exp(-t * 4 / l))[:n]; a += .08 + zu.random() * .4
        import wave
        def wav(d, x):
            with wave.open(d, "wb") as w: w.setnchannels(1); w.setsampwidth(2); w.setframerate(R); w.writeframes((np.clip(x, -1, 1) * 32000).astype("<i2").tobytes())
        q *= .4 / abs(q).max(); wav("/tmp/konzert.wav", q); run("ffmpeg -y -loglevel error -i /tmp/konzert.wav -c:a libmp3lame -b:a 256k /tmp/Konzert.mp3; adb push /tmp/Konzert.mp3 /sdcard/Music/Konzert.mp3")
        for i, ab in ((1, 37.42), (2, 61.3)):   # Handyton: dünn, verrauscht, mit Raumklang und übersteuert
            x = q[int(ab * R):int((ab + 20) * R)]; y = x + .4 * np.concatenate([np.zeros(900), x[:-900]]) + .3 * np.concatenate([np.zeros(3100), x[:-3100]]); y = np.tanh(np.diff(y, prepend=0) * 14 + zu.normal(0, .03, len(y))); wav("/tmp/h.wav", y * .5)
            run(f"ffmpeg -y -loglevel error -f lavfi -i testsrc2=size=640x360:rate=30:duration=20 -i /tmp/h.wav -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -b:a 128k -use_editlist 0 -metadata creation_time={vor(-70 - i)} /tmp/handy{i}.mp4; adb push /tmp/handy{i}.mp4 /sdcard/DCIM/Camera/handy{i}.mp4", 90)
        scan(); lang = mono("/tmp/konzert.wav")
        def pruefe(i):
            run(f"rm -f /tmp/gut{i}.mp4; adb pull /sdcard/DCIM/Camera/handy{i}_Ton.mp4 /tmp/gut{i}.mp4", 60); an = lambda f, q: float((run(f"ffprobe -v error -select_streams {q} -show_entries stream=start_time -of csv=p=0 {f}").split() or ["0"])[0].strip(",")); st = lambda f: an(f, "a") - an(f, "v")   # Ton gegen das erste Bild
            alt, _ = lage(mono(f"/tmp/handy{i}.mp4")[48000:48000*15], lang); neu_, gl = lage(mono(f"/tmp/gut{i}.mp4")[48000:48000*15], lang); d = ((neu_ - st(f"/tmp/gut{i}.mp4")) - (alt - st(f"/tmp/handy{i}.mp4"))) * 1000; m = [run(f"ffmpeg -loglevel error -i {f} -map 0:v -c copy -f md5 -") for f in (f"/tmp/handy{i}.mp4", f"/tmp/gut{i}.mp4")]; laut = max(abs(mono(f"/tmp/gut{i}.mp4"))) / 32768; h = f"Video {i}: {d:+.1f} ms gegen den Handyton, Ähnlichkeit mit der Aufnahme {gl:.3f}, Spitze {laut:.2f}, Bild gleich: {m[0] == m[1]}"
            if abs(d) > 5 or gl < .95 or m[0] != m[1] or not m[0]: raise RuntimeError(h)
            return h
        neu(); tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); tipp("Video 2,"); time.sleep(1.5); mitte(); time.sleep(1)
        if not da("Mehr", 2): mitte()
        tipp("Mehr", True); time.sleep(.5); tipp("Guter Ton"); time.sleep(1.5); foto("ton_leer"); tipp("Aufnahme wählen"); time.sleep(1.5); erlauben(); time.sleep(1.5); lied_an("Konzert"); braucht("Gefunden", 120); t = finde("Gefunden")[0]; time.sleep(3); foto("ton_gefunden"); tipp("Handyton", True); time.sleep(2); foto("ton_handy"); tipp("Gute Aufnahme", True); time.sleep(3); tipp("Passt es nicht"); time.sleep(1); wisch(.8, .66, .8, .5, 400); foto("ton_fein"); tipp("Speichern", True); ende = time.time() + 120
        while time.time() < ende and "handy1_Ton.mp4" not in adb("ls /sdcard/DCIM/Camera/").split(): time.sleep(2)
        time.sleep(3); erlauben(); e = pruefe(1); videos_waehlen(2, "Guter Ton"); foto("ton_viele"); lied_an("Konzert"); braucht("Videos haben jetzt", 180); foto("ton_viele_fertig"); return f"{t} {e}; " + pruefe(2)
    def schild():
        """Steht das Schild mit dem Balken im letzten Bild? (nach Farbe – der Text ändert sich zu schnell für uiautomator)"""
        w = run(f"convert '{OUT}/{fotos[-1][1]}' -crop 40x6+300+157 +repage -resize 1x1! -format '%[fx:int(255*u.r)] %[fx:int(255*u.g)] %[fx:int(255*u.b)]' info:").split(); return len(w) == 3 and all(abs(int(a) - b) < 9 for a, b in zip(w, (36, 33, 26)))
    @schritt("Musik von Hand und Fortschrittsbalken")
    def _():
        run("ffmpeg -y -loglevel error -f lavfi -i anoisesrc=color=pink:duration=40:seed=5:amplitude=0.5 -c:a libmp3lame -b:a 192k -metadata title=Freilied /tmp/Freilied.mp3; adb push /tmp/Freilied.mp3 /sdcard/Music/Freilied.mp3"); farbvideo("freivideo", "gold", 8, -300); scan(); hier = "/sdcard/DCIM/Camera"
        def bis_mehr(): neu(); tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); tipp("Video 1,"); time.sleep(1.5); mitte(); time.sleep(1); mitte()
        bis_mehr(); tipp("Mehr", True); time.sleep(1); foto("mehr_video"); tipp("Musik dazu"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Freilied"); braucht("Zu hören: 0:00,0 bis 0:08,0"); time.sleep(9); foto("musik_seite")
        for ziel, w, n in (("Anfang im Lied", "+1 s", 3), ("Anfang im Lied", "+0,1 s", 2), ("Einsatz im Video", "+1 s", 2)):
            tipp(ziel, True)
            for _ in range(n): tipp(w, True)
        braucht("Zu hören: 0:03,2 bis 0:09,2"); braucht("Video bei 0:02,0 ein"); foto("musik_gelegt"); tipp("Rückgängig", True); braucht("Video bei 0:01,0 ein"); tipp("Wiederholen", True); braucht("Video bei 0:02,0 ein")
        tipp("Speichern", True); time.sleep(1.5); erlauben(); time.sleep(12); foto("musik_fertig"); f = [x for x in adb(f"ls {hier}").split() if x.startswith("freivideo_Musik")]
        if not f: raise RuntimeError("kein Video mit Musik gespeichert")
        run(f"adb pull {hier}/{f[0]} /tmp/mitmusik.mp4"); a = mono("/tmp/mitmusik.mp4"); l = mono("/tmp/Freilied.mp3"); import numpy as np
        still = float(np.sqrt((a[:int(1.9 * 48000)] ** 2).mean())); laut = float(np.sqrt((a[int(2.2 * 48000):int(5 * 48000)] ** 2).mean())); wo, gut = lage(a[int(2.2 * 48000):int(5 * 48000)], l); bild_ = lambda p: run(f"ffmpeg -loglevel error -i {p} -map 0:v -c copy -f framemd5 - | awk -F, '!/^#/{{print $6}}' | md5sum")
        if still > 20 or laut < 300: raise RuntimeError(f"Einsatz stimmt nicht: vorher {still:.0f}, nachher {laut:.0f}")
        if abs(wo - 3.4) > .06 or gut < .8: raise RuntimeError(f"falsche Stelle im Lied: {wo:.3f} s statt 3.4, Ähnlichkeit {gut:.2f}")
        if bild_("/tmp/mitmusik.mp4") != bild_("/tmp/freivideo.mp4"): raise RuntimeError("Bildspur wurde verändert")
        # Im Videoschnitt: Musik plus neu berechnetes Bild, währenddessen steht der Balken da
        run("ffmpeg -y -loglevel error -f lavfi -i testsrc2=size=1280x720:rate=30:duration=25 -c:v libx264 -g 30 -pix_fmt yuv420p -metadata creation_time=" + vor(-330) + " /tmp/balken.mp4; adb push /tmp/balken.mp4 /sdcard/DCIM/Camera/balken.mp4"); scan(); bis_mehr(); tipp("Bearbeiten", True); time.sleep(3); foto("schnitt_musik"); tipp("Musik", True); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Freilied"); braucht("Zu hören: 0:00,0"); tipp("Übernehmen", True); time.sleep(1); filterwahl("Schwarzweiß"); tipp("Speichern", True); time.sleep(1.5); foto("balken")
        if not schild(): raise RuntimeError("kein Fortschrittsbalken")
        time.sleep(3); foto("balken2"); ende = time.time() + 200; f = []
        while time.time() < ende and not f: time.sleep(3); f = [x for x in adb(f"ls {hier}").split() if x.startswith("balken_")]
        time.sleep(4); 
        if not f: raise RuntimeError("Video mit Farbe und Musik nicht gespeichert")
        run(f"adb pull {hier}/{f[0]} /tmp/balkenfertig.mp4"); wo, gut = lage(mono("/tmp/balkenfertig.mp4")[48000:4 * 48000], l)
        if abs(wo - 1) > .08 or gut < .8: raise RuntimeError(f"Musik fehlt im neu berechneten Video: {wo:.3f}, {gut:.2f}")
        foto("balken_weg")
        if schild(): raise RuntimeError("Balken bleibt stehen")
        adb(f"rm -f {hier}/balken*.mp4 {hier}/freivideo*.mp4"); scan(); return f"Einsatz genau, Stelle im Lied {wo:.3f}"
    @schritt("Musik von Hand: Ausschnitt, Länge, Wiederholen, Vorschau nach dem Ende")
    def _():
        import numpy as np
        hier = "/sdcard/DCIM/Camera"; adb(f"rm -f {hier}/balken*.mp4 {hier}/freivideo*.mp4"); farbvideo("legvideo", "gold", 8, -400)
        # mit Originalton, der etwas kürzer ist als das Bild: so sehen echte Handyvideos aus
        run(f"ffmpeg -y -loglevel error -i /tmp/legvideo.mp4 -f lavfi -t 7.9 -i sine=frequency=500 -c:v copy -c:a aac -metadata creation_time={vor(-400)} /tmp/legvideo2.mp4; adb shell rm {hier}/legvideo.mp4; adb push /tmp/legvideo2.mp4 {hier}/legvideo2.mp4; ffmpeg -y -loglevel error -f lavfi -i anoisesrc=color=pink:duration=40:seed=5:amplitude=0.5 -c:a libmp3lame -q:a 5 /tmp/Leglied.mp3; adb push /tmp/Leglied.mp3 /sdcard/Music/Leglied.mp3"); scan()
        neu(); tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); tipp("Video 1,"); time.sleep(1.5); mitte(); time.sleep(1); mitte(); tipp("Mehr", True); time.sleep(1); tipp("Musik dazu"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Leglied"); braucht("Zu hören: 0:00,0 bis 0:08,0"); time.sleep(6); foto("leg_seite")
        def stellen(): return [int(x) for x in re.findall(r"Vorschau (\d+)$", run("adb logcat -d -s piks:I", 30), re.M)]
        def warten():
            """bis die Vorschau durchgelaufen ist (der Emulator ist langsam, das Handy nicht)"""
            ende = time.time() + 45
            while time.time() < ende:
                if "Vorschau zu Ende" in run("adb logcat -d -s piks:I", 30): return True
                time.sleep(1)
            return False
        def haengt():
            """wo steht der Hauptfaden?"""
            run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30); t = run(f"adb shell 'debuggerd -b $(pidof {PKG})'", 40); run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30); open(f"{OUT}/stapel.txt", "w").write(t); return "\nHAUPTFADEN " + t[:1500]
        def abspielen(name):
            e0 = warten(); vor0 = run("adb logcat -d -v time -s piks:V", 30)[-1800:]; run("adb logcat -c"); k = finde("Video mit Musik", t=4); tippen(k[2]); time.sleep(1); e = warten() and e0; v = stellen(); v = v[:-1] if len(v) > 12 and v[-1] < 300 else v; foto("leg_" + re.sub(r"\W+", "", name))   # zum Schluss springt das Bild auf Anfang, das darf noch im Protokoll stehen
            st = run("adb logcat -d -s piks:W", 30).count("Bild steht")
            if len(v) < 12 or v != sorted(v) or max(v) < 7000 or not e: raise RuntimeError(f"{name}: Vorschau läuft nicht sauber durch: {v}, Ende {e}, hängen geblieben {st}\nerstes Ende {e0}, getippt auf {k}\nVORHER {vor0}\nNACHHER " + run("adb logcat -d -v time -s piks:V", 30)[-1500:] + haengt())
            return st
        steht = [abspielen(f"Durchlauf {i + 1}") for i in range(4)]; an = run("adb logcat -d -s piks:I", 30); an = re.findall(r"läuft nach (\d+) ms", an)   # nach jedem Ende von vorn
        b = finde("Verlauf: oben das Video")[2]; run("adb logcat -c"); tipp("Video mit Musik"); time.sleep(3); foto("leg_spielt"); adb(f"input tap {b[0] + int((b[2] - b[0]) * .75)} {b[1] + 12}"); warten(); v = stellen()
        if max(v) < 7000: raise RuntimeError(f"Springen beim Abspielen: {v}")
        k = finde("Lied als Wellenform")[2]; y = k[1] + (k[3] - k[1]) // 3; W = k[2] - k[0]; adb(f"input swipe {k[0] + int(W*.6)} {y} {k[0] + int(W*.35)} {y} 900"); time.sleep(1.5); t1 = finde("Zu hören")[0]
        adb(f"input swipe {k[0] + int(W*.78) + 14} {y} {k[0] + int(W*.5)} {y} 900"); time.sleep(1.5); t2 = finde("Zu hören")[0]; foto("leg_kurz")
        z = lambda t: [int(a) * 60 + float(c.replace(",", ".")) for a, c in re.findall(r"(\d+):(\d\d,\d)", t)]; a1, e1, l1 = z(t1)[:3]; a2, e2, l2 = z(t2)[:3]
        if a1 < 1.5 or l1 < 7.8 or abs(a2 - a1) > .05 or not 2 < l2 < 6: raise RuntimeError(f"Schieben oder Griff wirkt nicht: {t1} | {t2}")
        tipp("Blenden", True); foto("leg_blenden"); tipp("Harter Schnitt", True); tipp("Lautstärke", True); foto("leg_klang"); tipp("Nur Musik", True); tipp("Ausschnitt", True); braucht("vor dem Schluss"); tipp("Video mit Musik", muss=False); time.sleep(1); wisch(.5, .8, .5, .45, 400); foto("leg_unten"); tipp("Wiederholen, wenn"); time.sleep(4); wisch(.5, .66, .5, .82, 400); braucht("wiederholt sich"); foto("leg_wieder")
        tipp("Speichern", True); time.sleep(1.5); erlauben(); time.sleep(12); f = [x for x in adb(f"ls {hier}").split() if x.startswith("legvideo2_Musik")]
        if not f: raise RuntimeError("nicht gespeichert")
        run(f"adb pull {hier}/{f[0]} /tmp/leg.mp4"); a = mono("/tmp/leg.mp4"); l = mono("/tmp/Leglied.mp3"); s = lambda x: int(x * 48000); eins = lage(a[s(.3):s(l2 - .3)], l); zwei = lage(a[s(l2 + .3):s(min(2 * l2, 8) - .3)], l); h = f"{t2.splitlines()[0]}; Teil liegt bei {eins[0] - .3:.3f}, Wiederholung bei {zwei[0] - .3:.3f}, Vorschau nach dem Ende viermal sauber, eingegriffen {steht}, Anlauf {an} ms"
        if abs(eins[0] - .3 - a2) > .08 or eins[1] < .8 or abs(zwei[0] - .3 - a2) > .12 or zwei[1] < .8: raise RuntimeError("falscher Teil zu hören: " + h)
        # dieselbe Prüfung im Videoschnitt
        video1(); tipp("Musik", True); time.sleep(2); lied_an("Leglied"); braucht("Zu hören"); tipp("Übernehmen", True); time.sleep(1)
        for i in range(3):
            tipp("Abspielen", True); time.sleep(16)
            if not finde("Abspielen", True, 6): raise RuntimeError("Videoschnitt bleibt nach dem Ende hängen")
        foto("leg_schnitt"); adb(f"rm -f {hier}/legvideo*.mp4"); scan(); return h
    @schritt("Lied wechseln, während Piks noch zuhört")
    def _():
        adb("rm -f /sdcard/DCIM/Camera/balken*.mp4 /sdcard/DCIM/Camera/freivideo*.mp4")   # falls der Schritt davor abgebrochen ist
        lied("/tmp/Wechsellied.mp3", 124, .37, 30); run("ffmpeg -y -loglevel error -stream_loop 20 -i /tmp/Freilied.mp3 -c copy /tmp/Langlied.mp3" if os.path.exists("/tmp/Freilied.mp3") else "ffmpeg -y -loglevel error -f lavfi -i anoisesrc=duration=800 /tmp/Langlied.mp3"); run("adb push /tmp/Wechsellied.mp3 /sdcard/Music/Wechsellied.mp3; adb push /tmp/Langlied.mp3 /sdcard/Music/Langlied.mp3", 120); scan()
        videos_waehlen(2); tipp("Takt", True); tipp("Erst Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Langlied"); time.sleep(1); foto("lied_hoert"); tipp("Musik", True); time.sleep(.5); tipp("Antippen wählt"); time.sleep(1.5); lied_an("Wechsellied"); time.sleep(1); tipp("Takt", True); braucht("Mit Klick anhören", 45); foto("lied_gewechselt"); tipp("Schließen", True); time.sleep(1); tipp("Verwerfen", muss=False, t=3)
        adb("rm -f /sdcard/Music/Langlied.mp3 /sdcard/Music/Wechsellied.mp3"); scan()
    @schritt("Cuts: ein Video in Schnipsel, mit Musik und Beat")
    def _():
        import numpy as np
        run(f"ffmpeg -y -loglevel error -f lavfi -i color=gray:size=640x360:rate=30:duration=12 -vf \"geq=lum='if(lt(X,W*T/12),235,16)':cb=128:cr=128\" -c:v libx264 -crf 12 -g 30 -pix_fmt yuv420p -metadata creation_time={vor(-90)} /tmp/cuts.mp4; adb push /tmp/cuts.mp4 /sdcard/DCIM/Camera/cuts.mp4", 120); lied("/tmp/Cutlied.mp3", 124, .37, 40); run("adb push /tmp/Cutlied.mp3 /sdcard/Music/Cutlied.mp3"); scan(); video1(); foto("kuerzen"); tipp("Cuts", True); time.sleep(3); foto("cuts_leer")
        def zieh(von, nach): b = finde("Zeitleiste mit Cuts")[2]; W, H = groesse(); y = (b[1] + b[3]) // 2; adb(f"input swipe {int(W*von)} {y} {int(W*nach)} {y} 700"); time.sleep(1.2)
        tipp("Automatisch zerlegen"); time.sleep(.7); foto("cuts_wieviele"); tipp("4 Schnipsel", True); braucht("Zusammen", 60); foto("cuts_auto"); tipp("Rückgängig", True); time.sleep(1)
        zieh(.75, .4); tipp("Cut hier", True); zieh(.75, .4); tipp("Cut hier", True); zieh(.4, .55); tipp("Weglassen", True); time.sleep(.5); t = finde("bleibt weg")[0]; foto("cuts"); a, b = [int(x) * 60 + float(y.replace(",", ".")) for x, y in re.findall(r"(\d+):(\d\d,\d)", t)][:2]
        tipp("Abspielen", True); time.sleep(2.5); foto("cuts_spielt"); tipp("Weiter", True); braucht("Stück 1 von 2", 15); time.sleep(1); foto("cuts_film"); tipp("Im Takt", True); time.sleep(1.5); erlauben(); time.sleep(1.5); lied_an("Cutlied"); braucht("Mit Klick anhören", 90); time.sleep(1); foto("cuts_takt"); runter("Wie geschnitten"); hart(); film_holen("/tmp/cutfilm.mp4")
        w, o, z = schnitte("/tmp/cutfilm.mp4"); p = 60 / 124; n1 = max(1, round(a / p)); n1 = next((n for n in (n1 - 1, n1 + 1) if n > 0 and abs(n - a / p) < .65 and w and min(abs(x - n * p) for x in w) < .012), n1); n2 = max(1, round((12 - b) / p)); n2 = next((n for n in (n2 - 1, n2 + 1) if n > 0 and abs(n - (12 - b) / p) < .65 and abs(z[-1] - (n1 + n) * p) < .08), n2); y = np.frombuffer(subprocess.run("ffmpeg -loglevel error -i /tmp/cutfilm.mp4 -map 0:v -vsync passthrough -vf scale=64:36,format=gray -f rawvideo -", shell=True, capture_output=True).stdout, np.uint8).reshape(-1, 36 * 64).mean(1); z = np.array(z[:len(y)]); e = (z > .3) & (z < n1 * p - .1); k = np.polyfit(z[e], y[e], 1); q = (y - k[1]) / k[0]; soll = min(b, 12 - n2 * p); i = int(np.argmin(abs(z - n1 * p)))
        h = f"{t}; Film: Schnitt {[round(x, 3) for x in w]}, erwartet {n1 * p:.3f} ({n1} Schläge), danach beginnt das Video bei {q[i + 2] - .067:.2f} s, erwartet {soll:.2f}, Länge {z[-1]:.2f} statt {(n1 + n2) * p:.2f}"
        if not w or min(abs(x - n1 * p) for x in w) > .012 or abs(q[i + 2] - .067 - soll) > .12 or abs(z[-1] - (n1 + n2) * p) > .08: raise RuntimeError(h)
        return h
    @schritt("Bedienung: Rückgängig, Wiederholen, Umordnen, Ansehen")
    def _():
        for i, (f, d) in enumerate((("0xD02020", 3), ("0x20A020", 4), ("0xD0D0D0", 16))): farbvideo(f"takt9{i}", f, d, -100 - i)
        scan(); videos_waehlen(3); foto("film_pfeile"); braucht("Länge 3,0 s"); tipp("Entfernen", True); braucht("von 2:"); tipp("Rückgängig", True); braucht("von 3:"); tipp("Wiederholen", True); braucht("von 2:"); tipp("Rückgängig", True); braucht("Stück 1 von 3:"); braucht("Länge 3,0 s")
        a = finde("Stück 1,")[2]; b = finde("Stück 3,")[2]; y = (a[1] + a[3]) // 2; x = [(k[0] + k[2]) // 2 for k in (a, b)]
        adb(f"input draganddrop {x[0]} {y} {x[1] + 20} {y} 1500"); time.sleep(1.5); foto("film_umgeordnet"); braucht("Stück 3 von 3:"); braucht("Länge 3,0 s"); tipp("Stück 1,"); braucht("Länge 4,0 s"); tipp("Rückgängig", True); braucht("Länge 3,0 s"); tipp("Schließen", True); time.sleep(1); tipp("Verwerfen", muss=False, t=3)
        video1(); tipp("Bewegung", True); tipp("2×", True); braucht("Zeitraffer, wird"); tipp("Rückgängig", True); braucht("Normales Tempo"); tipp("Wiederholen", True); braucht("Zeitraffer, wird"); foto("video_pfeile"); tipp("Speichern", True); braucht("Ansehen", 150); foto("ansehen"); tipp("Ansehen", True); time.sleep(2); foto("angesehen"); v = [k[1] or k[0] for k in knoten()]
        video1(); tipp("Einzelbild", True); braucht("Einzelbild gespeichert", 30); tipp("Teilen", True); time.sleep(3); foto("gleich_teilen"); t = adb("dumpsys activity activities"); zurueck()
        if "hooser" not in t: raise RuntimeError("Teilen öffnet nichts")
        neu(); bild(); mitte(); tipp("Bearbeiten", True); time.sleep(3); tipp("Filter", True); tipp("Filter Gold"); tipp("Rückgängig", True); time.sleep(1); tipp("Wiederholen", True); time.sleep(1); foto("foto_pfeile"); return ", ".join(x for x in v if x)[:160]
    def weg(*n):
        """Testvideos dieses Abschnitts aufräumen, damit spätere Schritte wieder ihre eigenen vorn haben"""
        adb("rm -f " + " ".join(f"/sdcard/DCIM/Camera/{x}*.mp4" for x in n)); scan()
    @schritt("Effekte: Übergang, Blitz und Zoom-Stoß, genaue Vorschau")
    def _():
        weg("reihe", "abbr", "ton", "haupt", "tv")
        for i, f in enumerate(("0xA01818", "0x187818", "0x909090")): farbvideo(f"wirk{i}", f, 8, -130 - i)
        lied("/tmp/Wirklied.mp3", 124, .37, 40); run("adb push /tmp/Wirklied.mp3 /sdcard/Music/Wirklied.mp3"); scan(); videos_waehlen(3); tipp("Effekte", True); time.sleep(1); foto("effekte"); tipp("Zoom", True); tipp("Übergang ansehen"); braucht("antippen hält an", 120); foto("uebergang"); zurueck(); braucht("Übergang ansehen")
        tipp("Takt", True); tipp("Erst Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Wirklied"); braucht("Mit Klick anhören", 90); time.sleep(1); tipp("Effekte", True); tipp("Zoom-Stoß, aus"); tipp("Aufblitzen, aus"); braucht("Aufblitzen, an"); tipp("Am Schnitt", True); foto("effekte_an")
        tipp("Rückgängig", True); time.sleep(1); foto("effekte_zurueck"); tipp("Wiederholen", True); time.sleep(1); runter("Film weich beginnen"); foto("effekte_unten"); tipp("Film weich beginnen"); film_holen("/tmp/wirk.mp4"); run(f"cp /tmp/wirk.mp4 '{OUT}/wirk{int(time.time()) % 100000}.mp4'")
        b = subprocess.run("ffmpeg -loglevel error -i /tmp/wirk.mp4 -map 0:v -vf scale=1:1 -vsync passthrough -f rawvideo -pix_fmt gray -", shell=True, capture_output=True).stdout
        w, o, z = schnitte("/tmp/wirk.mp4"); p = 60 / 124; k = [min(o, key=lambda y: abs(x - y)) for x in w]; erste = [x for i, x in enumerate(w) if i == 0 or x - w[i-1] > .3]; i0 = min(range(len(z)), key=lambda i: abs(z[i] - erste[0])) if erste else 0; blitz = [b[i] for i in range(i0, min(i0 + 14, len(b)))]
        h = f"Farbsprünge {[round(x, 3) for x in w]}, Abstand zum Schlag {[round(abs(x - min(o, key=lambda y: abs(x - y))) * 1000) for x in erste]} ms, Schläge {[round(x, 3) for x in o]}, Helligkeit nach dem Schnitt {blitz}, Länge {z[-1]:.2f}"
        if len(erste) != 2 or any(min(abs(x - y) for y in o) > .012 for x in erste): raise RuntimeError("Schnitte sitzen nicht auf dem Schlag: " + h)
        if max(blitz) < blitz[-1] + 25: raise RuntimeError("kein Blitz zu sehen: " + h)
        return h
    @schritt("Effekte: Übergang, Blitz und Zoom-Stoß, genaue Vorschau, Lauf 2")
    def _():
        weg("reihe", "abbr", "ton", "haupt", "tv")
        for i, f in enumerate(("0xA01818", "0x187818", "0x909090")): farbvideo(f"wirk{i}", f, 8, -130 - i)
        lied("/tmp/Wirklied.mp3", 124, .37, 40); run("adb push /tmp/Wirklied.mp3 /sdcard/Music/Wirklied.mp3"); scan(); videos_waehlen(3); tipp("Effekte", True); time.sleep(1); foto("effekte"); tipp("Zoom", True); tipp("Übergang ansehen"); braucht("antippen hält an", 120); foto("uebergang"); zurueck(); braucht("Übergang ansehen")
        tipp("Takt", True); tipp("Erst Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Wirklied"); braucht("Mit Klick anhören", 90); time.sleep(1); tipp("Effekte", True); tipp("Zoom-Stoß, aus"); tipp("Aufblitzen, aus"); braucht("Aufblitzen, an"); tipp("Am Schnitt", True); foto("effekte_an")
        tipp("Rückgängig", True); time.sleep(1); foto("effekte_zurueck"); tipp("Wiederholen", True); time.sleep(1); runter("Film weich beginnen"); foto("effekte_unten"); tipp("Film weich beginnen"); film_holen("/tmp/wirk.mp4"); run(f"cp /tmp/wirk.mp4 '{OUT}/wirk{int(time.time()) % 100000}.mp4'")
        b = subprocess.run("ffmpeg -loglevel error -i /tmp/wirk.mp4 -map 0:v -vf scale=1:1 -vsync passthrough -f rawvideo -pix_fmt gray -", shell=True, capture_output=True).stdout
        w, o, z = schnitte("/tmp/wirk.mp4"); p = 60 / 124; k = [min(o, key=lambda y: abs(x - y)) for x in w]; erste = [x for i, x in enumerate(w) if i == 0 or x - w[i-1] > .3]; i0 = min(range(len(z)), key=lambda i: abs(z[i] - erste[0])) if erste else 0; blitz = [b[i] for i in range(i0, min(i0 + 14, len(b)))]
        h = f"Farbsprünge {[round(x, 3) for x in w]}, Abstand zum Schlag {[round(abs(x - min(o, key=lambda y: abs(x - y))) * 1000) for x in erste]} ms, Schläge {[round(x, 3) for x in o]}, Helligkeit nach dem Schnitt {blitz}, Länge {z[-1]:.2f}"
        if len(erste) != 2 or any(min(abs(x - y) for y in o) > .012 for x in erste): raise RuntimeError("Schnitte sitzen nicht auf dem Schlag: " + h)
        if max(blitz) < blitz[-1] + 25: raise RuntimeError("kein Blitz zu sehen: " + h)
        return h
    @schritt("Effekte: Übergang, Blitz und Zoom-Stoß, genaue Vorschau, Lauf 3")
    def _():
        weg("reihe", "abbr", "ton", "haupt", "tv")
        for i, f in enumerate(("0xA01818", "0x187818", "0x909090")): farbvideo(f"wirk{i}", f, 8, -130 - i)
        lied("/tmp/Wirklied.mp3", 124, .37, 40); run("adb push /tmp/Wirklied.mp3 /sdcard/Music/Wirklied.mp3"); scan(); videos_waehlen(3); tipp("Effekte", True); time.sleep(1); foto("effekte"); tipp("Zoom", True); tipp("Übergang ansehen"); braucht("antippen hält an", 120); foto("uebergang"); zurueck(); braucht("Übergang ansehen")
        tipp("Takt", True); tipp("Erst Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Wirklied"); braucht("Mit Klick anhören", 90); time.sleep(1); tipp("Effekte", True); tipp("Zoom-Stoß, aus"); tipp("Aufblitzen, aus"); braucht("Aufblitzen, an"); tipp("Am Schnitt", True); foto("effekte_an")
        tipp("Rückgängig", True); time.sleep(1); foto("effekte_zurueck"); tipp("Wiederholen", True); time.sleep(1); runter("Film weich beginnen"); foto("effekte_unten"); tipp("Film weich beginnen"); film_holen("/tmp/wirk.mp4"); run(f"cp /tmp/wirk.mp4 '{OUT}/wirk{int(time.time()) % 100000}.mp4'")
        b = subprocess.run("ffmpeg -loglevel error -i /tmp/wirk.mp4 -map 0:v -vf scale=1:1 -vsync passthrough -f rawvideo -pix_fmt gray -", shell=True, capture_output=True).stdout
        w, o, z = schnitte("/tmp/wirk.mp4"); p = 60 / 124; k = [min(o, key=lambda y: abs(x - y)) for x in w]; erste = [x for i, x in enumerate(w) if i == 0 or x - w[i-1] > .3]; i0 = min(range(len(z)), key=lambda i: abs(z[i] - erste[0])) if erste else 0; blitz = [b[i] for i in range(i0, min(i0 + 14, len(b)))]
        h = f"Farbsprünge {[round(x, 3) for x in w]}, Abstand zum Schlag {[round(abs(x - min(o, key=lambda y: abs(x - y))) * 1000) for x in erste]} ms, Schläge {[round(x, 3) for x in o]}, Helligkeit nach dem Schnitt {blitz}, Länge {z[-1]:.2f}"
        if len(erste) != 2 or any(min(abs(x - y) for y in o) > .012 for x in erste): raise RuntimeError("Schnitte sitzen nicht auf dem Schlag: " + h)
        if max(blitz) < blitz[-1] + 25: raise RuntimeError("kein Blitz zu sehen: " + h)
        return h
    @schritt("Effekte: Übergang, Blitz und Zoom-Stoß, genaue Vorschau, Lauf 4")
    def _():
        weg("reihe", "abbr", "ton", "haupt", "tv")
        for i, f in enumerate(("0xA01818", "0x187818", "0x909090")): farbvideo(f"wirk{i}", f, 8, -130 - i)
        lied("/tmp/Wirklied.mp3", 124, .37, 40); run("adb push /tmp/Wirklied.mp3 /sdcard/Music/Wirklied.mp3"); scan(); videos_waehlen(3); tipp("Effekte", True); time.sleep(1); foto("effekte"); tipp("Zoom", True); tipp("Übergang ansehen"); braucht("antippen hält an", 120); foto("uebergang"); zurueck(); braucht("Übergang ansehen")
        tipp("Takt", True); tipp("Erst Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Wirklied"); braucht("Mit Klick anhören", 90); time.sleep(1); tipp("Effekte", True); tipp("Zoom-Stoß, aus"); tipp("Aufblitzen, aus"); braucht("Aufblitzen, an"); tipp("Am Schnitt", True); foto("effekte_an")
        tipp("Rückgängig", True); time.sleep(1); foto("effekte_zurueck"); tipp("Wiederholen", True); time.sleep(1); runter("Film weich beginnen"); foto("effekte_unten"); tipp("Film weich beginnen"); film_holen("/tmp/wirk.mp4"); run(f"cp /tmp/wirk.mp4 '{OUT}/wirk{int(time.time()) % 100000}.mp4'")
        b = subprocess.run("ffmpeg -loglevel error -i /tmp/wirk.mp4 -map 0:v -vf scale=1:1 -vsync passthrough -f rawvideo -pix_fmt gray -", shell=True, capture_output=True).stdout
        w, o, z = schnitte("/tmp/wirk.mp4"); p = 60 / 124; k = [min(o, key=lambda y: abs(x - y)) for x in w]; erste = [x for i, x in enumerate(w) if i == 0 or x - w[i-1] > .3]; i0 = min(range(len(z)), key=lambda i: abs(z[i] - erste[0])) if erste else 0; blitz = [b[i] for i in range(i0, min(i0 + 14, len(b)))]
        h = f"Farbsprünge {[round(x, 3) for x in w]}, Abstand zum Schlag {[round(abs(x - min(o, key=lambda y: abs(x - y))) * 1000) for x in erste]} ms, Schläge {[round(x, 3) for x in o]}, Helligkeit nach dem Schnitt {blitz}, Länge {z[-1]:.2f}"
        if len(erste) != 2 or any(min(abs(x - y) for y in o) > .012 for x in erste): raise RuntimeError("Schnitte sitzen nicht auf dem Schlag: " + h)
        if max(blitz) < blitz[-1] + 25: raise RuntimeError("kein Blitz zu sehen: " + h)
        return h
    @schritt("Effekte: Übergang, Blitz und Zoom-Stoß, genaue Vorschau, Lauf 5")
    def _():
        weg("reihe", "abbr", "ton", "haupt", "tv")
        for i, f in enumerate(("0xA01818", "0x187818", "0x909090")): farbvideo(f"wirk{i}", f, 8, -130 - i)
        lied("/tmp/Wirklied.mp3", 124, .37, 40); run("adb push /tmp/Wirklied.mp3 /sdcard/Music/Wirklied.mp3"); scan(); videos_waehlen(3); tipp("Effekte", True); time.sleep(1); foto("effekte"); tipp("Zoom", True); tipp("Übergang ansehen"); braucht("antippen hält an", 120); foto("uebergang"); zurueck(); braucht("Übergang ansehen")
        tipp("Takt", True); tipp("Erst Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Wirklied"); braucht("Mit Klick anhören", 90); time.sleep(1); tipp("Effekte", True); tipp("Zoom-Stoß, aus"); tipp("Aufblitzen, aus"); braucht("Aufblitzen, an"); tipp("Am Schnitt", True); foto("effekte_an")
        tipp("Rückgängig", True); time.sleep(1); foto("effekte_zurueck"); tipp("Wiederholen", True); time.sleep(1); runter("Film weich beginnen"); foto("effekte_unten"); tipp("Film weich beginnen"); film_holen("/tmp/wirk.mp4"); run(f"cp /tmp/wirk.mp4 '{OUT}/wirk{int(time.time()) % 100000}.mp4'")
        b = subprocess.run("ffmpeg -loglevel error -i /tmp/wirk.mp4 -map 0:v -vf scale=1:1 -vsync passthrough -f rawvideo -pix_fmt gray -", shell=True, capture_output=True).stdout
        w, o, z = schnitte("/tmp/wirk.mp4"); p = 60 / 124; k = [min(o, key=lambda y: abs(x - y)) for x in w]; erste = [x for i, x in enumerate(w) if i == 0 or x - w[i-1] > .3]; i0 = min(range(len(z)), key=lambda i: abs(z[i] - erste[0])) if erste else 0; blitz = [b[i] for i in range(i0, min(i0 + 14, len(b)))]
        h = f"Farbsprünge {[round(x, 3) for x in w]}, Abstand zum Schlag {[round(abs(x - min(o, key=lambda y: abs(x - y))) * 1000) for x in erste]} ms, Schläge {[round(x, 3) for x in o]}, Helligkeit nach dem Schnitt {blitz}, Länge {z[-1]:.2f}"
        if len(erste) != 2 or any(min(abs(x - y) for y in o) > .012 for x in erste): raise RuntimeError("Schnitte sitzen nicht auf dem Schlag: " + h)
        if max(blitz) < blitz[-1] + 25: raise RuntimeError("kein Blitz zu sehen: " + h)
        return h
    @schritt("Effekte: Look für den ganzen Film, Stück verdoppeln")
    def _():
        for i, f in enumerate(("0xA01818", "0x187818")): farbvideo(f"filmlook{i}", f, 3, -130 - i)
        scan(); videos_waehlen(2); hart(); runter("Look für den ganzen Film"); foto("look_reihe"); b = finde("Ohne", True)[2]; y = (b[1] + b[3]) // 2; adb(f"input swipe 900 {y} 250 {y} 400"); time.sleep(1)
        if not da("Schwarzweiß", 1): adb(f"input swipe 900 {y} 250 {y} 400"); time.sleep(1)
        tipp("Schwarzweiß", True); time.sleep(1); foto("look_vorschau"); tipp("Schnitt", True); tipp("Verdoppeln", True); braucht("Stück 2 von 3"); foto("verdoppelt"); film_holen("/tmp/filmlook.mp4")
        d = float(run("ffprobe -v error -show_entries format=duration -of csv=p=0 /tmp/filmlook.mp4").strip().rstrip(",")); q = []
        for t in (1.5, 4.5, 7.5): run(f"ffmpeg -y -loglevel error -ss {t} -i /tmp/filmlook.mp4 -frames:v 1 -vf scale=1:1 /tmp/fl.png"); q.append([float(x) for x in run("convert /tmp/fl.png -format '%[fx:255*u.r] %[fx:255*u.g] %[fx:255*u.b]' info:").split()])
        h = f"Länge {d:.1f} s, Farben {[[round(v) for v in x] for x in q]}"
        if any(max(x) - min(x) > 9 for x in q): raise RuntimeError("Film ist nicht schwarzweiß: " + h)
        if not 8 < d < 10: raise RuntimeError("Verdoppeln ändert die Länge nicht: " + h)
        return h
    @schritt("Effekte: Feuer-Look")
    def _():
        for i in (0, 1): run(f"ffmpeg -y -loglevel error -i {HIER}/testbilder/feuer.mp4 -c copy -metadata creation_time={vor(-140 - i)} /tmp/glut{i}.mp4; adb push /tmp/glut{i}.mp4 /sdcard/DCIM/Camera/glut{i}.mp4")
        scan(); videos_waehlen(2); hart(); runter("Feuer-Look"); tipp("Feuer-Look"); time.sleep(.7); runter("Lange Spuren"); tipp("Kurze Spuren"); foto("feuerlook"); wisch(.5, .66, .5, .82, 400); tipp("Film ansehen", True); braucht("antippen hält an", 200); time.sleep(1.5); foto("feuerlook_film"); zurueck(); film_holen("/tmp/glut.mp4")
        run(f"cp /tmp/glut.mp4 '{OUT}/glut.mp4'; ffmpeg -y -loglevel error -ss 1.2 -i /tmp/glut.mp4 -frames:v 1 -vf scale=640:-1 '{OUT}/glut_nach.png'; ffmpeg -y -loglevel error -ss 1.2 -i /tmp/glut0.mp4 -frames:v 1 -vf scale=640:-1 '{OUT}/glut_vor.png'"); r = []
        for f in ("glut_vor", "glut_nach"): r.append([float(x) for x in run(f"convert '{OUT}/{f}.png' -colorspace Gray -format '%[fx:mean] %[fx:maxima]' info:").split()])
        if r[1][1] < .75: raise RuntimeError(f"Flammen leuchten nicht mehr: {r}")
        return f"Helligkeit im Mittel {r[0][0]:.3f} → {r[1][0]:.3f}, hellste Stelle {r[0][1]:.2f} → {r[1][1]:.2f}"
    @schritt("Autoschnitt: Schnitte auf dem Schlag, Drop, andere Version, Vorlage")
    def _():
        for i, f in enumerate(("0xA01818", "0x187818", "0x909090")): farbvideo(f"auto{i}", f, 9, -150 - i)
        lied("/tmp/Autolied.mp3", 124, .37, 60, 48); run("adb push /tmp/Autolied.mp3 /sdcard/Music/Autolied.mp3"); scan(); videos_waehlen(3, "Autoschnitt"); time.sleep(1); erlauben(); time.sleep(2); lied_an("Autolied"); braucht("Beginnt sofort", 30); foto("auto_blatt"); b = finde("Länge des Films")[2]; adb(f"input tap {int(b[0] + (b[2] - b[0]) * .37)} {(b[1] + b[3]) // 2}"); time.sleep(.8); foto("auto_laenge"); tipp("Los", True); braucht("Andere Version", 240); foto("auto"); t = finde("Originalton ist aus"); eins = [k[1] or k[0] for k in knoten() if " s" in (k[1] or k[0])]
        tipp("Andere Version", True); time.sleep(4); braucht("Andere Version", 120); foto("auto_zwei"); time.sleep(12); tipp("Rückgängig", True); time.sleep(1.5); tipp("Effekte", True); time.sleep(1); foto("auto_effekte"); runter("Vorlagen"); tipp("Vorlagen", True); foto("vorlagen_leer"); tipp("Diesen Edit als Vorlage merken"); time.sleep(1); foto("vorlage_name"); tipp("Merken", True); braucht("gemerkt", 10); time.sleep(4)
        film_holen("/tmp/auto.mp4"); run(f"cp /tmp/auto.mp4 '{OUT}/auto.mp4'"); w, o, z = schnitte("/tmp/auto.mp4"); p = 60 / 124; erste = [x for i, x in enumerate(w) if i == 0 or x - w[i-1] > .2]; d = [abs((x - o[0]) / p - round((x - o[0]) / p)) * p * 1000 for x in erste]
        h = f"{(t[0] or t[1]) if t else '?'} Schnitte {[round(x, 2) for x in erste]}, neben dem Schlag {[round(x) for x in d]} ms, Drop im Film bei {o[0]:.3f} s, Länge {z[-1]:.2f}"
        if not erste or min(abs(x - o[0]) for x in erste) > .014: raise RuntimeError("kein Schnitt auf dem Drop: " + h)
        if sum(x < 14 for x in d) < len(d) * .8: raise RuntimeError("Schnitte liegen neben dem Schlag: " + h)
        if not 11 < z[-1] < 19: raise RuntimeError("Länge stimmt nicht: " + h)
        videos_waehlen(2); tipp("Effekte", True); runter("Vorlagen"); tipp("Vorlagen", True); time.sleep(1); foto("vorlagen"); tipp("Mein Edit"); time.sleep(.7); foto("vorlage"); tipp("Ganz anwenden"); braucht("liegt auf dem Film", 10); foto("vorlage_an"); tipp("Rückgängig", True); time.sleep(4); runter("Vorlagen"); tipp("Vorlagen", True); time.sleep(1); tipp("Mein Edit"); tipp("Vorlage löschen"); time.sleep(3); tipp("Vorlagen", True); time.sleep(1)
        if da("Mein Edit", 2): raise RuntimeError("Vorlage noch da")
        zurueck(); return h
    @schritt("Autoschnitt: markierte Momente, Länge, Schnittzahl, Auflösung")
    def _():
        for i, f in enumerate(("0xA01818", "0x187818")): farbvideo(f"mom{i}", f, 12, -170 - i)
        lied("/tmp/Momentlied.mp3", 124, .37, 60, 48); run("adb push /tmp/Momentlied.mp3 /sdcard/Music/Momentlied.mp3"); scan(); videos_waehlen(2, "Autoschnitt"); time.sleep(1); erlauben(); time.sleep(2); lied_an("Momentlied"); braucht("Beginnt sofort", 30); foto("mom_blatt"); tipp("Beste Momente"); time.sleep(3); braucht("Video 1 von 2"); foto("mom_leer")
        def tippt(was, x, y=.5): b = finde(was)[2]; adb(f"input tap {int(b[0] + (b[2] - b[0]) * x)} {int(b[1] + (b[3] - b[1]) * y)}"); time.sleep(1)
        tipp("Piks schlägt Stellen vor"); time.sleep(14); foto("mom_vorschlag")
        tippt("Zeitleiste mit Momenten", .7); tipp("Moment markieren", True); time.sleep(.7); t1 = finde("Moment 1 von 1 bei")[0]; tipp("Zeitlupe", True); time.sleep(5); tipp("Auf den Drop"); time.sleep(.7); braucht("liegt auf dem Drop"); foto("mom_zeitlupe")
        tippt("Zeitleiste mit Momenten", .2); tipp("Video, antippen"); time.sleep(2.5); tipp("Moment markieren", True); time.sleep(1); tipp("Video, antippen"); time.sleep(.7); foto("mom_zwei"); t2 = finde("Moment 1 von 2 bei")[0]; tipp("Rückgängig", True); time.sleep(.7); braucht("1 Moment markiert"); tipp("Wiederholen", True); braucht("2 Momente markiert")
        tipp("Nächstes Video", True); time.sleep(2); braucht("Video 2 von 2"); tippt("Zeitleiste mit Momenten", .5); tipp("Moment markieren", True); tipp("+1 s", True); tipp("Kurz abbremsen", True); time.sleep(4); tipp("Am Ende", True); time.sleep(.7); braucht("beendet den Film"); foto("mom_video2"); t3 = finde("Moment 1 von 1 bei")[0]; tipp("Fertig", True); time.sleep(1.5); braucht("3 Momente markiert")
        tippt("Länge des Films", .37); tipp("Endet auf dem Schlag", True); foto("mom_blatt2"); tipp("Feiner einstellen", True); time.sleep(.8); tippt("Zahl der Schnitte", .2); tipp("Wenig Zeitlupe", True); foto("mom_regler"); w = [k[0] for k in knoten() if k[0].startswith(("Länge:", "Schnitte:"))]; run("adb logcat -c"); tipp("Los", True); braucht("Alle 3 Momente sind drin", 240); foto("mom_fertig"); l = run("adb logcat -d -s piks:I", 30)
        z = lambda t: (lambda q: int(q[0]) * 60 + float(q[1].replace(",", ".")))(re.search(r"bei (\d+):(\d\d,\d)", t).groups()); st = [(int(a), int(b), float(c), int(d), e == "true") for a, b, c, d, e in re.findall(r"Moment in Stück \d+: (\d+) bis (\d+), Tempo ([\d.]+), Rampe (\d), Drop (\w+)", l)]; n = int(re.search(r"Autoschnitt (\d+) Stücke", l).group(1)); h = f"{w}; {t1}; {t2}; {t3}; {st}, {n} Stücke"
        if not any(a <= z(t1) * 1000 <= b and c == .5 and e for a, b, c, d, e in st): raise RuntimeError("Moment mit Zeitlupe liegt nicht auf dem Drop: " + h)
        if not any(a <= z(t2) * 1000 <= b for a, b, *_ in st) or not any(a <= z(t3) * 1000 <= b and d == 1 for a, b, c, d, e in st): raise RuntimeError("Momente fehlen: " + h)
        if not re.search(rf"Moment in Stück {n}: ", l): raise RuntimeError("der letzte Moment beendet den Film nicht: " + h)
        soll = int(re.search(r"etwa (\d+)", next(x for x in w if x.startswith("Schnitte") and "etwa" in x)).group(1))
        if abs(n - 1 - soll) > 2: raise RuntimeError("Schnittzahl weit daneben: " + h)
        tipp("Format", True); tipp("Hoch 4:5", True); time.sleep(.7); foto("mom_format"); tipp("Speichern", True); time.sleep(1); tipp("HD", True); foto("mom_speichern"); zurueck(); film_holen("/tmp/mom.mp4"); p = run("ffprobe -v error -select_streams v -show_entries stream=width,height,codec_name:format=duration -of csv=p=0 /tmp/mom.mp4").split(); wf, o, zz = schnitte("/tmp/mom.mp4")
        if min(abs(x - o[0]) for x in wf) > .014: raise RuntimeError(f"Drop sitzt nicht: {wf[:9]}, {o[0]}")
        if "1080,1350" not in p[0]: raise RuntimeError(f"falsche Größe {p}")
        return h + f", Datei {p}"
    def farbe(f, z, x, y):
        """mittlere Farbe an einer Stelle (Anteile) des Films zur Zeit z"""
        run(f"ffmpeg -y -loglevel error -ss {z} -i '{f}' -frames:v 1 /tmp/farbe.png"); w, h = map(int, run("identify -format '%w %h' /tmp/farbe.png").split()); return tuple(int(v) for v in run(f"convert /tmp/farbe.png -crop 8x8+{int(w*x)-4}+{int(h*y)-4} +repage -resize 1x1! -format '%[fx:int(255*u.r)] %[fx:int(255*u.g)] %[fx:int(255*u.b)]' info:").split())
    def nah(a, b, d=26): return all(abs(x - y) <= d for x, y in zip(a, b))
    def neue(muster, zahl, warte=300):
        ende = time.time() + warte; f = []
        while len(f) < zahl and time.time() < ende: time.sleep(3); f = sorted(x for x in adb("ls /sdcard/Movies/Piks/").split() if re.match(muster, x))
        if len(f) < zahl: raise RuntimeError(f"nicht gespeichert: {f}")
        time.sleep(2); return f
    @schritt("Videocollage: vier Felder, Ansehen, Speichern, Felder einzeln")
    def _():
        rgb = ((160, 24, 24), (24, 120, 24), (150, 150, 150), (170, 140, 20)); adb("rm -f /sdcard/Movies/Piks/Collage_*"); scan()
        for i, f in enumerate(rgb): farbvideo(f"feld{i}", "0x%02X%02X%02X" % f, 6 + i, -190 - i)
        lied("/tmp/Feldlied.mp3", 124, .37, 40, 16); run("adb push /tmp/Feldlied.mp3 /sdcard/Music/Feldlied.mp3"); scan(); videos_waehlen(4, "Videocollage"); foto("feld_seite"); braucht("4 Felder"); tipp("Rand", True); tipp("Gold", True); tipp("Runde Ecken"); foto("feld_rand"); tipp("Schwarz", True); tipp("Runde Ecken"); tipp("Film weich beginnen")
        tipp("Felder", True); time.sleep(1.5); foto("feld_eins"); tipp("Ansehen", True); braucht("antippen hält an", 240); time.sleep(1); foto("feld_ansehen"); zurueck(); tipp("Speichern", True); time.sleep(1); foto("feld_speichern"); tipp("HD", True); tipp("Film speichern", True); erlauben(); f = neue(r"Collage_\d+_\d+\.mp4", 1); run(f"adb pull '/sdcard/Movies/Piks/{f[0]}' /tmp/feld.mp4", 120)
        p = run("ffprobe -v error -show_entries stream=codec_type,width,height -show_entries format=duration -of csv=p=0 /tmp/feld.mp4").split(); q = [farbe("/tmp/feld.mp4", 2, x, y) for x, y in ((.25, .25), (.75, .25), (.25, .75), (.75, .75))]; h = f"{p}, Farben {q}"
        if "video,1280,720" not in p[0] or not all(nah(a, b) for a, b in zip(q, rgb)): raise RuntimeError("Felder stimmen nicht: " + h)
        if max(farbe("/tmp/feld.mp4", 2, .5, .25)) > 90: raise RuntimeError("kein Rand zwischen den Feldern: " + h)
        tipp("Musik", True); tipp("Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(1.5); lied_an("Feldlied"); time.sleep(6); foto("feld_musik"); tipp("Automatisch füllen", True); time.sleep(1); foto("feld_fuellen"); tipp("Jedes Feld ein Video", True); tipp("Füllen", True); braucht("Andere Version", 240); foto("feld_gefuellt"); l = finde("Stücke in 4 Feldern")[0]; time.sleep(12)
        tipp("Rückgängig", True); time.sleep(1); tipp("Wiederholen", True); time.sleep(1); tipp("Automatisch füllen", True); time.sleep(1); tipp("Alles mischen", True); tipp("Füllen", True); time.sleep(3); braucht("Andere Version", 200); time.sleep(12); tipp("Speichern", True); time.sleep(1); tipp("Film speichern", True); f2 = [x for x in neue(r"Collage_\d+_\d+\.mp4", 2, 900) if x not in f]; run(f"adb pull '/sdcard/Movies/Piks/{f2[0]}' /tmp/feld2.mp4; cp /tmp/feld2.mp4 '{OUT}/feld2.mp4'", 120)
        treffer = []
        _, o, z = schnitte("/tmp/feld2.mp4")
        for i, (x, y) in enumerate(((0, 0), (1, 0), (0, 1), (1, 1))):
            b = subprocess.run(f"ffmpeg -loglevel error -i /tmp/feld2.mp4 -map 0:v -vf crop=iw/4:ih/4:iw*{.125 + x * .5}:ih*{.125 + y * .5},scale=1:1 -vsync passthrough -f rawvideo -pix_fmt rgb24 -", shell=True, capture_output=True).stdout; c = [tuple(b[k:k+3]) for k in range(0, len(b), 3)]; w = [z[k] for k in range(1, min(len(c), len(z))) if sum(abs(a - d) for a, d in zip(c[k], c[k-1])) > 60]; treffer.append([v for k, v in enumerate(w) if k == 0 or v - w[k-1] > .2])
        p = 60 / 124; d = [abs((x - o[0]) / p - round((x - o[0]) / p)) * p * 1000 for t in treffer for x in t]; h += f"; {l}; Schnitte je Feld {[len(t) for t in treffer]}, neben dem Schlag höchstens {max(d):.0f} ms, Länge {z[-1]:.1f}"
        if min(len(t) for t in treffer) < 1 or sum(x < 20 for x in d) < .85 * len(d): raise RuntimeError("Schnitte liegen neben dem Schlag: " + h)
        tipp("Speichern", True); time.sleep(1); tipp("Jedes Feld als eigenes Video"); e = neue(r"Collage_.*_Feld\d\.mp4", 4, 1500); t = []
        for x in e: run(f"adb pull '/sdcard/Movies/Piks/{x}' /tmp/feldx.mp4", 120); t.append(run("ffprobe -v error -show_entries stream=codec_type,width,height -of csv=p=0 /tmp/feldx.mp4").split())
        if not all("video,1920,1080" in x[0] and any("audio" in y for y in x) for x in t): raise RuntimeError(f"einzelne Videos falsch: {t}")
        tipp("Schließen", True); time.sleep(1); foto("feld_behalten"); tipp("Als Entwurf behalten"); time.sleep(1.5); return h + f"; einzeln {len(e)} Videos"
    @schritt("Videocollage: kleines Fenster im fertigen Film")
    def _():
        rgb = ((160, 24, 24), (24, 120, 24)); adb("rm -f /sdcard/Movies/Piks/Collage_*")
        for i, f in enumerate(rgb): farbvideo(f"pip{i}", "0x%02X%02X%02X" % f, 5, -210 - i)
        scan(); videos_waehlen(2); tipp("Stück 2,"); tipp("Entfernen", True); time.sleep(.7); tipp("Format", True); tipp("Kleines Fenster oder"); time.sleep(1.5); foto("fenster_leer"); braucht("Fenster,"); tipp("Felder", True); tipp("Kleines Fenster", True); tipp("Video oder Bild wählen"); time.sleep(1.5); tipp("Video 1,"); time.sleep(2); foto("fenster_da")
        k = finde("Videocollage, ein Feld")[2]; W = k[2] - k[0]; H = k[3] - k[1]; m = ((k[0] + k[2]) // 2, (k[1] + k[3]) // 2); bh = min(H - 32, (W - 64) * 9 / 16); bw = bh * 16 / 9; adb(f"input swipe {int(m[0] + bw * .28)} {int(m[1] + bh * .26)} {int(m[0] - bw * .28)} {int(m[1] - bh * .26)} 900"); time.sleep(1); tipp("Rand", True); tipp("Gold", True); tipp("Runde Ecken"); tipp("Film weich beginnen"); foto("fenster_geschoben")
        tipp("Felder", True); runter("Fenster erscheint"); b = finde("Fenster erscheint")[2]; adb(f"input tap {int(b[0] + (b[2] - b[0]) * .4)} {(b[1] + b[3]) // 2}"); time.sleep(1); foto("fenster_zeit"); t = finde("Erscheint bei")[0]; tipp("Speichern", True); time.sleep(1); tipp("HD", True); tipp("Film speichern", True); erlauben(); f = neue(r"Collage_\d+_\d+\.mp4", 1); run(f"adb pull '/sdcard/Movies/Piks/{f[0]}' /tmp/pip.mp4; cp /tmp/pip.mp4 '{OUT}/pip.mp4'", 120)
        v = farbe("/tmp/pip.mp4", .8, .22, .24); n = farbe("/tmp/pip.mp4", 4, .22, .24); g = farbe("/tmp/pip.mp4", 4, .7, .7); h = f"{t}; Stelle des Fensters vorher {v}, nachher {n}, großes Bild {g}"
        if not nah(v, g) or nah(n, g): raise RuntimeError("Fenster falsch: " + h)
        tipp("Schließen", True); time.sleep(1); tipp("Verwerfen", True); time.sleep(1); return h
    @schritt("Ränder: andere Aufnahmen neben einem Hochkant-Video")
    def _():
        rgb = ((160, 24, 24), (24, 120, 24), (170, 140, 20))
        for i, (f, g) in enumerate(zip(rgb, ("360x640", "640x360", "360x640"))): run(f"ffmpeg -y -loglevel error -f lavfi -i color=0x{f[0]:02X}{f[1]:02X}{f[2]:02X}:size={g}:rate=30:duration=4 -c:v libx264 -g 30 -pix_fmt yuv420p -metadata creation_time={vor(-230 - i)} /tmp/balk{i}.mp4; adb push /tmp/balk{i}.mp4 /sdcard/DCIM/Camera/balk{i}.mp4", 60)
        scan(); videos_waehlen(3); tipp("Format", True); tipp("Quer 16:9", True); time.sleep(.7); foto("rand_weich"); tipp("Andere Aufnahmen", True); time.sleep(1.5); foto("rand_andere"); hart(); film_holen("/tmp/rand.mp4"); run(f"cp /tmp/rand.mp4 '{OUT}/rand.mp4'")
        q = {z: [farbe("/tmp/rand.mp4", z, x, .5) for x in (.15, .5, .85)] for z in (2, 6, 10)}; h = str(q)
        # Stück 1 rot hochkant, Stück 2 grün im Breitbild ohne Ränder, Stück 3 gelb hochkant
        if not nah(q[2][1], rgb[0], 30) or not nah(q[10][1], rgb[2], 30) or not all(nah(x, rgb[1], 30) for x in q[6]): raise RuntimeError("Hauptbild falsch: " + h)
        for z, eigen in ((2, rgb[0]), (10, rgb[2])):
            for x in (q[z][0], q[z][2]):
                if nah(x, eigen, 30) or not any(nah(x, a, 30) for a in rgb): raise RuntimeError("Ränder falsch: " + h)
        return h
    @schritt("Lied aus der Bandcamp-Sammlung, Originalton im Autoschnitt")
    def _():
        run(f"ffmpeg -y -loglevel error -f lavfi -i color=0xA01818:size=640x360:rate=30:duration=9 -f lavfi -i sine=frequency=3000:duration=9 -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time={vor(-250)} /tmp/ton0.mp4; adb push /tmp/ton0.mp4 /sdcard/DCIM/Camera/ton0.mp4"); farbvideo("ton1", "0x187818", 9, -251); lied("/tmp/Tonlied.mp3", 124, .37, 40, 16); adb("rm -f /sdcard/Music/*"); run("adb push /tmp/Tonlied.mp3 /sdcard/Music/Tonlied.mp3"); scan()
        adb(f"am force-stop {PKG}"); adb(f"am start -W -n {PKG}/.MainActivity --ez mukke_probe true"); time.sleep(3); tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Videos", True); time.sleep(1.5); b = finde("Video 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Video 2,"); tipp("Mehr", True); tipp("Autoschnitt"); time.sleep(4); erlauben(); time.sleep(1)
        braucht("Tonlied"); foto("handy_musik"); tipp("Bandcamp-Sammlung", True); time.sleep(1.5); braucht("Lange Platte"); braucht("Isar"); foto("bandcamp"); tipp("Isar", True); time.sleep(.8); braucht("Drachenstab"); zurueck(); braucht("Lange Platte"); tipp("Alle Lieder", True); time.sleep(1); wisch(.5, .8, .5, .3); time.sleep(.5); foto("bandcamp_alle"); zurueck(2); braucht("Tonlied")
        tipp("Alles durchsuchen"); adb("input text glut"); time.sleep(1.2); foto("bandcamp_suche"); tipp("Feuerkreis", True); braucht("Beginnt sofort", 60); tipp("Originalton wieder an", True); time.sleep(.6); braucht("Originalton: 100 %"); foto("ton_blatt"); tipp("Los", True); braucht("Andere Version", 240); foto("ton_fertig"); tipp("Musik", True); time.sleep(8); braucht("Glutnest - Feuerkreis"); foto("ton_musik"); runter("Einzelne Videos"); foto("ton_mixer"); tipp("Einzelne Videos", True); time.sleep(1); foto("ton_einzeln"); zurueck(); time.sleep(.8); film_holen("/tmp/ton.mp4")
        import numpy as np
        a = mono("/tmp/ton.mp4"); s = np.abs(np.fft.rfft(a)); f = np.fft.rfftfreq(len(a), 1 / 48000); hoch = s[(f > 2950) & (f < 3050)].max(); drum = np.median(s[(f > 2500) & (f < 3500)]); h = f"3000 Hz aus dem Video ragt {hoch / max(drum, 1e-9):.0f}-fach heraus"
        if hoch < 30 * drum: raise RuntimeError("Originalton fehlt: " + h)
        neu(); tipp("Alben", True); time.sleep(1.5); runter("Angefangene Filme"); tipp("Angefangene Filme"); time.sleep(1.5); foto("ton_entwurf"); k = next(k for k in knoten() if k[0].startswith("Film vom")); tippen(k[2]); time.sleep(3); tipp("Musik", True); time.sleep(1.5); foto("ton_wieder"); braucht("Glutnest - Feuerkreis"); return h
    @schritt("Musikauswahl: Quellen, Ordner, Suche, Reihenfolge")
    def _():
        O = "/sdcard/Music/Sammlung"
        try:
            run("ffmpeg -y -loglevel error -f lavfi -i sine=frequency=300:duration=6 -c:a libmp3lame /tmp/mini.mp3; adb push /tmp/mini.mp3 /sdcard/Music/Einzeln.mp3")
            for o, n in (("Techno/Live", 9), ("Techno/Vinyl", 22), ("Handpan", 4)): run(f"rm -rf /tmp/ml; mkdir -p '/tmp/ml'; for i in $(seq -w 1 {n}); do cp /tmp/mini.mp3 /tmp/ml/{o.split('/')[-1]}$i.mp3; done; adb shell mkdir -p '{O}/{o}'; adb push /tmp/ml/. '{O}/{o}/'", 90)
            scan(); farbvideo("wahl", "0x305030", 6, 0); scan(); videos_waehlen(1); tipp("Musik", True); tipp("Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2); foto("wahl_quellen"); braucht("Alle Lieder auf dem Handy"); runter("Sammlung"); tipp("Sammlung", True); time.sleep(.8); braucht("Handpan"); tipp("Aufklappen: Techno"); time.sleep(.8); braucht("Vinyl"); foto("wahl_klapp"); tipp("Zuklappen: Techno"); time.sleep(.8); braucht("Aufklappen: Techno"); tipp("Techno", True); time.sleep(1); foto("wahl_ordner"); braucht("Alles aus „Techno“"); braucht("31"); tipp("Vinyl", True); time.sleep(1); braucht("22 Lieder"); foto("wahl_lieder"); wisch(.5, .8, .5, .3); time.sleep(.6)
            zurueck(); braucht("Alles aus „Techno“"); zurueck(); braucht("Handpan"); zurueck(); braucht("Alle Lieder auf dem Handy"); tipp("Alles durchsuchen"); adb("input text handp"); time.sleep(1.2); foto("wahl_suche"); braucht("Handpan3"); braucht("4 Lieder"); tipp("Nach Name", True); time.sleep(.7); braucht("Neueste zuerst"); tipp("Neueste zuerst", True); time.sleep(.5); tipp("Kürzeste zuerst", True); time.sleep(.5); braucht("Nach Name"); tipp("Handpan2"); time.sleep(2); braucht("Musik beginnt bei")
            tipp("Antippen wählt"); time.sleep(1.5); braucht("Zuletzt benutzt"); foto("wahl_zuletzt"); tipp("Zuletzt benutzt"); time.sleep(1); braucht("Handpan2"); zurueck(2); time.sleep(1); braucht("Musik beginnt bei"); return "Quellen, Ordner, Unterordner, Suche, Reihenfolge, zuletzt benutzt"
        finally: adb(f"'rm -rf {O} /sdcard/Music/Einzeln.mp3'"); scan(); neu()
    @schritt("Nicht in der Galerie: auch nicht unter Personen und Dingen")
    def _():
        neu(); tipp("Personen & Dinge", True); time.sleep(3)
        if not da("Barack", 60): return "Personen sind hier noch nicht benannt"
        def stand(): neu(); tipp("Personen & Dinge", True); time.sleep(3.5); return [k[1] for k in knoten() if re.search(r", \d+$", k[1]) or "Unbekannt" in k[1]]
        vor = stand(); foto("person_vorher"); neu(); tipp("Alben", True); time.sleep(2)
        for o in ("Ordner Kamera", "Ordner Urlaub"): runter(o); b = finde(o)[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); time.sleep(1); tipp("Nicht in der Galerie zeigen"); time.sleep(2)
        nach = stand(); foto("person_nachher")
        try:
            if any("Barack" in x for x in nach) or nach == vor: raise RuntimeError(f"Person ist noch da: {nach[:12]}")
        finally: neu(); tipp("Menü", True); time.sleep(.6); tipp("Was hier erscheint"); time.sleep(1.5); runter("Nicht in der Galerie"); tipp("Nicht in der Galerie", True); time.sleep(1); tipp("Kamera", True); time.sleep(1); tipp("Urlaub", True); time.sleep(1.5); zurueck()
        zurueckda = stand()
        if not any("Barack" in x for x in zurueckda): raise RuntimeError(f"Person kommt nicht wieder: {zurueckda[:12]}")
        return f"{len(vor)} Einträge vorher, {len(nach)} nachher"
    @schritt("Alben-Seite: Suche, Reihenfolge, Ordner mit Musik für sich")
    def _():
        O = "/sdcard/Music/Platten"
        try:
            run(f"ffmpeg -y -loglevel error -f lavfi -i sine=frequency=300:duration=4 -c:a libmp3lame /tmp/mini.mp3; rm -rf /tmp/pl; for i in 1 2 3; do mkdir -p /tmp/pl/Platte$i; for k in 1 2 3; do cp /tmp/mini.mp3 /tmp/pl/Platte$i/t$i$k.mp3; done; convert -size 200x200 xc:#603020 /tmp/pl/Platte$i/cover.jpg; done; adb push /tmp/pl {O}", 90); scan(); neu(); tipp("Alben", True); time.sleep(2.5); foto("ordner_seite"); runter("Ordner mit Musik"); foto("ordner_musik_zu"); oben = [k[1] for k in knoten() if k[1].startswith("Ordner ")]
            if any("Platte" in x or "Music" in x for x in oben): raise RuntimeError(f"Musikordner stehen noch zwischen den anderen: {oben}")
            tipp("zeigen"); time.sleep(1.5); foto("ordner_musik_auf"); braucht("Ordner Music"); tipp("Zuklappen", True); time.sleep(1); neu(); tipp("Alben", True); time.sleep(2); tipp("Größte zuerst", True); time.sleep(1); braucht("Neueste zuerst"); tipp("Neueste zuerst", True); time.sleep(1); braucht("Nach Name"); n = [k[1].split(", ")[0][7:].lower() for k in knoten() if k[1].startswith("Ordner ") and "," in k[1]]
            if len(n) < 3 or n != sorted(n): raise RuntimeError(f"nicht nach Name: {n}")
            foto("ordner_name"); tipp("Nach Name", True); time.sleep(.8); braucht("Größte zuerst"); tipp("Album oder Ordner finden"); adb("input text platte2"); time.sleep(1.8); foto("ordner_suche"); braucht("Ordner Platte2"); W, _h = groesse(); breit = finde("Album oder Ordner finden") or finde("platte2")
            if breit[2][2] < W * .85: raise RuntimeError(f"Seite ist beim Suchen zu schmal: {breit}")
            return ", ".join(n)
        finally: adb(f"'rm -rf {O}'"); scan(); neu()
    @schritt("Reine Musikordner und Lied teilen")
    def _():
        O = "/sdcard/Music/Huellen"
        def auswahl(): return re.search("[Cc]hooser|[Rr]esolver", adb("dumpsys activity activities | grep -i 'topResumedActivity\\|ResumedActivity'")) is not None
        def huellen(): neu(); tipp("Suchen", True); time.sleep(1); adb("input text huellen"); time.sleep(2.5); return any("3 Treffer" in k[0] for k in knoten())
        try:
            run(f"ffmpeg -y -loglevel error -f lavfi -i sine=frequency=300:duration=4 -c:a libmp3lame /tmp/mini.mp3; rm -rf /tmp/pl; for i in 1 2 3; do mkdir -p /tmp/pl/Scheibe$i; for k in 1 2 3; do cp /tmp/mini.mp3 /tmp/pl/Scheibe$i/klang$i$k.mp3; done; convert -size 200x200 xc:#603020 /tmp/pl/Scheibe$i/cover.jpg; done; adb push /tmp/pl {O}", 90); scan()
            if not huellen(): raise RuntimeError("Die Plattenhüllen stehen schon vorher nicht in der Suche")
            neu(); tipp("Alben", True); time.sleep(2); tipp("Album oder Ordner finden"); adb("input text huellen"); time.sleep(1.8); braucht("Ordner Music"); b = finde("Ordner Music")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); time.sleep(1); runter("Reiner Musikordner"); foto("musikordner_menue"); run("adb logcat -c"); tipp("Reiner Musikordner"); gemeldet("Aus „Music“ nimmt Piks jetzt nur noch die Musik"); time.sleep(1); foto("musikordner_weg")
            if da("Ordner Music", 2): raise RuntimeError("Der Musikordner steht noch unter „Alben“")
            if huellen(): raise RuntimeError("Die Suche findet die Plattenhüllen noch")
            neu(); tipp("Personen & Dinge", True); time.sleep(2); runter("Musik und Ton"); tipp("Musik und Ton"); time.sleep(1.5); erlauben(); time.sleep(1.5); braucht("klang"); foto("musikseite"); tipp("Teilen: klang"); ende = time.time() + 15
            while not auswahl() and time.time() < ende: time.sleep(1)
            foto("lied_teilen")
            braucht("klang")   # der Name der Datei, nicht nur eine Nummer
            if not auswahl(): raise RuntimeError("Teilen öffnet nichts")
            zurueck(); time.sleep(1.5); tipp("Reine Musikordner", True); time.sleep(1.5); foto("musikordner_wahl"); tipp("Music", True); time.sleep(1.5); zurueck(); time.sleep(.5)
            if not huellen(): raise RuntimeError("Ausgeschaltet kommen die Bilder nicht wieder")
            return "Hüllen weg und wieder da, Lieder bleiben, Datei teilen"
        finally: adb(f"'rm -rf {O}'"); scan(); neu()
    @schritt("Bandcamp-Lied als Link teilen")
    def _():
        run("ffmpeg -y -loglevel error -f lavfi -i sine=frequency=300:duration=9 -c:a libmp3lame /tmp/mini.mp3; adb push /tmp/mini.mp3 /sdcard/Music/Linktest.mp3"); farbvideo("link", "0x305030", 6, 0); scan()
        try:
            adb(f"am force-stop {PKG}"); adb(f"am start -W -n {PKG}/.MainActivity --ez mukke_probe true"); time.sleep(3); tipp("Personen & Dinge", True); time.sleep(2); runter("Videos"); tipp("Videos", True); time.sleep(1.5); b = finde("Video 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Mehr", True); tipp("Film schneiden"); time.sleep(3); tipp("Musik", True); tipp("Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(2)
            tipp("Bandcamp-Sammlung", True); time.sleep(1.5); tipp("Asche und Licht", True); time.sleep(1); foto("bandcamp_teilen"); tipp("Teilen: Feuerkreis", True); time.sleep(3); foto("bandcamp_link"); braucht("glutnest.bandcamp.com/album/asche-und-licht", 15); zurueck(); time.sleep(1); run("adb logcat -c"); tipp("Teilen: Kontaktstab", True); gemeldet("Den Link dazu kennt nur Mukke")
            return "Link zur Seite, sonst Hinweis auf das Mukke-Update"
        finally: adb("rm -f /sdcard/Music/Linktest.mp3 /sdcard/DCIM/Camera/link.mp4"); scan(); neu()
    @schritt("Titelbild von überall: andere Ordner und beliebige Datei")
    def _():
        def halte(s): neu(); tipp("Alben", True); time.sleep(2); runter(s); b = finde(s)[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); time.sleep(1); runter("Titelbild wählen")
        def farbe(n):   # wie rot ist das kleine Bild in der Zeile des Ordners?
            neu(); tipp("Alben", True); time.sleep(2.5); runter("Ordner Titelei"); foto(n); b = finde("Ordner Titelei")[2]; h = b[3] - b[1]; adb("screencap -p /sdcard/f.png"); run("adb pull /sdcard/f.png /tmp/f.png"); r, g, bl = map(float, run(f"convert /tmp/f.png -crop {h//3}x{h//3}+{b[0]+int(h*.55)}+{b[1]+h//3} +repage -resize 1x1! -format '%[fx:mean.r] %[fx:mean.g] %[fx:mean.b]' info:").split()); return r, g, bl
        try:
            adb("mkdir -p /sdcard/Pictures/Titelei /sdcard/Pictures/Anderswo /sdcard/Download"); run("convert -size 600x600 xc:#207020 /tmp/ti1.jpg; convert -size 600x600 xc:#C01010 /tmp/ti2.jpg; convert -size 640x640 xc:#E0E010 /tmp/titeldatei.png; adb push /tmp/ti1.jpg /sdcard/Pictures/Titelei/ti1.jpg; adb push /tmp/ti2.jpg /sdcard/Pictures/Anderswo/ti2.jpg; adb push /tmp/titeldatei.png /sdcard/Download/titeldatei.png"); scan(); vorher = farbe("titel_vorher")
            halte("Ordner Titelei"); tipp("Titelbild wählen"); time.sleep(1); tipp("Aus allen Bildern und Videos"); time.sleep(2); foto("titel_alle"); tipp("Bild 1,"); time.sleep(2); f1 = farbe("titel_anderswo")
            halte("Ordner Titelei"); tipp("Titelbild wählen"); time.sleep(1); run("adb logcat -c"); tipp("Beliebige Datei vom Handy"); time.sleep(4); foto("titel_dateien")
            if not da("titeldatei", 5): tipp("Show roots", muss=False); time.sleep(1.5); tipp("Downloads", muss=False); time.sleep(2); foto("titel_dateien2")
            tipp("titeldatei"); gemeldet("Das Titelbild ist gesetzt"); time.sleep(1.5); f2 = farbe("titel_datei"); h = f"vorher {vorher}, aus allen Bildern {f1}, Datei {f2}"
            if not (f2[0] > .7 and f2[1] > .7 and f2[2] < .3): raise RuntimeError("Das Titelbild aus der Datei fehlt: " + h)
            if f1 == vorher: raise RuntimeError("Das Titelbild aus allen Bildern fehlt: " + h)
            return h
        finally: adb("rm -rf /sdcard/Pictures/Titelei /sdcard/Pictures/Anderswo /sdcard/Download/titeldatei.png"); scan(); neu()
    @schritt("Auswahl aus Versehen aufgehoben: Rückgängig")
    def _():
        neu(); b = finde("Bild 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Bild 2,"); tipp("Bild 3,"); braucht("3 ausgewählt"); zurueck(); foto("auswahl_weg"); tipp("Rückgängig", True); time.sleep(.8); braucht("3 ausgewählt"); foto("auswahl_da"); tipp("Auswahl beenden", True); tipp("Rückgängig", True); time.sleep(.8); braucht("3 ausgewählt"); zurueck(); time.sleep(1); return "Zurück-Geste und Kreuz"
    @schritt("Ganzes Album als Film: 110 Aufnahmen, jede kommt vor")
    def _():
        O = "/sdcard/Pictures/Jahr"
        try:
            run(f"rm -rf /tmp/jahr; mkdir -p /tmp/jahr; for i in $(seq 101 208); do convert -size 320x180 xc:'hsl('$((i * 3 % 360))',160,110)' /tmp/jahr/j$i.jpg; done; ffmpeg -y -loglevel error -f lavfi -i testsrc2=s=640x360:r=30:d=6 -pix_fmt yuv420p -g 30 /tmp/jahr/v1.mp4; ffmpeg -y -loglevel error -f lavfi -i testsrc=s=640x360:r=30:d=6 -pix_fmt yuv420p -g 30 /tmp/jahr/v2.mp4; adb push /tmp/jahr {O}", 200); lied("/tmp/Jahreslied.mp3", 124, .37, 150, 48); run("adb push /tmp/Jahreslied.mp3 /sdcard/Music/Jahreslied.mp3"); scan(); neu(); tipp("Alben", True); time.sleep(2); runter("Ordner Jahr"); tipp("Ordner Jahr"); time.sleep(2)
            tipp("Menü", True); time.sleep(.6); tipp("Auswählen", True); time.sleep(.6); tipp("Alle", True); time.sleep(.8); braucht("110 ausgewählt"); tipp("Mehr", True); time.sleep(.6); braucht("Film schneiden"); braucht("Autoschnitt"); foto("jahr_auswahl"); zurueck(2)
            if not da("Menü", 2): tipp("Ordner Jahr"); time.sleep(2)
            tipp("Menü", True); time.sleep(.6); foto("jahr_menue"); tipp("Film daraus machen"); time.sleep(1); foto("jahr_blatt"); braucht("2 Videos und 108 Bilder"); tipp("Autoschnitt", True); time.sleep(4); erlauben(); time.sleep(1.5); lied_an("Jahreslied"); braucht("Beginnt sofort", 90); foto("jahr_auto"); braucht("das ganze Lied"); runter("Jede Aufnahme zeigen"); braucht("Alle 110 mindestens einmal"); run("adb logcat -c"); tipp("Los", True); braucht("Andere Version", 400); foto("jahr_fertig"); t = finde("Aufnahmen sind drin"); w = (t[0] or t[1]) if t else "?"
            if "Alle 110 Aufnahmen" not in w: raise RuntimeError("nicht alle Aufnahmen im Film: " + w)
            time.sleep(12); runter("Autoschnitt"); tipp("Autoschnitt"); time.sleep(1.5); runter("Jede Aufnahme zeigen"); tipp("Jede Aufnahme zeigen", True); schieben("Abstand der Schnitte", 1); foto("jahr_selten"); braucht("12-mal so lang"); run("adb logcat -c"); tipp("Los", True); time.sleep(3); braucht("Andere Version", 300); foto("jahr_selten_fertig"); n = re.search(r"Autoschnitt (\d+) St", run("adb logcat -d -s piks:I", 30)); n = int(n.group(1)) if n else 999
            if n > 12: raise RuntimeError(f"schneidet immer noch zu oft: {n} Stücke")
            w += f" Seltenste Einstellung: {n} Stücke."
            time.sleep(12); tipp("Film-Vorschau, antippen"); time.sleep(6); foto("jahr_laeuft"); return w if lebt() else "?"
        finally: adb(f"'rm -rf {O} /sdcard/Music/Jahreslied.mp3'"); scan(); neu()
    @schritt("Autoschnitt auf den Ton eines Videos")
    def _():
        import numpy as np
        farbvideo("tv0", "0xA01818", 9, -400); farbvideo("tv1", "0x187818", 9, -401); lied("/tmp/tv.mp3", 124, .37, 20, 12)
        run(f"ffmpeg -y -loglevel error -f lavfi -i \"color=black:s=64x36:r=30:d=20,format=yuv420p,geq=lum='if(lt(mod(floor(T*4)*floor(T*4)*3+floor(T*4)*7,11),5),60,180)':cb=128:cr=128,scale=640:360:flags=neighbor\" -i /tmp/tv.mp3 -map 0:v -map 1:a -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -b:a 160k -t 20 -metadata creation_time={vor(-399)} /tmp/tvq.mp4; adb push /tmp/tvq.mp4 /sdcard/DCIM/Camera/tvq.mp4", 90); scan(); videos_waehlen(2)
        tipp("Musik", True); tipp("Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(1.5); foto("tv_auswahl"); tipp("Ton aus einem Video"); time.sleep(2); foto("tv_videos"); run("adb logcat -c"); tippen(next(k for k in knoten() if re.match(r"Video \d+, ", k[1] or k[0]) and "0:20" in (k[1] or k[0]))[2]); gemeldet("Der Ton kommt jetzt durchgehend"); time.sleep(5); foto("tv_musik"); braucht("Ton von tvq")
        tipp("Schnitt", True); time.sleep(.8); runter("Autoschnitt"); tipp("Autoschnitt"); time.sleep(2); foto("tv_blatt"); tipp("Oft zeigen"); tipp("Los", True); braucht("Andere Version", 240); foto("tv_fertig"); time.sleep(12); l = finde("Stück 1, ") or finde("Stück 1")
        hart(); time.sleep(.5); tipp("Schnitt", True); time.sleep(.6); foto("tv_schnitt"); film_holen("/tmp/tvf.mp4"); run(f"cp /tmp/tvf.mp4 '{OUT}/tonvideo.mp4'")
        ab, gleich = lage(mono("/tmp/tvf.mp4")[24000:192000], mono("/tmp/tvq.mp4")); ab -= .5   # Filmanfang in der Quelle
        b = subprocess.run("ffmpeg -loglevel error -i /tmp/tvf.mp4 -vf fps=30,scale=1:1 -f rawvideo -pix_fmt rgb24 -", shell=True, capture_output=True).stdout; eich = subprocess.run("ffmpeg -loglevel error -i /tmp/tvq.mp4 -vf fps=30,scale=1:1 -f rawvideo -pix_fmt rgb24 -", shell=True, capture_output=True).stdout; hellq = [eich[i] for i in range(0, len(eich), 3)]
        grau = []; bunt = 0   # das Tonvideo wechselt alle Viertelsekunden nach festem Muster zwischen dunkel und hell
        for i in range(len(b) // 3):
            r, g, bl = b[i*3:i*3+3]
            if max(r, g, bl) - min(r, g, bl) > 40: bunt += 1
            elif r > 30: grau.append((i, r > 120))
        def passt(v): return np.mean([(hellq[min(len(hellq) - 1, max(0, i + round(ab * 30) + v))] > 120) == x for i, x in grau]) if grau else 0
        best = max(range(-30, 31), key=lambda v: (passt(v), -abs(v)))
        h = f"Ton ab {ab:.2f} s, Ähnlichkeit {gleich:.2f}, {len(grau)} Bilder vom Tonvideo, {bunt} von anderen, Bild {best} Bilder neben dem Ton, Übereinstimmung {passt(best):.2f}"
        if gleich < .8 or len(grau) < 60 or bunt < 60 or abs(best) > 2 or passt(best) < .9: raise RuntimeError(h)
        weiter(); tipp("Musik", True); time.sleep(1); braucht("Ton von tvq"); foto("tv_wieder"); return h
    @schritt("Medien: mehrere dazu, eine heraus, Rückgängig, neu schneiden")
    def _():
        adb("'rm -f /sdcard/DCIM/Camera/*.mp4'"); scan(); farbvideo("mdn0", "0xA01818", 6, -300); farbvideo("mdn1", "0x187818", 6, -301); lied("/tmp/Medienlied.mp3", 124, .37, 40, 16); adb("rm -f /sdcard/Music/*"); run("adb push /tmp/Medienlied.mp3 /sdcard/Music/Medienlied.mp3"); scan()
        videos_waehlen(2); runter("Medien"); braucht("2 Aufnahmen"); foto("medien_zeile"); tipp("Medien", True); time.sleep(1); foto("medien_blatt"); tipp("Medien hinzufügen", True); time.sleep(1.5); bilder(2); braucht("2 ausgewählt"); bilder(2); time.sleep(.5); braucht("Bilder antippen"); bilder(2); foto("medien_wahl"); tipp("Hinzufügen", True); time.sleep(1); foto("medien_wohin"); tipp("Ans Ende", True); time.sleep(1.5); wisch(.5, .62, .5, .9); wisch(.5, .62, .5, .9); braucht("Stück 3 von 4"); foto("medien_drin")
        runter("Medien"); braucht("4 Aufnahmen"); tipp("Medien", True); time.sleep(1); tipp("Video 1 entfernen", True); time.sleep(1); braucht("Bild 2 entfernen"); foto("medien_weg"); zurueck(); time.sleep(.8); wisch(.5, .62, .5, .9); wisch(.5, .62, .5, .9); braucht("von 3"); tipp("Rückgängig", True); time.sleep(1.2); braucht("von 4");
        videos_waehlen(2, "Autoschnitt"); erlauben(); time.sleep(1); lied_an("Medienlied"); braucht("Beginnt sofort", 60); tipp("Los", True); braucht("Andere Version", 240); time.sleep(1); runter("Medien"); tipp("Medien", True); time.sleep(1); tipp("Medien hinzufügen", True); time.sleep(1.5); bilder(1); tipp("Hinzufügen", True); time.sleep(1); tipp("Alles neu schneiden", True); time.sleep(2); braucht("Andere Version", 240); time.sleep(12); runter("Medien"); braucht("3 Aufnahmen"); tipp("Medien", True); time.sleep(1); foto("medien_auto"); tipp("Bild 1 entfernen", True); time.sleep(.6); zurueck(); time.sleep(.6)
        if not da("Neu schneiden", 2): raise RuntimeError("„Neu schneiden“ wird nicht angeboten")
        tipp("Neu schneiden", True); time.sleep(2); braucht("Andere Version", 240); time.sleep(12); runter("Medien"); braucht("2 Aufnahmen")
        videos_waehlen(2, "Videocollage"); tipp("Felder", True); time.sleep(.6); runter("Medien"); tipp("Medien", True); time.sleep(1); foto("medien_collage"); tipp("Video 1 entfernen", True); time.sleep(.8); braucht("Entfernt"); tipp("Video 2 entfernen", True); time.sleep(.8); braucht("Eine Aufnahme muss bleiben"); zurueck(); time.sleep(.6); weg("mdn"); return "Film, Autoschnitt und Videocollage"
    @schritt("Bearbeiten 1: rückwärts, Bumerang, Ausschnitt, Ersetzen, Würfeln, Sperren")
    def _():
        rot, gruen, gelb = (160, 24, 24), (24, 120, 24), (170, 140, 20); weg("wahl", "mdn", "tv")
        run(f"ffmpeg -y -loglevel error -f lavfi -i color=0xA01818:size=640x360:rate=30:duration=2 -f lavfi -i color=0x187818:size=640x360:rate=30:duration=2 -filter_complex concat=n=2 -c:v libx264 -g 30 -pix_fmt yuv420p -metadata creation_time={vor(-310)} /tmp/wahl0.mp4; ffmpeg -y -loglevel error -f lavfi -i color=0xA01818:size=320x360:rate=30:duration=3 -f lavfi -i color=0x187818:size=320x360:rate=30:duration=3 -filter_complex hstack -c:v libx264 -g 30 -pix_fmt yuv420p -metadata creation_time={vor(-311)} /tmp/wahl1.mp4; adb push /tmp/wahl0.mp4 /sdcard/DCIM/Camera/; adb push /tmp/wahl1.mp4 /sdcard/DCIM/Camera/"); farbvideo("wahl2", "0xAA8C14", 5, -312); scan()
        # Stück 1 = wahl0 (rot, dann grün), Stück 2 = wahl1 (links rot, rechts grün)
        videos_waehlen(3); foto("neu_schnitt"); tipp("Stück 3,"); time.sleep(1); tipp("Entfernen", True); time.sleep(1); tipp("Stück 1,"); time.sleep(1); tipp("Tempo", True); time.sleep(.7); foto("neu_tempo"); tipp("Rückwärts", True); braucht(", rückwärts", 90); foto("neu_rueck"); tipp("Stück 2,"); time.sleep(1.2); tipp("Ausschnitt", True); time.sleep(.8); schieben("Zoom des Stücks", .5); b = finde("Film-Vorschau")[2]; y = (b[1] + b[3]) // 2
        for _ in range(4): adb(f"input swipe {b[0] + 160} {y} {b[2] - 160} {y} 350")
        time.sleep(.8); foto("neu_ausschnitt"); tipp("Hinein", True); tipp("Fertig", True); time.sleep(.6); hart(); film_holen("/tmp/neu1.mp4"); f = "/tmp/neu1.mp4"; run(f"cp {f} '{OUT}/neu1.mp4'"); q = [farbe(f, z, x, .5) for z, x in ((.8, .5), (3.2, .5), (4.6, .1), (4.6, .9), (6.6, .9))]; h = f"rückwärts, Ausschnitt: {q}"
        if not (nah(q[0], gruen, 30) and nah(q[1], rot, 30)): raise RuntimeError("Rückwärts stimmt nicht: " + h)
        if not all(nah(x, rot, 30) for x in q[2:]): raise RuntimeError("Ausschnitt stimmt nicht: " + h)
        weiter(); braucht(", rückwärts"); tipp("Stück 1,"); time.sleep(1); tipp("Tempo", True); time.sleep(.6); tipp("Bumerang", True); braucht(", Bumerang", 90); tipp("Stück 2,"); time.sleep(1); tipp("Ersetzen", True); time.sleep(1.5); foto("neu_ersetzen"); v = [k for k in knoten() if re.match(r"Video \d+, ", k[1] or k[0]) and "0:05" in (k[1] or k[0])]; run("adb logcat -c"); tippen(v[0][2]) if v else tipp("Video 1,"); gemeldet("Ersetzt"); time.sleep(1); film_holen("/tmp/neu2.mp4"); f = "/tmp/neu2.mp4"; q = [farbe(f, z, .5, .5) for z in (1, 3, 5, 7, 9)]; h2 = f"Bumerang, ersetzt: {q}"
        if not all(nah(a, b, 30) for a, b in zip(q, (rot, gruen, gruen, rot, gelb))): raise RuntimeError("Bumerang oder Ersetzen stimmt nicht: " + h2)
        # vier Farben, das erste Stück gesperrt
        weg("wahl"); rgb = ((160, 24, 24), (24, 120, 24), (150, 150, 150), (170, 140, 20))
        for i, x in enumerate(rgb): farbvideo(f"wahl{i}", "0x%02X%02X%02X" % x, 2, -320 - i)
        scan(); videos_waehlen(4); tipp("Stück 1,"); time.sleep(1); tipp("Sperren", True); time.sleep(.8); braucht(", gesperrt"); foto("neu_gesperrt"); runter("Reihenfolge würfeln"); foto("neu_film"); tipp("Reihenfolge würfeln", True); time.sleep(1.5); braucht("Neu gewürfelt"); foto("neu_gewuerfelt"); hart(); film_holen("/tmp/neu3.mp4"); q = [farbe("/tmp/neu3.mp4", 2 * i + 1, .5, .5) for i in range(4)]; o = [next((j for j, x in enumerate(rgb) if nah(a, x, 30)), -1) for a in q]; h3 = f"gewürfelt {o}"
        if sorted(o) != [0, 1, 2, 3] or o[0] not in (0, 3) or o[1:] in ([1, 2, 3], [2, 1, 0]): raise RuntimeError("Würfeln stimmt nicht: " + h3)
        weg("wahl"); return "; ".join((h, h2, h3))
    @schritt("Bearbeiten 2: Farben angleichen, Musik macht Platz, Wort für Wort, zweites Lied")
    def _():
        import numpy as np
        weg("wahl", "tv"); adb("rm -f /sdcard/Music/*")
        for i, (f, a) in enumerate((("404040", "0"), ("A0A0A0", ".35*(0.5+0.5*sin(2*PI*3.5*t))*sin(2*PI*700*t)"))): run(f"ffmpeg -y -loglevel error -f lavfi -i color=0x{f}:size=640x360:rate=30:duration=8 -f lavfi -i 'aevalsrc={a}:s=48000:d=8' -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time={vor(-330 - i)} /tmp/wahl{i}.mp4; adb push /tmp/wahl{i}.mp4 /sdcard/DCIM/Camera/")
        for n, hz in (("Erstton", 3000), ("Zweitton", 5000)): run(f"ffmpeg -y -loglevel error -f lavfi -i sine=frequency={hz}:duration=40 -af volume=2 -c:a aac /tmp/{n}.m4a; adb push /tmp/{n}.m4a /sdcard/Music/")
        scan(); videos_waehlen(2); tipp("Text", True); time.sleep(1); adb("input text Feuer%sund%sLicht%sheute"); time.sleep(.4); adb("input keyevent 4"); time.sleep(.6); tipp("Weiß", True); tipp("Ganzes Stück", True); runter("Wort für Wort") if not da("Wort für Wort", 1) else None; tipp("Wort für Wort", True); foto("neu_text"); tipp("Übernehmen", True); time.sleep(1); hart(); runter("Farben angleichen"); tipp("Farben angleichen", True); time.sleep(4); foto("neu_farben")
        tipp("Musik", True); tipp("Musik wählen"); time.sleep(1.5); erlauben(); time.sleep(1); lied_an("Erstton"); time.sleep(3); runter("Musik macht Platz"); foto("neu_platz"); tipp("Musik macht Platz", True); time.sleep(.5); film_holen("/tmp/neu4.mp4"); f = "/tmp/neu4.mp4"; run(f"cp {f} '{OUT}/neu4.mp4'")
        def stark(a, z, hz): w = a[int(z * 48000):int(z * 48000) + 24000]; s = np.abs(np.fft.rfft(w * np.hanning(len(w)))); i = int(hz * len(w) / 48000); return float(s[i - 3:i + 4].max())
        a = mono(f); ruhig = [stark(a, z, 3000) for z in (3, 5)]; laut = [stark(a, z, 3000) for z in (10, 12, 13)]; q = [farbe(f, z, .1, .1)[1] for z in (4, 12)]; h = f"Musik {[round(x) for x in ruhig]} → {[round(x) for x in laut]}, Helligkeit {q}"
        if max(laut) > .45 * min(ruhig): raise RuntimeError("Musik macht keinen Platz: " + h)
        if abs(q[0] - q[1]) > 45: raise RuntimeError("Farben nicht angeglichen (vorher 64 und 160): " + h)
        def hell(z): run(f"ffmpeg -y -loglevel error -ss {z} -i {f} -frames:v 1 /tmp/wort.png"); return float(run("convert /tmp/wort.png -colorspace Gray -threshold 85% -format '%[fx:mean*10000]' info:") or 0)
        w = [hell(z) for z in (.35, .75, 1.2, 3)]; h += f", Schrift {[round(x) for x in w]}"
        if not (w[0] < w[1] < w[2] < w[3] * 1.02 and w[0] < .6 * w[3]): raise RuntimeError("Wörter kommen nicht nacheinander: " + h)
        weiter(); tipp("Musik", True); time.sleep(.8); runter("Zweites Lied anhängen"); tipp("Zweites Lied anhängen", True); time.sleep(1.5); erlauben(); time.sleep(1); lied_an("Zweitton"); time.sleep(1); foto("neu_zweites"); tipp("Kurz überblenden", True); run("adb logcat -c"); tipp("Verbinden", True); gemeldet("Beide Lieder sind verbunden", 150); foto("neu_verbunden"); film_holen("/tmp/neu5.mp4"); a = mono("/tmp/neu5.mp4"); x = [(round(stark(a, z, 3000)), round(stark(a, z, 5000))) for z in (3, 14)]; h += f", zwei Lieder {x}"
        if not (x[0][0] > 20 * max(1, x[0][1]) and x[1][1] > 20 * max(1, x[1][0])): raise RuntimeError("Zweites Lied stimmt nicht: " + h)
        weg("wahl"); return h
    @schritt("Bearbeiten 3: gesperrtes Stück übersteht den Autoschnitt")
    def _():
        weg("wahl"); [farbvideo(f"wahl{i}", f, 9, -340 - i) for i, f in enumerate(("0xA01818", "0x187818", "0x909090"))]; lied("/tmp/Sperrlied.mp3", 124, .37, 60, 48); adb("rm -f /sdcard/Music/*"); run("adb push /tmp/Sperrlied.mp3 /sdcard/Music/Sperrlied.mp3"); scan(); videos_waehlen(3, "Autoschnitt"); erlauben(); time.sleep(1); lied_an("Sperrlied"); braucht("Beginnt sofort", 60); tipp("Los", True); braucht("Andere Version", 240); time.sleep(13); adb("logcat -c"); tipp("Stück 3,"); time.sleep(1.2); tipp("Sperren", True); time.sleep(5); vorher = [k[0] or k[1] for k in knoten() if "Stück 3 von" in (k[0] or k[1])]; runter("Autoschnitt"); tipp("Autoschnitt", True); braucht("Beginnt sofort", 60); foto("neu_auto"); tipp("Los", True); time.sleep(3); braucht("Andere Version", 240); time.sleep(1); z = [x for x in adb("logcat -d -s piks").splitlines() if "Gesperrt in Stück" in x or "Autoschnitt " in x]; foto("neu_auto_gesperrt"); h = f"{vorher} → {[x.split('piks')[-1] for x in z]}"
        if not any("Gesperrt in Stück" in x for x in z): raise RuntimeError("gesperrtes Stück verloren: " + h)
        n = int(re.search(r"Gesperrt in Stück (\d+)", next(x for x in z if "Gesperrt in" in x))[1]); tipp(f"Stück {n},"); time.sleep(1); braucht(", gesperrt"); weg("wahl"); return h
    @schritt("Medien: Warteschlange, drei Filme nacheinander")
    def _():
        for i, f in enumerate(("0xA01818", "0x187818")): farbvideo(f"reihe{i}", f, 70, -230 - i)
        adb("rm -f /sdcard/Movies/Piks/Film_*"); scan(); run("adb logcat -c")
        def los(k):   # ohne Neustart, sonst wäre die Warteschlange weg
            if k == 1: videos_waehlen(2)
            else:
                b = finde("Video 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Video 2,"); braucht("2 ausgewählt"); tipp("Mehr", True); tipp("Film schneiden"); time.sleep(3)
            tipp("Speichern", True); time.sleep(.8); tipp("Film speichern", True); time.sleep(.8)
            if k == 1: erlauben()
            foto(f"reihe_{k}")
        los(1); zurueck(); tipp("Im Hintergrund weiterrechnen"); time.sleep(1.2)
        los(2); braucht("Wartet", 3); zurueck(); braucht("Der Film wartet noch"); tipp("Im Hintergrund weiterrechnen"); time.sleep(1.2); foto("reihe_schild"); braucht("danach noch 1", 5)
        los(3); zurueck(); tipp("Im Hintergrund weiterrechnen"); time.sleep(1.2); braucht("danach noch 2", 5)
        # der Dritte kommt wieder heraus; die beiden anderen werden ohne weiteres Zutun fertig
        tipp("danach noch 2"); time.sleep(.8); foto("reihe_liste"); braucht("Warteschlange"); braucht("Alles abbrechen"); tipp("2. "); time.sleep(1); braucht("danach noch 1", 5); f = neue(r"Film_.*mp4", 2, 2100); time.sleep(6); l = run("adb logcat -d -s piks:I", 30)
        if len(adb("ls /sdcard/Movies/Piks/ | grep Film_").split()) != 2: raise RuntimeError("Der herausgenommene Film wurde trotzdem gerechnet")
        if l.count("Warteschlange:") != 1: raise RuntimeError("Reihenfolge stimmt nicht: " + str(l.count("Warteschlange:")))
        return f"{f}"
    @schritt("Medien: Film abbrechen, Anzeige klein, alles abbrechen")
    def _():
        for i, f in enumerate(("0xA01818", "0x187818")): farbvideo(f"abbr{i}", f, 70, -230 - i)
        adb("rm -f /sdcard/Movies/Piks/Film_*"); scan(); run("adb logcat -c"); videos_waehlen(2)
        def los(): tipp("Speichern", True); time.sleep(.8); tipp("Film speichern", True); time.sleep(.8); erlauben()
        los(); time.sleep(2); k = next((q for q in knoten() if re.fullmatch(r"\d+ %", q[0]) and q[2][1] < 400), None)
        if not k: raise RuntimeError("Fortschritt oben fehlt")
        tippen(k[2]); time.sleep(1); foto("abbruch_frage"); tipp("Abbrechen, keinen Film speichern"); ende = time.time() + 25
        while time.time() < ende and not da("Speichern", 1): pass
        braucht("Speichern"); time.sleep(1); los(); zurueck(); tipp("Im Hintergrund weiterrechnen"); time.sleep(1.5); b = finde("Video 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Video 2,"); tipp("Mehr", True); tipp("Film schneiden"); time.sleep(3); los(); zurueck(); tipp("Im Hintergrund weiterrechnen"); time.sleep(1.5); foto("abbruch_schild")
        tipp("danach noch 1"); time.sleep(1); foto("abbruch_liste"); tipp("Anzeige verkleinern"); time.sleep(1); foto("abbruch_klein"); tipp("danach noch 1"); time.sleep(1); tipp("Alles abbrechen"); ende = time.time() + 25
        while time.time() < ende and da("Film wird gerechnet", 1): time.sleep(1)
        foto("abbruch_leer"); a = adb("ls /sdcard/Movies/Piks/")
        if da("Film wird gerechnet", 1): raise RuntimeError("Rechnet nach „Alles abbrechen“ weiter")
        if "Film_" in a: raise RuntimeError("Abgebrochenes liegt trotzdem da: " + a)
        weg("reihe", "abbr"); return "einzeln und alles abgebrochen, nichts gespeichert"
    @schritt("Mixer: ein Stück stumm, das andere doppelt so laut")
    def _():
        weg("ton", "tv"); adb("rm -f /sdcard/DCIM/Camera/laut*")
        for i, (f, h) in enumerate((("A01818", 3000), ("187818", 1000))): run(f"ffmpeg -y -loglevel error -f lavfi -i color=0x{f}:size=640x360:rate=30:duration=4 -f lavfi -i sine=frequency={h}:duration=4 -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time={vor(-260 - i)} /tmp/laut{i}.mp4; adb push /tmp/laut{i}.mp4 /sdcard/DCIM/Camera/laut{i}.mp4")
        scan(); videos_waehlen(2); runter("Ton"); foto("mix_schnitt"); tipp("Ton", True); time.sleep(1); tipp("Eigener Ton stumm schalten", True); time.sleep(.5); braucht("Eigener Ton: stumm"); foto("mix_blatt"); zurueck(); time.sleep(.8); braucht(", stumm"); foto("mix_stumm")
        tipp("Stück 2,"); time.sleep(1.2); runter("Ton"); tipp("Ton", True); time.sleep(1); b = finde("Eigener Ton", True)[2]; y = (b[1] + b[3]) // 2; adb(f"input swipe {(b[0]+b[2])//2} {y} {b[2]-6} {y} 500"); time.sleep(.6); braucht("Eigener Ton: 200 %"); foto("mix_laut"); zurueck(); time.sleep(.8); film_holen("/tmp/laut.mp4")
        import numpy as np
        a = mono("/tmp/laut.mp4"); m = len(a) // 2; x = [float(np.sqrt(np.mean(t[9600:-9600] ** 2))) for t in (a[:m], a[m:])]; o = float(np.sqrt(np.mean(mono("/tmp/laut1.mp4")[9600:-9600] ** 2))); h = f"Stück 1 {x[0]:.4f}, Stück 2 {x[1]:.4f}, aufgenommen {o:.4f}"
        if x[0] > .02 * o or not 1.8 < x[1] / o < 2.2: raise RuntimeError("Mixer wirkt nicht: " + h)
        return h
    @schritt("Film: Tonleiste, abtrennen, verschieben, kürzen, teilen, kopieren")
    def _():
        import numpy as np
        adb("rm -f /sdcard/DCIM/Camera/leiste*")
        for i, (n, farbe, hz) in enumerate((("leiste0", "0xA01818", 3000), ("leiste1", "0x187818", 5000))): run(f"ffmpeg -y -loglevel error -f lavfi -i color={farbe}:size=640x360:rate=30:duration=6 -f lavfi -i sine=frequency={hz}:duration=6 -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time={vor(-400 - i)} /tmp/{n}.mp4; adb push /tmp/{n}.mp4 /sdcard/DCIM/Camera/{n}.mp4", 90)
        scan(); videos_waehlen(2); tipp("Stück 1,"); time.sleep(1); tipp("Musik", True); time.sleep(1); runter("Tonleiste"); foto("leiste_zeile"); tipp("Tonleiste", True); time.sleep(1.2); foto("leiste_leer"); braucht("Tonleiste: leer")
        run("adb logcat -c"); tipp("Ton von Stück 1 abtrennen"); gemeldet("Der Ton liegt jetzt in der Tonleiste"); time.sleep(5); foto("leiste_ab"); b = finde("Tonleiste: 1 Tonstück")
        def stand(): k = finde("Tonleiste: ")[1]; m = re.search(r"Nummer (\d+), ab (\d+):(\d+),(\d), Länge (\d+):(\d+),(\d), Zeile (\d+)", k); return (int(m[2]) * 60 + int(m[3]) + int(m[4]) / 10, int(m[5]) * 60 + int(m[6]) + int(m[7]) / 10, int(m[8]), k) if m else (None, None, None, k)
        ab0, lang0, _z, text = stand()
        if ab0 != 0 or not 5.8 <= lang0 <= 6.1: raise RuntimeError("Abgetrennt an der falschen Stelle: " + text)
        x0, y0, x1, y1 = b[2]; dichte = int(re.search(r"(\d+)\s*$", adb("wm density"))[1]) / 160; zeile = y0 + int((62 + 20) * dichte); links = x0 + int(14 * dichte)
        W, H = groesse(); pps = min(60 * dichte, (W - 28 * dichte) / 12)   # so viele Bildpunkte je Sekunde zeigt die Leiste am Anfang
        adb(f"input swipe {int(links + 3 * pps)} {zeile} {int(links + 6.5 * pps)} {zeile} 900"); time.sleep(1.2); foto("leiste_geschoben"); ab1, lang1, _z, text1 = stand()
        if not 2.5 < ab1 < 4.5 or abs(lang1 - lang0) > .11: raise RuntimeError("Ziehen verschiebt nicht richtig: " + text1)
        ende = links + (ab1 + lang1) * pps; adb(f"input swipe {int(ende - 5 * dichte)} {zeile} {int(ende - 2 * pps)} {zeile} 900"); time.sleep(1.2); foto("leiste_gekuerzt"); ab2, lang2, _z, text2 = stand()
        if not abs(ab2 - ab1) < .11 or not 3 < lang2 < lang1 - 1: raise RuntimeError("Der Griff kürzt nicht: " + text2)
        runter("Tonstück +1 s"); foto("leiste_knoepfe"); tipp("Entfernen", True); time.sleep(1.2); tipp("Rückgängig", True); time.sleep(1.5); foto("leiste_zurueck")
        if "1 Tonstück" not in finde("Tonleiste: ")[1]: raise RuntimeError("Rückgängig holt das Tonstück nicht zurück: " + finde("Tonleiste: ")[1])
        film_holen("/tmp/leiste.mp4"); a = mono("/tmp/leiste.mp4")
        def kraft(v, bis, f): x = a[int(v * 48000):int(bis * 48000)]; t = np.arange(len(x)) / 48000; return float(abs(np.sum(x * np.exp(-2j * np.pi * f * t))) * 2 / max(1, len(x)) / 32768)
        n = len(a) / 48000; mitte = ab2 + lang2 / 2; h = f"ab {ab2}, Länge {lang2}, Film {n:.1f} s; 3000 Hz vorn {kraft(.3, ab2 - .4, 3000):.4f}, im Stück {kraft(mitte - .5, mitte + .5, 3000):.4f}, danach {kraft(min(ab2 + lang2 + .3, n - 1), n - .4, 3000):.4f}; 5000 Hz am Ende {kraft(n - 2, n - .6, 5000):.4f}"
        if kraft(mitte - .5, mitte + .5, 3000) < .03 or kraft(.3, ab2 - .4, 3000) > .004: raise RuntimeError("Der abgetrennte Ton liegt im Film falsch: " + h)
        if kraft(n - 2, n - .6, 5000) < .03: raise RuntimeError("Der Ton des zweiten Videos fehlt: " + h)
        # Entwurf: die Tonleiste ist wieder da, teilen und kopieren
        neu(); tipp("Alben", True); time.sleep(1.5); runter("Angefangene Filme"); tipp("Angefangene Filme"); time.sleep(1.5); k = next(k for k in knoten() if k[0].startswith("Film vom")); tippen(k[2]); time.sleep(3); tipp("Musik", True); time.sleep(1); runter("Tonleiste"); braucht("1 eigenes Tonstück"); tipp("Tonleiste", True); time.sleep(1.5)
        b = finde("Tonleiste: 1 Tonstück")[2]; y = b[1] + int(82 * dichte); xm = int(links + mitte * pps); adb(f"input tap {xm} {y}"); time.sleep(1); adb(f"input tap {xm} {y}"); time.sleep(1); foto("leiste_wieder"); tipp("Teilen", True); time.sleep(1.2); braucht("2 Tonstücke"); foto("leiste_geteilt"); tipp("Verdoppeln", True); time.sleep(1.2); braucht("3 Tonstücke"); foto("leiste_doppelt"); neu(); adb("rm -f /sdcard/DCIM/Camera/leiste*"); scan()
        return h
    @schritt("Hauptvideo: Ton läuft durch, eigener Ton, herausschneiden, trennen")
    def _():
        weg("ton", "tv"); adb("rm -f /sdcard/DCIM/Camera/haupt* /sdcard/DCIM/Camera/leiste*")
        # Das Hauptvideo wird mit der Zeit heller und höher: So sieht und hört man, welche Stelle läuft
        quellen = (("haupt0", 4, "color=0xA01818:size=640x360:rate=30:duration=4", "sine=frequency=3000:duration=4"), ("haupt1", 16, "color=white:size=640x360:rate=30:duration=16,fade=t=in:st=0:d=16", "aevalsrc='0.3*sin(2*PI*(400*t+25*t*t))':s=48000:d=16"), ("haupt2", 4, "color=0x187818:size=640x360:rate=30:duration=4", "sine=frequency=5000:duration=4"))
        for i, (n, _s, b, t) in enumerate(quellen): run(f"ffmpeg -y -loglevel error -f lavfi -i \"{b}\" -f lavfi -i \"{t}\" -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time={vor(-300 - i)} /tmp/{n}.mp4; adb push /tmp/{n}.mp4 /sdcard/DCIM/Camera/{n}.mp4", 90)
        scan(); videos_waehlen(3); foto("haupt_vorher"); i = 2; tipp("Stück 2,"); time.sleep(1.2); braucht("Länge 0:16")
        run("adb logcat -c"); runter("Ton"); tipp("Ton", True); time.sleep(1); foto("haupt_blatt"); tipp("Zum Hauptvideo machen"); gemeldet("Der Ton kommt jetzt durchgehend"); time.sleep(6); foto("haupt_an"); braucht("Hauptvideo")
        tipp("Stück 3,"); time.sleep(1.2); runter("Ton"); tipp("Ton", True); time.sleep(1); tipp("Eigenen Ton einschalten"); time.sleep(1.2); braucht("eigener Ton"); foto("haupt_eigener")
        tipp("Stück 2,"); time.sleep(1.2); runter("Ton"); tipp("Ton", True); time.sleep(1); foto("haupt_blatt2"); tipp("Hauptton beginnt erst hier"); time.sleep(1.2); foto("haupt_geschnitten"); film_holen("/tmp/hauptfilm.mp4")
        import numpy as np
        a = mono("/tmp/hauptfilm.mp4"); laut = lambda v, b: float(np.sqrt(np.mean(a[int(v * 48000):int(b * 48000)] ** 2))) / 32768
        def hz(v, b): x = a[int(v * 48000):int(b * 48000)]; return float(np.argmax(np.abs(np.fft.rfft(x * np.hanning(len(x)))))) * 48000 / len(x)
        def anteil(v, b, f): x = a[int(v * 48000):int(b * 48000)]; s = np.abs(np.fft.rfft(x * np.hanning(len(x)))); j = int(f * len(x) / 48000); return float(s[j-20:j+21].max() / (s.max() + 1e-9))
        n = float(run("ffprobe -v error -show_entries format=duration -of csv=p=0 /tmp/hauptfilm.mp4").split()[0]); run("ffmpeg -y -loglevel error -ss 9.95 -i /tmp/hauptfilm.mp4 -frames:v 1 /tmp/hauptbild.png"); bild = float(run("convert /tmp/hauptbild.png -gravity center -crop 40x40+0+0 +repage -colorspace Gray -format '%[fx:mean]' info:"))
        w = dict(laenge=round(n, 2), davor=round(laut(.5, 3.5), 4), hz6=round(hz(5.9, 6.1)), hz10=round(hz(9.9, 10.1)), danach=round(hz(n - 3, n - 1)), fremd=round(anteil(4.5, 15, 3000), 3), hell10=round(bild, 2))
        if i != 2 or not 19 < n < 21 or w["davor"] > .003 or abs(w["hz6"] - 700) > 15 or abs(w["hz10"] - 900) > 15 or abs(w["danach"] - 5000) > 30 or w["fremd"] > .05 or abs(bild - 10 / 16) > .06: raise RuntimeError(f"Stück {i}: {w}")
        videos_waehlen(3); tipp("Stück 2,"); time.sleep(1.2); runter("Ton"); tipp("Ton", True); time.sleep(1); tipp("Zum Hauptvideo machen"); time.sleep(8); tipp("Stück 2,"); time.sleep(1.2); runter("Hauptvideo, läuft genau"); tipp("Hauptvideo, läuft genau"); time.sleep(1.5); foto("haupt_getrennt"); braucht("Cuts"); runter("Ton"); tipp("Ton", True); time.sleep(1); tipp("Kein Hauptvideo mehr"); time.sleep(1.5); foto("haupt_aus"); tipp("Musik", True); time.sleep(1); braucht("Hauptvideo festlegen")
        return str(w)
    @schritt("Datenbank der Vorfassung wird übernommen")
    def _():
        q = f"/data/data/{PKG}/databases/galerie.db"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=60).stdout; eigen = lambda: geraet(f"chown $(stat -c %u:%g {q}) /data/data/{PKG}/databases/*; restorecon -R /data/data/{PKG}/databases"); run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30); adb(f"am force-stop {PKG}")
        try:
            vorher = geraet(f'sqlite3 {q} "select count(*) from film; drop table vorlage; drop table moment; drop table lied; pragma user_version=5;"').strip(); eigen(); start(); time.sleep(3); n = geraet(f'sqlite3 {q} "pragma user_version; select count(*) from vorlage; select count(*) from film;"').split(); eigen()
        finally: run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30)
        if n != ["11", "0", vorher] or not lebt(): raise RuntimeError(f"vorher {vorher}, nachher {n}")
        neu(); return f"Fassung {n[0]}, Entwürfe vorher {vorher}, nachher {n[2]}"
    @schritt("Android zählt alle Bilder neu: Favoriten bleiben am richtigen Bild")
    def _():
        q = f"/data/data/{PKG}/databases/galerie.db"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=90).stdout
        def liste():
            z = {}
            for l in geraet("content query --uri content://media/external/images/media --projection _id:_display_name").splitlines():
                m = re.search(r"_id=(\d+), _display_name=(.+)$", l.strip())
                if m: z[int(m.group(1))] = m.group(2)
            return z
        neu(); time.sleep(3); run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30)
        try:
            alt = liste(); f0 = [int(x) for x in geraet(f'sqlite3 {q} "select id from fav"').split()]; namen0 = sorted(alt[i] for i in f0 if i in alt)
            if not namen0:
                adb(f"am force-stop {PKG}"); b = [i for i, n in alt.items() if n == "handpan.jpg"] or list(alt); geraet(f'sqlite3 {q} "insert into fav values({b[0]})"; chown $(stat -c %u:%g {q}) /data/data/{PKG}/databases/*; restorecon -R /data/data/{PKG}/databases'); start(); time.sleep(8); namen0 = [alt[b[0]]]
            adb(f"am force-stop {PKG}"); geraet("pm clear com.google.android.providers.media.module || pm clear com.android.providers.media.module"); time.sleep(4)
            # ein Bild zuerst einlesen lassen, damit die Zählung sicher anders ausfällt
            run(f"adb push {HIER}/testbilder/mond.jpg /sdcard/Pictures/anders.jpg"); geraet("content call --uri content://media --method scan_file --arg /sdcard/Pictures/anders.jpg"); geraet("content call --uri content://media --method scan_volume --arg external_primary"); time.sleep(12)
            neu2 = liste(); gleich = sum(alt.get(i) == n for i, n in neu2.items()); start(); time.sleep(10); f1 = [int(x) for x in geraet(f'sqlite3 {q} "select id from fav"').split()]; namen1 = sorted(neu2.get(i, "?") for i in f1 if i < 10**15)   # darüber: wartet, weil das Bild gelöscht ist
            h = f"{len(alt)} Bilder, danach {len(neu2)}, davon {gleich} mit alter Nummer; Favoriten vorher {namen0}, nachher {namen1}"
            if namen1 != namen0: raise RuntimeError(h)
        finally: run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30)
        neu(); return h
    @schritt("Fremde App zeigt auf geschützte Dateien")
    def _():
        adb(f"am force-stop {PKG}"); adb(f"am start -W -n {PKG}/.MainActivity -a android.intent.action.VIEW -t image/jpeg -d file:///data/data/{PKG}/databases/galerie.db"); time.sleep(3); foto("fremd"); w = ", ".join(k[1] or k[0] for k in knoten())
        if "galerie.db" in w or not lebt(): raise RuntimeError(w[:300])
        neu(); return "abgewiesen"
    weg("wirk", "glut", "auto", "mom", "feld", "pip", "balk", "ton")
    @schritt("Gedrückt halten: Ordner, Ding, Album, Titelbild")
    def _():
        def halte(s):
            for _ in range(3):   # baut sich die Seite gerade neu auf, geht der Druck ins Leere
                time.sleep(2); b = finde(s)[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); time.sleep(1)
                if da("Titelbild wählen", 2): return
            raise RuntimeError("Gedrückt halten öffnet nichts: " + s)
        adb("mkdir -p /sdcard/Pictures/Halte"); run(f"for n in 1 2; do convert {HIER}/testbilder/$([ $n = 1 ] && echo see || echo berge).jpg -resize 900x /tmp/halte$n.jpg; exiftool -q -overwrite_original '-DateTimeOriginal=2012:03:0'$n' 12:00:00' /tmp/halte$n.jpg; adb push /tmp/halte$n.jpg /sdcard/Pictures/Halte/halte$n.jpg; done"); scan(); neu(); tipp("Alben", True); time.sleep(2); runter("Ordner Halte"); halte("Ordner Halte"); foto("halten_ordner"); tipp("Umbenennen", True); time.sleep(1); adb("input text Gipfel"); tipp("Umbenennen", True); time.sleep(1.5); erlauben(); time.sleep(3); tipp("So lassen", True, 1, muss=False); l = adb("ls /sdcard/Pictures/Gipfel").split()
        if sorted(l) != ["halte1.jpg", "halte2.jpg"]: raise RuntimeError(f"Ordner nicht umbenannt: {l}")
        braucht("Ordner Gipfel"); halte("Ordner Gipfel"); tipp("Titelbild wählen"); time.sleep(1); foto("titelbild_woher"); tipp("Aus diesem Ordner"); time.sleep(1.5); tipp("Bild 2,"); time.sleep(2); foto("titelbild"); halte("Ordner Gipfel"); braucht("wieder automatisch"); zurueck()
        tipp("Personen & Dinge", True); time.sleep(2.5); runter("See,"); halte("See,"); foto("halten_ding"); tipp("Als Album behalten"); time.sleep(1); adb("input text Seen"); tipp("Anlegen", True); time.sleep(2); tipp("Alben", True); time.sleep(2); wisch(.5, .3, .5, .85, 300); wisch(.5, .3, .5, .85, 300); runter("Seen,"); halte("Seen,"); foto("halten_album"); tipp("Umbenennen", True); time.sleep(1); adb("input text Wasser"); tipp("Umbenennen", True); time.sleep(2); wisch(.5, .3, .5, .85, 300); runter("Wasser,"); return "Ordner, Titelbild, Ding, Album"
    @schritt("Album als Paket weitergeben")
    def _():
        adb("rm -f " + " ".join(f"/sdcard/DCIM/Camera/{x}*.mp4" for x in ("takt", "drop", "handy", "cuts", "wackel")) + " /sdcard/Movies/Piks/Film_*.mp4"); scan()   # sonst stehen im Raster oben nur noch Testvideos
        neu(); tipp("Alben", True); time.sleep(2); tipp("Feuerinsel"); time.sleep(1.5); tipp("Menü", True); foto("album_menue"); tipp("Alle weitergeben"); foto("weitergeben"); tipp("Als kleines Paket"); braucht(".zip", 60); foto("paket"); zurueck(); time.sleep(1.5)
        if not lebt(): raise RuntimeError("App nach dem Teilen beendet")
    @schritt("Nicht in der Galerie: Ordner und Album")
    def _():
        def halte(s, dann):
            for _ in range(3):
                time.sleep(2); b = finde(s)[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); time.sleep(1)
                if da(dann, 2): return
            raise RuntimeError("Gedrückt halten öffnet nichts: " + s)
        def erstes(): neu(); k = finde("Bild 1,"); return (k[1] or k[0]) if k else ""
        def soll(da_, wann):
            e = erstes()
            if (marke in e) != da_: raise RuntimeError(f"{wann}: erstes Bild ist „{e}“")
        while True:   # eigene Minute, damit die drei Bilder am Datum zu erkennen sind
            jetzt = adb("'date \"+%Y:%m:%d %H:%M\"'").strip(); marke = jetzt[-5:]
            if marke not in erstes(): break
            time.sleep(20)
        adb("mkdir -p /sdcard/Pictures/Ausblick"); run(f"for n in 1 2 3; do convert {HIER}/testbilder/see.jpg -resize $((700+n*40))x /tmp/aus$n.jpg; exiftool -q -overwrite_original '-DateTimeOriginal={jetzt}:0'$n /tmp/aus$n.jpg; adb push /tmp/aus$n.jpg /sdcard/Pictures/Ausblick/aus$n.jpg; done"); scan()
        def videos():
            neu(); tipp("Personen & Dinge", True); time.sleep(2); runter("Videos"); k = finde("Videos", True); tippen(k[2]); time.sleep(2); foto("sicht_videos"); return {re.sub(r"^Video \d+, ", "", x[1]) for x in knoten() if x[1].startswith("Video ")}
        run(f"ffmpeg -y -loglevel error -f lavfi -i testsrc2=size=640x360:rate=30:duration=3 -c:v libx264 -pix_fmt yuv420p -metadata creation_time={vor(2)} /tmp/ausfilm.mp4; adb push /tmp/ausfilm.mp4 /sdcard/Pictures/Ausblick/ausfilm.mp4"); scan()
        try:
            soll(True, "vorher"); foto("sicht_vorher"); filme = videos(); neu()
            tipp("Alben", True); time.sleep(2); runter("Ordner Ausblick"); halte("Ordner Ausblick", "Titelbild wählen"); foto("sicht_halten"); run("adb logcat -c"); tipp("Nicht in der Galerie zeigen"); gemeldet("„Ausblick“ bleibt jetzt für sich"); time.sleep(1); braucht("Ordner Ausblick"); foto("sicht_ordner")
            soll(False, "Ordner herausgenommen"); foto("sicht_galerie")
            danach = videos()
            if not filme - danach: raise RuntimeError(f"Der Film aus dem Ordner steht noch unter „Videos“: {filme} / {danach}")
            adb("rm /sdcard/Pictures/Ausblick/ausfilm.mp4"); scan(); neu()
            tipp("Alben", True); time.sleep(2); runter("Ordner Ausblick"); tipp("Ordner Ausblick"); time.sleep(1.5); braucht("Bild 3,"); zurueck()   # nicht versteckt
            def suche():
                neu(); tipp("Suchen", True); time.sleep(1); adb("input text ausblick"); time.sleep(2.5); return [k[1] for k in knoten() if marke in k[1]]
            if suche(): raise RuntimeError("Suche findet, was für sich bleiben soll")
            foto("sicht_suche"); neu(); tipp("Menü", True); time.sleep(.8); foto("sicht_menue"); tipp("Was hier erscheint"); time.sleep(1); foto("sicht_wahl")
            if any(k[1] == "Ausblick" for k in knoten()): raise RuntimeError("Ausgeblendetes steht zwischen den anderen Ordnern")
            tipp("Ordner oder Album finden");  # zugeklappt suchen: aufgeklappt rollt das Blatt das Suchfeld bei vielen Ordnern hinaus
            time.sleep(.6); adb("input text ausbl"); time.sleep(1); foto("sicht_wahl_suche"); s = [k[1] for k in knoten()]
            if "Ausblick" not in s or "Kamera" in s: raise RuntimeError(f"Suche in der Auswahl stimmt nicht: {s}")
            adb("input keyevent 111"); time.sleep(.6); tipp("Ausblick", True); time.sleep(1.5); foto("sicht_wahl_an"); soll(True, "über die Übersicht zurückgeholt")
            if not suche(): raise RuntimeError("Suche findet zurückgeholte Bilder nicht")
            neu()
            b = finde("Bild 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Bild 2,"); tipp("Bild 3,"); tipp("Album", True); tipp("Neues Album"); time.sleep(1); adb("input text Leise"); tipp("Anlegen", True); time.sleep(2)
            neu(); tipp("Alben", True); time.sleep(2); tipp("Leise"); time.sleep(1.5); tipp("Menü", True); time.sleep(.6); tipp("Nicht in der Galerie zeigen"); time.sleep(1); braucht("Bild 3,"); zurueck(); time.sleep(1.5); foto("sicht_album"); soll(False, "Album herausgenommen")
            tipp("Alben", True); time.sleep(2.5)
            if any("Ordner Ausblick" in k[1] for k in knoten()): raise RuntimeError("Bilder aus dem Album stehen noch in ihrem Ordner")
            neu()
            tipp("Alben", True); time.sleep(2); halte("Leise", "Album auflösen"); tipp("Album auflösen"); time.sleep(.8); tipp("Auflösen", True); time.sleep(2); soll(True, "Album aufgelöst"); return "Ordner, Übersicht, Album und Auflösen"
        finally: adb("rm -r /sdcard/Pictures/Ausblick"); scan(); neu()
    def json_profil():
        """So steht es gespeichert, zum Nachlesen im Bericht"""
        import html, json
        run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30); t = subprocess.run(["adb", "shell", f"cat /data/data/{PKG}/shared_prefs/einstellungen.xml"], capture_output=True, text=True, timeout=60).stdout; run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30)
        m = re.search(r'name="profile">(.*?)</string>', t, re.S); l = json.loads(html.unescape(m.group(1))) if m else []; f = next((p for p in l if p.get("name") == "Feuer"), None)
        if not f or f["film"]["format"] != 5 or f["film"]["balken"] != 2 or not f["auto"]["ganz"] or not f["auto"]["ausklang"]: raise RuntimeError(f"Profil falsch gespeichert: {l}")
        return json.dumps(f, ensure_ascii=False)[:600]
    def profil_speichern(name):
        runter("Profil"); tipp("Profil"); time.sleep(1); foto("profil_blatt"); tipp("Jetzige Einstellungen speichern"); time.sleep(1); adb("input text " + name); time.sleep(.6); foto("profil_name"); tipp("Speichern", True); tipp("Überschreiben", True, 2, muss=False); braucht(f"„{name}“ ", 10)
    @schritt("Autoschnitt mit Profil: speichern, für neue Filme, ganzes Lied, UWQHD")
    def _():
        for i, f in enumerate(("0xA01818", "0x187818", "0x909090")): farbvideo(f"prof{i}", f, 9, -150 - i)
        lied("/tmp/Profillied.mp3", 124, .37, 230, 48); run("adb push /tmp/Profillied.mp3 /sdcard/Music/Profillied.mp3"); scan(); videos_waehlen(3); tipp("Format", True); time.sleep(1); chip("Ultrabreit 21:9", "Hoch 9:16", "Quadrat", "Quer 4:3"); time.sleep(1.5); foto("uwqhd"); runter("Andere Aufnahmen"); tipp("Andere Aufnahmen"); time.sleep(.6); tipp("Schnitt", True); time.sleep(.6)
        runter("Autoschnitt"); tipp("Autoschnitt"); time.sleep(1); erlauben(); time.sleep(1.5); lied_an("Profillied"); braucht("Beginnt sofort", 40); tipp("Ruhiger Ausklang"); b = finde("Länge des Films")[2]; adb(f"input tap {b[2] - 6} {(b[1] + b[3]) // 2}"); time.sleep(.8); foto("profil_auto"); braucht("das ganze Lied"); tipp("Los", True); braucht("Andere Version", 400); foto("profil_geschnitten"); t = finde("Stücke, ") or finde("Originalton"); wort = (t[0] or t[1]) if t else "?"; time.sleep(12)
        profil_speichern("Feuer"); tipp("Immer nehmen"); braucht("gilt ab jetzt", 6); time.sleep(4); runter("Profil „Feuer“"); braucht("Geladen"); foto("profil_da")
        tipp("Format", True); time.sleep(.8); chip("Quer 16:9", "Hoch 9:16", "Quadrat", "Ultrabreit"); time.sleep(.8); tipp("Schnitt", True); runter("Profil „Feuer“"); braucht("Danach geändert"); tipp("Profil „Feuer“"); time.sleep(1); braucht("auf jetzigen Stand bringen"); foto("profil_geaendert"); tipp("Feuer", True); braucht("ist geladen", 8); time.sleep(9); braucht("Geladen"); tipp("Schließen", True); time.sleep(1.5)
        # Ein neuer Film beginnt mit dem Profil
        videos_waehlen(2); runter("Profil „Feuer“"); braucht("Geladen"); j = json_profil(); tipp("Speichern", True); time.sleep(1.5); foto("profil_speichern"); braucht("Bildpunkte"); braucht("2560 × 1080"); zurueck(); time.sleep(.6)
        runter("Profil „Feuer“"); tipp("Profil „Feuer“"); time.sleep(1); runter("Profile verwalten"); tipp("Profile verwalten"); time.sleep(1); braucht("Gilt für jeden neuen Film"); foto("profile_verwalten"); tipp("Feuer"); time.sleep(1); foto("profil_eins"); run("adb logcat -c"); tipp("Profil löschen"); gemeldet("Profil gelöscht"); time.sleep(3); braucht("Einstellungen speichern oder laden"); tipp("Schließen", True); time.sleep(1)
        videos_waehlen(2); runter("Profil"); braucht("Einstellungen speichern oder laden"); tipp("Schließen", True); time.sleep(1); return f"{wort}; {j}"
    @schritt("Autoschnitt: Profil nimmt Übergang, Effekt, Format und Takt mit")
    def _():
        import json
        for i, f in enumerate(("0xA01818", "0x187818", "0x909090")): farbvideo(f"folge{i}", f, 9, -160 - i)
        lied("/tmp/Folgelied.mp3", 124, .37, 60, 48); run("adb push /tmp/Folgelied.mp3 /sdcard/Music/Folgelied.mp3"); scan(); videos_waehlen(3); tipp("Effekte", True); time.sleep(1); tipp("Zoom", True); time.sleep(.6); tipp("Format", True); time.sleep(.8); chip("Hoch 9:16", "Quer 16:9", "Quadrat"); time.sleep(.6); tipp("Schnitt", True); time.sleep(.6)
        profil_speichern("Folge"); time.sleep(3); tipp("Schließen", True); time.sleep(1); tipp("Als Entwurf behalten", muss=False); time.sleep(1.5)
        videos_waehlen(2); runter("Profil"); tipp("Profil"); time.sleep(1); tipp("Folge", True); braucht("ist geladen", 8); time.sleep(2); tipp("Effekte", True); time.sleep(1); foto("profil_folge"); tipp("Schließen", True); time.sleep(1); tipp("Als Entwurf behalten", muss=False); time.sleep(2)
        adb(f"am force-stop {PKG}"); run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30); q = f"/data/data/{PKG}/databases/galerie.db"; t = subprocess.run(["adb", "shell", f'sqlite3 {q} "select plan from film order by id desc limit 1"'], capture_output=True, text=True, timeout=60).stdout; pr = subprocess.run(["adb", "shell", f"cat /data/data/{PKG}/shared_prefs/einstellungen.xml"], capture_output=True, text=True, timeout=60).stdout; run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30)
        if "&quot;folge&quot;" not in pr or "&quot;hand&quot;:true" not in pr: raise RuntimeError("Übergänge fehlen im Profil")
        p = json.loads(t); s = json.dumps(p)
        if p.get("ha") is not True: raise RuntimeError("Übergänge kamen nicht mit: " + s[:600])
        u = [c["u"] if c["u"] >= 0 else p["ue"] for c in p["c"]]
        if u[1:] != [2] or p["fo"] != 1: raise RuntimeError(f"falscher Übergang oder falsches Format: {u}, {p['fo']}")
        neu(); videos_waehlen(2); runter("Profil"); tipp("Profil"); time.sleep(1); runter("Profile verwalten"); tipp("Profile verwalten"); time.sleep(1); tipp("Folge"); time.sleep(1); tipp("Profil löschen"); time.sleep(2); tipp("Schließen", True); time.sleep(1); return s[:500]
    @schritt("Autoschnitt auf mehrere Lieder, Film aus einem Ordner")
    def _():
        adb("rm -rf /sdcard/Movies/Reihe"); adb("mkdir -p /sdcard/Movies/Reihe")
        for i, f in enumerate(("0xA01818", "0x187818", "0x909090", "0xA08018")): farbvideo(f"mehr{i}", f, 9, -270 - i); adb(f"mv /sdcard/DCIM/Camera/mehr{i}.mp4 /sdcard/Movies/Reihe/")
        L = (("Reiheeins", 124, .37), ("Reihezwei", 100, .81), ("Reihedrei", 140, .22))
        for n, b, e in L: lied(f"/tmp/{n}.mp3", b, e, 22); run(f"adb push /tmp/{n}.mp3 /sdcard/Music/{n}.mp3")
        scan(); neu(); tipp("Alben", True); time.sleep(2); runter("Ordner Reihe"); tipp("Ordner Reihe"); time.sleep(1.5); tipp("Menü", True); tipp("Film daraus machen"); time.sleep(1); foto("reihe_film"); tipp("Autoschnitt"); time.sleep(3); erlauben(); time.sleep(1); lied_an("Reiheeins"); braucht("Beginnt sofort", 40); foto("lieder_auto")
        tipp("Mehrere Lieder"); time.sleep(1); braucht("Lieder im Film")
        for n in ("Reihezwei", "Reihedrei"): tipp("Noch ein Lied dazu"); time.sleep(1.5); lied_an(n); time.sleep(1.2)
        foto("lieder_blatt"); braucht("3. Reihedrei"); run("adb logcat -c"); tipp("3 Lieder nehmen"); gemeldet("3 Lieder sind verbunden", 200); braucht("Beginnt sofort", 60); braucht("3 Lieder"); foto("lieder_auto3"); tipp("Los", True); braucht("Andere Version", 400); foto("lieder_fertig"); t = run("adb logcat -d -s piks:I", 30)
        teile = [tuple(map(float, x)) for x in re.findall(r"([\d.]+) bis ([\d.]+)", re.search(r"Liedreihe: (.*)", t).group(1))]; time.sleep(12); run("adb logcat -c")
        try: film_holen("/tmp/reihe.mp4", 1500, "HD")   # der Emulator braucht je Stück bis zu 20 s
        except Exception as e: z = [x[:210] for x in run("adb logcat -d", 60).splitlines() if re.search(r"codec|c2\.|reclaim|lowmemory|oom|died|fatal|tombstone|killed| [EF] ", x, re.I) and "Accessib" not in x and "chatty" not in x]; open(f"{OUT}/kodierer.txt", "w").write("\n".join(z[-6000:])); raise
        run("true"); a, o, _ = schnitte("/tmp/reihe.mp4")
        # Jeder Schnitt liegt auf einer Bassdrum, die im Film wirklich zu hören ist, auch im zweiten und dritten Lied
        da_ = float(run("ffprobe -v error -show_entries format=duration -of csv=p=0 /tmp/reihe.mp4").split()[0]); neben = [round(1000 * min(abs(x - r) for r in o)) for x in a]
        if da_ < 48: raise RuntimeError(f"Film reicht nicht über alle Lieder: {da_}")
        if len(a) < 12 or sorted(neben)[int(len(neben) * .9)] > 45: raise RuntimeError(f"Schnitte neben dem Schlag: {neben}; " + " / ".join(re.findall(r"piks *: (.*)", t + run("adb logcat -d -s piks:I", 30))[-60:]) + f"; {a}")
        adb("rm -rf /sdcard/Movies/Reihe"); scan(); return f"{len(a)} Schnitte über {da_:.0f} s, neben dem Schlag höchstens {max(neben)} ms, Lieder {teile}"
    @schritt("PC: koppeln, abgleichen, hin und her senden")
    def _():
        """Gegen das echte PC-Programm (Zweig pc), verbunden über „adb forward“ statt WLAN"""
        import hashlib, json, urllib.request
        jar = os.environ.get("PIKS_PC", "")
        if not os.path.exists(f"{jar}/piks.jar"): raise RuntimeError("PC-Programm fehlt: " + jar)
        q = f"/data/data/{PKG}/databases/galerie.db"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=90).stdout.strip(); O = "/tmp/pc"
        def vor_pc(): run("adb forward tcp:47817 tcp:47817")
        def als_root(sql):
            run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30); vor_pc()
            try: return geraet(f'sqlite3 {q} "{sql}"')
            finally: run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30); vor_pc()
        run(f"rm -rf {O}; mkdir -p {O}/daten {O}/bilder {O}/filme; cp /tmp/m/kam/*.jpg {O}/bilder/"); jetzt = time.strftime("%Y:%m:%d %H:%M:%S")
        run(f"convert {HIER}/testbilder/see.jpg -flip /tmp/vom-handy.jpg; exiftool -q -overwrite_original '-DateTimeOriginal={jetzt}' /tmp/vom-handy.jpg; adb push /tmp/vom-handy.jpg /sdcard/DCIM/Camera/vom-handy.jpg; ffmpeg -y -loglevel error -f lavfi -i testsrc2=size=1280x720:rate=30:duration=20 -vf noise=alls=40:allf=t -c:v libx264 -preset veryfast -crf 20 -pix_fmt yuv420p {O}/bilder/vom-pc.mp4", 200); scan()
        json.dump({"ordner": [f"{O}/bilder"], "filmOrdner": f"{O}/filme"}, open(f"{O}/daten/merk.json", "w"))
        log = open(f"{OUT}/pc.txt", "w"); vor_pc()
        def pc_an(): return subprocess.Popen(["java", f"-Dpiks.daten={O}/daten", f"-Dpiks.programm={jar}", "-Dpiks.handy=127.0.0.1:47817", "-cp", f"{jar}/piks.jar", "de.gansklebrig.piks.pc.HauptKt", "--kein-fenster", "--port", "8791", "--geheim", "test"], stdout=log, stderr=log)
        def api(p, **d):
            with urllib.request.urlopen(urllib.request.Request(f"http://127.0.0.1:8791/api/{p}", json.dumps(d).encode(), {"X-Piks": "test"}), timeout=60) as r: return json.loads(r.read() or b"null")
        def stand():
            with urllib.request.urlopen("http://127.0.0.1:8791/strom?g=test", timeout=20) as r:
                for z in r:
                    if z.startswith(b"data: "): return json.loads(z[6:])
        def warte(was, f, t=60):
            ende = time.time() + t
            while time.time() < ende:
                try:
                    w = f()
                    if w: return w
                except OSError: pass
                time.sleep(1)
            raise RuntimeError(f"nicht eingetreten: {was}; Stand {json.dumps((stand() or {}).get('handy'), ensure_ascii=False)[:500]}")
        p = pc_an()
        try:
            warte("PC liest seine Ordner", lambda: len(api("bestand")["l"]) >= 20 and not stand()["lesen"], 120); warte("PC hat Gesichter", lambda: api("erkannt")["personen"] and not stand()["erkannt"]["text"], 240); nr = lambda: {x[2]: x[0] for x in api("bestand")["l"]}
            ids = nr(); api("fav", ids=[ids["berge.jpg"], ids["see.jpg"]], an=True); api("album", name="Vom PC", ids=[ids["berge.jpg"], ids["vom-pc.mp4"]]); neu(); time.sleep(3)
            api("profil", name="Vom PC", film={"format": 5, "balken": 2}, auto={"stil": 2, "ganz": True}); videos_waehlen(2); profil_speichern("VomHandy"); time.sleep(3); tipp("Schließen", True); time.sleep(1); neu(); time.sleep(2)
            tipp("Menü", True); foto("pc_menue"); tipp("Mein PC"); time.sleep(2); foto("pc_code"); code = next(k[1] for k in knoten() if k[1].startswith("Code "))[5:].replace(" ", ""); api("handy/koppeln", code=code, adresse=""); warte("gekoppelt", lambda: stand()["handy"]["da"]); braucht("Verbunden mit", 20); warte("erster Abgleich", lambda: stand()["handy"]["zuletzt"], 90); time.sleep(2); foto("pc_verbunden"); warte("Profil vom Handy ist am PC", lambda: {"Vom PC", "VomHandy"} <= {x.get("name") for x in api("merk")["profile"]}, 40); zurueck(); time.sleep(1)
            # Handy → PC: das neueste Foto schicken
            bild(); time.sleep(.6); mitte(); tipp("Details", True); braucht("vom-handy.jpg"); zurueck(); time.sleep(.6)
            if not da("Mehr", 1): mitte()
            run("adb logcat -c"); tipp("Mehr", True); runter("An den PC senden"); foto("pc_mehr"); tipp("An den PC senden"); z = f"{O}/filme/Vom Handy/vom-handy.jpg"; warte("Foto kommt am PC an", lambda: os.path.exists(z), 90); foto("pc_gesendet")
            if open(z, "rb").read() != open("/tmp/vom-handy.jpg", "rb").read(): raise RuntimeError("Foto ist nicht Byte für Byte gleich")
            gemeldet("Eine Datei ist am PC angekommen", 20)
            # jetzt liegt es auf beiden: Der Favorit vom Handy gilt auch am PC
            if not da("Favorit", 1): mitte()
            tipp("Favorit", True); warte("Favorit vom Handy ist am PC", lambda: nr()["vom-handy.jpg"] in api("merk")["fav"], 60)
            # PC → Handy: ein Video, danach Album und Momente
            g = os.path.getsize(f"{O}/bilder/vom-pc.mp4"); api("handy/senden", ids=[ids["vom-pc.mp4"], ids["berge.jpg"]]); warte("Video auf dem Handy", lambda: stand()["handy"]["wartet"] == 0, 180); time.sleep(4); foto("pc_empfangen"); s = geraet("sha256sum /sdcard/Movies/Piks/vom-pc.mp4").split(" ")[0]
            if s != hashlib.sha256(open(f"{O}/bilder/vom-pc.mp4", "rb").read()).hexdigest(): raise RuntimeError("Video ist nicht gleich: " + geraet("ls -la /sdcard/Movies/Piks/"))
            if "berge" in geraet("ls /sdcard/Pictures/Piks/"): raise RuntimeError("Schon Vorhandenes ist doppelt")
            api("momente", id=ids["vom-pc.mp4"], l=[{"zeit": 4000, "art": 0, "drop": True, "wo": 0}]); wer = next(x["id"] for x in api("erkannt")["personen"] if ids["p0.jpg"] in x["l"]); vorher = next(x["name"] for x in api("erkannt")["personen"] if x["id"] == wer); api("person/name", id=wer, name="Barack H"); a0 = stand()["handy"]["zuletzt"]; api("handy/jetzt"); warte("zweiter Abgleich", lambda: stand()["handy"]["zuletzt"] > a0 and not stand()["handy"]["text"], 60); time.sleep(3)
            namen = lambda: als_root("select name from person where weg=0 and name<>''").splitlines(); n = namen(); f = als_root("select count(*) from fav"); al = als_root("select a.name, count(*) from album a join albumbild b on a.id=b.album group by a.id"); m = als_root("select zeit, aufdrop from moment where zeit=4000")
            if "Vom PC|2" not in al or "4000|1" not in m or int(f) < 3 or "Barack H" not in n: raise RuntimeError(f"am Handy: Alben {al}, Momente {m}, Favoriten {f}, Personen {n}, am PC hieß sie {vorher!r}, Fragen {stand()['handy']['fragen']}")
            videos_waehlen(2); runter("Profil"); tipp("Profil"); time.sleep(1); foto("pc_profile"); braucht("Vom PC"); tipp("Vom PC"); braucht("ist geladen", 8); time.sleep(4); tipp("Schließen", True); time.sleep(1)
            # wieder zurück, damit die anderen Schritte denselben Stand finden; dabei zeigt sich, dass Umbenennen und Wegnehmen wandern
            warte("wieder verbunden", lambda: stand()["handy"]["verbunden"], 60); api("person/name", id=wer, name="Barack"); api("fav", ids=[ids["berge.jpg"], ids["see.jpg"]], an=False); a0 = stand()["handy"]["zuletzt"]; api("handy/jetzt"); warte("dritter Abgleich", lambda: stand()["handy"]["zuletzt"] > a0 and not stand()["handy"]["text"], 60); time.sleep(3); f2 = als_root("select count(*) from fav"); n2 = namen()
            if int(f2) != int(f) - 2 or "Barack" not in n2: raise RuntimeError(f"Wegnehmen oder Umbenennen wandert nicht: Favoriten {f} → {f2}, Personen {n2}")
            # Handy weg und wieder da, dann am Handy trennen
            warte("wieder verbunden", lambda: stand()["handy"]["verbunden"], 60); adb("input keyevent HOME"); warte("Handy hört nicht mehr zu", lambda: not stand()["handy"]["verbunden"], 30); neu(); warte("von selbst wieder verbunden", lambda: stand()["handy"]["verbunden"], 40); tipp("Menü", True); braucht("Verbunden mit"); tipp("Mein PC"); tipp("Verbindung trennen"); foto("pc_trennen"); tipp("Trennen", True); time.sleep(2); zurueck(0 if da("Galerie", 1) else 1); tipp("Menü", True); tipp("Mein PC"); braucht("Gilt noch"); warte("PC merkt die Trennung", lambda: not stand()["handy"]["da"], 60); return f"am PC hieß sie vorher {vorher!r}, Personen am Handy {n}, Video {g // 1000} kB"
        finally:
            p.kill(); log.close(); run(f"cat {O}/daten/*.log {O}/daten/protokoll* >> {OUT}/pc.txt"); run("adb forward --remove tcp:47817"); adb("rm -f /sdcard/Movies/Piks/vom-pc.mp4 /sdcard/DCIM/Camera/vom-handy.jpg"); scan()
    @schritt("OneDrive: Anzeige mit erfundenem Stand (nur im Testbau)")
    def _():
        adb(f"am force-stop {PKG}"); adb(f"am start -W -n {PKG}/.MainActivity --ez wolke_probe true"); time.sleep(5); foto("A_wolke_raster"); braucht("nicht in OneDrive"); b = next(k for k in knoten() if k[1].endswith("nicht in OneDrive"))[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Mehr", True); runter("Online-Freigabe ausschalten"); foto("freigabe_aus"); tipp("Online-Freigabe ausschalten"); time.sleep(8); tipp("Menü", True); time.sleep(1); foto("menue"); tipp("in OneDrive gesichert"); time.sleep(1.5); foto("A_wolke"); braucht("in OneDrive gesichert"); k = finde("Noch nicht gesichert")
        tipp("Noch nicht gesichert", True); time.sleep(1.5); foto("wolke_offen"); braucht("Bild "); zurueck(); tipp("In OneDrive gesichert", True); time.sleep(1.5); foto("wolke_sicher"); braucht("Bild "); zurueck(); tipp("Im Raster markieren"); zurueck(); time.sleep(1); foto("wolke_ohne_marke")
        if da("nicht in OneDrive", 1): raise RuntimeError("Marke lässt sich nicht abschalten")
        tipp("Menü", True); time.sleep(1); tipp("in OneDrive gesichert"); time.sleep(1); tipp("Im Raster markieren"); zurueck(); tipp("Alben", True); time.sleep(2); runter("fast gleiche und unscharfe"); tipp("fast gleiche und unscharfe"); time.sleep(4); foto("aufraeumen_wolke"); braucht("Schon in OneDrive")
        tipp("Schon in OneDrive"); time.sleep(1); runter("Fehlendes hochladen"); tipp("Fehlendes hochladen"); time.sleep(1.5); braucht("Ziel in OneDrive"); foto("hochladen_frage"); tipp("Alles Fehlende"); braucht("Es fehlt nichts", 120); foto("hochgeladen"); braucht("Ohne Online-Freigabe")   # das gesperrte Bild blieb hier
        tipp("Ohne Online-Freigabe", True); time.sleep(1.5); b = finde("Bild 1,")[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2
        if da("Bild 2,", 1): raise RuntimeError("mehr gesperrt als gewählt")
        adb(f"input swipe {x} {y} {x} {y} 700"); time.sleep(1); tipp("Mehr", True); runter("Online-Freigabe einschalten"); foto("freigabe_ein"); tipp("Online-Freigabe einschalten"); time.sleep(1.5); zurueck(); time.sleep(1); runter("Fehlendes hochladen"); tipp("Fehlendes hochladen"); braucht("Alles Fehlende"); zurueck()
        runter("Von OneDrive abmelden"); tipp("Von OneDrive abmelden"); time.sleep(1); foto("wolke_abgemeldet"); braucht("Mit OneDrive verbinden"); neu()
        if da("nicht in OneDrive", 1): raise RuntimeError("Probe-Stand überlebt den Neustart")
    offen = []
    def dienst_an():
        while offen: offen.pop().zu()
        sys.path.insert(0, HIER); sys.dont_write_bytecode = True; import onedrive_nachbau as od
        T = f"{HIER}/testbilder/"; d = od.fuellen(od.Dienst("/tmp/od"), [T + x + ".jpg" for x in ("see", "berge", "wald", "nebel", "sterne", "herbst")], [f"/tmp/m/kam/{x}.jpg" for x in ("mond", "konzert")]); offen.append(d)
        run("adb reverse tcp:8099 tcp:8099"); return d
    def mit_dienst(): adb(f"am force-stop {PKG}"); adb(f"am start -W -n {PKG}/.MainActivity --es wolke_dienst http://127.0.0.1:8099"); time.sleep(4); tipp("OneDrive", True)
    def dienst_aus(d):
        if d.fehler: raise RuntimeError("OneDrive-Dienst beanstandet: " + "; ".join(sorted(set(d.fehler)))[:400])
        tipp("Menü", True); tipp("Stand, Hochladen und Konto"); runter("Von OneDrive abmelden"); tipp("Von OneDrive abmelden"); time.sleep(1); zurueck(); time.sleep(1); braucht("Mit OneDrive verbinden")
    @schritt("OneDrive-Reiter: Bilder zeigen, ansehen, holen, teilen")
    def _():
        neu(); tipp("OneDrive", True); time.sleep(1); foto("A_online_leer"); braucht("Mit OneDrive verbinden")
        d = dienst_an(); mit_dienst(); braucht("Bild 2,", 90); time.sleep(4); foto("A_online"); braucht("Nur online, gewählt"); k = finde("Video 1,", t=3) or finde("Bild 1,")
        if "21. November 2026" not in k[1]: raise RuntimeError("falsche Reihenfolge: " + k[1])
        tipp("Alles", True); time.sleep(2); foto("A_online_alles"); k = next(x for x in knoten() if re.match(r"Bild 1,", x[1]))
        if "19. Dezember 2026" not in k[1]: raise RuntimeError("„Alles“ zeigt nicht, was auch am Handy liegt: " + k[1])
        tippen(k[2]); time.sleep(3); mitte(); tipp("Details", True); braucht("Liegt auch auf dem Handy"); zurueck(2); time.sleep(1); tipp("Nur online"); time.sleep(2)
        # Bild: groß, Einzelheiten, aufs Handy holen – Byte für Byte gleich
        tipp("Bild 2,"); time.sleep(3); braucht("Bild im Vollbild"); foto("A_online_voll"); mitte(); foto("A_online_knoepfe"); braucht("Aufs Handy"); tipp("Details", True); braucht("Ordner in OneDrive"); foto("online_details"); braucht("Album ä"); braucht("Nicht auf dem Handy"); zurueck()
        tipp("Aufs Handy", True); braucht("unverändert in voller Qualität", 30); foto("online_geholt"); time.sleep(3); f = adb("ls /sdcard/Pictures/OneDrive/").split()
        if len(f) != 1: raise RuntimeError("nicht gespeichert: " + str(f))
        hier = next(p for x, p in d.dinge if x["name"] == f[0]); run(f"adb pull /sdcard/Pictures/OneDrive/{f[0]} /tmp/geholt.jpg")
        if open("/tmp/geholt.jpg", "rb").read() != open(hier, "rb").read(): raise RuntimeError("Kopie ist nicht gleich")
        if not da("Bild im Vollbild", 3): raise RuntimeError("Vollbild ist nach dem Holen weg")
        if not da("Details", 1): mitte()
        tipp("Details", True); braucht("Liegt auch auf dem Handy"); zurueck()
        tipp("Teilen", True); time.sleep(4); foto("online_teilen"); t = adb("dumpsys activity activities"); zurueck()
        if "hooser" not in t: raise RuntimeError("Teilen öffnet nichts")
        zurueck(2 if da("im Vollbild", 2) else 0); time.sleep(1)
    @schritt("Tresor: Passwort, Verschlüsselung, Video, Sicherung in OneDrive, zurückholen")
    def _():
        D = f"/data/data/{PKG}/files/tresor"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=60).stdout.strip()
        def als_root(f):
            run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30)
            try: return f()
            finally: run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30); run("adb reverse tcp:8099 tcp:8099")
        def eintippen(t): adb(f"input text {t}"); time.sleep(.6)
        def los(): adb(f"am force-stop {PKG}"); adb(f"am start -W -n {PKG}/.MainActivity --es wolke_dienst http://127.0.0.1:8099 --ez wolke_schreiben true"); time.sleep(4)
        def oeffnen(pw="Feuer1234"): tipp("Alben", True); time.sleep(1.5); runter("Gelöschtes bleibt"); tipp("Tresor", True); braucht("Tresor öffnen"); time.sleep(.6); eintippen(pw); tipp("Öffnen", True)
        run(f"ffmpeg -y -loglevel error -f lavfi -i testsrc2=size=640x360:rate=30:duration=9 -f lavfi -i sine=frequency=500:duration=9 -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time={vor(-400)} /tmp/geheim.mp4; adb push /tmp/geheim.mp4 /sdcard/DCIM/Camera/geheim.mp4"); run("convert /tmp/m/kam/mond.jpg -strip -flop -set comment GEHEIMESBILD /tmp/geheim.jpg; adb push /tmp/geheim.jpg /sdcard/DCIM/Camera/geheim.jpg"); scan()
        d = dienst_an(); d.hoch = True; d.dazu("frueher.jpg", open("/tmp/geheim.jpg", "rb").read(), "image/jpeg", ordner="Bilder/Eigene Aufnahmen", photo={"takenDateTime": "2026-12-19T22:00:00Z"})
        # Der Schritt davor ist noch angemeldet; dieses OneDrive ist aber ein neues. Erst abmelden, sonst fragt Piks zu Recht nur nach Änderungen.
        los(); tipp("OneDrive", True); time.sleep(2)
        if not da("Mit OneDrive verbinden", 2): dienst_aus(d)
        los(); tipp("OneDrive", True); braucht("Bild 2,", 90); time.sleep(5); tipp("Galerie", True); time.sleep(1.5)
        n = next(k for k in knoten() if k[1].startswith("Video 1,")); tippen(n[2]); time.sleep(1); mitte(); time.sleep(1); mitte(); time.sleep(.6); tipp("Mehr", True); runter("In den Tresor"); tipp("In den Tresor"); tipp("Verstanden", True); braucht("Passwort für den Tresor"); time.sleep(.6); eintippen("Feuer1234"); foto("tresor_anlegen"); tipp("Noch einmal", True); eintippen("Feuer123"); tipp("Tresor anlegen", True); braucht("Eingaben sind verschieden"); eintippen("4"); run("adb logcat -c"); tipp("Tresor anlegen", True); time.sleep(4); erlauben(); gemeldet("Im Tresor", 30)
        if adb("ls /sdcard/DCIM/Camera/").count("geheim.mp4"): raise RuntimeError("Original liegt noch da")
        # zweite Datei: der Tresor ist wieder zu und fragt; ein falsches Passwort kommt nicht hinein; die offene Kopie in OneDrive wird gemeldet
        los(); suche = adb("content query --uri content://media/external/images/media --projection _id:_display_name:datetaken --where \"_display_name=\\'geheim.jpg\\'\""); alle = [k for k in knoten() if k[1].startswith("Bild 1,")]; ziel = None
        for k in range(1, 16):
            if not da(f"Bild {k},", 2): continue   # dazwischen stehen auch Videos
            tipp(f"Bild {k},"); time.sleep(1.2); mitte(); tipp("Details", True); time.sleep(1); g = da("geheim.jpg", 2); zurueck()
            if g: ziel = k; break
            zurueck(); time.sleep(.8)
        if ziel is None: raise RuntimeError("Testbild nicht in der Galerie: " + suche[:200])
        time.sleep(.6)
        if not da("Mehr", 1): mitte()
        tipp("Mehr", True); runter("In den Tresor"); tipp("In den Tresor"); time.sleep(3)
        if da("Tresor öffnen", 1): raise RuntimeError("Beim Hineinlegen wird nach dem Passwort gefragt")
        time.sleep(1); erlauben(); time.sleep(3); warnung = da("offen in OneDrive", 8); foto("tresor_warnung")
        if not warnung:
            def nachsehen():
                run("adb shell am force-stop " + PKG); [run(f"adb pull /data/data/{PKG}/databases/galerie.db{x} /tmp/g.db{x}") for x in ("", "-wal", "-shm")]; import sqlite3; c = sqlite3.connect("/tmp/g.db"); g = os.path.getsize("/tmp/geheim.jpg")
                return f"Größe {g}, online {c.execute('SELECT count(*) FROM online').fetchone()}, davon so groß {c.execute('SELECT ding,name,groesse,hash FROM online WHERE groesse=? OR name=?', (g, 'frueher.jpg')).fetchall()}, wolke {c.execute('SELECT * FROM wolke WHERE groesse=?', (g,)).fetchall()}, Einstellungen " + run(f"adb shell cat /data/data/{PKG}/shared_prefs/wolke.xml")[:500].replace("probe", "")
            raise RuntimeError("Die offene Kopie in OneDrive wird nicht gemeldet: " + als_root(nachsehen))
        braucht("Eigene Aufnahmen"); tipp("Später", True); time.sleep(1)
        def pruefen():
            l = geraet(f"ls {D}").split(); k = [geraet(f"head -c 8 {D}/{f}") for f in l if f.endswith((".piks", ".brief"))]; offen_ = geraet(f"grep -l -a -e GEHEIMESBILD -e ftyp -e geheim {D}/* /data/data/{PKG}/databases/galerie.db"); return l, k, offen_
        l, k, klar = als_root(pruefen)
        if k != ["PIKSAFE1"] * 2 or f"{D}/" in klar: raise RuntimeError(f"nicht verschlüsselt: {l} {k} {klar}")
        if sum(f.endswith(".brief") for f in l) != 1: raise RuntimeError(f"Ohne Passwort Hineingelegtes fehlt: {l}")
        los(); oeffnen("falsch99"); braucht("Das Passwort stimmt nicht", 10); foto("tresor_falsch"); eintippen("Feuer1234"); tipp("Öffnen", True); time.sleep(6); braucht("Video 1,"); braucht("Bild 2,"); l = als_root(pruefen)[0]
        if any(f.endswith((".brief", ".briefschl")) for f in l) or sum(f.endswith(".piks") for f in l) != 2: raise RuntimeError(f"Nicht einsortiert: {l}")
        tipp("Video 1,"); time.sleep(1.5); mitte(); time.sleep(4); mitte(); z = [x[0] for x in knoten() if re.fullmatch(r"0:\d\d", x[0])]
        if not z or z[0] == "0:00": raise RuntimeError("Das Video aus dem Tresor läuft nicht: " + str(z))
        zurueck(); time.sleep(1)
        if da("Herausholen", 1): zurueck(); time.sleep(1)
        # Ab Werk wird nichts hochgeladen; eingeschaltet nur Verschlüsseltes
        if d.offen: raise RuntimeError("Tresor wurde ungefragt hochgeladen")
        tipp("Menü", True); braucht("wird nie hochgeladen"); wlan(); tipp("Sicherung in OneDrive"); time.sleep(.8); tipp("In einen eigenen Ordner sichern"); braucht("verschlüsselt in OneDrive gesichert", 90); oben = [(x["name"], open(p, "rb").read()) for x, p in d.dinge if "/Piks/Tresor/" in x["parentReference"]["path"]]
        if len(oben) != 3 or sum(b[:8] == b"PIKSAFE1" for _, b in oben) != 2 or any(w in b for _, b in oben for w in (b"GEHEIMESBILD", b"geheim", b"Feuer1234")): raise RuntimeError(f"Sicherung stimmt nicht: {[(x, len(b)) for x, b in oben]}")
        # Neues Handy: Tresor und Einstellungen weg, dazu eine Datei aus der Zeit vor dem Passwort
        adb(f"am force-stop {PKG}"); als_root(lambda: geraet(f"rm -rf {D} /data/data/{PKG}/shared_prefs/tresor.xml")); los(); tipp("Alben", True); time.sleep(1.5); runter("Gelöschtes bleibt"); tipp("Tresor", True); braucht("Früheren Tresor zurückholen"); zurueck(1); time.sleep(.8)
        if not da("Früheren Tresor", 1): tipp("Tresor", True); braucht("Früheren Tresor zurückholen")
        foto("tresor_neu"); tipp("Früheren Tresor zurückholen"); braucht("Passwort dieser Sicherung", 30); time.sleep(.6); eintippen("Feuer1234"); tipp("Zurückholen", True); braucht("2 Dateien sind zurück im Tresor", 60); time.sleep(2); braucht("Bild 2,"); braucht("Video 1,")
        def alt():
            q = f"/data/data/{PKG}/databases/galerie.db"; geraet(f"cp /sdcard/DCIM/Camera/mond.jpg {D}/alt.jpg || cp $(ls /sdcard/DCIM/Camera/*.jpg | head -1) {D}/alt.jpg"); n = geraet(f"stat -c %s {D}/alt.jpg"); geraet(f"sqlite3 {q} \"insert into tresor(datei,name,pfad,datum,mime,art,b,h,groesse,dauer) values('{D}/alt.jpg','alt.jpg','DCIM/Camera',1,'image/jpeg',0,10,10,{n},0);\""); geraet(f"chown -R $(stat -c %u:%g {q}) {D} /data/data/{PKG}/databases; restorecon -R /data/data/{PKG}"); return n
        adb(f"am force-stop {PKG}"); als_root(alt); los(); oeffnen(); time.sleep(5); braucht("Bild 2,"); l, k, klar = als_root(pruefen)
        if len(k) != 3 or "alt.jpg" in l: raise RuntimeError(f"Alte Tresordatei nicht verschlüsselt: {l}")
        los(); oeffnen(); time.sleep(3); tipp("Bild 2,"); time.sleep(1.5); mitte(); tipp("Herausholen", True); time.sleep(5); run("rm -f /tmp/zurueck.jpg; adb pull /sdcard/DCIM/Camera/geheim.jpg /tmp/zurueck.jpg")
        if not os.path.exists("/tmp/zurueck.jpg") or open("/tmp/zurueck.jpg", "rb").read() != open("/tmp/geheim.jpg", "rb").read(): raise RuntimeError("Herausgeholtes Bild ist nicht Byte für Byte gleich")
        time.sleep(1); foto("freigabe_tresor"); los(); tipp("OneDrive", True); time.sleep(8); tipp("Menü", True); tipp("Stand, Hochladen und Konto"); time.sleep(1.5); foto("freigabe_stand"); braucht("Ohne Online-Freigabe")
        if d.fehler: raise RuntimeError("OneDrive-Dienst beanstandet: " + "; ".join(sorted(set(d.fehler)))[:400])
        adb(f"am force-stop {PKG}"); adb("rm -f /sdcard/DCIM/Camera/geheim*"); scan(); los(); tipp("OneDrive", True); time.sleep(1); dienst_aus(d); return f"verschlüsselt: {len(k)} Dateien, in OneDrive {[x for x, _ in oben]}"
    @schritt("Ordner im Tresor: ganzer Ordner hinein, ordnen, sichern, heraus")
    def _():
        D = f"/data/data/{PKG}/files/tresor"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=60).stdout.strip()
        def als_root(f):
            run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30)
            try: return f()
            finally: run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30); run("adb reverse tcp:8099 tcp:8099")
        def los(): adb(f"am force-stop {PKG}"); adb(f"am start -W -n {PKG}/.MainActivity --es wolke_dienst http://127.0.0.1:8099 --ez wolke_schreiben true --ez tresor_bild true"); time.sleep(4)
        def oeffnen(): tipp("Alben", True); time.sleep(1.5); runter("Gelöschtes bleibt"); tipp("Tresor", True); braucht("Tresor öffnen"); time.sleep(.6); adb("input text Feuer1234"); time.sleep(.6); tipp("Öffnen", True); time.sleep(3)
        def halte(s): b = finde(s)[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); time.sleep(1.2)
        P = "/sdcard/Pictures/Lagerfeuer"; adb(f"am force-stop {PKG}"); als_root(lambda: geraet(f"rm -rf {D} /data/data/{PKG}/shared_prefs/tresor.xml")); adb(f"mkdir -p {P}/Nacht")
        for i, z in enumerate(("eins.jpg", "zwei.jpg", "Nacht/drei.jpg")): run(f"convert {HIER}/testbilder/see.jpg -resize {620 + i * 30}x /tmp/lf{i}.jpg; adb push /tmp/lf{i}.jpg {P}/{z}")
        scan(); d = dienst_an(); d.hoch = True; los()
        try:
            tipp("Alben", True); time.sleep(2); runter("Ordner Lagerfeuer"); halte("Ordner Lagerfeuer"); foto("tf_halten"); tipp("Ganzen Ordner in den Tresor"); time.sleep(1); tipp("Verstanden", True, 2, muss=False); braucht("mindestens 6 Zeichen")
            for w in ("mindestens 6 Zeichen", "Noch einmal"): tipp(w); adb("input text Feuer1234"); time.sleep(.6)
            tipp("Tresor anlegen", True); time.sleep(4); erlauben(); time.sleep(4)
            if adb(f"find {P} -type f").strip(): raise RuntimeError("Originale liegen noch da: " + adb(f"find {P} -type f"))
            los(); oeffnen(); foto("tf_tresor"); braucht("Lagerfeuer, 3")
            if da("Bild 1,", 1): raise RuntimeError("Bilder aus dem Ordner liegen auch lose im Tresor")
            tipp("Lagerfeuer, 3"); time.sleep(1.5); foto("tf_ordner"); braucht("Nacht, 1"); braucht("Bild 2,")
            if da("Bild 3,", 1): raise RuntimeError("Unterordner ist nicht getrennt")
            # ein Bild in einen neuen Ordner, danach steht man noch im selben Ordner und der Tresor ist offen
            halte("Bild 1,"); foto("tf_auswahl"); tipp("Ordner", True); foto("tf_wohin"); tipp("Neuer Ordner"); time.sleep(1); adb("input text Eigenes"); tipp("Anlegen", True); time.sleep(2.5); foto("tf_verschoben"); braucht("Nacht, 1"); braucht("Bild 1,")
            if da("Bild 2,", 1): raise RuntimeError("Verschobenes Bild steht noch da")
            zurueck(); time.sleep(1.2); braucht("Eigenes, 1"); braucht("Lagerfeuer, 2"); foto("tf_zwei"); halte("Eigenes, 1"); foto("tf_menue"); tipp("Umbenennen"); time.sleep(1); adb("input keyevent KEYCODE_MOVE_END"); adb("input text Neu"); tipp("Umbenennen", True); time.sleep(2); braucht("EigenesNeu, 1")
            # Sicherung samt Ordnern, dann alles weg wie auf einem neuen Handy
            tipp("Menü", True); tipp("Sicherung in OneDrive"); time.sleep(.8); tipp("In einen eigenen Ordner sichern"); braucht("verschlüsselt in OneDrive gesichert", 60); oben = [(x["name"], open(p, "rb").read()) for x, p in d.dinge if "/Piks/Tresor/" in x["parentReference"]["path"]]
            if sum(n.startswith("ordnung-") for n, _ in oben) != 1 or any(b"Lagerfeuer" in b or b"Eigenes" in b or b"piks-ordnung" in b for _, b in oben): raise RuntimeError(f"Ordnung nicht oder offen gesichert: {[n for n, _ in oben]}")
            adb(f"am force-stop {PKG}"); offen = als_root(lambda: (geraet(f"grep -rlE 'Lagerfeuer|EigenesNeu' {D}"), geraet(f"rm -rf {D} /data/data/{PKG}/shared_prefs/tresor.xml"))[0])
            if offen: raise RuntimeError("Ordnername steht offen auf dem Handy: " + offen)
            los(); tipp("Alben", True); time.sleep(1.5); runter("Gelöschtes bleibt"); tipp("Tresor", True); time.sleep(1)
            if not da("Früheren Tresor", 2): tipp("Tresor", True)
            tipp("Früheren Tresor zurückholen"); braucht("Passwort dieser Sicherung", 30); time.sleep(.6); adb("input text Feuer1234"); tipp("Zurückholen", True); braucht("3 Dateien sind zurück im Tresor", 60); time.sleep(3); foto("tf_zurueck"); braucht("Lagerfeuer, 2"); braucht("EigenesNeu, 1")
            # auflösen: das Bild liegt danach lose im Tresor; dann der ganze Ordner wieder an seinen Platz
            halte("EigenesNeu, 1"); tipp("Ordner auflösen"); time.sleep(2); braucht("Bild 1,"); halte("Lagerfeuer, 2"); tipp("Ganzen Ordner herausholen"); time.sleep(5); foto("tf_heraus"); da_ = sorted(adb(f"find {P} -type f").split())
            if len(da_) != 2 or not any("/Nacht/" in x for x in da_): raise RuntimeError(f"Ordner nicht am alten Platz: {da_}")
            if any(k[1].startswith("Lagerfeuer, ") for k in knoten()): raise RuntimeError("Leerer Ordner bleibt im Tresor stehen")
            run(f"adb pull {P}/Nacht/drei.jpg /tmp/lfz.jpg")
            if open("/tmp/lfz.jpg", "rb").read() != open("/tmp/lf2.jpg", "rb").read(): raise RuntimeError("nicht Byte für Byte gleich")
            los(); tipp("Alben", True); time.sleep(2); runter("Ordner Lagerfeuer"); braucht("Ordner Lagerfeuer"); return f"{[n for n, _ in oben]}, zurück: {da_}"
        finally:
            adb(f"am force-stop {PKG}"); adb(f"rm -r {P}"); als_root(lambda: geraet(f"rm -rf {D} /data/data/{PKG}/shared_prefs/tresor.xml")); scan(); los(); tipp("OneDrive", True); time.sleep(1); dienst_aus(d)
    @schritt("Tresor-Film: schneiden, bei geschlossenem Tresor fertig rechnen, Entwurf")
    def _():
        D = f"/data/data/{PKG}/files/tresor"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=60).stdout.strip(); P = "/sdcard/Pictures/Kammer"
        def als_root(f):
            run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30)
            try: return f()
            finally: run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30)
        def los(): adb(f"am force-stop {PKG}"); adb(f"am start -W -n {PKG}/.MainActivity --ez tresor_bild true"); time.sleep(4)
        def halte(s): b = finde(s)[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); time.sleep(1.2)
        def zum(): tipp("Alben", True); time.sleep(1.5); runter("Gelöschtes bleibt"); tipp("Tresor", True); time.sleep(1.5)
        def auf(): zum(); braucht("Tresor öffnen"); time.sleep(.6); adb("input text Feuer1234"); time.sleep(.6); tipp("Öffnen", True); time.sleep(6)
        weg_ = f"rm -rf {D} /data/data/{PKG}/shared_prefs/tresor.xml"; adb(f"am force-stop {PKG}"); als_root(lambda: geraet(weg_)); adb(f"mkdir -p {P}")
        for i, (f, t) in enumerate((("0xA01818", 400), ("0x187818", 800), ("0xA88C14", 1600))): run(f"ffmpeg -y -loglevel error -f lavfi -i \"color={f}:size=640x360:rate=30:duration=3\" -f lavfi -i \"sine=frequency={t}:duration=3\" -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time={vor(300 - i)} /tmp/kammer{i}.mp4; adb push /tmp/kammer{i}.mp4 {P}/kammer{i}.mp4", 90)
        scan(); los()
        try:
            zum(); tipp("mindestens 6 Zeichen"); adb("input text Feuer1234"); time.sleep(.6); tipp("Noch einmal"); adb("input text Feuer1234"); time.sleep(.6); tipp("Tresor anlegen", True); braucht("Der Tresor ist leer", 40); time.sleep(3); los(); adb("logcat -c")
            tipp("Alben", True); time.sleep(2); runter("Ordner Kammer"); halte("Ordner Kammer"); runter("Ganzen Ordner in den Tresor"); tipp("Ganzen Ordner in den Tresor"); time.sleep(1.5); tipp("Verstanden", True, 2, muss=False)
            for _i in range(8):
                time.sleep(3); erlauben()
                if not adb(f"find {P} -type f").strip(): break
            else: foto("tf_liegt"); raise RuntimeError("Die Originale liegen noch in der Galerie: " + str([k[1] for k in knoten()][:25]) + adb("logcat -d -s piks")[-900:])
            time.sleep(4); los(); auf(); braucht("Kammer, 3"); halte("Kammer, 3"); foto("tf_menue"); tipp("Film daraus machen"); time.sleep(1); tipp("Selbst schneiden"); time.sleep(4); foto("tf_film"); braucht("Stück 3,")
            adb("logcat -c"); tipp("Stück 1,"); time.sleep(1.5); tipp("Film-Vorschau"); time.sleep(2.5); foto("tf_spielt"); tipp("Film-Vorschau"); time.sleep(1)
            vorher = adb("ls /sdcard/Movies/Piks/ 2>/dev/null"); tipp("Speichern", True); tipp("Film speichern", True, nr=0); erlauben(); time.sleep(1.5); foto("tf_rechnet"); adb("input keyevent 3"); ende = time.time() + 300; n = []
            while time.time() < ende:
                time.sleep(12); n = als_root(lambda: geraet(f"ls {D}")).split()
                if sum(x.endswith(".piks") for x in n) == 4: break
            if sum(x.endswith(".piks") for x in n) != 4: raise RuntimeError("Film kam nicht im Tresor an: " + str(n) + adb("logcat -d -s piks")[-1500:])
            time.sleep(3); rest = als_root(lambda: geraet(f"ls /data/data/{PKG}/cache; cat /data/data/{PKG}/databases/galerie.db* | strings | grep -E '^.{{0,80}}geheim|kammer[0-9]' | cut -c1-90"))
            if any(x in rest for x in (".pcm", "film.mp4", "probe")): raise RuntimeError("Offene Reste: " + rest)
            if "geheim" not in rest: raise RuntimeError("Kein verschlüsselter Entwurf: " + rest)
            if adb("ls /sdcard/Movies/Piks/ 2>/dev/null") != vorher: raise RuntimeError("Der Film liegt offen in Movies")
            los(); tipp("Alben", True); time.sleep(2)
            if da("Angefangene Filme", 1): foto("tf_alben")
            los(); auf(); braucht("Kammer, 4"); foto("tf_tresor"); tipp("Menü", True); time.sleep(1); tipp("Angefangene Filme"); time.sleep(2); foto("tf_entwurf"); tipp("3 Stücke"); time.sleep(3); braucht("Stück 3,"); zurueck(); time.sleep(1); zurueck(); time.sleep(1)
            if not da("Kammer, 4", 3): los(); auf()
            tipp("Kammer, 4"); time.sleep(2); foto("tf_ordner"); halte("Video 1,"); tipp("Herausholen"); time.sleep(6); neu_ = [x.strip() for x in adb("ls -1 /sdcard/Movies/Piks/").splitlines() if x.strip() and x.strip() not in vorher]
            if len(neu_) != 1: raise RuntimeError(f"Herausgeholt: {neu_}")
            run(f"adb pull '/sdcard/Movies/Piks/{neu_[0]}' /tmp/tf.mp4", 60); lang = float(run("ffprobe -v error -show_entries format=duration -of csv=p=0 /tmp/tf.mp4").split()[0]); farben = []
            for t in (1.5, 4.5, 7.5): b = subprocess.run(f"ffmpeg -loglevel error -ss {t} -i /tmp/tf.mp4 -frames:v 1 -vf scale=1:1 -f rawvideo -pix_fmt rgb24 -", shell=True, capture_output=True).stdout; farben.append(tuple(b[:3]))
            import numpy as np
            a = mono("/tmp/tf.mp4"); hz = [round(float(np.argmax(np.abs(np.fft.rfft(a[int(t * 48000):int(t * 48000) + 24000])))) * 2) for t in (1.2, 4.2, 7.2)]
            if abs(lang - 9) > .4 or not all(abs(x - y) < 12 for x, y in zip(hz, (400, 800, 1600))) or any(sum(abs(x - y) for x, y in zip(f, g)) > 60 for f, g in zip(farben, ((160, 24, 24), (24, 120, 24), (168, 140, 20)))): raise RuntimeError(f"Film stimmt nicht: {lang} s, {hz} Hz, {farben}")
            return f"{lang} s, {hz} Hz, {farben}"
        finally: adb(f"am force-stop {PKG}"); adb(f"rm -r {P}"); als_root(lambda: geraet(weg_)); scan(); neu()
    @schritt("Tresor-Werkzeuge: Bearbeiten, Lichtspur, Musik, Rückwärts, Collage")
    def _():
        D = f"/data/data/{PKG}/files/tresor"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=60).stdout.strip(); P = "/sdcard/Pictures/Kammer"; W = "Feuer1234"
        def als_root(f):
            run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30)
            try: return f()
            finally: run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30)
        def los(): adb(f"am force-stop {PKG}"); adb(f"am start -W -n {PKG}/.MainActivity --ez tresor_bild true"); time.sleep(4)
        def halte(s): b = finde(s)[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); time.sleep(1.2)
        def zum(): tipp("Alben", True); time.sleep(1.5); runter("Gelöschtes bleibt"); tipp("Tresor", True); time.sleep(1.5)
        def auf(n): los(); zum(); braucht("Tresor öffnen"); time.sleep(.6); adb(f"input text {W}"); time.sleep(.6); tipp("Öffnen", True); time.sleep(6); braucht(f"Kammer, {n}"); tipp(f"Kammer, {n}"); time.sleep(2)
        def eins(n): auf(n); k = [k for k in knoten() if re.match(r"Video \d+, ", k[1] or k[0]) and "0:03" in (k[1] or k[0])]; tippen((k or [finde("Video 1,")])[-1][2]); time.sleep(1.5); mitte(); time.sleep(1); mitte()
        def zwei():   # die Nummern zählen Bilder mit
            v = [k for k in knoten() if re.match(r"Video \d+, ", k[1] or k[0])]; halte((v[0][1] or v[0][0]).split(",")[0] + ","); tippen(v[-1][2]); time.sleep(1); braucht("2 ausgewählt")
        def rechnet(s, t=20): run("adb logcat -c"); tipp("Speichern", True); return s and gemeldet(s, t)
        weg_ = f"rm -rf {D} /data/data/{PKG}/files/umkehr /data/data/{PKG}/shared_prefs/tresor.xml"; adb(f"am force-stop {PKG}"); als_root(lambda: geraet(weg_)); adb(f"mkdir -p {P}")
        for i, f in enumerate(("0xA01818", "0x187818")): run(f"ffmpeg -y -loglevel error -f lavfi -i \"color={f}:size=640x360:rate=30:duration=3\" -f lavfi -i \"sine=frequency={400 + 400 * i}:duration=3\" -c:v libx264 -g 30 -pix_fmt yuv420p -c:a aac -metadata creation_time={vor(300 - i)} /tmp/werk{i}.mp4; adb push /tmp/werk{i}.mp4 {P}/werk{i}.mp4", 90)
        run("ffmpeg -y -loglevel error -f lavfi -i anoisesrc=color=pink:duration=30:seed=5:amplitude=0.5 -c:a libmp3lame -b:a 192k -metadata title=Kammerlied /tmp/Kammerlied.mp3; adb push /tmp/Kammerlied.mp3 /sdcard/Music/Kammerlied.mp3"); scan(); los()
        offen = lambda: sorted(adb("find /sdcard/Movies /sdcard/Pictures /sdcard/DCIM -type f -not -path \"*/.thumbnails/*\"").split("\n"))
        try:
            zum(); tipp("mindestens 6 Zeichen"); adb(f"input text {W}"); time.sleep(.6); tipp("Noch einmal"); adb(f"input text {W}"); time.sleep(.6); tipp("Tresor anlegen", True); braucht("Der Tresor ist leer", 40); time.sleep(3); los()
            tipp("Alben", True); time.sleep(2); runter("Ordner Kammer"); halte("Ordner Kammer"); runter("Ganzen Ordner in den Tresor"); tipp("Ganzen Ordner in den Tresor"); time.sleep(1.5); tipp("Verstanden", True, 2, muss=False)
            for _i in range(8):
                time.sleep(3); erlauben()
                if not adb(f"find {P} -type f").strip(): break
            else: raise RuntimeError("Die Originale liegen noch in der Galerie")
            time.sleep(4); vorher = offen(); n = 2
            # 1. Video bearbeiten: Einzelbild, Lichtspur, Schwarzweiß
            eins(n); foto("tw_leiste"); tipp("Bearbeiten", True); time.sleep(3); foto("tw_schnitt"); run("adb logcat -c"); tipp("Einzelbild", True); gemeldet("Das Einzelbild liegt", 40); n += 1; time.sleep(7)   # die Meldung liegt über den Knöpfen
            tipp("Lichtspur", True); time.sleep(3); ende = time.time() + 90
            while time.time() < ende and da("entsteht", 1): time.sleep(2)
            foto("tw_spur"); rechnet("Die Lichtspur liegt als neues Foto", 40); n += 1; time.sleep(7); tipp("Farbe", True); filterwahl("Schwarzweiß"); rechnet("Das neue Video liegt im Tresor", 240); n += 1; time.sleep(1); foto("tw_danach")
            # 2. Musik dazu und die übrigen Seiten
            eins(n); foto("tw_eins"); tipp("Mehr", True); time.sleep(1); foto("tw_mehr"); tipp("Beste Momente"); time.sleep(3); foto("tw_moment"); zurueck(); time.sleep(1.5)
            if not da("Mehr", 2): mitte()
            tipp("Mehr", True); time.sleep(1); tipp("Musik dazu"); time.sleep(1.5); erlauben(); time.sleep(2); lied_an("Kammerlied"); braucht("Zu hören: 0:00,0"); foto("tw_musik"); rechnet(None); erlauben(); gemeldet("Das Video mit Musik liegt", 120); n += 1
            # 3. Film mit einem Stück rückwärts
            auf(n); foto("tw_ordner"); zwei(); tipp("Mehr", True); time.sleep(1); foto("tw_auswahl"); tipp("Film schneiden"); time.sleep(4); tipp("Stück 1,"); time.sleep(1); tipp("Tempo", True); time.sleep(.7); tipp("Rückwärts", True); braucht(", rückwärts", 90); foto("tw_rueck")
            tipp("Speichern", True); time.sleep(.8); run("adb logcat -c"); tipp("Film speichern", True, nr=0); erlauben(); gemeldet("Der Film liegt", 300); n += 1
            u = als_root(lambda: geraet(f"ls /data/data/{PKG}/files/umkehr; ls /data/data/{PKG}/cache"))
            if "g-" not in u or any(x in u for x in (".mp4", ".pcm", ".vor", ".roh")): raise RuntimeError("Zwischenfilm: " + u)
            auf(n); zurueck(); time.sleep(1); tipp("Menü", True); time.sleep(1); tipp("Angefangene Filme"); time.sleep(2); foto("tw_entwurf"); tipp("2 Stücke"); time.sleep(3); braucht(", rückwärts")
            # 4. Videocollage
            auf(n); zwei(); tipp("Mehr", True); time.sleep(1); tipp("Videocollage"); time.sleep(4); foto("tw_collage"); tipp("Speichern", True); time.sleep(1); tipp("HD", True, muss=False); run("adb logcat -c"); tipp("Film speichern", True); erlauben(); gemeldet("Die Videocollage liegt", 300); n += 1
            auf(n); foto("tw_fertig"); adb(f"am force-stop {PKG}"); jetzt = offen()
            if jetzt != vorher: raise RuntimeError("Liegt offen in der Galerie: " + str([x for x in jetzt if x not in vorher]))
            rest = als_root(lambda: geraet(f"ls /data/data/{PKG}/cache; ls {D} | grep -c piks; cat /data/data/{PKG}/databases/galerie.db* | strings | grep -E 'werk[0-9]' | cut -c1-90"))
            if any(x in rest for x in (".pcm", ".mp4", ".tmp", ".jpg", "werk")): raise RuntimeError("Offene Reste: " + rest)
            return f"{n} Dateien im Tresor, nichts davon in der Galerie"
        finally: adb(f"am force-stop {PKG}"); adb(f"rm -r {P} /sdcard/Music/Kammerlied.mp3"); als_root(lambda: geraet(weg_)); scan(); neu()
    @schritt("Mehrere Ordner in den Tresor: ohne Passwort, Titelbild")
    def _():
        D = f"/data/data/{PKG}/files/tresor"; geraet = lambda b: subprocess.run(["adb", "shell", b], capture_output=True, text=True, timeout=60).stdout.strip()
        def als_root(f):
            run("adb root", 20); time.sleep(3); run("adb wait-for-device", 30)
            try: return f()
            finally: run("adb unroot", 20); time.sleep(3); run("adb wait-for-device", 30)
        def los(): adb(f"am force-stop {PKG}"); adb(f"am start -W -n {PKG}/.MainActivity --ez tresor_bild true"); time.sleep(4)
        def halte(s): b = finde(s)[2]; x, y = (b[0]+b[2])//2, (b[1]+b[3])//2; adb(f"input swipe {x} {y} {x} {y} 800"); time.sleep(1.2)
        def zum(): tipp("Alben", True); time.sleep(1.5); runter("Gelöschtes bleibt"); tipp("Tresor", True); time.sleep(1.5)
        P = "/sdcard/Pictures"; adb(f"am force-stop {PKG}"); als_root(lambda: geraet(f"rm -rf {D} /data/data/{PKG}/shared_prefs/tresor.xml")); adb(f"mkdir -p {P}/Ahorn/Laub {P}/Birke")
        for i, z in enumerate(("Ahorn/a.jpg", "Ahorn/b.jpg", "Ahorn/Laub/c.jpg", "Birke/d.jpg")): run(f"convert {HIER}/testbilder/see.jpg -resize {520 + i * 30}x -modulate 100,100,{60 + i * 40} /tmp/mo{i}.jpg; adb push /tmp/mo{i}.jpg {P}/{z}")
        scan(); los()
        try:
            zum(); tipp("mindestens 6 Zeichen"); adb("input text Feuer1234"); time.sleep(.6); tipp("Noch einmal"); adb("input text Feuer1234"); time.sleep(.6); tipp("Tresor anlegen", True); time.sleep(6); los()
            tipp("Alben", True); time.sleep(2); runter("Ordner Ahorn"); halte("Ordner Ahorn"); foto("mo_halten"); runter("Mehrere auswählen"); tipp("Mehrere auswählen"); time.sleep(1.5); foto("mo_wahl"); braucht("Weiter mit 1"); tipp("Ordner oder Album finden"); time.sleep(.6); adb("input text birk"); time.sleep(1); adb("input keyevent 111"); time.sleep(.6); tipp("Birke", True); foto("mo_suche"); tipp("Weiter mit 2"); time.sleep(1); foto("mo_was"); tipp("Alle in den Tresor legen"); time.sleep(1.5); tipp("Verstanden", True, 2, muss=False); time.sleep(4)
            if da("Tresor öffnen", 1): raise RuntimeError("Fragt beim Hineinlegen nach dem Passwort")
            foto("mo_frage"); erlauben(); time.sleep(3); foto("mo_danach"); rest = adb(f"find {P}/Ahorn {P}/Birke -type f").strip()
            if rest: raise RuntimeError("Originale liegen noch da: " + rest)
            offen = als_root(lambda: (geraet(f"ls {D}"), geraet(f"grep -rlaE 'Ahorn|Birke|JFIF' {D}")))
            if offen[0].count(".briefschl") != 4 or offen[1]: raise RuntimeError(f"Wartendes stimmt nicht: {offen}")
            los(); zum(); braucht("Tresor öffnen"); time.sleep(.6); adb("input text Feuer1234"); time.sleep(.6); tipp("Öffnen", True); time.sleep(7); foto("mo_tresor"); braucht("Ahorn, 3"); braucht("Birke, 1")
            halte("Ahorn, 3"); foto("mo_menue"); tipp("Titelbild wählen"); time.sleep(1); tipp("Aus diesem Ordner"); time.sleep(2); foto("mo_titel"); tipp("Bild 2,"); time.sleep(2.5); foto("mo_titel_da"); halte("Ahorn, 3"); braucht("Titelbild wieder automatisch"); zurueck(); time.sleep(1); tipp("Ahorn, 3"); time.sleep(1.5); braucht("Laub, 1"); braucht("Bild 2,")
            nach = als_root(lambda: geraet(f"ls {D}"))
            if ".brief" in nach or nach.count(".piks") != 4: raise RuntimeError("Nicht einsortiert: " + nach)
        finally: adb(f"am force-stop {PKG}"); adb(f"rm -r {P}/Ahorn"); adb(f"rm -r {P}/Birke"); als_root(lambda: geraet(f"rm -rf {D} /data/data/{PKG}/shared_prefs/tresor.xml")); scan(); neu()
    @schritt("OneDrive-Reiter: Video, Bearbeiten, mehrere holen, ohne Netz")
    def _():
        d = dienst_an(); mit_dienst(); braucht("Bild 2,", 90); time.sleep(2); n0 = len(adb("ls /sdcard/Pictures/OneDrive/").split())
        tipp("Video 1,"); time.sleep(2); foto("online_video"); mitte(); 
        if da("Dieses Mal laden", 3): foto("online_funk"); tipp("Dieses Mal laden")
        time.sleep(6); foto("online_video_laeuft")
        if not any(p.startswith("/cdn/voll/") and r for _, p, r in [x for x in d.log if len(x) == 3]): raise RuntimeError("Video wird nicht aus dem Netz gespielt")
        mitte(); braucht("Aufs Handy"); foto("online_video_knoepfe"); z = [k[0] for k in knoten() if re.fullmatch(r"0:\d\d", k[0])]
        if not z or z[0] == "0:00": raise RuntimeError("Video läuft nicht: " + str(z))
        zurueck(); time.sleep(1); tipp("Bild 5,"); time.sleep(3); mitte(); tipp("Bearbeiten", True); braucht("Filter", 30); time.sleep(1); foto("online_bearbeiten"); zurueck(); time.sleep(1)
        if da("Verwerfen", 1): tipp("Verwerfen")
        if da("im Vollbild", 2): zurueck()
        time.sleep(1); n1 = len(adb("ls /sdcard/Pictures/OneDrive/").split())
        if n1 != n0 + 1: raise RuntimeError(f"Bearbeiten holt das Bild nicht aufs Handy: {n0} → {n1}")
        waehle(3); foto("online_auswahl"); tipp("Aufs Handy", True); braucht("3 Dateien aufs Handy geholt", 40); time.sleep(2); foto("online_mehrere"); n2 = len(adb("ls /sdcard/Pictures/OneDrive/").split())
        if n2 != n1 + 3: raise RuntimeError(f"nicht alle geholt: {n1} → {n2}")
        if d.fehler: raise RuntimeError("Dienst beanstandet: " + "; ".join(d.fehler))
        # Netz weg: Raster bleibt stehen, ein neues Bild sagt klar, was los ist; danach geht es weiter
        run("adb reverse --remove-all"); tipp("Bild 8,"); time.sleep(4); foto("online_ohne_netz"); zurueck(); time.sleep(1); wisch(.5, .8, .5, .3); time.sleep(2); foto("online_ohne_netz_raster"); run("adb reverse tcp:8099 tcp:8099"); time.sleep(10); foto("online_wieder_netz")
        if not lebt(): raise RuntimeError("App beendet")
        dienst_aus(d)
    @schritt("Design B")
    def _():
        neu(); tipp("Menü", True); tipp("Einstellungen", True); time.sleep(1); foto("einstellungen"); tipp("Design Passepartout"); time.sleep(4); foto("B_einstellungen"); zurueck(); time.sleep(2); tipp("Menü", True); tipp("Mein PC"); time.sleep(1); foto("B_pc"); zurueck(); time.sleep(1); foto("B_galerie"); bild(); time.sleep(1); foto("B_vollbild"); mitte(); time.sleep(1); foto("B_rahmen"); zurueck(); time.sleep(1); tipp("Alben", True); time.sleep(2); foto("B_wand"); wisch(.5, .8, .5, .2); foto("B_ordner"); tipp("Personen & Dinge", True); time.sleep(3); foto("B_dinge"); braucht("Barack")
    @schritt("Effekte in Design B")
    def _(): videos_waehlen(2); tipp("Effekte", True); time.sleep(1); foto("b_effekte"); runter("Vorlagen"); foto("b_effekte_unten"); tipp("Schnitt", True); runter("Autoschnitt"); foto("b_schnitt"); tipp("Schließen", True); time.sleep(1); videos_waehlen(2, "Videocollage"); foto("b_feld")
    @schritt("OneDrive-Reiter in Design B")
    def _():
        d = dienst_an(); mit_dienst(); braucht("Bild 2,", 90); time.sleep(4); foto("B_online"); tipp("Bild 2,"); time.sleep(3); mitte(); time.sleep(1); foto("B_online_voll"); braucht("Aufs Handy"); zurueck(); time.sleep(1); tipp("Menü", True); foto("B_online_menue"); zurueck(); dienst_aus(d); foto("B_online_leer")
        adb("rm -rf /sdcard/Pictures/OneDrive"); scan()
    @schritt("Menü: Größe, Diashow, Handgriffe")
    def _():
        neu(); tipp("Menü", True); tipp("Größe der Bilder"); foto("B_drei"); tipp("Menü", True); tipp("Diashow", True); time.sleep(6); foto("diashow"); mitte(); zurueck(); neu(); tipp("Menü", True); tipp("Einstellungen", True); wisch(.5, .8, .5, .3); tipp("Alle Handgriffe"); foto("handgriffe"); zurueck(2)
    @schritt("Aus anderer App öffnen und auswählen")
    def _():
        i = re.search(r"_id=(\d+)", adb("content query --uri content://media/external/images/media --projection _id --sort '\"_id DESC\"'")).group(1)
        adb(f"am force-stop {PKG}"); adb(f"am start -W -a android.intent.action.VIEW -d content://media/external/images/media/{i} -t image/jpeg -n {PKG}/.MainActivity"); time.sleep(3); foto("von_aussen"); braucht("im Vollbild"); adb(f"am force-stop {PKG}"); adb(f"am start -W -a android.intent.action.GET_CONTENT -t 'image/*' -n {PKG}/.MainActivity"); time.sleep(3); braucht("Bild wählen"); tipp("Bild 2,"); time.sleep(1)
    @schritt("Querformat")
    def _():
        neu(); adb("settings put system accelerometer_rotation 0"); adb("settings put system user_rotation 1"); time.sleep(3); foto("quer"); bild(); time.sleep(1); mitte(); foto("quer_knoepfe"); adb("settings put system user_rotation 0"); time.sleep(2); foto("wieder_hoch")
    @schritt("Affentest")
    def _():
        neu(); adb(f"monkey -p {PKG} --pct-syskeys 0 --pct-appswitch 0 --throttle 40 -s 7 4000", 400); time.sleep(2)
        l = run("adb logcat -d -s ActivityManager:E", 30)
        if f"ANR in {PKG}" in l: raise RuntimeError("App hat nicht mehr reagiert (ANR)")

    # Zweiter Versuch für alles, was schiefging: Der Emulator verschluckt ab und zu einen Tipp. Ein echter Fehler zeigt sich auch beim zweiten Mal; im Bericht steht beides.
    for i, f in nochmal[:4]:
        n, _, h = erg[i]; run("adb logcat -b crash -c"); neu()
        try: h2, s = f() or "", "OK"
        except Exception as e: h2, s = str(e) or repr(e), "FEHLER"
        if PKG in run("adb logcat -b crash -d", 30): s = "ABSTURZ"
        erg[i] = (n, s, (f"erst beim zweiten Mal: {h2} (vorher: {h})" if s == "OK" else f"{h}\nZWEITER VERSUCH {h2}")); print(f"[{s}] zweiter Versuch: {n} {h2[:300]}", flush=True)
        if s != "OK": neu()
    ok = sum(e[1] == "OK" for e in erg)
    with open(f"{OUT}/BERICHT.md", "w") as f:
        f.write(f"# Piks – Testbericht\n\n**{ok} von {len(erg)} Schritten in Ordnung**\n\n| Schritt | Ergebnis | Hinweis |\n|---|---|---|\n")
        for n, s, h in erg: f.write(f"| {n} | {s} | {h.replace(chr(10), '<br>').replace('|', '/')[:6000]} |\n")
        for n, p in fotos: f.write(f"\n**{n}**\n\n![{n}]({p})\n")
    open(f"{OUT}/log.txt", "w").write(run("adb logcat -d -v brief piks:V AndroidRuntime:E '*:S'", 60)[-40000:])
    for n, s, h in erg:
        if s != "OK": print(f"::error title={s} – {n}::" + h.replace("\n", " / ")[:900])
    return 0 if ok == len(erg) else 1

if __name__ == "__main__":
    try: sys.exit(main())
    except Exception: traceback.print_exc(); print("::error title=Test abgebrochen::" + traceback.format_exc()[-600:].replace("\n", " / ")); sys.exit(1)
