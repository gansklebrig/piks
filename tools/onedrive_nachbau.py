#!/usr/bin/env python3
"""Nachgebauter OneDrive-Dienst für den Emulator-Test: gleiche Wege und Antworten wie Microsoft Graph, soweit Piks sie nutzt.
Er merkt sich, was gefragt wurde – so lässt sich prüfen, dass Piks nur liest und den Schlüssel nie an fremde Adressen schickt."""
import base64, http.server, json, os, re, subprocess, threading, urllib.parse

def quickxor(b):
    """Prüfsumme wie in OneDrive (bitweise umlaufend um 11 Bit)"""
    n = 0; m = (1 << 160) - 1
    for i in range(min(160, len(b))):
        x = 0
        for y in b[i::160]: x ^= y
        s = i * 11 % 160; v = x << s; n ^= (v & m) | (v >> 160)
    h = bytearray(n.to_bytes(20, "little"))
    for k, y in enumerate(len(b).to_bytes(8, "little")): h[12 + k] ^= y
    return base64.b64encode(bytes(h)).decode()

class Dienst:
    def __init__(self, ordner, port=8099):
        self.dinge = []; self.log = []; self.fehler = []; self.dort = ordner; self.port = port; self.hoch = False; self.offen = {}; self.einmal = {"401": 1, "429": 1}; os.makedirs(ordner, exist_ok=True)
        aussen = self
        class H(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"
            def log_message(self, *a): pass
            def aus(self, code, daten=b"", typ="application/json", **k):
                if isinstance(daten, (dict, list)): daten = json.dumps(daten).encode()
                self.send_response(code); self.send_header("Content-Type", typ); self.send_header("Content-Length", str(len(daten)))
                for a, w in k.items(): self.send_header(a.replace("_", "-"), w)
                self.end_headers(); self.wfile.write(daten)
            def do_POST(self):
                r = self.rfile.read(int(self.headers.get("Content-Length") or 0)); aussen.log.append(("POST", self.path))
                if self.path == "/auth/token": return self.aus(200, {"access_token": "probe", "refresh_token": "probe", "expires_in": 3600})
                m = re.match(r"/v1\.0/me/drive/special/approot:/(Piks/.+)/([^/]+):/createUploadSession$", urllib.parse.unquote(self.path))
                if m and aussen.hoch:
                    if json.loads(r)["item"]["@microsoft.graph.conflictBehavior"] != "rename": aussen.fehler.append("würde überschreiben")
                    k = str(len(aussen.offen)); aussen.offen[k] = [m[1], m[2], b""]; return self.aus(200, {"uploadUrl": f"http://127.0.0.1:{port}/hoch/{k}"})
                aussen.fehler.append("schreibender Zugriff: POST " + self.path); self.aus(403, {})
            def anders(self): aussen.fehler.append(f"schreibender Zugriff: {self.command} {self.path}"); self.aus(403, {})
            def do_PUT(self):
                if not self.path.startswith("/hoch/"): return self.anders()
                o = aussen.offen[self.path.split("/")[2]]; ab, bis, n = map(int, re.match(r"bytes (\d+)-(\d+)/(\d+)", self.headers["Content-Range"]).groups()); b = self.rfile.read(int(self.headers["Content-Length"]))
                if self.headers.get("Authorization"): aussen.fehler.append("Schlüssel an die Hochlade-Adresse geschickt")
                if ab != len(o[2]) or bis - ab + 1 != len(b): aussen.fehler.append("Stück passt nicht")
                o[2] += b
                if len(o[2]) < n: return self.aus(202, {})
                self.aus(201, aussen.dazu(o[1], o[2], "application/octet-stream", ordner="Apps/Probe/" + o[0]))
            do_PATCH = do_DELETE = anders
            def do_GET(self):
                try: aussen.holen(self)
                except (BrokenPipeError, ConnectionResetError): pass
        self.s = http.server.ThreadingHTTPServer(("127.0.0.1", port), H); self.s.daemon_threads = True; threading.Thread(target=self.s.serve_forever, daemon=True).start()
    def dazu(self, name, daten, mime, ordner="Bilder/Album ä", **k):
        kennung = f"ABC123DEF!{len(self.dinge) + 101}"; p = f"{self.dort}/{len(self.dinge)}_{name}"; open(p, "wb").write(daten)
        d = {"id": kennung, "name": name, "size": len(daten), "file": {"mimeType": mime, "hashes": {"quickXorHash": quickxor(daten)}}, "parentReference": {"path": "/drive/root:/" + urllib.parse.quote(ordner)},
             "fileSystemInfo": {"createdDateTime": "2026-12-24T10:00:00Z", "lastModifiedDateTime": "2026-12-24T10:00:00Z"}, **k}
        self.dinge.append((d, p)); return d
    def holen(self, h):
        u = urllib.parse.urlparse(h.path); q = urllib.parse.parse_qs(u.query); w = urllib.parse.unquote(u.path); self.log.append(("GET", h.path, h.headers.get("Range")))
        if w.startswith("/cdn/"):
            if h.headers.get("Authorization"): self.fehler.append("Schlüssel an fremde Adresse geschickt")
            _, _, art, nr = w.split("/")[:4]; d, p = self.dinge[int(nr)]
            if art != "voll":
                z = f"{self.dort}/k{nr}_{art}.jpg"
                if not os.path.exists(z): subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", p, "-frames:v", "1", "-vf", f"scale={art}:{art}:force_original_aspect_ratio=decrease", z + f".{threading.get_ident()}.jpg"]); os.replace(z + f".{threading.get_ident()}.jpg", z)
                return h.aus(200, open(z, "rb").read(), "image/jpeg")
            b = open(p, "rb").read(); r = re.match(r"bytes=(\d+)-(\d*)", h.headers.get("Range") or "")
            if r: a = int(r[1]); e = min(int(r[2] or len(b) - 1), len(b) - 1); return h.aus(206, b[a:e + 1], d["file"]["mimeType"], Content_Range=f"bytes {a}-{e}/{len(b)}", Accept_Ranges="bytes")
            return h.aus(200, b, d["file"]["mimeType"], Accept_Ranges="bytes")
        if h.headers.get("Authorization") != "Bearer probe": return h.aus(401, {})
        if self.einmal["401"]: self.einmal["401"] = 0; return h.aus(401, {})
        if w == "/v1.0/me/drive/root/delta":
            if "stand" in q: return h.aus(200, {"value": [], "@odata.deltaLink": f"http://127.0.0.1:{self.port}/v1.0/me/drive/root/delta?stand=1"})
            if self.einmal["429"]: self.einmal["429"] = 0; return h.aus(429, {}, Retry_After="1")
            if "photo" not in q.get("$select", [""])[0] and "seite" not in q: self.fehler.append("Delta ohne Aufnahmedatum")
            ab = int(q.get("seite", ["0"])[0]); l = [d for d, _ in self.dinge][ab:ab + 10]; n = {"value": l}
            if ab + 10 < len(self.dinge): n["@odata.nextLink"] = f"http://127.0.0.1:{self.port}/v1.0/me/drive/root/delta?seite={ab + 10}"
            else: n["value"] = l + [{"id": "ABC123DEF!9", "name": "Ordner", "folder": {}}, {"id": "ABC123DEF!101", "deleted": {}}]; n["@odata.deltaLink"] = f"http://127.0.0.1:{self.port}/v1.0/me/drive/root/delta?stand=1"
            return h.aus(200, n)
        t = [d for d, _ in self.dinge if "/Piks/Tresor/" in urllib.parse.unquote(d["parentReference"]["path"])]; ort = lambda d: urllib.parse.unquote(d["parentReference"]["path"]).split("/")[-1]
        if w == "/v1.0/me/drive/special/approot:/Piks/Tresor:/children": return h.aus(200, {"value": [{"id": "T-" + k, "name": k, "folder": {}} for k in sorted({ort(d) for d in t})]}) if t else h.aus(404, {})
        if w.startswith("/v1.0/me/drive/items/T-") and w.endswith("/children"): return h.aus(200, {"value": [d for d in t if ort(d) == w.split("/")[5][2:]]})
        m = re.match(r"/v1\.0/me/drive/items/([^/]+)/(content|thumbnails/0/(\w+)/content)$", w)
        nr = next((i for i, (d, _) in enumerate(self.dinge) if m and d["id"] == m[1]), None)
        if nr is None: return h.aus(404, {})
        if m[2] == "content" and nr % 4 == 1: b = open(self.dinge[nr][1], "rb").read(); return h.aus(200, b, self.dinge[nr][0]["file"]["mimeType"])   # so soll es ab 2027 sein: direkt, ohne Weiterleitung
        if m[2] == "content": return h.aus(302, b"", Location=f"http://127.0.0.1:{self.port}/cdn/voll/{nr}?geheim=1")
        g = m[3]
        if self.dinge[nr][0]["name"].startswith("ohne"): return h.aus(404, {})
        k = 800 if g == "large" else int(re.match(r"c(\d+)x", g)[1])
        return h.aus(302, b"", Location=f"http://127.0.0.1:{self.port}/cdn/{k}/{nr}")
    def zu(self): self.s.shutdown(); self.s.server_close()

def fuellen(d, bilder, handy):
    """[bilder]: Vorlagen; [handy]: Dateien, die genau so auch auf dem Handy liegen"""
    d.dazu("geloescht.jpg", b"weg", "image/jpeg", photo={"takenDateTime": "2026-12-23T10:00:00Z"}); d.dazu("Rechnung.pdf", b"%PDF-1.4 kein Bild", "application/pdf")
    for i in range(26):
        v = bilder[i % len(bilder)]; z = f"{d.dort}/v{i}.jpg"; hoch = i % 5 == 0
        subprocess.run(["convert", v, *(["-flop"] if i % 2 else []), "-modulate", f"{88 + i},100,{100 + i % 7 * 3}", "-resize", "1500x1500", "-quality", "92", z]); b = open(z, "rb").read(); g = subprocess.run(["identify", "-format", "%w %h", z], capture_output=True, text=True).stdout.split()
        d.dazu(f"Online_{i:02d}.jpg", b, "image/jpeg", image={"width": int(g[0]), "height": int(g[1])}, photo={"takenDateTime": f"2026-{11 - i // 4:02d}-{20 - i % 4 * 3:02d}T1{i % 9}:20:00Z"})
    z = f"{d.dort}/film.mp4"; subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=size=1280x720:rate=30:duration=40", "-f", "lavfi", "-i", "sine=frequency=300:duration=40", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", z])
    d.dazu("Online_Film.mp4", open(z, "rb").read(), "video/mp4", video={"width": 1280, "height": 720, "duration": 40000}, photo={"takenDateTime": "2026-11-21T20:00:00Z"})
    d.dazu("IMG_20250102_120000.png", subprocess.run(["convert", "-size", "600x400", "gradient:gold-black", "png:-"], capture_output=True).stdout, "image/png", image={"width": 600, "height": 400})
    d.dazu("ohne_vorschau.jpg", open(bilder[0], "rb").read() + b"x", "image/jpeg", photo={"takenDateTime": "2026-11-01T08:00:00Z"})
    for f in handy: d.dazu(os.path.basename(f), open(f, "rb").read(), "image/jpeg", ordner="Bilder/Eigene Aufnahmen", photo={"takenDateTime": "2026-12-19T22:00:00Z"})
    return d
