package de.gansklebrig.piks

import android.graphics.SurfaceTexture
import android.os.Handler

/**
 * Wartet, bis genau das angeforderte Videobild da ist. Nur „ein Bild ist angekommen“ zu zählen reicht nicht: Ein einziges überzähliges Signal, und ab da hinkt alles ein Bild hinterher,
 * jeder Schnitt zeigt noch das vorige Stück. Darum zählt der Zeitstempel; [vorher] vor dem Freigeben rufen, [holen] danach, im Faden mit der Grafik.
 */
class Ankunft(private val st: SurfaceTexture, h: Handler) {
    private val schloss = Object(); private var da = 0; private var vor = 0; private var stempel = true; private var je = false
    init { st.setOnFrameAvailableListener({ synchronized(schloss) { da++; schloss.notifyAll() } }, h) }
    fun vorher() { synchronized(schloss) { vor = da } }
    /** [z] = Zeit des Bildes in µs, wie sie der Dekoder nennt */
    fun holen(z: Long) { val ende = System.currentTimeMillis() + 3000; var frist = ende; var erstes = true
        while (true) {
            synchronized(schloss) { while (da == vor) { val rest = frist - System.currentTimeMillis()
                    if (rest <= 0) { if (erstes) throw IllegalStateException("Bild kam nicht an"); if (!je) stempel = false; android.util.Log.w("piks", "Bild $z kam als ${st.timestamp / 1000}"); return }   // manches Gerät stempelt anders
                    schloss.wait(rest) }; vor = da }
            st.updateTexImage(); if (!stempel) return; if (Math.abs(st.timestamp / 1000 - z) <= 1) { je = true; return }
            if (erstes) { erstes = false; frist = if (je) ende else System.currentTimeMillis() + 500; if (je) android.util.Log.i("piks", "Auf das richtige Bild gewartet") } } }
}
