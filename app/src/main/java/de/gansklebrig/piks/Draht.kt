package de.gansklebrig.piks

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Die Leitung zwischen Handy und PC im eigenen WLAN. Reine JVM-Datei, beide Apps übersetzen sie mit.
 *
 * Das Handy ist die Gegenstelle, der PC ruft an: So fragt die Windows-Firewall nicht nach. Verschlüsselt wird mit TLS.
 * Das Handy weist sich mit einem eigenen Zertifikat aus, dessen Fingerabdruck sich der PC beim Koppeln merkt; der PC weist sich
 * mit einem zufälligen Schein aus. Beim Koppeln beweisen sich beide über den Code vom Handy-Bildschirm, dass niemand dazwischen sitzt.
 *
 * Eine Nachricht: Länge des Kopfs (4 Byte), Kopf (JSON), Länge des Inhalts (8 Byte), Inhalt.
 */
object Draht {
    const val PORT = 47817
    /** Vor dem Ausweisen nimmt das Handy nur kurze Nachrichten an */
    const val KURZ = 4096; const val LANG = 48 * 1024 * 1024
    private const val ZEICHEN = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; private val zufall = SecureRandom()

    fun code() = (1..8).map { ZEICHEN[zufall.nextInt(32)] }.joinToString("")
    fun schoen(c: String) = c.take(4) + " " + c.drop(4)
    /** Was getippt wurde, ohne Leerzeichen; verwechselbare Zeichen kommen im Code nicht vor */
    fun codeLesen(s: String) = s.uppercase().filter { it in ZEICHEN }
    fun zufall(n: Int) = hex(ByteArray(n).also { zufall.nextBytes(it) })
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun sha(b: ByteArray) = hex(MessageDigest.getInstance("SHA-256").digest(b))
    fun sha(s: String) = sha(s.toByteArray())
    /** Nur wer den Code kennt, kann das ausrechnen; es gilt nur für dieses eine Zertifikat. Absichtlich langsam, damit Durchprobieren nicht lohnt. */
    fun beweis(code: String, einmal: String, wer: String, abdruck: String): String {
        val k = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), "piks$einmal".toByteArray(), 150_000, 256)).encoded
        return hex(Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(k, "HmacSHA256")) }.doFinal("$wer|$abdruck".toByteArray()))
    }
    fun gleich(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    /** Dateiname ohne alles, was in einen anderen Ordner führen oder unter Windows stören könnte */
    fun name(s: String): String { val n = s.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().trimEnd('.', ' ').trimStart('.').takeLast(150)
        return if (n.isEmpty() || Regex("(?i)(con|prn|aux|nul|com\\d|lpt\\d)(\\..*)?").matches(n)) "Datei_$n" else n }
    /** Daran erkennen beide Seiten dieselbe Datei */
    fun kennung(name: String, groesse: Long) = "${name.lowercase()}|$groesse"

    class Nachricht(val kopf: String, val laenge: Long, val inhalt: InputStream)
    /** [inhalt] wird genau [laenge] Byte weit gelesen und danach geschlossen */
    class Antwort(val kopf: String, val laenge: Long = 0, val inhalt: InputStream? = null)

    fun senden(o: DataOutputStream, kopf: String, laenge: Long = 0, inhalt: InputStream? = null, fort: (Long) -> Unit = {}) {
        val k = kopf.toByteArray(); o.writeInt(k.size); o.write(k); o.writeLong(laenge)
        if (inhalt != null) inhalt.use { e -> val b = ByteArray(1 shl 16); var rest = laenge; while (rest > 0) { val n = e.read(b, 0, minOf(b.size.toLong(), rest).toInt()); if (n < 0) throw EOFException("Datei kürzer als gedacht"); o.write(b, 0, n); rest -= n; fort(laenge - rest) } }
        o.flush()
    }
    fun lesen(i: DataInputStream, hoechstens: Int): Nachricht {
        val n = i.readInt(); if (n < 2 || n > hoechstens) throw IOException("Nachricht zu groß"); val k = ByteArray(n); i.readFully(k); val l = i.readLong(); if (l < 0) throw IOException("Länge stimmt nicht")
        return Nachricht(String(k), l, Teil(i, l))
    }
    /** Der Inhalt einer Nachricht, hört genau an ihrem Ende auf */
    private class Teil(val i: InputStream, var rest: Long) : InputStream() {
        override fun read(): Int { if (rest <= 0) return -1; val b = i.read(); if (b < 0) throw EOFException(); rest--; return b }
        override fun read(b: ByteArray, o: Int, l: Int): Int { if (l == 0) return 0; if (rest <= 0) return -1; val n = i.read(b, o, minOf(l.toLong(), rest).toInt()); if (n < 0) throw EOFException(); rest -= n; return n }
    }

    /** Eine Verbindung aus Sicht des Handys */
    class Gast(val adresse: InetAddress) { /** hat sich ausgewiesen */ @Volatile var darf = false }

    /** Das Handy: nimmt Anrufe aus dem eigenen Netz an und lässt sie von [tun] beantworten */
    class Stelle(tls: SSLContext, port: Int, private val tun: (Gast, Nachricht) -> Antwort) {
        private val s = (tls.serverSocketFactory.createServerSocket() as SSLServerSocket).apply { reuseAddress = true; enabledProtocols = supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray(); bind(InetSocketAddress(port), 20) }
        val port get() = s.localPort; private val offen = CopyOnWriteArrayList<Socket>(); @Volatile private var zu = false
        init { Thread({ while (!zu) { val c = try { s.accept() } catch (e: Exception) { if (zu) break; Thread.sleep(200); continue }
            if (!eigenesNetz(c.inetAddress) || offen.size >= 12) { runCatching { c.close() }; continue }; offen += c; Thread({ bedienen(c) }, "draht").apply { isDaemon = true; start() } } }, "draht-tür").apply { isDaemon = true; start() } }
        private fun bedienen(c: Socket) { try { c.use { c.soTimeout = 20_000; c.tcpNoDelay = true; val g = Gast(c.inetAddress); val i = DataInputStream(c.getInputStream().buffered(1 shl 16)); val o = DataOutputStream(c.getOutputStream().buffered(1 shl 16))
            while (!zu) { val n = lesen(i, if (g.darf) LANG else KURZ); if (!g.darf && n.laenge > 0) break; val a = tun(g, n); val b = ByteArray(1 shl 14); while (n.inhalt.read(b) >= 0) { }; senden(o, a.kopf, a.laenge, a.inhalt); c.soTimeout = if (g.darf) 90_000 else 20_000 } } } catch (e: Exception) { /* aufgelegt */ } finally { offen -= c } }
        fun zu() { zu = true; runCatching { s.close() }; offen.forEach { runCatching { it.close() } } }
    }

    /** Der PC: ruft an. Ohne [abdruck] (beim Koppeln) nimmt er jedes Zertifikat und nennt es hinterher in [zertifikat]. */
    class Anruf(adresse: InetSocketAddress, abdruck: String?, warten: Int = 4000) : AutoCloseable {
        private val s: SSLSocket; private val i: DataInputStream; private val o: DataOutputStream; var zertifikat = ""; private set
        init {
            val t = object : X509ExtendedTrustManager() {
                private fun pruef(k: Array<out X509Certificate>?) { val x = sha((k?.firstOrNull() ?: throw java.security.cert.CertificateException("kein Zertifikat")).encoded); if (abdruck != null && !gleich(x, abdruck)) throw java.security.cert.CertificateException("fremdes Zertifikat"); zertifikat = x }
                override fun checkServerTrusted(k: Array<out X509Certificate>?, a: String?) = pruef(k); override fun checkServerTrusted(k: Array<out X509Certificate>?, a: String?, s: Socket?) = pruef(k); override fun checkServerTrusted(k: Array<out X509Certificate>?, a: String?, e: SSLEngine?) = pruef(k)
                override fun checkClientTrusted(k: Array<out X509Certificate>?, a: String?) = throw java.security.cert.CertificateException(); override fun checkClientTrusted(k: Array<out X509Certificate>?, a: String?, s: Socket?) = throw java.security.cert.CertificateException(); override fun checkClientTrusted(k: Array<out X509Certificate>?, a: String?, e: SSLEngine?) = throw java.security.cert.CertificateException()
                override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
            }
            val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(t), null) }; val roh = Socket()
            try { roh.connect(adresse, warten); s = tls.socketFactory.createSocket(roh, adresse.hostString, adresse.port, true) as SSLSocket; s.enabledProtocols = s.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray(); s.soTimeout = 15_000; s.tcpNoDelay = true; s.startHandshake() } catch (e: Throwable) { runCatching { roh.close() }; throw e }
            i = DataInputStream(s.inputStream.buffered(1 shl 16)); o = DataOutputStream(s.outputStream.buffered(1 shl 16))
        }
        /** Fragt und wartet; der Inhalt der Antwort muss gelesen sein, bevor die nächste Frage kommt */
        fun frage(kopf: String, laenge: Long = 0, inhalt: InputStream? = null, warten: Int = 60_000, fort: (Long) -> Unit = {}): Nachricht { s.soTimeout = warten; senden(o, kopf, laenge, inhalt, fort); return lesen(i, LANG) }
        override fun close() { runCatching { s.close() } }
    }

    fun eigenesNetz(a: InetAddress) = a.isSiteLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress || (a.address.size == 16 && a.address[0].toInt() and 0xFE == 0xFC)
    val leer: InputStream get() = ByteArrayInputStream(ByteArray(0))
}
