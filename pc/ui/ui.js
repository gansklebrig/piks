'use strict';
// Grundbausteine der Oberfläche: Aufrufe, Elemente, Blätter, Meldungen, Regler, Tasten
const G = document.querySelector('meta[name=g]').content;
const $ = (s, o = document) => o.querySelector(s);
const url = (pfad, q = {}) => '/' + pfad + '?' + new URLSearchParams({ ...q, g: G });
const klein = d => url('klein', { id: d.id, v: d.z });
const bildchen = (id, ms) => url('bildchen', { id, ms: Math.max(0, Math.round(ms / 100) * 100) });

/** Kleine Videobilder nur zu zweit holen: Der Browser hat bloß sechs Verbindungen, und die braucht die Vorschau */
const bildSchlange = []; let bildLauf = 0; const bildFertig = new Set();
function bildHolen(u, tun) { if (!u) { tun(''); return; } if (bildFertig.has(u)) { tun(u); return; } bildSchlange.push([u, tun]); if (bildSchlange.length > 90) bildSchlange.shift(); bildWeiter(); }
function bildWeiter() { while (bildLauf < 2 && bildSchlange.length) { const [u, tun] = bildSchlange.pop(); if (bildFertig.has(u)) { tun(u); continue; } bildLauf++; const i = new Image(); const ende = gut => { bildLauf--; if (gut) { bildFertig.add(u); tun(u); } bildWeiter(); }; i.onload = () => ende(true); i.onerror = () => ende(false); i.src = u; } }

class Fehler extends Error {}
async function api(was, daten = {}, roh = false) {
  let r; try { r = await fetch('/api/' + was, { method: 'POST', headers: { 'X-Piks': G }, body: JSON.stringify(daten) }); } catch { throw new Fehler('Piks antwortet nicht mehr. Starte das Programm neu.'); }
  if (!r.ok) throw new Fehler(await r.text()); return roh ? r.blob() : r.json();
}
/** Führt etwas aus und zeigt eine verständliche Meldung, falls es nicht geht */
async function versuch(tun) { try { return await tun(); } catch (e) { if (!(e instanceof Fehler)) console.error(e); melde(e instanceof Fehler ? e.message : 'Das hat nicht geklappt.', { schlecht: true }); return undefined; } }

function sym(n) { const s = document.createElementNS('http://www.w3.org/2000/svg', 'svg'); s.setAttribute('viewBox', '0 0 24 24'); s.setAttribute('class', 's'); s.setAttribute('aria-hidden', 'true'); s.innerHTML = SYMBOLE[n] || ''; return s; }
/** h('button.k', {onclick}, 'Text', kind …) */
function h(was, a, ...kinder) {
  const [tag, ...kl] = was.split('.'); const e = document.createElement(tag || 'div'); if (kl.length) e.className = kl.join(' ');
  if (a && (typeof a !== 'object' || a instanceof Node || Array.isArray(a))) { kinder.unshift(a); a = null; }
  for (const k in a || {}) { const v = a[k]; if (v === undefined || v === null || v === false) continue; if (k.startsWith('on')) e.addEventListener(k.slice(2), v); else if (k === 'style') e.style.cssText = v; else if (k === 'data') Object.assign(e.dataset, v); else if (k in e && k !== 'list' && typeof v !== 'string') e[k] = v; else e.setAttribute(k, v === true ? '' : v); }
  for (const k of kinder.flat(3)) if (k !== null && k !== undefined && k !== false) e.append(k); return e;
}
const knopf = (text, tun, { gold, symbol, an, titel, schmal, aus } = {}) => h('button.k' + (gold ? '.gold' : '') + (an ? '.an' : '') + (schmal ? '.schmal' : ''), { onclick: tun, title: titel, disabled: aus || false, type: 'button' }, symbol && sym(symbol), text);
const rund = (symbol, titel, tun, an) => h('button.i' + (an ? '.an' : ''), { onclick: tun, title: titel, 'aria-label': titel, type: 'button' }, sym(symbol));

// ---------- Zahlen und Zeiten ----------
const MONATE = ['Januar', 'Februar', 'März', 'April', 'Mai', 'Juni', 'Juli', 'August', 'September', 'Oktober', 'November', 'Dezember'];
const zahl = n => n.toLocaleString('de-DE'); const menge = (n, eins, viele) => n === 1 ? eins : zahl(n) + ' ' + viele;
const zz = n => String(n).padStart(2, '0');
function dauer(ms, fein) { const s = Math.max(0, ms + 20) / 1000; const m = Math.floor(s / 60); const st = Math.floor(m / 60); const r = fein ? (s % 60).toFixed(1).padStart(4, '0').replace('.', ',') : zz(Math.floor(s % 60)); return (st ? st + ':' + zz(m % 60) : m) + ':' + r; }
const datum = (t, mitZeit = true) => { const d = new Date(t); return `${d.getDate()}. ${MONATE[d.getMonth()]} ${d.getFullYear()}` + (mitZeit ? `, ${zz(d.getHours())}:${zz(d.getMinutes())} Uhr` : ''); };
const bytes = n => n < 1e6 ? Math.max(1, Math.round(n / 1000)) + ' KB' : n < 1e9 ? (n / 1e6).toFixed(n < 1e7 ? 1 : 0).replace('.', ',') + ' MB' : (n / 1e9).toFixed(1).replace('.', ',') + ' GB';
const grenze = (x, a, b) => Math.min(b, Math.max(a, x));
/** Ruft [tun] erst auf, wenn [ms] lang Ruhe ist */
function bald(tun, ms) { let t; const f = (...a) => { clearTimeout(t); t = setTimeout(() => tun(...a), ms); }; f.halt = () => clearTimeout(t); return f; }

// ---------- Schichten und Tasten ----------
/** Oben liegende Schicht bekommt die Tasten zuerst; true = erledigt */
const schichten = [];
function schicht(el, taste, zu) { const s = { el, taste, zu, vor: document.activeElement }; schichten.push(s); $('#schichten').append(el); return s; }
function schichtWeg(s) { const i = schichten.indexOf(s); if (i < 0) return; schichten.splice(i, 1); s.el.remove(); if (s.vor && s.vor.isConnected) s.vor.focus({ preventScroll: true }); }
const tippt = e => { const t = e.target; return t.matches && (t.matches('textarea, select') || (t.matches('input') && !['range', 'checkbox'].includes(t.type))); };
document.addEventListener('keydown', e => {
  if (menueOffen && menueTaste(e)) return;
  for (let i = schichten.length - 1; i >= 0; i--) { const s = schichten[i]; if (tippt(e) && e.key !== 'Escape' && e.key !== 'Enter') return; if (s.taste && s.taste(e)) { e.preventDefault(); return; } if (e.key === 'Escape' && s.zu) { e.preventDefault(); s.zu(); return; } if (s.el.classList.contains('schleier') || s.el.classList.contains('schicht')) { if (!tippt(e) && (e.key === '?' || e.key === 'F1')) { e.preventDefault(); tastenhilfe(); } return; } }
  if (tippt(e) && e.key !== 'Escape') return; if (e.key === '?' || e.key === 'F1') { e.preventDefault(); tastenhilfe(); return; } if (typeof seitenTaste === 'function' && seitenTaste(e)) e.preventDefault();
});
// Was sonst der Browser täte: Seite vergrößern, speichern, drucken, hineingezogene Dateien öffnen
document.addEventListener('wheel', e => { if (e.ctrlKey) e.preventDefault(); }, { passive: false }); for (const x of ['dragover', 'drop']) document.addEventListener(x, e => e.preventDefault());
document.addEventListener('keydown', e => { if (e.ctrlKey && ['s', 'p', 'o', 'u', 'g', 'f', 'd', 'j', 'h'].includes(e.key.toLowerCase())) e.preventDefault(); }, true);
document.addEventListener('contextmenu', e => { if (!tippt(e)) e.preventDefault(); });

/** Blatt in der Mitte. Liefert ein Versprechen, das mit dem Wert des gedrückten Knopfs endet (null = geschlossen). */
function blatt(titel, inhalt, knoepfe = [], { breit, bereit } = {}) { meldungEl?.remove();
  return new Promise(fertig => {
    let s; const zu = v => { schichtWeg(s); fertig(v ?? null); }; const reihe = h('div.knoepfe', knoepfe.map(k => knopf(k.text, async () => { if (k.tun) { const v = await k.tun(zu); if (v === false) return; zu(v === undefined ? k.wert ?? true : v); } else zu(k.wert ?? true); }, { gold: k.gold })));
    const b = h('div.blatt' + (breit ? '.breit' : ''), { role: 'dialog', 'aria-modal': 'true', 'aria-label': titel }, titel && h('h2', titel), typeof inhalt === 'string' ? h('p', inhalt) : typeof inhalt === 'function' ? inhalt(zu) : inhalt, knoepfe.length > 0 && reihe);
    const el = h('div.schleier', { onpointerdown: e => { if (e.target === el) zu(null); } }, b); const gold = () => $('.k.gold', reihe);
    s = schicht(el, e => { if (e.key === 'Enter' && e.target.tagName !== 'BUTTON' && e.target.tagName !== 'TEXTAREA' && gold()) { gold().click(); return true; } if (e.key === 'Tab') { const l = [...b.querySelectorAll('button:not(:disabled), input, select, textarea')].filter(x => x.offsetParent); const i = l.indexOf(document.activeElement); const n = l[(i + (e.shiftKey ? -1 : 1) + l.length) % l.length]; if (n) n.focus(); return true; } return false; }, () => zu(null));
    (b.querySelector('input:not([type=range])') || gold() || b.querySelector('button') || b).focus({ preventScroll: true }); b.scrollTop = 0; if (bereit) bereit(b, zu);
  });
}
const frage = (titel, text, ja, nein = 'Abbrechen') => blatt(titel, text, [{ text: nein, wert: false }, { text: ja, gold: true }]).then(v => v === true);
async function eingabe(titel, wert = '', ja = 'Übernehmen', hinweis = '') { const f = h('input.feld', { value: wert, placeholder: hinweis, maxlength: 100 }); return blatt(titel, f, [{ text: 'Abbrechen', wert: false }, { text: ja, gold: true, tun: () => f.value.trim() || false }], { bereit: () => f.select() }).then(v => v || null); }

// ---------- Menü ----------
let menueOffen = null;
function menueZu() { if (menueOffen) { menueOffen.remove(); menueOffen = null; document.removeEventListener('pointerdown', menueWeg, true); } }
function menueWeg(e) { if (menueOffen && !menueOffen.contains(e.target)) menueZu(); }
function menue(wo, punkte) { menueZu(); const m = h('div.menue', { role: 'menu' }, punkte.filter(Boolean).map(p => p === '-' ? h('hr') : h('button', { role: 'menuitem', onclick: () => { menueZu(); p.tun(); } }, sym(p.symbol), p.text))); document.body.append(m); const r = wo instanceof Element ? wo.getBoundingClientRect() : { left: wo.clientX, right: wo.clientX, bottom: wo.clientY, top: wo.clientY }; m.style.left = grenze(r.left, 8, innerWidth - m.offsetWidth - 8) + 'px'; m.style.top = (r.bottom + m.offsetHeight + 8 > innerHeight ? Math.max(8, r.top - m.offsetHeight - 4) : r.bottom + 4) + 'px'; menueOffen = m; $('button', m).focus({ preventScroll: true }); setTimeout(() => document.addEventListener('pointerdown', menueWeg, true)); }
function menueTaste(e) { const l = [...menueOffen.querySelectorAll('button')]; const i = l.indexOf(document.activeElement); if (e.key === 'Escape') menueZu(); else if (e.key === 'ArrowDown') l[(i + 1) % l.length].focus(); else if (e.key === 'ArrowUp') l[(i - 1 + l.length) % l.length].focus(); else return false; e.preventDefault(); return true; }

// ---------- Meldungen und Fortschritt ----------
let meldungEl = null, meldungUhr;
function melde(text, { knopf: k, tun, schlecht, ms = 4500 } = {}) { if (!text) return; meldungEl?.remove(); clearTimeout(meldungUhr); meldungEl = h('div.meldung' + (schlecht ? '.schlecht' : ''), h('span', text), k && knopf(k, () => { meldungEl.remove(); tun(); }), h('button.i', { onclick: () => meldungEl.remove(), 'aria-label': 'Meldung schließen', style: 'width:26px;height:26px' }, sym('zu'))); $('#oben').append(meldungEl); const el = meldungEl; meldungUhr = setTimeout(() => el.remove(), schlecht ? 8000 : k ? 9000 : ms); }
let arbeitEl = null; const warten = new Map(); let letzteArbeit = 0;
/** Startet eine lange Arbeit und wartet auf ihr Ende; liefert ihren Stand oder null, wenn abgebrochen oder fehlgeschlagen */
async function arbeit(was, daten, { still } = {}) { const r = await versuch(() => api(was, daten)); if (!r || !r.nr) return null; return new Promise(f => { if (stand.arbeit && stand.arbeit.nr === r.nr && !stand.arbeit.laeuft) { f(ergebnis(stand.arbeit, still)); return; } warten.set(r.nr, a => f(ergebnis(a, still))); }); }
function ergebnis(a, still) { if (a.fehler) { melde(a.fehler, { schlecht: true }); return null; } if (a.ergebnis === 'Abgebrochen') { melde('Abgebrochen'); return null; } if (!still) melde(a.ergebnis, a.neu.length ? { knopf: 'Ansehen', tun: () => neuesZeigen(a.neu) } : {}); return a; }
function arbeitZeigen(a) {
  if (a.laeuft) { if (!arbeitEl) { arbeitEl = h('div.arbeit', h('div.reihe', h('b.fuell', { style: 'font-weight:600' }), knopf('Abbrechen', () => api('arbeit/ab'), { schmal: true })), h('div.klein.matt'), h('div.balken', h('i'))); $('#unten').prepend(arbeitEl); } $('b', arbeitEl).textContent = a.titel; $('.klein', arbeitEl).textContent = a.anteil >= 0 ? `${a.text}, ${Math.round(a.anteil * 100)} %` : a.text; $('.balken', arbeitEl).classList.toggle('frei', a.anteil < 0); $('.balken i', arbeitEl).style.transform = a.anteil >= 0 ? `scaleX(${a.anteil})` : ''; }
  else { arbeitEl?.remove(); arbeitEl = null; for (const [nr, f] of warten) if (nr <= a.nr) { warten.delete(nr); f(nr === a.nr ? a : { ...a, ergebnis: '', neu: [], fehler: '' }); } }
}

// ---------- Warteschlange ----------
let schlangeEl = null, schlangeWar = null, schlangeAuf = true;
/** Speichern stellt sich hinten an; man arbeitet inzwischen weiter */
async function anstellen(was, daten) { const r = await versuch(() => api(was, daten)); if (r?.platz > 0) melde(r.platz === 1 ? 'Steht in der Warteschlange und kommt als Nächstes dran.' : `Steht in der Warteschlange auf Platz ${r.platz}.`); }
function schlangeZeigen(s) {
  if (!s) return; const neu = s.fertig.filter(f => schlangeWar && !schlangeWar.has(f.nr)); schlangeWar = new Set(s.fertig.map(f => f.nr)); for (const f of neu) ergebnis(f);
  if (!s.l.length) { schlangeEl?.remove(); schlangeEl = null; return; } const j = s.l[0]; const k = s.l.map(x => x.nr).join();
  if (!schlangeEl || schlangeEl.dataset.k !== k) { const el = h('div.arbeit', { data: { k } }, h('div.reihe', h('b.fuell', { style: 'font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap' }, `„${j.titel}“ wird gespeichert`), knopf('Abbrechen', () => api('schlange/ab', { nr: j.nr }), { schmal: true })), h('div.klein.matt'), h('div.balken', h('i')), s.l.length > 1 && h('details.schlange', { open: schlangeAuf, ontoggle: e => { schlangeAuf = e.currentTarget.open; } }, h('summary.klein', `Danach noch ${s.l.length - 1}`),  s.l.slice(1).map((x, i) => h('div.reihe', h('span.fuell', `${i + 1}. ${x.titel}`), h('button.i', { 'aria-label': `„${x.titel}“ aus der Warteschlange nehmen`, title: 'Aus der Warteschlange nehmen', onclick: () => api('schlange/ab', { nr: x.nr }) }, sym('zu')))), h('div.reihe', { style: 'justify-content:flex-end;margin-top:4px' }, knopf('Alle abbrechen', async () => { if (await frage('Alle Filme abbrechen?', 'Der laufende und alle wartenden werden nicht gespeichert. Die Entwürfe bleiben.', 'Alle abbrechen', 'Weiterrechnen')) api('schlange/alle'); }, { schmal: true })))); if (schlangeEl) schlangeEl.replaceWith(el); else $('#unten').append(el); schlangeEl = el; }
  $('.klein', schlangeEl).textContent = j.anteil >= 0 ? `${j.text}, ${Math.round(j.anteil * 100)} %` : j.text || 'Beginnt'; $('.balken', schlangeEl).classList.toggle('frei', j.anteil < 0); $('.balken i', schlangeEl).style.transform = j.anteil >= 0 ? `scaleX(${j.anteil})` : '';
}

// ---------- Dauerleitung ----------
let stand = {}; const hoerer = [];
function leitung() { const q = new EventSource(url('strom')); q.onmessage = e => { const alt = stand; stand = JSON.parse(e.data); arbeitZeigen(stand.arbeit); schlangeZeigen(stand.schlange); hoerer.forEach(f => f(stand, alt)); }; }

// ---------- Regler ----------
/** Schieber mit Zahl. Doppelklick = Grundwert, Mausrad = fein. [ziehen] bei jeder Bewegung, [fertig] wenn losgelassen. */
function regler(name, { min = -50, max = 50, schritt = 1, wert, grund = 0, zeig = v => (v > 0 && min < 0 ? '+' : '') + v, ziehen, fertig }) {
  const o = h('output'); const r = h('input', { type: 'range', min, max, step: schritt, 'aria-label': name }); r.value = wert; const el = h('div.regler', { title: 'Doppelklick stellt den Grundwert ein, das Mausrad verstellt fein' }, h('label', name), o, r); let offen = false;
  const malen = () => { const v = +r.value; const p = x => (x - min) / (max - min) * 100; const n = p(grenze(grund, min, max)); el.style.setProperty('--a', Math.min(p(v), n) + '%'); el.style.setProperty('--b', Math.max(p(v), n) + '%'); o.textContent = zeig(v); el.classList.toggle('an', v !== grund); };
  const los = () => { if (offen) { offen = false; fertig?.(+r.value); } }; const ende = bald(los, 450);
  r.addEventListener('input', () => { malen(); offen = true; ziehen?.(+r.value); }); r.addEventListener('change', los);
  el.addEventListener('dblclick', () => { r.value = grund; malen(); offen = true; ziehen?.(grund); los(); });
  el.addEventListener('wheel', e => { if (document.activeElement !== r && !e.target.closest('input')) return; e.preventDefault(); r.value = +r.value + (e.deltaY < 0 ? 1 : -1) * schritt; malen(); offen = true; ziehen?.(+r.value); ende(); }, { passive: false });
  el.setze = v => { r.value = v; malen(); }; Object.defineProperty(el, 'wert', { get: () => +r.value }); malen(); return el;
}
/** Knopfreihe, genau eins ist gewählt */
function wahl(eintraege, wert, tun) { const el = h('div.wahl', { role: 'group' }, eintraege.map(([w, t]) => h('button', { type: 'button', 'aria-pressed': String(w === wert), class: w === wert ? 'an' : '', data: { w: String(w) }, onclick: () => { el.setze(w); tun(w); } }, t))); el.setze = w => { for (const b of el.children) { const an = b.dataset.w === String(w); b.classList.toggle('an', an); b.setAttribute('aria-pressed', an); } }; return el; }
function schalter(name, klein, an, tun) { const el = h('button.schalter' + (an ? '.an' : ''), { type: 'button', role: 'switch', 'aria-checked': String(!!an), onclick: () => { const n = !el.classList.contains('an'); el.setze(n); tun(n); } }, h('span', name, klein && h('small', klein)), h('i')); el.setze = n => { el.classList.toggle('an', n); el.setAttribute('aria-checked', n); }; return el; }
const klapp = (titel, offen, ...inhalt) => h('details', { open: !!offen }, h('summary', titel), h('div', inhalt));

/** Ziehen mit der Maus: [los] liefert ein Objekt mit weiter(dx, dy, e) und ende(bewegt, e) */
function ziehbar(el, los) { el.addEventListener('pointerdown', e => { if (e.button !== 0) return; const z = los(e); if (!z) return; e.stopPropagation(); const x = e.clientX, y = e.clientY; let bewegt = false; try { el.setPointerCapture(e.pointerId); } catch { } const m = f => { if (!bewegt && Math.hypot(f.clientX - x, f.clientY - y) < 3) return; bewegt = true; z.weiter?.(f.clientX - x, f.clientY - y, f); }; const u = f => { el.removeEventListener('pointermove', m); el.removeEventListener('pointerup', u); el.removeEventListener('pointercancel', u); z.ende?.(bewegt, f); }; el.addEventListener('pointermove', m); el.addEventListener('pointerup', u); el.addEventListener('pointercancel', u); }); }

const verlauf = () => { let l = [], i = -1; return { neu(s) { if (s === l[i]) return; l = l.slice(0, i + 1); l.push(s); if (l.length > 200) l.shift(); i = l.length - 1; }, zurueck() { return i > 0 ? l[--i] : null; }, vor() { return i < l.length - 1 ? l[++i] : null; }, get kannZurueck() { return i > 0; }, get kannVor() { return i < l.length - 1; } }; };

function tastenhilfe() {
  const t = (titel, l) => h('div', h('h3', { style: 'margin:4px 0 9px' }, titel), h('div.tasten', l.map(([k, w]) => [h('span', k.split(' ').map(x => [h('kbd', x), ' '])), h('span', w)])));
  blatt('Tasten', h('div', { style: 'display:grid;grid-template-columns:repeat(auto-fit,minmax(340px,1fr));gap:22px 34px' },
    t('Galerie', [['Klick', 'Bild öffnen'], ['Strg Klick', 'Bild auswählen, auch über den Kreis'], ['Umschalt Klick', 'alles bis hierher auswählen'], ['Ziehen', 'Rahmen um mehrere Bilder'], ['Strg A', 'alles auswählen'], ['Strg Z', 'aufgehobene Auswahl zurückholen'], ['Strg F', 'suchen'], ['Strg Mausrad', 'Bilder größer oder kleiner'], ['F', 'Favorit'], ['H', 'wählen, was in der Galerie erscheint; in Ordner oder Album: dieses herausnehmen'], ['Entf', 'in den Papierkorb, nach Rückfrage'], ['Esc', 'Auswahl aufheben'], ['Maus seitlich', 'eine Seite zurück oder vor, auch Alt mit ← →']]),
    t('Betrachter', [['← →', 'blättern'], ['Mausrad', 'vergrößern'], ['Leertaste', 'Video anhalten und weiter'], ['Doppelklick', 'im Video links 10 Sekunden zurück, rechts vor'], ['J L', '10 Sekunden zurück oder vor, auch Umschalt mit ← →'], ['F', 'ganzer Bildschirm an und aus'], ['E', 'bearbeiten'], ['H', 'Favorit'], ['M', 'Moment markieren'], ['I', 'Einzelheiten'], ['Esc', 'zurück']]),
    t('Foto bearbeiten', [['Strg Z', 'rückgängig'], ['Strg Y', 'wiederholen'], ['V', 'halten zeigt das Original'], ['Strg S', 'speichern']]),
    t('Collage', [['1 bis 4', 'Feld auswählen'], ['Doppelklick', 'Feld einzeln schneiden'], ['Ziehen', 'Felder tauschen, kleines Fenster verschieben'], ['Leertaste', 'ansehen'], ['Entf', 'Feld leeren'], ['W', 'andere Version']]),
    t('Film', [['Leertaste', 'abspielen'], ['← →', 'ein Bild weiter, mit Umschalt eine Sekunde'], ['↑ ↓', 'zum Schnitt davor oder danach'], ['S', 'Stück hier teilen'], ['Entf', 'Stück herausnehmen'], ['Alt ←', 'Stück nach vorn, mit → nach hinten'], ['D', 'Stück verdoppeln'], ['L', 'Stück sperren'], ['W', 'Reihenfolge würfeln'], ['T', 'Ton des Stücks in die Tonleiste abtrennen'], ['Strg C', 'Tonstück kopieren, mit V an der Marke einfügen, mit X ausschneiden'], ['P', 'Profil laden oder speichern'], ['F', 'Vorschau auf dem ganzen Bildschirm'], ['Strg Mausrad', 'Zeitleiste größer oder kleiner'], ['Strg S', 'speichern']])), [{ text: 'Schließen', gold: true }], { breit: true });
}
