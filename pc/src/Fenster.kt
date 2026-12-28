package de.gansklebrig.piks.pc

import java.awt.Desktop
import java.io.File
import java.util.concurrent.TimeUnit

/** Alles, was mit Windows spricht: Fenster, Ordnerdialog, Explorer, Papierkorb */
object Fenster {
    @Volatile private var proz: Process? = null
    fun browser(): String? {
        if (!windows) return listOf("/usr/bin/google-chrome", "/usr/bin/chromium").firstOrNull { File(it).exists() }
        val ordner = listOfNotNull(System.getenv("ProgramFiles(x86)"), System.getenv("ProgramFiles"), System.getenv("LOCALAPPDATA"))
        return listOf("Microsoft\\Edge\\Application\\msedge.exe", "Google\\Chrome\\Application\\chrome.exe").firstNotNullOfOrNull { p -> ordner.map { File(it, p) }.firstOrNull { it.exists() }?.path }
    }
    fun oeffnen(adresse: String) {
        val b = browser(); if (b == null) { runCatching { Desktop.getDesktop().browse(java.net.URI(adresse)) }.onFailure { protokoll("Browser", it) }; return }
        // Eigenes Verzeichnis: Das Fenster teilt nichts mit dem normalen Browser, und sein kleiner Zwischenspeicher bleibt bei Piks
        val a = arrayListOf(b, "--app=$adresse", "--user-data-dir=" + File(Orte.daten, "fenster").path, "--no-first-run", "--no-default-browser-check", "--disable-sync", "--disable-extensions", "--disable-background-mode", "--disk-cache-size=60000000", "--autoplay-policy=no-user-gesture-required", "--window-size=1480,940", "--disable-features=msEdgeSidebarV2,msHubApps,Translate,CalculateNativeWinOcclusion")
        if (!windows) a += listOf("--no-sandbox")
        proz = ProcessBuilder(a).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    }
    fun zu() { proz?.let { p -> p.descendants().forEach { it.destroy() }; p.destroy() } }

    /** Der echte Windows-Ordnerdialog (IFileOpenDialog), über PowerShell aufgerufen */
    private const val WAHL = """
${'$'}ErrorActionPreference='Stop'
[Console]::OutputEncoding=[Text.Encoding]::UTF8
Add-Type -TypeDefinition @'
using System; using System.Runtime.InteropServices;
[ComImport, Guid("DC1C5A9C-E88A-4dde-A5A1-60F82A20AEF7")] class Dialog {}
[ComImport, Guid("42f85136-db7e-439c-85f1-e4075d135fc8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)] interface IFileDialog {
 [PreserveSig] int Show(IntPtr h); void a1(uint a, IntPtr b); void a2(uint a); void a3(out uint a); void a4(IntPtr a, out uint b); void a5(uint a); void SetOptions(uint o); void GetOptions(out uint o);
 void a6(IntPtr a); void a7(IntPtr a); void a8(out IntPtr a); void a9(out IntPtr a); void b1([MarshalAs(UnmanagedType.LPWStr)] string s); void b2(out IntPtr a); void SetTitle([MarshalAs(UnmanagedType.LPWStr)] string s); void SetOkButtonLabel([MarshalAs(UnmanagedType.LPWStr)] string s); void b3([MarshalAs(UnmanagedType.LPWStr)] string s); void GetResult(out IShellItem i); }
[ComImport, Guid("43826D1E-E718-42EE-BC55-A1E261C37BFE"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)] interface IShellItem { void a1(IntPtr a, ref Guid b, ref Guid c, out IntPtr d); void a2(out IShellItem a); void GetDisplayName(uint n, [MarshalAs(UnmanagedType.LPWStr)] out string s); }
public static class Wahl { [DllImport("user32.dll")] static extern IntPtr GetForegroundWindow();
 public static string Los(string t) { var d = (IFileDialog)new Dialog(); uint o; d.GetOptions(out o); d.SetOptions(o | 0x20 | 0x40 | 0x800); d.SetTitle(t); if (d.Show(GetForegroundWindow()) != 0) return ""; IShellItem i; d.GetResult(out i); string s; i.GetDisplayName(0x80058000, out s); return s; }
 public static string Datei(string t) { var d = (IFileDialog)new Dialog(); uint o; d.GetOptions(out o); d.SetOptions(o | 0x40 | 0x800 | 0x1000); d.SetTitle(t); if (d.Show(GetForegroundWindow()) != 0) return ""; IShellItem i; d.GetResult(out i); string s; i.GetDisplayName(0x80058000, out s); return s; }
 public static bool Probe() { var d = (IFileDialog)new Dialog(); uint o; d.GetOptions(out o); d.SetOptions(o | 0x20); d.SetTitle("Probe"); d.GetOptions(out o); return (o & 0x20) != 0; } }
'@
"""
    private fun ps(befehl: String, warten: Long): String { val f = File.createTempFile("wahl", ".ps1", Orte.temp); try { f.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + (WAHL + befehl).toByteArray())
        val p = ProcessBuilder("powershell.exe", "-NoProfile", "-STA", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden", "-File", f.path).redirectError(ProcessBuilder.Redirect.DISCARD).start(); p.outputStream.close(); val t = p.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8).trim().trimStart('\uFEFF'); if (!p.waitFor(warten, TimeUnit.SECONDS)) p.destroyForcibly(); if (p.exitValue() != 0) throw Grund("Der Ordnerdialog ließ sich nicht öffnen."); return t } finally { f.delete() } }
    /** null = abgebrochen */
    fun ordnerWahl(titel: String): File? { if (!windows) return System.getProperty("piks.ordnerwahl")?.let { File(it) }; return ps("[Wahl]::Los('${titel.replace("'", "''")}')", 3600).takeIf { it.isNotEmpty() }?.let { File(it) } }
    /** Irgendeine Datei; null = abgebrochen */
    fun dateiWahl(titel: String): File? { if (!windows) return System.getProperty("piks.dateiwahl")?.let { File(it) }; return ps("[Wahl]::Datei('${titel.replace("'", "''")}')", 3600).takeIf { it.isNotEmpty() }?.let { File(it) } }
    /** Die Datei selbst in die Zwischenablage, zum Einfügen in WhatsApp, Telegram oder eine Mail */
    fun kopieren(f: File) { if (!windows) { protokoll("Kopiert ${f.path}"); return }; val p = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-STA", "-WindowStyle", "Hidden", "-Command", "Set-Clipboard -LiteralPath \$env:PIKS_DATEI -ErrorAction Stop").also { it.environment()["PIKS_DATEI"] = f.path }.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start(); p.outputStream.close(); if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); throw Grund("Die Datei ließ sich nicht kopieren.") }; if (p.exitValue() != 0) throw Grund("Die Datei ließ sich nicht kopieren.") }
    /** Für den Selbsttest: Lässt sich der Dialog überhaupt anlegen? */
    fun dialogProbe() = !windows || ps("[Wahl]::Probe()", 60) == "True"

    fun imExplorer(f: File) { if (windows) ProcessBuilder("explorer.exe", "/select,", f.path).start() else protokoll("Explorer ${f.path}") }

    /** In den Windows-Papierkorb. Auf Laufwerken ohne Papierkorb (USB-Stick, Netz) würde Windows endgültig löschen, darum lehnt Piks dort ab. */
    fun papierkorb(f: File) {
        if (!f.exists()) return
        if (!windows) { val z = File(Orte.daten, "papierkorb").apply { mkdirs() }; java.nio.file.Files.move(f.toPath(), Foto.frei(z, f.nameWithoutExtension, f.extension).toPath()); return }
        if (!mitPapierkorb(f)) throw Grund("Auf diesem Laufwerk gibt es keinen Papierkorb. „${f.name}“ wurde nicht gelöscht. Du kannst die Datei im Explorer selbst löschen.")
        // Eine Vorschau kann die Datei noch einen Augenblick offen halten
        for (versuch in 0..5) { if (runCatching { Desktop.getDesktop().moveToTrash(f) }.getOrDefault(false) && !f.exists()) return; Thread.sleep(250) }
        if (f.exists()) throw Grund("„${f.name}“ ließ sich nicht löschen. Vielleicht ist die Datei gerade woanders geöffnet.")
    }
    /** Auf einer neuen Festplatte legt Windows den Papierkorb erst beim ersten Löschen an. Darum zählt, ob es ein fest eingebautes Laufwerk ist. */
    private val feste = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private fun fest(wurzel: String) = feste.getOrPut(wurzel) { Regex("[A-Za-z]:\\\\").matches(wurzel) && runCatching {
        val p = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", "[IO.DriveInfo]::new('$wurzel').DriveType").redirectError(ProcessBuilder.Redirect.DISCARD).start(); p.outputStream.close(); val t = p.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8).trim(); p.waitFor(20, TimeUnit.SECONDS); t == "Fixed" }.getOrDefault(false) }
    private fun mitPapierkorb(f: File): Boolean { val p = f.absolutePath; if (p.startsWith("\\\\")) return false; val wurzel = f.toPath().toAbsolutePath().root ?: return false; if (!File(wurzel.toFile(), "\$Recycle.Bin").exists() && !fest(wurzel.toString())) return false
        return runCatching { java.nio.file.Files.getFileStore(f.toPath()).getAttribute("volume:isRemovable") != true }.getOrDefault(true) }
}
