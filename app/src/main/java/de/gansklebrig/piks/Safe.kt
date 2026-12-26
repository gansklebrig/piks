package de.gansklebrig.piks

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Verschlüsselte Dateien des Tresors. Reine JVM-Datei, am PC geprüft. Auch das Windows-Programm liest dieses Format: nichts daran ändern, nur eine neue Kennung ergänzen.
 *
 * Datei: `PIKSAFE1`, 16 Byte Salz, Angaben (2048 Byte Klartext, mit Nullen gefüllt, + 16 Prüfbyte), dann Stücke von 65536 Byte (+ 16 Prüfbyte je Stück).
 * Je Datei ein eigener Schlüssel: HMAC-SHA256(Hauptschlüssel, "datei" + Salz). AES-256-GCM, Zähler = Nummer des Stücks (Angaben: −1), Kopf und Nummer gehen in die Prüfung ein.
 * Die echte Länge steht in den geschützten Angaben, darum fällt auch eine abgeschnittene Datei auf.
 */
object Safe {
    const val STUECK = 65536; const val ANGABEN = 2048; const val KOPF = 24; const val AB = (KOPF + ANGABEN + 16).toLong(); const val ENDUNG = ".piks"
    private val MARKE = "PIKSAFE1".toByteArray(); private val zufall = SecureRandom()
    class Falsch(s: String) : Exception(s)
    fun zufall(n: Int) = ByteArray(n).also { zufall.nextBytes(it) }
    private fun hmac(k: ByteArray, wort: String, d: ByteArray) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(k, "HmacSHA256")); update(wort.toByteArray()); doFinal(d) }
    private fun gcm(art: Int, k: ByteArray, nr: Long, kopf: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply { val n = ByteBuffer.allocate(12).putInt(0).putLong(nr).array(); init(art, SecretKeySpec(k, "AES"), GCMParameterSpec(128, n)); updateAAD(kopf); updateAAD(ByteBuffer.allocate(8).putLong(nr).array()) }

    // ---------- Passwort ----------
    /** Der Hauptschlüssel, eingepackt mit dem Passwort. Darf in OneDrive liegen: ohne Passwort ist er wertlos. */
    class Huelle(val kennung: String, val runden: Int, val salz: ByteArray, val iv: ByteArray, val inhalt: ByteArray) {
        fun text() = Base64.getEncoder().run { "piks-tresor 1\nkennung $kennung\nrunden $runden\nsalz ${encodeToString(salz)}\niv ${encodeToString(iv)}\nschluessel ${encodeToString(inhalt)}\n" }
        companion object { fun lies(t: String): Huelle { val m = t.trim().lines().associate { it.substringBefore(' ') to it.substringAfter(' ').trim() }; if (m["piks-tresor"] != "1") throw Falsch("Diese Schlüsseldatei kennt Piks nicht."); val b = Base64.getDecoder(); val r = m["runden"]!!.toInt(); if (r !in 100_000..10_000_000) throw Falsch("Diese Schlüsseldatei ist beschädigt."); return Huelle(m["kennung"]!!, r, b.decode(m["salz"]), b.decode(m["iv"]), b.decode(m["schluessel"])) } }
    }
    const val RUNDEN = 600_000
    private fun ausPasswort(pw: CharArray, salz: ByteArray, runden: Int): ByteArray { val s = PBEKeySpec(java.text.Normalizer.normalize(java.nio.CharBuffer.wrap(pw), java.text.Normalizer.Form.NFC).toCharArray(), salz, runden, 256); try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(s).encoded } finally { s.clearPassword() } }
    fun einpacken(haupt: ByteArray, pw: CharArray, kennung: String, runden: Int = RUNDEN): Huelle { val salz = zufall(16); val iv = zufall(12); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(ausPasswort(pw, salz, runden), "AES"), GCMParameterSpec(128, iv)); c.updateAAD(kennung.toByteArray()); return Huelle(kennung, runden, salz, iv, c.doFinal(haupt)) }
    /** null = falsches Passwort */
    fun auspacken(h: Huelle, pw: CharArray): ByteArray? = try { val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, SecretKeySpec(ausPasswort(pw, h.salz, h.runden), "AES"), GCMParameterSpec(128, h.iv)); c.updateAAD(h.kennung.toByteArray()); c.doFinal(h.inhalt) } catch (e: AEADBadTagException) { null }

    // ---------- Schreiben ----------
    /** Verschlüsselt [ein] nach [ziel]. [angaben] bekommt die wirkliche Länge und liefert den Text dazu. Liefert Länge und SHA-256 des Klartexts. */
    fun schreiben(haupt: ByteArray, ein: InputStream, ziel: File, ab: () -> Boolean = { false }, fort: (Long) -> Unit = {}, angaben: (Long) -> String): Pair<Long, ByteArray> {
        val salz = zufall(16); val kopf = MARKE + salz; val k = hmac(haupt, "datei", salz); val sha = MessageDigest.getInstance("SHA-256"); var n = 0L
        RandomAccessFile(ziel, "rw").use { r -> r.setLength(0); r.write(kopf); r.seek(AB); val b = ByteArray(STUECK); var nr = 0L
            while (true) { if (ab()) throw InterruptedException("abgebrochen"); var m = 0; while (m < STUECK) { val x = ein.read(b, m, STUECK - m); if (x < 0) break; m += x }; if (m == 0) break; sha.update(b, 0, m); r.write(gcm(Cipher.ENCRYPT_MODE, k, nr++, kopf).doFinal(b, 0, m)); n += m; fort(n); if (m < STUECK) break }
            val t = ("$n\n" + angaben(n)).toByteArray(); if (t.size > ANGABEN) throw Falsch("Der Name ist zu lang."); r.seek(KOPF.toLong()); r.write(gcm(Cipher.ENCRYPT_MODE, k, -1, kopf).doFinal(t.copyOf(ANGABEN))); r.fd.sync() }
        return n to sha.digest()
    }

    // ---------- Lesen ----------
    /** Eine offene Tresordatei; liest an jeder Stelle, ohne dass je etwas unverschlüsselt auf dem Speicher landet. */
    class Offen(haupt: ByteArray, f: File) : java.io.Closeable {
        private val r = RandomAccessFile(f, "r"); private val kopf = ByteArray(KOPF); private val k: ByteArray; val laenge: Long; val angaben: String
        private val stueck = ByteArray(STUECK); private var nr = -2L; private var voll = 0
        init { try { r.readFully(kopf); if (!kopf.copyOf(8).contentEquals(MARKE)) throw Falsch("Keine Tresordatei"); k = hmac(haupt, "datei", kopf.copyOfRange(8, KOPF)); val a = ByteArray(ANGABEN + 16); r.readFully(a)
                val t = String(try { gcm(Cipher.DECRYPT_MODE, k, -1, kopf).doFinal(a) } catch (e: AEADBadTagException) { throw Falsch("Falscher Schlüssel oder beschädigt") }).trimEnd('\u0000'); laenge = t.substringBefore('\n').toLong(); angaben = t.substringAfter('\n')
                if (r.length() != AB + laenge + (laenge + STUECK - 1) / STUECK * 16) throw Falsch("Die Datei ist nicht vollständig") } catch (e: Throwable) { r.close(); throw e } }
        @Synchronized fun lies(pos: Long, ziel: ByteArray, off: Int, n: Int): Int { if (pos < 0 || pos >= laenge) return -1; if (n == 0) return 0; val s = pos / STUECK
            if (s != nr) { nr = -2; val m = minOf(STUECK.toLong(), laenge - s * STUECK).toInt(); val b = ByteArray(m + 16); r.seek(AB + s * (STUECK + 16)); r.readFully(b); try { voll = gcm(Cipher.DECRYPT_MODE, k, s, kopf).doFinal(b, 0, b.size, stueck, 0) } catch (e: AEADBadTagException) { throw Falsch("Die Datei ist beschädigt") }; nr = s }
            val a = (pos - s * STUECK).toInt(); val m = minOf(n, voll - a); System.arraycopy(stueck, a, ziel, off, m); return m }
        @Synchronized override fun close() { stueck.fill(0); k.fill(0); nr = -2; r.close() }
        fun strom() = object : InputStream() { private var p = 0L; private val e = ByteArray(1); override fun read() = if (read(e, 0, 1) < 1) -1 else e[0].toInt() and 255; override fun read(b: ByteArray, off: Int, n: Int): Int { if (n == 0) return 0; val m = lies(p, b, off, n); if (m > 0) p += m; return m }; override fun available() = minOf(laenge - p, Int.MAX_VALUE.toLong()).toInt(); override fun close() = this@Offen.close() }
    }
    /** Liest alles noch einmal und rechnet nach: erst danach darf ein Original gelöscht werden. */
    fun stimmt(haupt: ByteArray, f: File, laenge: Long, sha: ByteArray): Boolean = runCatching { Offen(haupt, f).strom().use { s -> val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(STUECK); var n = 0L; while (true) { val m = s.read(b); if (m < 0) break; d.update(b, 0, m); n += m }; n == laenge && d.digest().contentEquals(sha) } }.getOrDefault(false)
}
