#!/bin/bash
# Baut Piks für Windows. Läuft unter Linux und in der Git-Bash von Windows gleich; das MSI selbst gibt es nur unter Windows.
#   pc/paket/bauen.sh jar              nur übersetzen
#   pc/paket/bauen.sh ordner 1.0.7     dazu ffmpeg, Oberfläche, Lizenzen und Java-Laufzeit zusammenstellen
#   pc/paket/bauen.sh msi 1.0.7        dazu das Installationspaket und version-pc.json
# Ergebnis: pc/paket/build/. Alles Heruntergeladene hat hier eine feste Prüfsumme. Braucht JDK 21, curl und Python.
set -euo pipefail
cd "$(dirname "$0")/../.."
WAS=${1:-jar}; V=${2:-0.0.0}; P=pc/paket; B=$P/build; L=$B/laden; Q=app/src/main/java/de/gansklebrig/piks
[[ $V =~ ^[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,5}$ ]] || { echo "Fassung „$V“ passt nicht (gebraucht: 1.0.7)"; exit 1; }
mkdir -p "$L"
WIN=nein; case "$(uname -s)" in MINGW*|MSYS*) WIN=ja;; esac

# ---- Heruntergeladenes: Summe vom selben Release (Kotlin: .sha256, ffmpeg: checksums.sha256). WiX nennt keine, dort gilt die Summe des ersten Ladens. ----
KOTLIN=2.3.21
KOTLIN_SHA=a8cfc1d62cd4d0de4d04f42575e40135bd620588c17d568a20eb9c7c259af14f
FF_TAG=autobuild-2026-11-30-12-45
FF=ffmpeg-n8.1.3-1018-g945159fc5b-win64-gpl-shared-8.1
FF_SHA=c857d67074b27ebbe31f22aaffea840dbf471d199c141b7fa89f1f18c28c4022
WIX_SHA=6ac824e1642d6f7277d0ed7ea09411a508f6116ba6fae0aa5f2c7daa2ff43d31

hole() { # Adresse Summe Datei
  if [ -f "$3" ] && echo "$2 *$3" | sha256sum -c --status -; then return; fi
  rm -f "$3"; echo "Lade ${1##*/}"; curl -fsSL --proto '=https' --retry 4 --retry-all-errors -o "$3" "$1"
  echo "$2 *$3" | sha256sum -c --status - || { echo "Prüfsumme stimmt nicht: $1 ($(sha256sum "$3" | cut -c1-64))"; rm -f "$3"; exit 1; }
}

auspacken() { local z="$PWD/$1"; mkdir -p "$2"; (cd "$2" && jar xf "$([ $WIN = ja ] && cygpath -m "$z" || echo "$z")"); }   # „jar“ gibt es überall, „unzip“ unter Windows nicht

# ---- Übersetzen ----
hole "https://github.com/JetBrains/kotlin/releases/download/v$KOTLIN/kotlin-compiler-$KOTLIN.zip" $KOTLIN_SHA "$L/kotlin.zip"
[ -d "$B/kotlin-$KOTLIN" ] || { rm -rf "$B/k.neu"; auspacken "$L/kotlin.zip" "$B/k.neu"; mv "$B/k.neu" "$B/kotlin-$KOTLIN"; }
KL=$B/kotlin-$KOTLIN/kotlinc/lib
# Die reinen Rechendateien der Handy-App werden direkt mit übersetzt, nie kopiert
RECHNUNG=""; for f in $(grep -v '^#' $P/rechendateien.txt | tr -d '\r'); do RECHNUNG="$RECHNUNG $Q/$f.kt"; done
echo "Übersetze"
java -Xmx3g -Dfile.encoding=UTF-8 -cp "$KL/kotlin-preloader.jar" org.jetbrains.kotlin.preloading.Preloader -cp "$KL/kotlin-compiler.jar" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -nowarn -jvm-target 21 -include-runtime $RECHNUNG pc/src/*.kt -d "$B/piks.jar"
[ "$WAS" = jar ] && exit 0

# ---- Zusammenstellen ----
A=$B/app; rm -rf "$A"; mkdir -p "$A/ffmpeg" "$A/lizenzen"
cp "$B/piks.jar" "$A/"; cp -r pc/ui "$A/ui"; cp pc/ui.html "$A/ui/"; printf '%s\n' "$V" > "$A/version.txt"
mkdir -p "$A/netze"; cp pc/netze/*.tflite app/src/main/assets/gesicht.tflite "$A/netze/"
cp app/src/main/assets/schrift/InstrumentSans.ttf app/src/main/assets/schrift/Marcellus.ttf "$A/"
hole "https://github.com/BtbN/FFmpeg-Builds/releases/download/$FF_TAG/$FF.zip" $FF_SHA "$L/ffmpeg.zip"
rm -rf "$B/ff"; auspacken "$L/ffmpeg.zip" "$B/ff"
cp "$B/ff/$FF/bin/"{ffmpeg.exe,ffprobe.exe,*.dll} "$A/ffmpeg/"; cp "$B/ff/$FF/LICENSE.txt" "$A/lizenzen/FFmpeg-GPL.txt"
sed -e "s/@FASSUNG@/$FF/" -e "s/@TAG@/$FF_TAG/" $P/LIZENZEN.txt > "$A/lizenzen/LIESMICH.txt"
cp "$B/kotlin-$KOTLIN/kotlinc/license/LICENSE.txt" "$A/lizenzen/Kotlin-Apache.txt" 2>/dev/null || cp "$B/kotlin-$KOTLIN/kotlinc/license/LICENSE" "$A/lizenzen/Kotlin-Apache.txt"
rm -rf "$B/laufzeit"
jlink --add-modules java.base,java.desktop,java.net.http,java.management,jdk.management,jdk.httpserver,jdk.crypto.ec,jdk.localedata,jdk.unsupported --include-locales=de,en \
  --strip-debug --strip-native-commands --no-header-files --no-man-pages --compress zip-6 --output "$B/laufzeit"
[ "$WAS" = ordner ] && { du -sh "$A" "$B/laufzeit"; exit 0; }

# ---- Installationspaket ----
[ $WIN = ja ] || { echo "Das Installationspaket lässt sich nur unter Windows bauen"; exit 1; }
hole https://github.com/wixtoolset/wix3/releases/download/wix3141rtm/wix314-binaries.zip $WIX_SHA "$L/wix.zip"
[ -d "$B/wix" ] || { rm -rf "$B/w.neu"; auspacken "$L/wix.zip" "$B/w.neu"; mv "$B/w.neu" "$B/wix"; }
export PATH="$PWD/$B/wix:$PATH"
# Die Vorlage aus dem JDK mit zwei Änderungen: Die alte Fassung wird erst innerhalb der Installation entfernt. Bricht sie ab,
# stellt Windows die alte wieder her (sonst wäre Piks dann ganz weg). „amus“: jede Datei wird neu geschrieben.
JH=$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java.home = //p' | tr -d '\r'); rm -rf "$B/vorlage" "$B/res"; mkdir -p "$B/vorlage" "$B/res"
jimage extract --dir "$B/vorlage" --include 'regex:.*/main\.wxs' "$(cygpath -m "$JH")/lib/modules"
W=$(find "$B/vorlage" -name main.wxs | head -1); [ -n "$W" ] || { echo "main.wxs nicht im JDK gefunden"; exit 1; }
[ "$(grep -c '<RemoveExistingProducts Before="CostInitialize"' "$W")" = 1 ] && [ "$(grep -c '<Media ' "$W")" -ge 1 ] || { echo "Die Vorlage des JDK hat sich geändert:"; cat "$W"; exit 1; }
sed -e 's#<RemoveExistingProducts Before="CostInitialize" */>#<RemoveExistingProducts After="InstallInitialize"/>#' \
    -e '0,/<Media /s##<Property Id="REINSTALLMODE" Value="amus"/>\n    <Media #' "$W" > "$B/res/main.wxs"
grep -n 'RemoveExistingProducts\|REINSTALLMODE' "$B/res/main.wxs"
rm -rf "$B/msi" "$B/t"; mkdir -p "$B/msi"
# Programm nach %LOCALAPPDATA%\Piks-Programm. Nie nach %LOCALAPPDATA%\Piks (Vorgabe von jpackage!): Dort liegen Tresor und Entwürfe, und Deinstallieren leert den Programmordner.
JAVA_TOOL_OPTIONS="-Duser.language=de -Duser.country=DE" MSYS2_ARG_CONV_EXCL='*' jpackage --type msi --name Piks --java-options -XX:MaxRAMPercentage=40 --java-options -XX:MinHeapFreeRatio=10 --java-options -XX:MaxHeapFreeRatio=30 --java-options -XX:G1PeriodicGCInterval=30000 --java-options -XX:MaxDirectMemorySize=3g --app-version "$V" --vendor gansklebrig --description "Bilder ansehen, Filme schneiden" \
  --input "$A" --main-jar piks.jar --main-class de.gansklebrig.piks.pc.HauptKt --runtime-image "$B/laufzeit" --icon $P/piks.ico --resource-dir "$B/res" --temp "$B/t" \
  --win-per-user-install --win-upgrade-uuid 6f1c7c0e-52b5-4d1b-9a55-0f3f0c1f7a52 --install-dir Piks-Programm --win-menu --win-menu-group Piks --win-shortcut --dest "$B/msi" --verbose > "$B/jpackage.txt" 2>&1 || { tail -60 "$B/jpackage.txt"; exit 1; }
M=$B/msi/Piks-$V.msi; [ -f "$M" ] || { ls "$B/msi"; exit 1; }
S=$(sha256sum "$M" | cut -d' ' -f1); G=$(stat -c %s "$M")
"$(command -v python || command -v python3)" - "$V" "$S" "$G" $P/NEU.txt "$B/msi/version-pc.json" <<'PY'
import json, sys
v, s, g, neu, ziel = sys.argv[1:]
json.dump({"version": v, "notes": open(neu, encoding="utf-8").read().strip()[:900], "size": int(g), "sha256": s,
           "msi": f"https://github.com/gansklebrig/piks/releases/download/pc-v{v}/Piks-{v}.msi"}, open(ziel, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
PY
echo "Fertig: $M, $G Byte, SHA-256 $S"
