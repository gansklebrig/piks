# Piks (Android-Galerie, Paket `de.gansklebrig.piks`)

**Dieses Repo ist öffentlich.** Nie Schlüssel, Passwörter, Tokens oder private Bilder einchecken.

- Kotlin ohne AndroidX, Oberfläche komplett im Code, minSdk 30. Quellen: `app/src/main/java/de/gansklebrig/piks/`
  - `MainActivity` Fenster, Schichten (`Schicht`), Rechte · `Seiten` drei Seiten, Raster-Seite, Alben, Suche, Ton · `Raster` Bilderraster (eigene Zeichnung, virtuelle Knoten für TalkBack/Test)
  - `Betrachter` Vollbild (1. Tipp nur Bild, 2. Tipp Knöpfe; Video: 2. Tipp startet, 3. Tipp Knöpfe) · `Bearbeiter` (`Rezept` = umkehrbare Bearbeitung) · `VideoSchnitt` · `Farbe` (reine Rechnung → Farbtabelle 33³, ohne Android) · `FarbTafel` (Regler, `Faerber` = CPU für Fotos) · `VideoFarbe` (OpenGL-Vorschau und Neuberechnung; Shader muss zu `Tabelle`/`Rezept.malen` passen) · `Drehregler` (tippen = 0, halten+drehen = Regler wechseln)
  - `Daten` Bestand + SQLite (`Lager`) · `Aktionen` Teilen, Löschen, Verschieben, `Tresor`, `Teiler` · `Exif` · `Analyse` ML Kit + MobileFaceNet, nur auf dem Gerät · `Suche` · `Karte` OSM · `Wolke` OneDrive (liest; Hochladen nur nach Freigabe) · `Updater`
  - `Look` gemerkte Farben + Anwenden auf viele (`Fotos.schreiben` in `Bearbeiter.kt` ist der einzige Speicherweg für Fotos) · `Lichtspur` GLES3 mit GL_MAX, `SpurSeite`, `Neu.foto` · `Collage` · `Rueckblick` Leiste, Jahre, Widget (`res/layout/widget.xml`) · `Aufraeumen` Schärfe + 16×16-Vergleich, Tabelle `guete`; schlägt Favoriten/Bearbeitete nie vor, markiert nichts von selbst
  - `WolkeSeite` (in `Wolke.kt`) ist die eine OneDrive-Seite; Marke im Raster über `Wolke.marke`. `Wolke.probeAn()` = erfundener Stand, nur im Emulator-Bau (`testbau` im Manifest, Start mit `--ez wolke_probe true`).
  - `Arbeit` (+ `Dienst`, Vordergrunddienst) = die eine lange Hintergrundarbeit (Film, Hochladen); Ergebnis zeigt `MainActivity.arbeitZeigen` · `FilmBau` (Ton: alles auf 48 kHz Stereo, Rohdateien im Cache, AAC; Bild: `FilmMaler` mit zwei Bildspeichern fürs Überblenden) · `Film` = `FilmSeite`, `MusikWahl` · `Zauber` (reine JVM-Datei, lokal gegen gedrehte Testbilder geprüft) · `Lichtspur.film` · `Aktionen.weitergeben`/`paket`
  - Hochladen: nur nach „Hochladen erlauben“ (Scope `Files.ReadWrite.AppFolder`), nur in den App-Ordner, danach Gegenprobe Größe + quickXorHash; in OneDrive nie löschen oder überschreiben.
- Datenbank `galerie.db` Version 2: neue Tabellen nur mit höherer Version und `onUpgrade`; alte Rezepte (JSON) müssen lesbar bleiben. Drehen/Spiegeln immer über `Rezept.umformen`, sonst rutscht Verpixeltes vom Gesicht.
- Zwei Designs über `Stil.b`: A „Goldfaden“, B „Passepartout“. Immer beide prüfen. Kein Blau.
- Regeln: Original nie überschreiben · Löschen über den System-Papierkorb · Tresor: erst geprüfte Kopie + Eintrag, dann Original löschen · „gesichert“ nur bei gleicher Größe UND quickXorHash · Ort beim Teilen entfernen, sonst nicht teilen.
- Zweig `probe`: gleicher Bau und Test ohne Release – für größere Änderungen zuerst dorthin.
- Bauen: Push auf `main` → bauen → Emulator-Test (`tools/uitest.py`, Bericht im Zweig `testbericht`) → bei bestandenem Test Release `v<Basis>.<Lauf>` mit `Piks.apk` + `version.json`. Die App liest `releases/latest/download/version.json`; keine weitere Ablage nötig. Commit-Text = Hinweise im Update (kurz, deutsch).
- Signatur nur als Secret `PIKSKEY` (`<Passwort>:<PKCS12 als Base64>`, Alias `piks`). Nie ändern. Ohne Secret nur Probebau.
- `tools/erlaubnis-pruefen.py` läuft vor dem Bau: keine Installations-Berechtigung, kein „alle Dateien“, kein Schlüssel im Repo.
- Lokal: kein SDK; Typprüfung mit Kotlin-Compiler (GitHub-Release) gegen `android.jar` aus `Sable/android-platforms` und Attrappen für ML Kit/TFLite/R.
