'use strict';
// Tonleiste unter dem Film: freie Tonstücke, abgetrennt von Videos oder aus Liedern. Gleiche Rechnung wie `Tonband.kt`.
let tonAblage = null;
/** [w] = was der Filmschnitt hergibt (Plan, Ansicht, Maßstab, Ändern) */
function tonleiste(w) {
  const SPUREN = 6, KLEINST = 100, L = 12; let nr = -1; const oben = () => w.P.musik ? 160 : 108; const els = new Map(); const leinwand = h('canvas.tonwelle'); const l = () => w.P.tonband; const jetzt = () => l()[nr]; const lang = x => x.bis - x.von, ende = x => x.ab + lang(x); const filmLang = () => w.schau.dauer || 0;
  const name = x => (w.dinge.get(x.id)?.n || 'Ton').replace(/\.[^.]+$/, ''); const an = () => w.reiter === 'ton' && !!jetzt();
  const zeilen = () => l().reduce((a, x) => Math.max(a, x.zeile + 1), 0); const hoehe = () => zeilen() > 3 ? 30 : 42;
  const freieZeile = x => { const frei = z => l().every(y => y === x || y.zeile !== z || y.ab >= ende(x) - 1 || x.ab >= ende(y) - 1); if (frei(x.zeile)) return x.zeile; for (let z = 0; z < SPUREN; z++) if (frei(z)) return z; return x.zeile; };
  function waehle(i) { nr = i; w.reiter = 'ton'; w.bauen(); }
  /** Einrasten an Schnitten, Schlägen, der Marke und anderen Tonstücken */
  function rasten(x, werte) { const m = [0, filmLang(), w.schau.t, ...w.A.grenzen, ...(w.A.schlaege || []).map(Math.abs)]; for (const y of l()) if (y !== x) m.push(y.ab, ende(y)); const nah = 8 / w.pps * 1000; let best = null, d = nah; for (const v of werte) for (const z of m) if (Math.abs(z - v) < d) { d = Math.abs(z - v); best = z - v; } return best || 0; }

  // ---------- Malen ----------
  function malen() {
    const n = zeilen(), H = hoehe(), dazu = n ? n * H + 6 : 0; w.innen.style.height = (n ? oben() - 2 : 158) + dazu + 'px'; w.roll.style.height = (n ? oben() + 12 : 172) + dazu + 'px'; if (nr >= l().length) nr = l().length - 1; if (!leinwand.isConnected) w.innen.append(leinwand); leinwand.style.display = n ? '' : 'none';
    l().forEach((x, i) => { let e = els.get(i); if (!e) { e = element(i); els.set(i, e); w.innen.append(e); } e.style.left = L + x.ab / 1000 * w.pps + 'px'; e.style.width = Math.max(8, lang(x) / 1000 * w.pps) + 'px'; e.style.top = oben() + x.zeile * H + 'px'; e.style.height = H - 4 + 'px'; e.classList.toggle('an', an() && i === nr); e.classList.toggle('still', x.laut < .005); const b = lang(x) / 1000 * w.pps; $('span', e).textContent = b > 60 ? name(x) : ''; e.title = `${name(x)}, ${dauer(lang(x), true)}`; $('.blende.l', e).style.left = x.ein / 1000 * w.pps + 'px'; $('.blende.r', e).style.right = x.aus / 1000 * w.pps + 'px'; });
    for (const [i, e] of els) if (i >= l().length) { e.remove(); els.delete(i); } wellen();
  }
  function wellen() {
    const n = zeilen(); if (!n || !w.A) return; const H = hoehe(), b = w.roll.clientWidth, x0 = w.roll.scrollLeft, q = devicePixelRatio; Object.assign(leinwand.style, { left: x0 + 'px', top: oben() + 'px', width: b + 'px', height: n * H + 'px' }); leinwand.width = b * q; leinwand.height = n * H * q; const c = leinwand.getContext('2d'); c.scale(q, q);
    l().forEach((x, i) => { const a = L + x.ab / 1000 * w.pps - x0, z = a + lang(x) / 1000 * w.pps; if (z < 0 || a > b) return; const y = x.zeile * H, hh = H - 4; c.fillStyle = an() && i === nr ? '#3a2f17' : '#231e13'; c.beginPath(); c.roundRect(a, y, Math.max(6, z - a), hh, 5); c.fill(); const v = w.welle(x.id); if (!v) return; const f = Math.min(filmLang() / 1000 * w.pps + L - x0, z); c.fillStyle = an() && i === nr ? '#e4c77a' : '#a88a45';
      for (let p = Math.max(0, a); p < Math.min(b, z); p += 2) { const ms = (p - a) / w.pps * 1000; const s = Math.min(1, (v.welle[Math.floor((x.von + ms) / v.dauer * v.welle.length)] || 0) * tonStaerke(x, ms)); const g = Math.max(1, s * (hh - 8)); c.globalAlpha = p > f ? .25 : 1; c.fillRect(p, y + hh / 2 - g / 2, 1.3, g); } c.globalAlpha = 1; });
  }
  const geholt = new Map(); w.welle = id => { const v = geholt.get(id); if (v === undefined) { geholt.set(id, null); w.welleHolen(id).then(x => { geholt.set(id, x); if (!w.zu) wellen(); }).catch(() => { }); } return v; };

  // ---------- Ziehen ----------
  function element(i) {
    const e = h('div.tonteil', h('span'), h('div.blende.l', { title: 'Einblenden: nach rechts ziehen' }), h('div.blende.r', { title: 'Ausblenden: nach links ziehen' }), h('div.griff.l', { title: 'Anfang kürzen oder verlängern' }), h('div.griff.r', { title: 'Ende kürzen oder verlängern' }));
    e.addEventListener('contextmenu', ev => { ev.preventDefault(); waehle(i); menue(ev, punkte()); });
    ziehbar(e, ev => { let x = l()[i]; const a = { ...x }, H = hoehe(), z = ev.target.classList; const art = z.contains('blende') ? (z.contains('l') ? 'ein' : 'aus') : z.contains('griff') ? (z.contains('l') ? 'l' : 'r') : 'm'; const q = w.dinge.get(x.id)?.l || x.bis; let kopie = art === 'm' && ev.ctrlKey; if (!(an() && nr === i)) waehle(i);
      return { weiter(dx, dy, f) { const dt = dx / w.pps * 1000; if (kopie) { kopie = false; l().push({ ...a }); }   // Strg gedrückt: Das Original bleibt liegen
        if (art === 'm') { x.ab = Math.max(0, a.ab + dt); if (!f.altKey) x.ab = Math.max(0, x.ab + rasten(x, [x.ab, x.ab + lang(x)])); x.ab = Math.round(x.ab); x.zeile = grenze(a.zeile + Math.round(dy / H), 0, Math.min(SPUREN - 1, zeilen())); }
        else if (art === 'l') { let d = grenze(dt, Math.max(-a.von, -a.ab), lang(a) - KLEINST); if (!f.altKey) d = grenze(d + rasten(x, [a.ab + d]), Math.max(-a.von, -a.ab), lang(a) - KLEINST); x.von = Math.round(a.von + d); x.ab = a.ab + (x.von - a.von); }
        else if (art === 'r') { let d = grenze(dt, KLEINST - lang(a), q - a.bis); if (!f.altKey) d = grenze(d + rasten(x, [ende(a) + d]), KLEINST - lang(a), q - a.bis); x.bis = Math.round(a.bis + d); }
        else if (art === 'ein') x.ein = Math.round(grenze(a.ein + dt, 0, lang(x))); else x.aus = Math.round(grenze(a.aus - dt, 0, lang(x)));
        x.ein = Math.min(x.ein, lang(x)); x.aus = Math.min(x.aus, lang(x)); const r = w.roll.getBoundingClientRect(); if (f.clientX > r.right - 30) w.roll.scrollLeft += 10; else if (f.clientX < r.left + 30) w.roll.scrollLeft -= 10; malen(); },
        ende(bewegt) { if (!bewegt) { if (!w.schau.laeuft) w.springe(grenze((ev.clientX - w.innen.getBoundingClientRect().left - L) / w.pps * 1000, 0, filmLang())); return; } x.zeile = freieZeile(x); eng(); w.merken(); w.rechne().then(w.bauen); } }; });
    return e; }
  /** Leere Spuren dazwischen verschwinden */
  function eng() { const da = [...new Set(l().map(x => x.zeile))].sort((a, b) => a - b); l().forEach(x => { x.zeile = da.indexOf(x.zeile); }); }

  // ---------- Handgriffe ----------
  const dazu = (neu, text) => w.aendern(() => { for (const x of neu) { l().push(x); x.zeile = freieZeile(x); } eng(); nr = l().length - 1; w.reiter = 'ton'; }).then(() => { w.bauen(); w.tafelOben(); if (text) melde(text); });
  const voll = n => { if (l().length + n <= 500) return false; melde('Mehr als 500 Tonstücke gehen nicht.'); return true; };
  /** Ton der Bildstücke [nummern] vom Bild lösen; das Bild bleibt und ist danach stumm */
  async function abtrennen(nummern) {
    const mit = new Set(await versuch(() => api('film/hatton', { ids: nummern.map(i => w.P.l[i]?.id).filter(Boolean) })) || []); if (w.zu) return;
    const neu = [], still = []; let haupt = false; for (const i of nummern) { const k = w.P.l[i], d = w.ding(k), st = w.A.stuecke[i]; if (d?.a !== VIDEO || !mit.has(k.id)) continue; if (k.gleich && k.id === w.P.musik) { haupt = true; continue; } if (k.tempo !== 1 || k.rampe || richtungVon(k.id)) continue; if (nummern.length > 1 && k.laut < .005) continue; still.push(k); neu.push({ id: k.id, von: Math.round(st.von), bis: Math.round(Math.min(st.bis, st.von + w.A.grenzen[i + 1] - w.A.grenzen[i])), ab: Math.round(w.A.grenzen[i]), laut: k.laut < .005 ? 1 : Math.min(2, k.laut * w.P.tonLaut), ein: 0, aus: 0, zeile: 0 }); }
    if (!neu.length) { melde(haupt ? 'Der Ton des Hauptvideos läuft schon durch den ganzen Film. „Ton“, „Musik des Films in die Tonleiste“ macht daraus ein eigenes Stück.' : nummern.length > 1 ? 'Hier gibt es keinen Ton zum Abtrennen.' : 'Dieses Stück hat keinen eigenen Ton. Bei anderem Tempo und rückwärts bleibt der Originalton stumm.'); return; } if (voll(neu.length)) return;
    still.forEach(k => { k.laut = 0; }); dazu(neu, neu.length === 1 ? 'Der Ton liegt jetzt in der Tonleiste. Ziehen verschiebt ihn, an den Rändern kürzt du.' : `${neu.length} Töne liegen jetzt in der Tonleiste.`); }
  const laenge = (d, ab) => Math.min(d.l, Math.max(1000, filmLang() - ab)); const stelle = () => { const t = Math.round(w.schau.t); return t > filmLang() - 500 ? 0 : t; };
  async function quelle(d) { if (!d || w.zu || voll(1)) return; const ab = stelle(); w.dinge.set(d.id, d); if (!await versuch(() => w.welleHolen(d.id))) return; if (!w.zu) dazu([{ id: d.id, von: 0, bis: Math.round(laenge(d, ab)), ab, laut: 1, ein: 0, aus: 0, zeile: 0 }]); }
  const lied = async () => quelle(await liedWahl(null)); const video = async () => quelle((await medienWahl('Ton aus welchem Video?', true, d => d.a === VIDEO))?.[0]);
  function musikHinein() { const d = tonDing(w.P.musik), ab = Math.round(w.A.musikAbMs); if (!d || voll(1)) return; w.dinge.set(d.id, d); const laut = w.P.musikLaut < .005 ? .8 : w.P.musikLaut; w.P.musikLaut = 0; dazu([{ id: d.id, von: ab, bis: Math.round(Math.min(d.l, ab + filmLang())), ab: 0, laut, ein: 0, aus: w.P.ausblenden ? Math.min(2500, Math.round(filmLang() / 2)) : 0, zeile: 0 }], 'Die Musik ist jetzt ein Tonstück. Schnitte im Takt richten sich weiter nach dem Lied.'); }
  function teilen() { const x = jetzt(), t = Math.round(w.schau.t), v = t - x.ab; if (v < KLEINST || lang(x) - v < KLEINST) { melde('Setze die Marke in das Tonstück, dorthin, wo geteilt werden soll.'); return; } w.aendern(() => { const y = { ...x, ab: t, von: x.von + v, ein: 0 }; x.bis = x.von + v; x.aus = 0; x.ein = Math.min(x.ein, lang(x)); y.aus = Math.min(y.aus, lang(y)); l().splice(nr + 1, 0, y); nr++; }); }
  const weg = () => w.aendern(() => { l().splice(nr, 1); nr = Math.min(nr, l().length - 1); eng(); if (nr < 0) w.reiter = 'stueck'; }).then(w.bauen);
  const doppelt = () => { if (!voll(1)) dazu([{ ...jetzt(), ab: ende(jetzt()) }]); }; const kopieren = () => { tonAblage = { ...jetzt() }; melde('Kopiert. Strg V legt es an die Marke.'); };
  function einfuegen() { const d = tonDing(tonAblage?.id); if (!d) { melde('Diese Aufnahme gibt es hier nicht.'); return; } if (voll(1)) return; w.dinge.set(d.id, w.dinge.get(d.id) || d); dazu([{ ...tonAblage, ab: stelle() }]); }
  const schieben = ms => { const x = jetzt(); x.ab = Math.max(0, Math.round(x.ab + ms)); x.zeile = freieZeile(x); eng(); w.merken(); w.rechne().then(w.bauen); };
  function punkte() { const x = jetzt(); return [{ symbol: 'schere', text: 'An der Marke teilen', tun: teilen }, { symbol: 'album', text: 'Verdoppeln', tun: doppelt }, { symbol: 'album', text: 'Kopieren', tun: kopieren }, { symbol: x.laut < .005 ? 'laut' : 'stumm', text: x.laut < .005 ? 'Wieder laut' : 'Stumm', tun: () => w.aendern(() => { x.laut = x.laut < .005 ? 1 : 0; }) }, '-', { symbol: 'muell', text: 'Entfernen', tun: weg }]; }
  const menueAuf = e => { const k = w.stk(), v = k && w.ding(k)?.a === VIDEO; menue(e.currentTarget, [v && { symbol: 'schere', text: 'Ton dieses Stücks abtrennen', tun: () => abtrennen([w.stueckNr()]) }, w.P.l.filter(x => w.ding(x)?.a === VIDEO).length > 1 && { symbol: 'schere', text: 'Ton aller Stücke abtrennen', tun: () => abtrennen(w.P.l.map((_, i) => i)) }, w.P.musik && w.P.musikLaut >= .005 && { symbol: 'ton', text: 'Musik des Films in die Tonleiste', tun: musikHinein }, '-', { symbol: 'plus', text: 'Lied oder Geräusch dazulegen', tun: lied }, { symbol: 'film', text: 'Ton aus einem Video dazulegen', tun: video }, tonAblage && { symbol: 'album', text: 'Kopiertes Tonstück einfügen', tun: einfuegen }].filter(Boolean)); };

  function tafel(R) {
    const x = jetzt(); if (!x) { nr = -1; return [h('p.matt', 'Klicke unten in der Tonleiste ein Tonstück an.')]; } const d = w.dinge.get(x.id); const sek = v => v ? v.toFixed(1).replace('.', ',') + ' s' : 'aus'; const zahl = (t, v, tun) => h('div.reihe', h('span', { style: 'flex:1' }, `${t} ${dauer(v, true)}`), ...[[-1000, '−1 s'], [-40, '−'], [40, '+'], [1000, '+1 s']].map(([n, s]) => h('button.i', { style: 'width:auto;padding:0 9px', 'aria-label': `${t} ${s}`, onclick: () => tun(n) }, s)));
    return [h('div.reihe', h('div', { style: 'flex:1;min-width:0' }, h('h3', `Tonstück ${nr + 1} von ${l().length}`), h('div.klein.matt', { style: 'overflow:hidden;text-overflow:ellipsis;white-space:nowrap' }, d?.n || '')), rund('mehr', 'Mehr', e => menue(e.currentTarget, punkte()))),
      h('p.klein.matt', `Zeigt ${dauer(x.von, true)} bis ${dauer(x.bis, true)} von ${dauer(d?.l || 0)}.` + (ende(x) > filmLang() + 40 ? ' Es ragt über das Ende des Films hinaus, dort ist Schluss.' : '')), zahl('Beginnt bei', x.ab, schieben),
      zahl('Ausschnitt ab', x.von, n => { const v = grenze(x.von + n, 0, (d?.l || x.bis) - lang(x)); if (v !== x.von) w.aendern(() => { x.bis += v - x.von; x.von = v; }); }),
      R('Lautstärke', { ziel: x, min: 0, max: 200, grund: 100, zeig: v => v ? v + ' %' : 'stumm' }, 'laut', 100), R('Einblenden', { ziel: x, min: 0, max: Math.min(10, Math.floor(lang(x) / 100) / 10), schritt: .1, grund: 0, zeig: sek }, 'ein', .001), R('Ausblenden', { ziel: x, min: 0, max: Math.min(10, Math.floor(lang(x) / 100) / 10), schritt: .1, grund: 0, zeig: sek }, 'aus', .001),
      h('div.gross2', { style: 'margin-top:6px' }, knopf('Teilen', teilen, { symbol: 'schere' }), knopf('Verdoppeln', doppelt, { symbol: 'album' }), knopf('Kopieren', kopieren, { symbol: 'album' }), knopf('Entfernen', weg, { symbol: 'muell' })), h('p.klein.matt', 'Beim Ziehen rastet das Stück an Schnitten, Schlägen und anderen Tönen ein; mit Alt nicht. Mit Strg ziehen legt eine Kopie daneben.')]; }
  function taste(e) { const kl = e.key.toLowerCase(); if (e.ctrlKey && kl === 'v' && tonAblage) { einfuegen(); return true; } if (kl === 't' && !e.ctrlKey && w.reiter === 'stueck' && w.stk()) { abtrennen([w.stueckNr()]); return true; } if (!an()) return false; if (e.ctrlKey) { if (kl === 'c') kopieren(); else if (kl === 'x') { kopieren(); weg(); } else return false; return true; }
    if (e.altKey && e.key.startsWith('Arrow')) { if (e.key === 'ArrowLeft' || e.key === 'ArrowRight') schieben((e.key === 'ArrowLeft' ? -1 : 1) * (e.shiftKey ? 1000 : 1000 / 30)); return true; } if (kl === 's') teilen(); else if (e.key === 'Delete' || e.key === 'Backspace') weg(); else if (kl === 'd') doppelt(); else return false; return true; }
  return { malen, wellen, tafel, taste, menue: menueAuf, abtrennen, waehle, get nr() { return nr; } };
}
