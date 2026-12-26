"""Rechnet piks.ico aus den beiden SVG-Dateien (braucht rsvg-convert). Nur nötig, wenn sich das Symbol ändert."""
import pathlib, struct, subprocess
hier = pathlib.Path(__file__).parent; bilder = []
for n in (16, 20, 24, 32, 40, 48, 64, 128, 256):
    png = subprocess.run(["rsvg-convert", "-w", str(n), "-h", str(n), hier / ("symbol-klein.svg" if n <= 24 else "symbol.svg")], check=True, capture_output=True).stdout
    bilder.append((n, png))
kopf = struct.pack("<HHH", 0, 1, len(bilder)); ort = 6 + 16 * len(bilder); daten = b""
for n, p in bilder:
    kopf += struct.pack("<BBBBHHII", n % 256, n % 256, 0, 0, 1, 32, len(p), ort + len(daten)); daten += p
(hier / "piks.ico").write_bytes(kopf + daten)
