'use strict';
// Einstellungsprofile für Filme: merken, laden, für neue Filme voreinstellen. Dieselben Schlüssel wie am Handy (Profil.kt), beide gleichen sie ab.
const PROFIL_FILM = ['format', 'fuellen', 'balken', 'weich', 'ueber', 'fx', 'fxWo', 'kraft', 'filter', 'musikLaut', 'tonLaut', 'ausblenden', 'platz', 'angleich'];
const PROFIL_AUTO = ['stil', 'sekunden', 'schnitte', 'zeitlupe', 'drop', 'momente', 'einstieg', 'ausklang'];
/** Das setzt der Autoschnitt selbst; dadurch gilt ein Profil nicht als geändert */
const PROFIL_LOSE = new Set(['ueber', 'fx', 'fxWo', 'kraft', 'imTakt']);
const profileDa = () => (D.profile || []).filter(p => !p.weg).sort((a, b) => a.name.localeCompare(b.name));
const profilVon = id => id && profileDa().find(p => p.id === id) || null;
const profilNeu = () => profilVon(einst('profilNeu', ''));
const speicherWerte = f => ({ kante: einst(f === 5 ? 'kanteBreit' : 'kante', f === 5 ? 2560 : 1920), fps: einst('fps', 30), klein: einst('h265', false) });
function profilSammeln(P, auto) { const nimm = (o, l) => Object.fromEntries(l.map(k => [k, o[k]])); const film = nimm(P, PROFIL_FILM); if (P.musik) film.imTakt = !!P.imTakt; const lied = D.nach.get(P.musik) || D.lieder.find(d => d.id === P.musik); const a = nimm(auto, PROFIL_AUTO); if (lied) a.ganz = auto.sekunden >= Math.floor(lied.l / 1000); else delete a.sekunden;   // ohne Lied steht die Länge noch nicht fest
  return { film, auto: a, sichern: speicherWerte(P.format) }; }
function profilGeaendert(p, w) { for (const teil of ['film', 'auto', 'sichern']) for (const [k, v] of Object.entries(w[teil])) { if (PROFIL_LOSE.has(k) || !p[teil] || p[teil][k] === undefined || k === 'sekunden' && (p.auto.ganz && w.auto.ganz)) continue; const a = p[teil][k]; if (typeof v === 'number' ? Math.abs(a - v) > .001 : a !== v) return true; } return false; }
function profilText(p) { const f = p.film || {}, a = p.auto || {}, s = p.sichern || {}; return [['16:9', '9:16', '1:1', '4:5', '4:3', '21:9'][f.format], ['ruhig', 'treibend', 'wild'][a.stil], a.ganz ? 'ganzes Lied' : a.sekunden && dauer(a.sekunden * 1000), f.filter > 0 && D.info.filter[f.filter], f.balken === 2 && !f.fuellen && 'Ränder als Collage', s.kante && (filmGroessen(f.format).find(x => x[0] === s.kante)?.[1] || ''), s.fps === 60 && '60 Bilder'].filter(Boolean).join(', '); }
/** Legt die Werte auf den Film; Aufnahmen, Lied, Texte und Schnitte bleiben */
function profilAuf(p, P, auto) {
  const f = p.film || {}; for (const k of PROFIL_FILM) if (typeof f[k] === typeof P[k]) P[k] = f[k]; for (const k of PROFIL_AUTO) if (p.auto && typeof p.auto[k] === typeof auto[k]) auto[k] = p.auto[k]; P.profil = p.id;
  if (profilEigen(f)) P.l.forEach(k => { k.ueber = k.fx = -1; });
  const lied = D.lieder.find(d => d.id === P.musik); if (lied) auto.sekunden = p.auto?.ganz ? Math.ceil(lied.l / 1000) : Math.min(auto.sekunden, Math.ceil(lied.l / 1000));
  const s = p.sichern || {}; if (s.kante) merke(P.format === 5 ? 'kanteBreit' : 'kante', s.kante); if (s.fps) merke('fps', s.fps); if (typeof s.klein === 'boolean') merke('h265', s.klein); merke('balken', P.balken);
}
/** Hat das Profil besondere Übergänge oder Effekte? Hart und weich sind Grundwerte, dort entscheidet der Autoschnitt je Stück. */
const profilEigen = f => f && ((f.ueber || 0) > 1 || (f.fx || 0) !== 0);
async function profilSichern(eintrag) { const r = await versuch(() => api('profil', eintrag)); if (r) D.profile = r.profile; return r?.id; }
async function profilName(vor) { for (; ;) { const n = await eingabe(vor ? 'Profil umbenennen' : 'Einstellungen als Profil speichern', vor || '', vor ? 'Umbenennen' : 'Speichern', 'Zum Beispiel: Feuer, 16:9'); if (!n) return null; const doppelt = profileDa().find(p => p.name.toLowerCase() === n.toLowerCase()); if (!doppelt || n.toLowerCase() === (vor || '').toLowerCase()) return n; if (!vor && await frage(`„${doppelt.name}“ überschreiben?`, 'So heißt schon ein Profil. Es bekommt dann die jetzigen Einstellungen.', 'Überschreiben')) return doppelt; if (vor) melde('So heißt schon ein anderes Profil.', { schlecht: true }); } }
/** Alle Profile: umbenennen, löschen, eins für neue Filme wählen */
async function profileVerwalten(danach) {
  const l = h('div', { style: 'display:grid;gap:4px' }); const malen = () => { const y = l.parentElement?.scrollTop; const da = profileDa(); const neu = profilNeu()?.id; l.replaceChildren(...(da.length ? da.map(p => h('div.reihe', { style: 'padding:7px 0;border-top:1px solid var(--linie)' }, h('div', { style: 'flex:1;min-width:0' }, h('div', p.name), h('div.klein.matt', profilText(p)), p.id === neu && h('div.klein', { style: 'color:var(--hell)' }, 'Gilt für jeden neuen Film')),
    rund('stern', p.id === neu ? 'Nicht mehr für neue Filme' : 'Für jeden neuen Film nehmen', () => { merke('profilNeu', p.id === neu ? '' : p.id); malen(); }, p.id === neu), rund('stift', 'Umbenennen', async () => { const n = await profilName(p.name); if (n && n !== p.name) { await profilSichern({ id: p.id, name: n }); malen(); } }), rund('muell', 'Löschen', async () => { if (await frage(`„${p.name}“ löschen?`, 'Deine Filme bleiben, wie sie sind.', 'Löschen')) { await profilSichern({ id: p.id, weg: true }); malen(); } }))) : [h('p.matt', 'Noch kein Profil gespeichert.')])); if (y) l.parentElement.scrollTop = y; };
  malen(); await blatt('Profile verwalten', h('div', { style: 'display:grid;gap:12px' }, h('p.klein.matt', 'Mit dem Stern gilt ein Profil von selbst für jeden neuen Film. Ist das Handy verbunden, stehen die Profile auch dort.'), l), [{ text: 'Fertig', gold: true }]); danach?.();
}
