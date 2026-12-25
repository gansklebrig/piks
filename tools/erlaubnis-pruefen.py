#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Wächter über die Berechtigungen der App.

Warum es diese Prüfung gibt: Eine seitlich installierte App, die andere Apps installieren darf
(REQUEST_INSTALL_PACKAGES), sieht für Google Play Protect aus wie eine Schadsoftware, die nachlädt. Dann warnt Android
beim Installieren, die App „könnte schädliche Software enthalten“ – und niemand traut sich mehr, sie auszuprobieren.
Darum installiert die App sich nicht mehr selbst: es sucht, lädt und legt die neue Fassung in „Downloads“; installiert wird vom System, mit einem Tipp. Diese Datei sorgt dafür, dass das so bleibt.

Aufruf: python3 tools/erlaubnis-pruefen.py
"""
import os
import re
import sys

WURZEL = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MANIFEST = os.path.join(WURZEL, "app/src/main/AndroidManifest.xml")
GRADLE = os.path.join(WURZEL, "app/build.gradle.kts")
QUELLEN = os.path.join(WURZEL, "app/src/main/java/de/gansklebrig/piks")

# Eine Galerie braucht Lesezugriff auf Medien, den Aufnahmeort, die Displaysperre für den Tresor und Internet für
# Updates, Landkarte und (auf Wunsch) OneDrive. Mehr nicht – vor allem nicht „alle Dateien“.
ERLAUBT = {
    "android.permission.READ_MEDIA_IMAGES",
    "android.permission.READ_MEDIA_VIDEO",
    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
    "android.permission.READ_MEDIA_AUDIO",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.ACCESS_MEDIA_LOCATION",
    "android.permission.MANAGE_MEDIA",
    "android.permission.USE_BIOMETRIC",
    "android.permission.INTERNET",
    # Seit 1.0.14: Film rechnen und Hochladen nach OneDrive laufen als sichtbare Hintergrundarbeit weiter (Arbeit.kt).
    # Dafür: Vordergrunddienst mit Benachrichtigung, wach bleiben, und erkennen, ob WLAN da ist. Alles gewöhnliche Rechte ohne Warnung.
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PROCESSING",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.WAKE_LOCK",
    "android.permission.ACCESS_NETWORK_STATE",
}
# Diese machen aus einer seitlich installierten App einen Verdachtsfall – nie wieder eintragen:
VERBOTEN = (
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.MANAGE_EXTERNAL_STORAGE",
    "android.permission.QUERY_ALL_PACKAGES",
    "android.permission.REQUEST_DELETE_PACKAGES",
)

fehler = []


def pruef(ok, text):
    print(("  ✓ " if ok else "  ✗ ") + text, flush=True)
    if not ok:
        fehler.append(text)


def ohne_kommentare(text):
    """Nur der echte Code – in Kommentaren darf stehen, was früher war und warum es weg ist."""
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.S)
    return "\n".join(re.sub(r"//.*$", "", z) for z in text.split("\n"))


manifest = open(MANIFEST, encoding="utf-8").read()
gradle = open(GRADLE, encoding="utf-8").read()
code = ""
for ordner, _unter, dateien in os.walk(QUELLEN):
    for name in sorted(dateien):
        if name.endswith(".kt") or name.endswith(".java"):
            code += ohne_kommentare(open(os.path.join(ordner, name), encoding="utf-8").read())

print("1. Nur die nötigen Berechtigungen")
verlangt = set(re.findall(r'uses-permission\s+android:name="([^"]+)"', manifest))
zuviel = sorted(verlangt - ERLAUBT)
pruef(not zuviel, "das Manifest verlangt nichts Unerwartetes" + (" – neu: " + ", ".join(zuviel) if zuviel else ""))

print("2. Die Installations-Berechtigung bleibt weg")
for name in VERBOTEN:
    pruef(name not in manifest, name.rsplit(".", 1)[-1] + " steht nicht im Manifest")

print("3. Die App installiert nichts selbst")
pruef("PackageInstaller" not in code, "kein PackageInstaller im Code")
pruef("USER_ACTION_NOT_REQUIRED" not in code, "keine Installation ohne Rückfrage")
pruef("canRequestPackageInstalls" not in code, "es wird nicht nach der Installations-Erlaubnis gefragt")
pruef("ACTION_MANAGE_UNKNOWN_APP_SOURCES" not in code, "die Seite „Unbekannte Apps installieren“ wird nicht geöffnet")

print("4. Wie gebaut wird")
pruef('android:debuggable="true"' not in manifest and "isDebuggable = true" not in gradle, "nichts ist als „debuggable“ gebaut")
ziel = re.search(r"targetSdk\s*=\s*(\d+)", gradle)
pruef(ziel is not None and int(ziel.group(1)) >= 34, f"das Ziel-Android ist aktuell genug (targetSdk {ziel.group(1) if ziel else '?'})")

print("5. Der Weg über „Downloads“ ist da")
pruef("fun bereitlegen(" in code, "die geladene Fassung wird bereitgelegt")
pruef("ACTION_VIEW_DOWNLOADS" in code, "und „Downloads“ lässt sich aus der App öffnen")
pruef("downloadsLeeren" in code, "alte Installationsdateien werden vorher entfernt")

print("6. Nichts verschickt Daten nebenbei, nichts läuft unverschlüsselt")
pruef(manifest.count('tools:node="remove"') >= 3 and "TransportBackendDiscovery" in manifest, "der Statistik-Versand der Bilderkennung ist abgeschaltet")
pruef('manifestPlaceholders["klartext"] = if (System.getenv("PIKS_TEST") == "1") "true" else "false"' in gradle, "unverschlüsseltes Netz gibt es nur im Testbau")
pruef("addJavascriptInterface" not in code and "WebView(" not in code, "keine eingebettete Webseite")

print("7. Der Unterschriften-Schlüssel ist nicht öffentlich")
for ordner, unter, dateien in os.walk(WURZEL):
    unter[:] = [u for u in unter if u not in (".git", "build", ".gradle")]
    for name in dateien:
        pruef(not name.lower().endswith((".keystore", ".jks", ".p12", ".pfx")) and "schluessel" not in name.lower(), f"kein Schlüssel: {name}") if name.lower().endswith((".keystore", ".jks", ".p12", ".pfx")) or "schluessel" in name.lower() else None
pruef("storePassword = \"" not in gradle, "kein Passwort in der Bauanleitung")

print()
if fehler:
    print(f"{len(fehler)} Fehler:")
    for f in fehler:
        print("  - " + f)
    sys.exit(1)
print("Berechtigungen: alles in Ordnung.")
