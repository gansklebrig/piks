package de.gansklebrig.piks

import java.io.File
import java.io.InputStream
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * Briefkasten des Tresors: Hineinlegen geht ohne Passwort, Ansehen nur mit. Reine JVM-Datei, auch vom PC-Programm benutzt.
 *
 * Beim ersten Öffnen entsteht ein Schlüsselpaar. Der öffentliche Teil liegt offen da und kann nur verschließen; der geheime ist mit dem Hauptschlüssel eingepackt.
 * Ein Brief ist eine gewöhnliche Tresordatei ([Safe]) mit eigenem Zufallsschlüssel, daneben liegt dieser Schlüssel, verschlossen mit dem öffentlichen Teil, samt Ordner im Tresor.
 * Das Paar ist eines auf der Kurve P-256 (Fassung 2): Es entsteht sofort, auch wenn das Handy gleich wieder weggesteckt wird. Fassung 1 (RSA) gibt es bei Tresoren am PC, die vor dem 28.12.2026 geöffnet wurden; sie gilt weiter.
 * Beim nächsten Öffnen schreibt [leeren] die Briefe in das gewöhnliche Format um. Das Format der Tresordateien selbst ändert sich dadurch nicht.
 */
object Eingang {
    const val SCHLOSS = "eingang.txt"; const val BRIEF = ".brief"; const val SCHLUESSEL = ".briefschl"; private const val ZWEI = "piks-eingang 2"
    private val OAEP = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
    private fun rsa(art: Int, k: java.security.Key) = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding").apply { init(art, k, OAEP) }
    private fun zu(k: ByteArray, wort: String, d: ByteArray): ByteArray { val iv = Safe.zufall(12); return iv + Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, iv)); updateAAD(wort.toByteArray()); doFinal(d) } }
    private fun auf(k: ByteArray, wort: String, d: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, SecretKeySpec(k, "AES"), GCMParameterSpec(128, d, 0, 12)); updateAAD(wort.toByteArray()); doFinal(d, 12, d.size - 12) }
    private fun text(b: ByteArray) = Base64.getEncoder().encodeToString(b); private fun byte(s: String) = Base64.getDecoder().decode(s)
    private fun sicher(ziel: File, t: String) { val n = File(ziel.path + ".neu"); java.io.FileOutputStream(n).use { it.write(t.toByteArray()); it.fd.sync() }; if (n.readText() != t) { n.delete(); throw Safe.Falsch("Der Speicher ist voll.") }; java.nio.file.Files.move(n.toPath(), ziel.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING) }

    private fun kurve() = KeyPairGenerator.getInstance("EC").apply { initialize(java.security.spec.ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    /** Gemeinsamer Schlüssel aus dem eigenen geheimen und dem fremden öffentlichen Teil; [mit] bindet ihn an diesen einen Brief */
    private fun gemeinsam(eigen: PrivateKey, fremd: PublicKey, mit: ByteArray): ByteArray { val z = javax.crypto.KeyAgreement.getInstance("ECDH").run { init(eigen); doPhase(fremd, true); generateSecret() }; return java.security.MessageDigest.getInstance("SHA-256").run { update("piks-brief".toByteArray()); update(mit); digest(z) }.also { z.fill(0) } }
    private fun einpacken(schloss: PublicKey, k: ByteArray): String { if (schloss.algorithm == "RSA") return text(rsa(Cipher.ENCRYPT_MODE, schloss).doFinal(k)); val e = kurve(); val o = e.public.encoded; return text(o) + ":" + text(zu(gemeinsam(e.private, schloss, o), "brief", k)) }
    private fun auspacken(geheim: PrivateKey, t: String): ByteArray { if (':' !in t) return rsa(Cipher.DECRYPT_MODE, geheim).doFinal(byte(t)); val o = byte(t.substringBefore(':')); return auf(gemeinsam(geheim, KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(o)), o), "brief", byte(t.substringAfter(':'))) }

    /** null = der Tresor wurde seit dem Update noch nie geöffnet; dann geht es noch nicht ohne Passwort */
    fun offen(ordner: File): PublicKey? = runCatching { val l = File(ordner, SCHLOSS).readLines(); KeyFactory.getInstance(if (l[0] == ZWEI) "EC" else "RSA").generatePublic(X509EncodedKeySpec(byte(l[1]))) }.getOrNull()
    /** Bei jedem Öffnen: legt das Schloss an, wenn es fehlt, und stellt sicher, dass der öffentliche Teil zum geheimen gehört und nicht ausgetauscht wurde */
    fun schloss(haupt: ByteArray, ordner: File): PrivateKey { val f = File(ordner, SCHLOSS)
        val l = if (f.exists()) f.readLines() else emptyList()   // ein Lesefehler bricht hier ab: ein neues Schloss würde Wartendes für immer verschließen
        val alt = runCatching { val d = auf(haupt, "eingang", byte(l[2])); if (l[0] == ZWEI) { val n = (d[0].toInt() and 255 shl 8) or (d[1].toInt() and 255); d.copyOfRange(2, 2 + n) to KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(d.copyOfRange(2 + n, d.size))) }
            else { val kf = KeyFactory.getInstance("RSA"); val p = kf.generatePrivate(PKCS8EncodedKeySpec(d)); (p as RSAPrivateCrtKey).let { kf.generatePublic(RSAPublicKeySpec(it.modulus, it.publicExponent)).encoded } to p } }.getOrNull()
        if (alt != null) { val pub = text(alt.first); if (l[1] != pub) sicher(f, l[0] + "\n" + pub + "\n" + l[2]); return alt.second }
        if (l.isNotEmpty()) f.copyTo(File(ordner, "eingang-alt-${System.currentTimeMillis()}.txt"))
        val p = kurve(); val o = p.public.encoded; sicher(f, ZWEI + "\n" + text(o) + "\n" + text(zu(haupt, "eingang", byteArrayOf((o.size shr 8).toByte(), o.size.toByte()) + o + p.private.encoded))); return p.private }
    fun briefe(ordner: File): List<File> = ordner.listFiles { f -> f.name.endsWith(BRIEF) && File(f.path.removeSuffix(BRIEF) + SCHLUESSEL).exists() }?.toList() ?: emptyList()
    fun weg(brief: File) { File(brief.path.removeSuffix(BRIEF) + SCHLUESSEL).delete(); brief.delete() }
    /** Verschließt und liest zur Probe alles noch einmal; erst danach darf das Original weg. [fach] = Ordner im Tresor. Liefert den Brief und die Länge. */
    fun legen(schloss: PublicKey, ordner: File, fach: String, ein: InputStream, ab: () -> Boolean = { false }, fort: (Long) -> Unit = {}, angaben: (Long) -> String): Pair<File, Long> {
        val name = java.util.UUID.randomUUID().toString(); val f = File(ordner, name + BRIEF); val t = File(f.path + ".teil"); val k = Safe.zufall(64); val eins = k.copyOf(32); val zwei = k.copyOfRange(32, 64)
        try { val (n, sha) = Safe.schreiben(eins, ein, t, ab, fort, angaben); if (!Safe.stimmt(eins, t, n, sha)) throw Safe.Falsch("Die Kopie stimmt nicht."); sicher(File(ordner, name + SCHLUESSEL), einpacken(schloss, k) + "\n" + text(zu(zwei, "fach", fach.toByteArray()))); if (!t.renameTo(f)) throw Safe.Falsch("Der Speicher ist voll."); return f to n }
        catch (e: Throwable) { File(ordner, name + SCHLUESSEL).delete(); throw e } finally { t.delete(); k.fill(0); eins.fill(0); zwei.fill(0) } }
    /** Schreibt alle Briefe in gewöhnliche Tresordateien um. Bricht es ab, geht es beim nächsten Mal weiter. [einordnen] bekommt Ordner → Namen, bevor die Briefe verschwinden. Liefert, wie viele nicht lesbar waren. */
    fun leeren(haupt: ByteArray, ordner: File, ab: () -> Boolean, fort: (Float) -> Unit, einordnen: (Map<String, List<String>>) -> Unit): Int {
        // Reste abgebrochener Versuche; ihr Original ist noch da, gelöscht wird es erst nach dem fertigen Brief
        val gestern = System.currentTimeMillis() - 86_400_000L; ordner.listFiles { f -> f.lastModified() < gestern && (f.name.endsWith("$BRIEF.teil") || f.name.endsWith("$SCHLUESSEL.neu") || f.name.endsWith(SCHLUESSEL) && !File(f.path.removeSuffix(SCHLUESSEL) + BRIEF).exists()) }?.forEach { it.delete() }
        val l = briefe(ordner); if (l.isEmpty()) return 0; val geheim = schloss(haupt, ordner); val gesamt = l.sumOf { it.length() }.coerceAtLeast(1); var n = 0L; var schlecht = 0; val fertig = ArrayList<Pair<File, String>>()
        fun abschliessen() { if (fertig.isEmpty()) return; fertig.filter { it.second.isNotEmpty() }.groupBy({ it.second }, { it.first.name.removeSuffix(BRIEF) }).let { if (it.isNotEmpty()) einordnen(it) }; fertig.forEach { weg(it.first) }; fertig.clear() }
        try { for (f in l) { if (ab()) break; val name = f.name.removeSuffix(BRIEF); val ziel = File(ordner, name + Safe.ENDUNG); val t = File(ziel.path + ".teil")
            try { val z = File(ordner, name + SCHLUESSEL).readLines(); val k = auspacken(geheim, z[0]); val eins = k.copyOf(32); val fach = String(auf(k.copyOfRange(32, 64), "fach", byte(z[1])))
                try { Safe.Offen(eins, f).use { o -> val schon = ziel.exists() && runCatching { Safe.Offen(haupt, ziel).use { it.laenge == o.laenge && it.angaben == o.angaben } }.getOrDefault(false)
                    if (!schon) { val (m, sha) = Safe.schreiben(haupt, o.strom(), t, ab, { fort((n + it) / gesamt.toFloat()) }) { o.angaben }; if (m != o.laenge || !Safe.stimmt(haupt, t, m, sha)) throw Safe.Falsch("Die Kopie stimmt nicht."); if (!t.renameTo(ziel)) throw java.io.IOException("Speicher") } } } finally { k.fill(0); eins.fill(0) }
                fertig += f to fach; if (fertig.size >= 100) abschliessen() } catch (e: InterruptedException) { break } catch (e: java.io.IOException) { throw e } catch (e: Exception) { schlecht++ } finally { t.delete() }
            n += f.length(); fort(n / gesamt.toFloat()) } } finally { abschliessen() }
        return schlecht }
}
