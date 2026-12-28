package de.gansklebrig.piks

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager

/**
 * Aufnahmen aus dem Tresor als gewöhnliche Adresse, damit ein Film sie lesen kann wie alles andere auch. Entschlüsselt wird Stück für Stück im Arbeitsspeicher,
 * keine andere App kommt heran (im Manifest nicht freigegeben), und ohne offenen Tresor oder laufende Rechnung ([Tresor.Pfand]) gibt es nichts zu lesen.
 */
class Kammer : ContentProvider() {
    private val faeden by lazy { List(4) { Handler(HandlerThread("kammer$it").apply { start() }.looper) } }; private val dran = java.util.concurrent.atomic.AtomicInteger()
    override fun onCreate() = true
    override fun openFile(u: Uri, mode: String): ParcelFileDescriptor { if (mode != "r") throw java.io.FileNotFoundException("nur lesen")
        val o = try { Tresor.oeffnenFuer(u.lastPathSegment ?: "") } catch (e: Exception) { throw java.io.FileNotFoundException("Der Tresor ist zu.") }
        return context!!.getSystemService(StorageManager::class.java).openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, object : ProxyFileDescriptorCallback() {
            override fun onGetSize() = o.laenge
            override fun onRead(ab: Long, n: Int, ziel: ByteArray): Int { var da = 0; try { while (da < n) { val m = o.lies(ab + da, ziel, da, n - da); if (m <= 0) break; da += m } } catch (e: Exception) { throw android.system.ErrnoException("lesen", android.system.OsConstants.EIO) }; return da }
            override fun onRelease() { o.close() }
        }, faeden[(dran.getAndIncrement() and 0xffff) % faeden.size]) }
    override fun getType(u: Uri) = Tresor.art(u.lastPathSegment ?: "")
    override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun insert(u: Uri, v: ContentValues?) = null
    override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
    override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    companion object { const val ADRESSE = "de.gansklebrig.piks.kammer" }
}
/** Aufnahme aus dem Tresor, wie sie in Filmen vorkommt: ohne [Medium.datei], gelesen über [Kammer]. Nichts davon darf in Zwischenspeicher oder Protokolle. */
val Medium.geheim get() = datei == null && uri.authority == Kammer.ADRESSE
