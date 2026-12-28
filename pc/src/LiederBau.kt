package de.gansklebrig.piks.pc

import de.gansklebrig.piks.LiedReihe
import de.gansklebrig.piks.Takt
import java.io.File

/** Verbindet mehrere Lieder zu einem, verlustfrei als FLAC. Welcher Teil klingt und wo die Schläge liegen, rechnet [LiedReihe]; das Raster liegt als `.takt` daneben. */
object LiederBau {
    fun takt(f: File): Takt? = File(f.path + ".takt").takeIf { it.exists() }?.let { t -> runCatching { val s = t.readText().split(' '); val z = s.drop(3).map { it.toDouble() }.toDoubleArray(); Takt(s[0].toDouble(), z[0], z, false, s[1].toInt(), s[2].toInt()) }.getOrNull() }
    fun reihe(l: List<Ding>, melde: (String, Float) -> Unit, ab: () -> Boolean): Ding {
        val marke = java.security.MessageDigest.getInstance("SHA-256").digest(l.joinToString("|") { "${it.id}/${it.geaendert}" }.toByteArray()).take(3).joinToString("") { "%02x".format(it) }
        val name = l.joinToString(" + ") { it.datei.nameWithoutExtension }.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").take(110).trim(); val z = File(Orte.lieder, "$name ($marke).flac"); if (z.exists() && File(z.path + ".takt").exists()) return Bestand.dazu(z)
        val g = l.mapIndexed { i, d -> if (ab()) throw InterruptedException("abgebrochen"); melde("Piks hört sich „${d.datei.nameWithoutExtension}“ an", .6f * i / l.size); val h = Lied.hoeren(d); LiedReihe.Lied(d.dauer / 1000.0, h.h, h.takt) }; val p = LiedReihe.planen(g) ?: throw Grund("Eines der Lieder ist dafür zu kurz.")
        melde("Die Lieder werden verbunden", .6f); val r = 48000; val h = Math.round(LiedReihe.HALB * r); val grenze = LongArray(l.size + 1); var s = 0.0; for (i in l.indices) { s += p.teile[i].lang; grenze[i + 1] = Math.round(s * r) }
        val f = StringBuilder(); for (i in l.indices) { val von = Math.round(p.teile[i].von * r) - if (i == 0) 0 else h; val lang = grenze[i + 1] - grenze[i] + (if (i == 0) 0 else h) + if (i == l.size - 1) 0 else h
            // Vom Liedanfang an gezählt, genau wie beim Taktsuchen; fehlt vorn etwas, ist dort Stille
            f.append("[$i:a:0]aresample=$r,aformat=sample_fmts=flt:channel_layouts=stereo,asetpts=N/SR/TB,"); if (von < 0) f.append("adelay=${-von}S:all=1,") else f.append("atrim=start_sample=$von,asetpts=N/SR/TB,"); f.append("apad=whole_len=$lang,atrim=end_sample=$lang[s$i];") }
        var letzte = "s0"; for (i in 1 until l.size) { f.append("[$letzte][s$i]acrossfade=ns=${2 * h}:c1=qsin:c2=qsin[m$i];"); letzte = "m$i" }; val t = File(Orte.temp, "reihe-$marke.flac")
        try { Ff.lauf(*(listOf("-y") + l.flatMap { listOf("-i", it.datei.path) } + listOf("-filter_complex", f.toString().trimEnd(';'), "-map", "[$letzte]", "-c:a", "flac", "-sample_fmt", "s16", t.path)).toTypedArray(), ab = ab)
            p.takt?.let { x -> File(z.path + ".takt").writeText("${x.bpm} ${x.eins} ${x.proTakt} " + x.spur!!.joinToString(" ")) }; t.copyTo(z, true) } finally { t.delete() }
        return Bestand.dazu(z)
    }
}
