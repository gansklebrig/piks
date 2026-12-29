'use strict';
// Musik: Quellen, Lieder und die Bandcamp-Sammlung. Dieselbe Liste dient als Auswahl für Filme und als eigene Seite.
let bcStand = null; const bcLieder = new Map();
async function bcLaden(neu) { const s = await versuch(() => api(neu ? 'bc/neu' : 'bc/stand')); if (s) bcStand = s; return s; }
/** Woher ein geholtes Lied stammt: { t: Nummer, s: Seite, n: Name } */
const bcVon = d => bcStand?.da[d.id];
const huelle = c => c ? h('img', { src: url('huelle', { c }), alt: '', loading: 'lazy', onerror: e => { e.target.style.visibility = 'hidden'; } }) : sym('album');

// ---------- Teilen ----------
async function linkKopieren(u) { try { await navigator.clipboard.writeText(u); melde('Der Link ist kopiert. Füge ihn mit Strg V in deine Nachricht ein.'); } catch { melde('Der Link ließ sich nicht kopieren.', { schlecht: true }); } }
const linkPunkte = (titel, u) => [navigator.share && { symbol: 'teilen', text: 'Link teilen', tun: () => navigator.share({ title: titel, text: titel, url: u }).catch(e => { if (e.name !== 'AbortError') linkKopieren(u); }) }, { symbol: 'album', text: 'Link kopieren', tun: () => linkKopieren(u) }];
/** Die Datei selbst über das Teilen-Fenster von Windows; Browser lassen das nur bis 50 MB und kurz nach einem Klick zu */
async function dateiTeilen(d) {
  const kopie = grund => melde(grund, { knopf: 'Datei kopieren', tun: () => dateiKopieren(d) }); if (d.g > 50e6) { kopie('Für das Teilen-Fenster ist die Datei zu groß.'); return; }
  const r = await versuch(async () => { const x = await fetch(url('video', { id: d.id })); if (!x.ok) throw new Fehler(await x.text()); return x.blob(); }); if (!r) return; const f = new File([r], d.n, { type: r.type }); if (!navigator.canShare?.({ files: [f] })) { kopie('Diese Datei nimmt das Teilen-Fenster nicht an.'); return; }
  const los = () => navigator.share({ files: [f], title: d.n.replace(/\.[^.]+$/, '') }); try { await los(); } catch (e) { if (e.name === 'NotAllowedError') melde('Das Lied ist bereit.', { knopf: 'Jetzt teilen', tun: () => los().catch(() => { }) }); else if (e.name !== 'AbortError') kopie('Das Teilen-Fenster ließ sich nicht öffnen.'); }
}
async function dateiKopieren(d) { if (await versuch(() => api('datei/kopieren', { id: d.id }))) melde('Die Datei ist kopiert. Füge sie in WhatsApp, Telegram oder einer Mail mit Strg V ein.'); }
/** Menü eines Lieds: Bandcamp teilt den Link zur Seite, eigene Dateien gehen als Datei hinaus */
function liedMenue(wo, d) { const b = bcVon(d); menue(wo, b ? linkPunkte(b.n, b.s) : [navigator.canShare && !d.f && { symbol: 'teilen', text: 'Lied teilen', tun: () => dateiTeilen(d) }, !d.f && { symbol: 'album', text: 'Datei kopieren', tun: () => dateiKopieren(d) }, { symbol: 'ordner', text: 'Im Explorer zeigen', tun: () => versuch(() => api('zeigen', { id: d.id })) }]); }

// ---------- Liste ----------
/** [ende] bekommt das gewählte Lied; ohne [ende] ist es die Seite „Musik“, dort spielt ein Klick das Lied ab */
function liedListe({ ende, jetzt, auchVideo } = {}) {
  const a = new Audio(); a.volume = lautstaerke(); let laeuft = null, holt = null, weg = false, offen = einst('liedOrt', 'alle'), sorte = einst('liedSorte', 'name'), grenzeN = 200; const baum = liedBaum(D.lieder); const zuletzt = einst('liedZuletzt', []).map(id => D.lieder.find(d => d.id === id) || auchVideo && D.nach.get(id)).filter(Boolean); const stellen = new Map();
  if (offen === 'zuletzt' && !zuletzt.length || offen.startsWith('o:') && !D.lieder.some(d => unterOrdner(d.o, offen.slice(2)))) offen = 'alle';
  const links = h('div.quellen'), kopf = h('div.reihe'), liste = h('div.liste'), feld = h('input.feld', { type: 'search', placeholder: 'Alle Lieder durchsuchen' });
  const gehe = o => { stellen.set(offen, liste.scrollTop); offen = o; if (!o.startsWith('b:')) merke('liedOrt', o); feld.value = ''; grenzeN = 200; malen(); liste.scrollTop = stellen.get(o) || 0; if (o === 'bc' && bcStand?.an && !bcStand.frisch) { bcStand.frisch = true; bcLaden(true).then(s => { if (s) s.frisch = true; if (!weg) malen(); }); } if (o.startsWith('b:')) album(+o.slice(2)); };
  const platz = (o, s, n, z, tief = 0) => h('button', { class: !feld.value && (offen === o || o === 'bc' && offen.startsWith('b:')) ? 'quelle an' : 'quelle', style: `padding-left:${10 + tief * 15}px`, title: o.startsWith('o:') ? o.slice(2) : n, onclick: () => gehe(o) }, sym(s), h('span', n), z !== undefined && h('em', zahl(z)));
  // Unterordner erscheinen, sobald der Ordner gewählt wird; noch ein Klick darauf oder der Pfeil klappt sie wieder ein
  const klapp = new Map(); const istAuf = (x, tief) => klapp.get(x.p) ?? (offen.startsWith('o:') && unterOrdner(offen.slice(2), x.p) || baum.length === 1 && tief === 0);
  const umklappen = (x, tief) => { klapp.set(x.p, !istAuf(x, tief)); linksMalen(); };
  const ordnerPlatz = (x, tief) => { const b = platz('o:' + x.p, 'ordner', x.name, x.n, tief); if (!x.kinder.length) return b; const auf = istAuf(x, tief); b.setAttribute('aria-expanded', String(auf));
    b.onclick = () => { if (offen === 'o:' + x.p && !feld.value) umklappen(x, tief); else { klapp.delete(x.p); gehe('o:' + x.p); } };
    b.prepend(h('span', { class: auf ? 'klapp auf' : 'klapp', title: auf ? 'Zuklappen' : 'Aufklappen', onclick: e => { e.stopPropagation(); umklappen(x, tief); } }, '›')); return b; };
  const ast = (x, tief) => [ordnerPlatz(x, tief), ...(istAuf(x, tief) ? x.kinder.flatMap(k => ast(k, tief + 1)) : [])];
  const linksMalen = () => { const y = links.scrollTop; links.replaceChildren(...[zuletzt.length > 0 && platz('zuletzt', 'undo', 'Zuletzt benutzt', zuletzt.length), platz('alle', 'ton', 'Alle Lieder', D.lieder.length), platz('bc', 'album', 'Bandcamp', bcStand?.an ? bcStand.l.length : undefined), auchVideo && h('button.quelle', { onclick: async () => { halt(); const l = await medienWahl('Von welchem Video kommt der Ton?', true, d => d.a === VIDEO); if (l?.length) ende(l[0]); }, title: 'Sein Ton läuft durch, die anderen Aufnahmen werden darauf geschnitten' }, sym('film'), h('span', 'Ton aus einem Video')), baum.length > 0 && h('h3', 'Ordner'), ...baum.flatMap(x => ast(x, 0)), h('button.quelle', { onclick: musikDazu, title: 'Piks nimmt daraus nur die Lieder, die Bilder erscheinen nicht in der Galerie' }, sym('plus'), h('span', 'Musikordner hinzufügen'))].filter(Boolean)); links.scrollTop = y; };
  const musikDazu = async () => { if (!await ordnerDazu(true)) return; melde('Piks liest die Musik ein. Gleich steht sie hier.'); };
  const passt = (s, ...w) => { const x = w.join(' ').toLowerCase(); return s.every(y => x.includes(y)); }; const worte = () => feld.value.toLowerCase().split(' ').filter(Boolean);
  const da = () => { const s = worte(); const l = s.length ? D.lieder.filter(d => passt(s, d.n, d.o)) : offen === 'zuletzt' ? zuletzt : offen === 'alle' ? D.lieder : D.lieder.filter(d => unterOrdner(d.o, offen.slice(2))); return !s.length && offen === 'zuletzt' ? l : [...l].sort((x, y) => sorte === 'kurz' ? x.l - y.l : sorte === 'neu' ? (y.t || 0) - (x.t || 0) : x.n.localeCompare(y.n, 'de', { numeric: true })); };
  const halt = () => { a.pause(); laeuft = null; }; a.onended = () => { laeuft = null; malen(); };
  const spiel = (nr, id) => { if (laeuft === nr) { halt(); malen(); return; } laeuft = nr; a.src = url('video', { id }); a.play().catch(() => { }); malen(); };
  const spielDatei = d => { if (d.f) melde('Dieses Lied liegt nur in OneDrive.'); else spiel(d.id, d.id); };
  const reihe = (an, tunPlay, tun, vorn, name, klein2, mehr, hinten) => h('div.lied', { oncontextmenu: e => mehr(e) }, rund(an ? 'pause' : 'play', 'Anhören', tunPlay), h('button.zeile', { onclick: tun }, vorn, h('span', name, h('small', klein2)), hinten), rund('teilen', 'Teilen', e => mehr(e.currentTarget)));
  const zeile = d => reihe(laeuft === d.id, () => spielDatei(d), () => ende ? ende(d) : spielDatei(d), d.f && sym('wolke'), d.n.replace(/\.[^.]+$/, ''), `${dauer(d.l)}, ${bcVon(d) ? 'Bandcamp' : ordnerName(d.o)}`, wo => liedMenue(wo, d), jetzt === d.id && sym('haken'));
  // ---------- Bandcamp ----------
  const bcDatei = l => { const e = Object.entries(bcStand.da).find(([id, x]) => x.t === l.id && D.lieder.some(d => d.id === id)); return e && D.lieder.find(d => d.id === e[0]); };
  async function bcHolen(k, l) { const d = bcDatei(l); if (d) return d; if (holt) { melde('Ein Lied wird gerade geholt.'); return null; } holt = l.id; malen(); const r = await versuch(() => api('bc/holen', { kauf: k.id, lied: l.id })); holt = null; if (r) { await bestandLaden(); await bcLaden(); } if (weg) return null; malen(); return r && D.lieder.find(x => x.id === r.id); }
  const bcZeile = (k, l) => { const d = bcDatei(l); const nr = 'b' + l.id; const los = async () => { const x = await bcHolen(k, l); if (x) spiel(nr, x.id); }; return reihe(laeuft === nr, los, async () => { if (!ende) { los(); return; } const x = await bcHolen(k, l); if (x) ende(x); }, null, l.t, [holt === l.id ? 'wird geholt …' : l.d > 0 && dauer(l.d), l.k !== k.k && l.k, d && holt !== l.id && 'schon geholt'].filter(Boolean).join(', '), wo => menue(wo, linkPunkte(`${l.k} – ${l.t}`, l.s)), d && jetzt === d.id && sym('haken')); };
  async function album(id) { if (bcLieder.has(id)) return; const r = await versuch(() => api('bc/titel', { kauf: id })); bcLieder.set(id, r ? r.l : null); if (!weg && offen === 'b:' + id) malen(); if (!r) bcLieder.delete(id); }
  const kaufZeile = k => h('div.lied', { oncontextmenu: e => menue(e, linkPunkte(`${k.k} – ${k.t}`, k.s)) }, h('button.zeile.huelle', { onclick: () => gehe('b:' + k.id) }, huelle(k.c), h('span', k.t, h('small', k.k))), k.s && rund('teilen', 'Teilen', e => menue(e.currentTarget, linkPunkte(`${k.k} – ${k.t}`, k.s))));
  let meldetAn = false; const anmelden = async () => { if (meldetAn) return; meldetAn = true; malen(); const r = await versuch(() => api('bc/anmelden')); meldetAn = false; if (r?.an) { await bcLaden(); if (bcStand) bcStand.frisch = true; melde('Deine Bandcamp-Sammlung ist da.'); } if (!weg) malen(); };
  const bcLeer = () => h('div', { style: 'padding:22px;display:grid;gap:14px;justify-items:start' }, h('p', 'Zeigt deine gekauften Alben und Lieder. Was du antippst, holt Piks auf den PC, dann geht es in jeden Film.'), h('p.klein.matt', meldetAn ? 'Melde dich im neuen Fenster an. Es schließt sich danach von selbst.' : 'Angemeldet wird direkt bei Bandcamp in einem eigenen Fenster. Piks bekommt dein Passwort nicht zu sehen.'), knopf(meldetAn ? 'Warte auf die Anmeldung' : 'Bei Bandcamp anmelden', anmelden, { gold: true, aus: meldetAn }));
  function bcMalen() {
    const s = worte(); if (!bcStand?.an) { kopf.replaceChildren(h('b', 'Bandcamp')); liste.replaceChildren(bcLeer()); return; }
    if (offen.startsWith('b:')) { const k = bcStand.l.find(x => x.id === +offen.slice(2)); const l = bcLieder.get(k?.id); kopf.replaceChildren(rund('zurueck', 'Zu allen Käufen', () => gehe('bc')), h('div', { style: 'flex:1;min-width:0' }, h('b', k?.t || ''), h('div.klein.matt', k?.k || ''))); liste.replaceChildren(...(l ? l.map(x => bcZeile(k, x)) : [h('p.matt', { style: 'padding:18px' }, 'Piks öffnet die Seite des Albums …')])); return; }
    const l = bcStand.l; kopf.replaceChildren(h('div', { style: 'flex:1;min-width:0' }, h('b', 'Bandcamp'), ' ', h('span.klein.matt', menge(l.length, 'ein Kauf', 'Käufe'))), rund('mehr', 'Bandcamp', e => menue(e.currentTarget, [{ symbol: 'zuruecksetzen', text: 'Neu laden', tun: async () => { melde('Piks fragt Bandcamp nach neuen Käufen.'); await bcLaden(true); if (!weg) malen(); } }, { symbol: 'zu', text: 'Von Bandcamp abmelden', tun: async () => { if (!await frage('Abmelden?', 'Geholte Lieder bleiben auf dem PC.', 'Abmelden')) return; await versuch(() => api('bc/abmelden')); bcLieder.clear(); await bcLaden(); if (!weg) malen(); } }])));
    liste.replaceChildren(...(l.length ? l.slice(0, grenzeN).map(kaufZeile) : [h('p.matt', { style: 'padding:18px' }, 'In deiner Sammlung ist noch nichts.')]));
  }
  const malen = oben => { linksMalen(); const y = oben === true ? 0 : liste.scrollTop; if (oben === true) grenzeN = 200; if (!feld.value && (offen === 'bc' || offen.startsWith('b:'))) { bcMalen(); liste.scrollTop = y; return; } const l = da(); const ort = feld.value ? 'Gefunden' : offen === 'alle' ? 'Alle Lieder' : offen === 'zuletzt' ? 'Zuletzt benutzt' : ordnerName(offen.slice(2));
    const s = worte(); const b = s.length && bcStand?.an ? bcStand.l.filter(k => passt(s, k.t, k.k)).slice(0, 60) : []; const bl = s.length && bcStand?.an ? [...bcLieder].flatMap(([id, t]) => { const k = bcStand.l.find(x => x.id === id); return k && t ? t.filter(x => passt(s, x.t, x.k)).map(x => [k, x]) : []; }).slice(0, 40) : [];
    kopf.replaceChildren(h('div', { style: 'flex:1;min-width:0' }, h('b', ort), ' ', h('span.klein.matt', menge(l.length, 'ein Lied', 'Lieder'))), ...(offen === 'zuletzt' && !feld.value ? [] : [wahl(LIEDSORTEN, sorte, w => { sorte = w; merke('liedSorte', w); malen(true); })]));
    liste.replaceChildren(...(l.length ? l.slice(0, grenzeN).map(zeile) : b.length || bl.length ? [] : [h('p.matt', { style: 'padding:18px' }, D.lieder.length ? 'Kein Lied gefunden.' : 'Hier liegt noch keine Musik. Füge links einen Musikordner hinzu.')]), ...(b.length || bl.length ? [h('h3', { style: 'padding:14px 12px 4px' }, 'Bei Bandcamp'), ...bl.map(([k, x]) => bcZeile(k, x)), ...b.map(kaufZeile)] : [])); liste.scrollTop = y; };
  // Bei großen Sammlungen kommt der Rest beim Rollen
  liste.addEventListener('scroll', () => { if (liste.scrollTop + liste.clientHeight <= liste.scrollHeight - 600) return; const bc = !feld.value && offen === 'bc' && bcStand?.an; if (offen.startsWith('b:') || feld.value && grenzeN >= da().length) return; const n = bc ? bcStand.l : da(); if (grenzeN < n.length) { const v = grenzeN; grenzeN += 200; if (feld.value) malen(); else liste.append(...n.slice(v, v + 200).map(bc ? kaufZeile : zeile)); } }); feld.addEventListener('input', () => malen(true)); malen(true);
  bcLaden().then(() => { if (!weg) malen(); });
  return { el: h('div.musikwahl', links, h('div', feld, kopf, liste)), zu: () => { weg = true; a.pause(); a.removeAttribute('src'); }, neu: () => { baum.splice(0, baum.length, ...liedBaum(D.lieder)); malen(); }, zurueck: () => { if (feld.value) { feld.value = ''; malen(true); return true; } if (offen.startsWith('b:')) { gehe('bc'); return true; } return false; }, zeigen: () => links.querySelector('.an')?.scrollIntoView({ block: 'nearest' }) };
}

/** Ein Lied aussuchen, mit Anhören: links die Quellen und Ordner, rechts die Lieder darin */
async function liedWahl(jetzt, auchVideo) {
  let l; const w = await blatt('Musik wählen', zu => { l = liedListe({ ende: zu, jetzt, auchVideo }); return l.el; }, [{ text: 'Abbrechen', wert: false }], { breit: true, bereit: () => l.zeigen() }); l.zu(); if (!w) return null; if (w.f) { const x = await arbeit('holen', { ids: [w.id] }, { still: true }); if (!x) return null; await bestandLaden(); } merke('liedZuletzt', [w.id, ...einst('liedZuletzt', []).filter(x => x !== w.id)].slice(0, 20)); return w;
}
let musikSeiteL = null;
function musikSeite(m) { const l = musikSeiteL = liedListe(); m.append(h('div.kopf', h('h1', 'Musik')), h('div.musikseite', l.el)); }
/** Beim Wechsel auf eine andere Seite verstummt die Musik */
function musikWeg() { musikSeiteL?.zu(); musikSeiteL = null; }
