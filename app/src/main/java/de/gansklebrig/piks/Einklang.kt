package de.gansklebrig.piks

import kotlin.math.sqrt

/**
 * Bringt Favoriten, Alben, Momente und Namen von Handy und PC in Einklang. Reine JVM-Datei.
 *
 * Verglichen wird immer mit dem Stand nach dem letzten Abgleich: Was seitdem auf einer Seite dazukam oder wegging, gilt für beide.
 * Es geht immer nur um Dateien, die auf beiden Geräten liegen, und nie um die Dateien selbst.
 */
object Einklang {
    class Menge(val neu: Set<String>, val dazuA: Set<String>, val wegA: Set<String>, val dazuB: Set<String>, val wegB: Set<String>)
    fun menge(basis: Set<String>, a: Set<String>, b: Set<String>, beide: Set<String>): Menge {
        val x = a.filterTo(HashSet()) { it in beide }; val y = b.filterTo(HashSet()) { it in beide }
        val neu = LinkedHashSet<String>(); for (k in x + y) if (if (k in basis) k in x && k in y else true) neu += k
        return Menge(neu, neu - x, x - neu, neu - y, y - neu)
    }

    class Alben(val basis: Map<String, Set<String>>, val dazuA: Map<String, Set<String>>, val wegA: Map<String, Set<String>>, val dazuB: Map<String, Set<String>>, val wegB: Map<String, Set<String>>)
    /** Alben gleichen Namens werden eins. Ein aufgelöstes Album verschwindet drüben nicht und kommt hier nicht wieder. */
    fun alben(basis: Map<String, Set<String>>, a: Map<String, Set<String>>, b: Map<String, Set<String>>, beide: Set<String>): Alben {
        val n = LinkedHashMap<String, Set<String>>(); val da = LinkedHashMap<String, Set<String>>(); val wa = LinkedHashMap<String, Set<String>>(); val db = LinkedHashMap<String, Set<String>>(); val wb = LinkedHashMap<String, Set<String>>()
        for (k in LinkedHashSet(a.keys + b.keys)) { val x = a[k]; val y = b[k]; val alt = basis[k]; if (alt != null && (x == null || y == null)) { n[k] = alt; continue }
            val m = menge(alt ?: emptySet(), x ?: emptySet(), y ?: emptySet(), beide); if ((x == null || y == null) && m.neu.isEmpty()) continue
            n[k] = m.neu; if (m.dazuA.isNotEmpty()) da[k] = m.dazuA; if (m.wegA.isNotEmpty()) wa[k] = m.wegA; if (m.dazuB.isNotEmpty()) db[k] = m.dazuB; if (m.wegB.isNotEmpty()) wb[k] = m.wegB }
        return Alben(n, da, wa, db, wb)
    }

    /** Ein Moment als Wort: Zeit, Art, auf den Drop, wo */
    class Momente(val basis: Map<String, Set<String>>, /** neuer Stand je Datei, nur wo sich etwas ändert */ val a: Map<String, List<String>>, val b: Map<String, List<String>>)
    fun momente(basis: Map<String, Set<String>>, a: Map<String, Set<String>>, b: Map<String, Set<String>>, beide: Set<String>): Momente {
        val n = LinkedHashMap<String, Set<String>>(); val fa = LinkedHashMap<String, List<String>>(); val fb = LinkedHashMap<String, List<String>>(); fun zeit(s: String) = s.substringBefore(',').toLong()
        for (k in a.keys + b.keys + basis.keys) { if (k !in beide) continue; val x = a[k] ?: emptySet(); val y = b[k] ?: emptySet(); val alt = basis[k] ?: emptySet(); val m = menge(alt, x, y, x + y)
            // Dieselbe Stelle auf beiden Seiten verschieden geändert: Es bleibt eine Fassung, die geänderte vor der alten
            val l = m.neu.sortedWith(compareBy({ zeit(it) }, { it in alt }, { it })).distinctBy { zeit(it) }; val s = l.toSet(); if (s.isNotEmpty()) n[k] = s; if (s != x) fa[k] = l; if (s != y) fb[k] = l }
        return Momente(n, fa, fb)
    }

    class Person(val id: Long, val name: String, val weg: Boolean, val zahl: Int, val merkmal: FloatArray)
    class Paar(val a: Long, val b: Long, val name: String)
    /** Beide Seiten nennen offenbar dieselbe Person verschieden: Das entscheidet der Mensch */
    class Frage(val a: Long, val b: Long, val nameA: String, val nameB: String, val naehe: Float)
    class Namen(val basis: List<Paar>, val a: Map<Long, String>, val b: Map<Long, String>, val fragen: List<Frage>)
    /** So ähnlich müssen sich zwei Gruppen von Gesichtern sein, damit ein Name hinüberwandert */
    const val NAH = .62f; const val FRAGEN = .66f; private const val ABSTAND = .06f
    fun naehe(x: FloatArray, y: FloatArray): Float { if (x.size != y.size || x.isEmpty()) return 0f; var s = 0.0; var p = 0.0; var q = 0.0; for (i in x.indices) { s += x[i] * y[i]; p += x[i] * x[i]; q += y[i] * y[i] }; return if (p == 0.0 || q == 0.0) 0f else (s / sqrt(p * q)).toFloat() }
    private fun eins(x: String, y: String) = x.trim().equals(y.trim(), true)
    /** [zwei]: „a|b“ in Kleinbuchstaben, von denen der Nutzer gesagt hat, dass es zwei Menschen sind */
    fun namen(basis: List<Paar>, a: List<Person>, b: List<Person>, zwei: Set<String>): Namen {
        val pa = a.associateBy { it.id }; val pb = b.associateBy { it.id }; val n = ArrayList<Paar>(); val na = LinkedHashMap<Long, String>(); val nb = LinkedHashMap<Long, String>(); val fragen = ArrayList<Frage>(); val fertigA = HashSet<Long>(); val fertigB = HashSet<Long>()
        fun getrennt(x: String, y: String) = "${x.trim().lowercase()}|${y.trim().lowercase()}" in zwei
        for (p in basis) { val x = pa[p.a] ?: continue; val y = pb[p.b] ?: continue; if (p.a in fertigA || p.b in fertigB) continue; val altA = eins(x.name, p.name); val altB = eins(y.name, p.name)
            when { eins(x.name, y.name) -> n += Paar(p.a, p.b, x.name)
                // Einen Namen zu löschen bleibt auf der Seite, auf der es geschah
                x.name.isBlank() || y.name.isBlank() -> n += p
                altA -> { na[p.a] = y.name; n += Paar(p.a, p.b, y.name) }; altB -> { nb[p.b] = x.name; n += Paar(p.a, p.b, x.name) }
                getrennt(x.name, y.name) -> continue
                else -> { fragen += Frage(p.a, p.b, x.name, y.name, 1f); n += p } }
            fertigA += p.a; fertigB += p.b }
        class K(val x: Person, val y: Person, val c: Float)
        val alle = ArrayList<K>(); for (x in a) if (!x.weg && x.id !in fertigA) for (y in b) if (!y.weg && y.id !in fertigB && (x.name.isNotBlank() || y.name.isNotBlank())) { val c = naehe(x.merkmal, y.merkmal); if (c > .3f) alle += K(x, y, c) }
        // Der nächste Ähnliche mit anderem Namen muss deutlich weiter weg sein, sonst bleibt es offen
        fun eindeutig(k: K): Boolean { val name = k.x.name.ifBlank { k.y.name }; return if (k.x.name.isBlank()) b.none { it.name.isNotBlank() && !eins(it.name, name) && naehe(k.x.merkmal, it.merkmal) > k.c - ABSTAND } else a.none { it.name.isNotBlank() && !eins(it.name, name) && naehe(k.y.merkmal, it.merkmal) > k.c - ABSTAND } }
        for (k in alle.sortedByDescending { it.c }) { val x = k.x; val y = k.y; if (k.c < NAH) break; val ga = x.id in fertigA; val gb = y.id in fertigB
            if (x.name.isNotBlank() && y.name.isNotBlank()) { if (ga || gb) continue; if (eins(x.name, y.name)) { n += Paar(x.id, y.id, x.name); fertigA += x.id; fertigB += y.id } else if (k.c >= FRAGEN && !getrennt(x.name, y.name)) { fragen += Frage(x.id, y.id, x.name, y.name, k.c); fertigA += x.id; fertigB += y.id } }
            else if (x.name.isBlank()) { if (x.id in na || ga || !eindeutig(k)) continue; na[x.id] = y.name; fertigA += x.id; if (!gb) { n += Paar(x.id, y.id, y.name); fertigB += y.id } }
            else { if (y.id in nb || gb || !eindeutig(k)) continue; nb[y.id] = x.name; fertigB += y.id; if (!ga) { n += Paar(x.id, y.id, x.name); fertigA += x.id } } }
        return Namen(n, na, nb, fragen)
    }
    /** Einträge mit eigenem Zeitstempel (Profile): Der jüngere gewinnt. Ergebnis = was nach [a] und was nach [b] muss */
    fun juenger(a: Map<String, Long>, b: Map<String, Long>): Pair<Set<String>, Set<String>> = b.filter { (k, z) -> z > (a[k] ?: Long.MIN_VALUE) }.keys to a.filter { (k, z) -> z > (b[k] ?: Long.MIN_VALUE) }.keys
}
