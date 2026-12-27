"""Prüft das Installationspaket unter Windows wirklich: installieren, Selbsttest, Oberfläche, Update mit allen Pannen, deinstallieren.
Aufruf: python pc/paket/pruefen.py <alte.msi> <neue.msi> <version-pc.json> <Ordner für Bericht>
Nur für einen Wegwerf-Rechner (CI): schließt alle Edge- und msiexec-Vorgänge und schreibt nach %LOCALAPPDATA%\\Piks."""
import ctypes, glob, hashlib, http.server, json, os, pathlib, re, shutil, subprocess, sys, threading, time, traceback, urllib.error, urllib.request, winreg

alt, neu, angaben, ziel = (pathlib.Path(a).resolve() for a in sys.argv[1:5]); ziel.mkdir(parents=True, exist_ok=True)
info = json.loads(angaben.read_text("utf-8")); V = info["version"]; V_ALT = alt.stem.split("-")[1]
LOKAL = pathlib.Path(os.environ["LOCALAPPDATA"]); PROG = LOKAL / "Piks-Programm"; DATEN = LOKAL / "Piks"; UPD = DATEN / "update"; EXE = PROG / "Piks.exe"
STARTMENUE = pathlib.Path(os.environ["APPDATA"]) / "Microsoft/Windows/Start Menu/Programs/Piks/Piks.lnk"
SYS = pathlib.Path(os.environ["SystemRoot"]) / "System32"
bericht, schlecht = [], 0

def sag(t):
    bericht.append(t); print(t, flush=True); (ziel / "paket.txt").write_text("\n".join(bericht) + "\n", "utf-8")
def pruefe(was, gut, wert=""):
    global schlecht
    if not gut: schlecht += 1
    sag(("gut      " if gut else "FEHLER   ") + was + (f": {wert}" if str(wert) else ""))
def schritt(name, tun):
    global schlecht
    sag(f"\n== {name}"); t = time.time()
    try: tun()
    except Exception: schlecht += 1; sag("FEHLER   " + name + "\n" + traceback.format_exc())
    sag(f"         ({time.time() - t:.0f} s)")
def warte(tun, sek, pause=0.5):
    ende = time.time() + sek
    while time.time() < ende:
        try:
            r = tun()
            if r: return r
        except (OSError, ValueError, KeyError): pass
        time.sleep(pause)
    return None
def msi(*a): return subprocess.run([SYS / "msiexec.exe", *map(str, a)], timeout=600).returncode
def ps(t): return subprocess.run(["powershell", "-NoProfile", "-Command", "[Console]::OutputEncoding=[Text.Encoding]::UTF8;" + t], capture_output=True, encoding="utf-8", errors="replace", timeout=120).stdout.strip()
def weg(*namen):
    for n in namen: subprocess.run([SYS / "taskkill.exe", "/f", "/t", "/im", n], capture_output=True)
def laeuft(name): return name.lower() in subprocess.run([SYS / "tasklist.exe", "/fi", f"imagename eq {name}"], capture_output=True, text=True, errors="replace").stdout.lower()
def sha(p):
    with open(p, "rb") as f: return hashlib.file_digest(f, "sha256").hexdigest()
def baum(o): return {str(p.relative_to(o)): sha(p) for p in sorted(o.rglob("*")) if p.is_file()}
def eintraege():
    """Was Windows Installer kennt: Fassung und für wen. Direkt gefragt statt in der Registrierung gesucht, deren Ort je nach Windows wechselt."""
    m = ctypes.windll.msi; r = []; i = 0
    while True:
        k = ctypes.create_unicode_buffer(39); art = ctypes.c_ulong(0); sid = ctypes.create_unicode_buffer(256); n = ctypes.c_ulong(256)
        c = m.MsiEnumProductsExW(None, None, 7, i, k, ctypes.byref(art), sid, ctypes.byref(n)); i += 1
        if c: return r
        def frage(was):
            b = ctypes.create_unicode_buffer(400); l = ctypes.c_ulong(400); wer = None if art.value == 4 else sid.value
            return b.value if m.MsiGetProductInfoExW(k.value, wer, art.value, was, b, ctypes.byref(l)) == 0 else ""
        if frage("InstalledProductName") == "Piks": r.append((frage("VersionString"), "ganzer Rechner" if art.value == 4 else "nur dieser Nutzer"))
def schreibtisch(): return pathlib.Path(ps("[Environment]::GetFolderPath('Desktop')")) / "Piks.lnk"
def bild(name):
    ps("Add-Type -AssemblyName System.Windows.Forms,System.Drawing; $b=[System.Windows.Forms.Screen]::PrimaryScreen.Bounds; $i=New-Object System.Drawing.Bitmap $b.Width,$b.Height; "
       f"$g=[System.Drawing.Graphics]::FromImage($i); $g.CopyFromScreen(0,0,0,0,$i.Size); $i.Save('{ziel / name}')")
def protokoll():
    try: return (DATEN / "protokoll.txt").read_text("utf-8")
    except OSError: return ""

# ---------- Update-Quelle auf dem eigenen Rechner, mit einstellbaren Pannen ----------
class Quelle(http.server.BaseHTTPRequestHandler):
    art, bereiche = "abbruch", []   # Piks sucht nach 20 s von selbst: Bis zum ersten Prüfschritt darf es nichts Fertiges bekommen
    protocol_version = "HTTP/1.0"
    def log_message(self, *a): pass
    def do_GET(self):
        q = Quelle
        if self.path.endswith("version-pc.json"):
            d = dict(info, msi=f"http://127.0.0.1:{port}/Piks.msi")
            if q.art == "falsch": d["sha256"] = "0" * 64
            t = json.dumps(d).encode(); self.send_response(200); self.send_header("Content-Length", str(len(t))); self.end_headers(); self.wfile.write(t); return
        if q.art == "fremd":
            q.bereiche.append("umgeleitet"); self.send_response(302); self.send_header("Location", f"http://localhost:{port}/fremd.msi"); self.end_headers(); return
        if "fremd" in self.path: q.bereiche.append("FREMD GELADEN")
        m = re.match(r"bytes=(\d+)-", self.headers.get("Range", "")); ab = int(m[1]) if m else 0; g = neu.stat().st_size; q.bereiche.append(ab)
        self.send_response(206 if ab else 200); self.send_header("Content-Length", str(g - ab))
        if ab: self.send_header("Content-Range", f"bytes {ab}-{g - 1}/{g}")
        self.end_headers(); rest = int(g * .4) if q.art == "abbruch" else g - ab
        try:
            with open(neu, "rb") as f:
                f.seek(ab)
                while rest > 0:
                    b = f.read(min(1 << 18, rest)); self.wfile.write(b); rest -= len(b)
        except OSError: pass
dienst = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Quelle); port = dienst.server_port
threading.Thread(target=dienst.serve_forever, daemon=True).start()

# ---------- Piks starten und ansprechen ----------
def start(*a):
    e = dict(os.environ, JAVA_TOOL_OPTIONS=f"-Dpiks.update=http://127.0.0.1:{port}/version-pc.json"); (DATEN / "laeuft.txt").unlink(missing_ok=True)
    subprocess.Popen([EXE, *a], env=e, cwd=os.environ["USERPROFILE"]); return warte(da, 90)
def zugang(): p, g = (DATEN / "laeuft.txt").read_text().split(); return p, g
def ruf(was, sek=30):
    p, g = zugang(); r = urllib.request.Request(f"http://127.0.0.1:{p}/api/{was}", b"{}", {"X-Piks": g})
    with urllib.request.build_opener(urllib.request.ProxyHandler({})).open(r, timeout=sek) as x: return json.loads(x.read())
def da():
    try: return ruf("start")["version"]
    except urllib.error.URLError: return None
def zumachen(): weg("msedge.exe")
def hart(): weg("Piks.exe", "msedge.exe"); time.sleep(1)
def fertig(): return next(iter(UPD.glob("Piks-*.msi")), None)
def teil(): return next(iter(UPD.glob("Piks-*.teil")), None)

def installieren_alt():
    c = msi("/i", alt, "/qn", "/norestart", "/l*", ziel / "installation-alt.txt"); pruefe(f"Fassung {V_ALT} installiert", c == 0 and EXE.exists(), f"Rückgabe {c}"); pruefe("Eintrag nur für diesen Nutzer", eintraege() == [(V_ALT, "nur dieser Nutzer")], eintraege())
    pruefe("Im Startmenü und auf dem Schreibtisch", STARTMENUE.exists() and schreibtisch().exists()); pruefe("Fassung im Programm", (PROG / "app/version.txt").read_text().strip() == V_ALT)
def rechte():
    # Bit 3 der Paketangaben: „braucht keine erhöhten Rechte“
    w = ps(f"$i=New-Object -ComObject WindowsInstaller.Installer; $d=$i.GetType().InvokeMember('OpenDatabase','InvokeMethod',$null,$i,@('{neu}',0)); $s=$d.GetType().InvokeMember('SummaryInformation','GetProperty',$null,$d,$null); $s.GetType().InvokeMember('Property','GetProperty',$null,$s,@(15))")
    pruefe("Paket verlangt keine Administratorrechte", w.isdigit() and int(w) & 8 == 8, f"Kennzahl {w}")
def erster_start():
    (DATEN / "tresor").mkdir(parents=True, exist_ok=True); (DATEN / "tresor/bleibt.txt").write_text("bleibt"); (DATEN / "filme").mkdir(exist_ok=True); (DATEN / "filme/bleibt.txt").write_text("bleibt")
    v = start(); pruefe("Piks startet mit eigenem Fenster", v == V_ALT, v); warte(lambda: laeuft("msedge.exe"), 20); time.sleep(8); bild("fenster.png"); pruefe("Edge-Fenster offen, Piks läuft weiter", laeuft("msedge.exe") and da() == V_ALT)
def abbruch():
    Quelle.art = "abbruch"; Quelle.bereiche.clear(); ruf("update/suchen"); g = info["size"]
    pruefe("Abgebrochener Download bleibt als Teil liegen", warte(lambda: teil() and teil().stat().st_size >= int(g * .39) and "unterbrochen" in protokoll(), 60), teil() and teil().stat().st_size); hart(); pruefe("Nichts zum Installieren freigegeben", fertig() is None)
def falsch():
    Quelle.art = "falsch"; Quelle.bereiche.clear(); start(); ruf("update/suchen")
    pruefe("Falsche Prüfsumme erkannt", warte(lambda: "Prüfsumme stimmt nicht" in protokoll(), 120)); pruefe("Datei verworfen, nichts bereit", fertig() is None and teil() is None, [p.name for p in UPD.iterdir()])
    pruefe("Einspielen verweigert", verweigert())
def verweigert():
    try: ruf("update/jetzt"); return False
    except urllib.error.HTTPError as e: return e.code == 409
def fremd():
    Quelle.art = "fremd"; Quelle.bereiche.clear(); ruf("update/suchen"); pruefe("Umleitung zu fremder Adresse abgelehnt", warte(lambda: "fremden Adresse" in protokoll(), 30) and Quelle.bereiche == ["umgeleitet"], Quelle.bereiche)
def weiterladen():
    Quelle.art = "abbruch"; Quelle.bereiche.clear(); ruf("update/suchen"); warte(lambda: teil() and teil().stat().st_size >= int(info["size"] * .39), 60); hart(); groesse = teil().stat().st_size
    (UPD / "Piks-0.0.1.msi").write_text("uralt"); Quelle.art = "gut"; Quelle.bereiche.clear(); start(); ruf("update/suchen")
    pruefe("Fertig geladen und geprüft", warte(lambda: fertig() and sha(fertig()) == info["sha256"], 90), fertig()); pruefe("An der alten Stelle weitergeladen", Quelle.bereiche and Quelle.bereiche[0] == groesse > 0, Quelle.bereiche); pruefe("Uralte Installationsdatei ist weg", not (UPD / "Piks-0.0.1.msi").exists())
def knopf():
    (DATEN / "laeuft.txt").touch(); t = time.time(); ruf("update/jetzt"); time.sleep(6); bild("einspielen.png")
    v = warte(lambda: da() == V, 240); pruefe(f"Aktualisiert auf {V} und von selbst wieder offen", v, f"{time.time() - t:.0f} s, Einträge {eintraege()}"); nach_update()
def nach_update():
    shutil.copy(DATEN / "installation.txt", ziel / "installation-update.txt"); pruefe("Genau eine Fassung eingetragen", eintraege() == [(V, "nur dieser Nutzer")], eintraege())
    pruefe("Installationsdatei aufgeräumt", warte(lambda: fertig() is None, 30), [p.name for p in UPD.iterdir()]); pruefe("Tresor und Daten unberührt", (DATEN / "tresor/bleibt.txt").exists())
def vollstaendig():
    hart(); o = ziel.parent / "ausgepackt"; shutil.rmtree(o, ignore_errors=True); msi("/a", neu, "/qn", f"TARGETDIR={o}"); wurzel = next(o.rglob("Piks.exe")).parent; soll, ist = baum(wurzel), baum(PROG)
    ab = [k for k in soll if ist.get(k) != soll[k]]; mehr = [k for k in ist if k not in soll]; pruefe("Nach dem Update ist jede Datei die neue", not ab and len(soll) > 50, f"{len(soll)} Dateien, abweichend {ab[:5]}, zusätzlich {mehr[:5]}")
    sag(f"         Installiert: {sum(p.stat().st_size for p in PROG.rglob('*') if p.is_file()) / 1e6:.0f} MB, Paket: {neu.stat().st_size / 1e6:.0f} MB")
    pruefe("Lizenzen liegen bei", all((PROG / "app/lizenzen" / n).stat().st_size > 500 for n in ("FFmpeg-GPL.txt", "LIESMICH.txt", "Kotlin-Apache.txt")))
def selbsttest():
    o = ziel.parent / "selbst"; c = subprocess.run([EXE, "--selbsttest", str(o)], timeout=1500).returncode; shutil.copy(o / "selbsttest.txt", ziel / "selbsttest-installiert.txt"); t = (o / "selbsttest.txt").read_text("utf-8")
    pruefe("Selbsttest des installierten Programms", c == 0 and "FEHLER" not in t, f"Rückgabe {c}, {t.count(chr(10) + 'gut ')} gut, {t.count('FEHLER')} Fehler")
def oberflaeche():
    b = pathlib.Path(os.environ["USERPROFILE"]) / "Pictures" / "Probe"; b.mkdir(parents=True, exist_ok=True); ff = PROG / "app/ffmpeg/ffmpeg.exe"
    for i in range(18): subprocess.run([ff, "-loglevel", "error", "-y", "-f", "lavfi", "-i", f"gradients=s=1200x900:c0=0x{(40 + i * 11) % 256:02x}3a18:c1=0xe4c77a:n=2:seed={i}", "-frames:v", "1", b / f"IMG_2026{1 + i % 12:02d}10_1200{i:02d}.jpg"], check=True)
    subprocess.run([ff, "-loglevel", "error", "-y", "-f", "lavfi", "-i", "mandelbrot=s=1280x720:r=30", "-t", "4", "-c:v", "libx264", "-pix_fmt", "yuv420p", b / "VID_20261201_120000.mp4"], check=True)
    v = start("--kein-fenster", "--port", "8765", "--geheim", "test"); pruefe("Dienst läuft", v == V, v); warte(lambda: len(ruf("bestand")["l"]) >= 19, 60); n = len(ruf("bestand")["l"]); pruefe("Bilder gefunden", n >= 19, n); time.sleep(10)
    edge = next(p for p in (pathlib.Path(os.environ[k]) / "Microsoft/Edge/Application/msedge.exe" for k in ("ProgramFiles(x86)", "ProgramFiles")) if p.exists())
    for name, gr in (("oberflaeche.png", "1480,940"), ("oberflaeche-schmal.png", "1000,700")):
        for _ in range(3):   # beim allerersten Start ist Edge manchmal noch mit sich selbst beschäftigt und liefert ein leeres Bild
            subprocess.run([edge, "--headless=new", "--disable-gpu", "--hide-scrollbars", "--no-first-run", "--timeout=9000", f"--window-size={gr}", f"--user-data-dir={ziel.parent / 'edge'}", f"--screenshot={ziel / name}", "http://127.0.0.1:8765/?g=test"], timeout=90, capture_output=True)
            if (ziel / name).exists() and (ziel / name).stat().st_size > 20000: break
        pruefe(name, warte(lambda: (ziel / name).stat().st_size > 20000, 20), (ziel / name).exists() and (ziel / name).stat().st_size)
    hart()
def deinstallieren():
    hart(); c = msi("/x", neu, "/qn", "/norestart", "/l*", ziel / "deinstallation.txt"); pruefe("Deinstalliert", c == 0 and not eintraege(), f"Rückgabe {c}"); pruefe("Programmordner und Verknüpfungen weg", not PROG.exists() and not STARTMENUE.exists() and not schreibtisch().exists(), [str(p) for p in PROG.rglob("*")][:5] if PROG.exists() else "")
    pruefe("Tresor und Entwürfe bleiben beim Deinstallieren", (DATEN / "tresor/bleibt.txt").exists() and (DATEN / "filme/bleibt.txt").exists(), [p.name for p in DATEN.iterdir()] if DATEN.exists() else "Ordner weg")
def unterbrochen():
    """Beim Beenden einspielen und Windows mittendrin die Installation wegnehmen"""
    installieren_alt(); Quelle.art = "gut"; start(); warte(lambda: laeuft("msedge.exe"), 20); time.sleep(5); ruf("update/suchen"); pruefe("Geladen", warte(fertig, 90)); (DATEN / "installation.txt").unlink(missing_ok=True); vorher = baum(PROG); zumachen()
    pruefe("Beim Schließen beginnt das Einspielen", warte(lambda: (DATEN / "installation.txt").exists(), 60, .1)); eingriff = warte(lambda: "Action start" in log() and "InstallFiles" in log(), 60, .05); time.sleep(.7); weg("msiexec.exe"); pruefe("Mitten im Kopieren unterbrochen", eingriff and "MainEngineThread is returning 0" not in log())
    warte(lambda: not (UPD / "laeuft.txt").exists(), 60); time.sleep(3); jetzt = baum(PROG) if PROG.exists() else {}; sag(f"         Danach: Einträge {eintraege()}, {len(jetzt)} von {len(vorher)} Dateien, unverändert {sum(vorher.get(k) == v for k, v in jetzt.items())}")
def log():
    try: return (DATEN / "installation.txt").read_bytes().decode("utf-16", "ignore")
    except OSError: return ""
def weitermachen():
    v = start() if EXE.exists() else None; sag(f"         Start nach der Unterbrechung: {v}")
    if v: time.sleep(6); pruefe("Piks erkennt das unterbrochene Update", "wurde unterbrochen" in protokoll()); pruefe("Datei liegt noch bereit", fertig() and sha(fertig()) == info["sha256"]); zumachen()
    else: sag("         Piks ließ sich nicht öffnen, also von Hand installieren"); sag(f"         Rückgabe {msi('/i', neu, '/qn', '/norestart', '/l*', ziel / 'installation-hand.txt')}")
    pruefe("Zweiter Anlauf bringt die neue Fassung", warte(lambda: eintraege() == [(V, "nur dieser Nutzer")] and not (UPD / "laeuft.txt").exists() and not laeuft("Piks.exe"), 240), eintraege()); pruefe("und sie startet", start() == V); time.sleep(3); vollstaendig()

DATEN.mkdir(parents=True, exist_ok=True)
sag(f"Paket {neu.name}, {neu.stat().st_size} Byte, SHA-256 {sha(neu)}\nLäuft als Administrator: {bool(ctypes.windll.shell32.IsUserAnAdmin())}")
pruefe("Angaben passen zur Datei", sha(neu) == info["sha256"] and neu.stat().st_size == info["size"] and neu.name == f"Piks-{V}.msi" and info["msi"].endswith(f"/pc-v{V}/Piks-{V}.msi"))
for n, t in (("Installieren", installieren_alt), ("Rechte", rechte), ("Erster Start", erster_start), ("Update: Verbindung reißt ab", abbruch), ("Update: falsche Prüfsumme", falsch), ("Update: fremde Adresse", fremd), ("Update: weiterladen", weiterladen), ("Update: auf Knopfdruck", knopf),
             ("Vollständig", vollstaendig), ("Selbsttest", selbsttest), ("Oberfläche", oberflaeche), ("Deinstallieren", deinstallieren), ("Update beim Beenden, unterbrochen", unterbrochen), ("Update: weitermachen", weitermachen), ("Zum Schluss deinstallieren", deinstallieren)): schritt(n, t)
(ziel / "protokoll.txt").write_text(protokoll(), "utf-8"); sag(f"\n{'ALLES GUT' if not schlecht else str(schlecht) + ' FEHLER'}"); weg("Piks.exe", "msedge.exe"); sys.exit(1 if schlecht else 0)
