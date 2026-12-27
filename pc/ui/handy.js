'use strict';
// Das eigene Handy: verbinden, abgleichen, Bilder und Videos hin und her
const handyDa = () => !!stand.handy?.da;
const handyWann = z => { const t = new Date(z); const zwei = n => String(n).padStart(2, '0'); return `${t.getDate()}. ${MONATE[t.getMonth()]}, ${zwei(t.getHours())}:${zwei(t.getMinutes())} Uhr`; };
function handySeite(m) { m.append(h('div.kopf', h('h1', 'Handy')), h('div.seite', { id: 'handyIn' })); handyMalen(); }
let handyWar = '';
function handyMalen(neu) {
  const m = $('#handyIn'); if (!m) return; const s = stand.handy || {}; if (!m.firstChild) neu = true;
  // Nur was sich wirklich ändert, wird neu gebaut; Tippen im Code-Feld bleibt ungestört
  const k = JSON.stringify([s.da, s.name, s.fragen]); if (neu || k !== handyWar) { handyWar = k; const y = m.scrollTop; m.replaceChildren(...(s.da ? handyVerbunden(s) : handyKoppeln())); m.scrollTop = y; }
  if (!s.da) return; $('#hStand').textContent = s.verbunden ? `Verbunden mit ${s.name}` : `${s.name} ist gerade nicht da`; $('#hStand').classList.toggle('gold', !!s.verbunden);
  $('#hText').textContent = s.verbunden ? (s.text ? s.text + (s.anteil >= 0 ? `, ${Math.round(s.anteil * 100)} %` : '') : s.zuletzt ? `Abgeglichen am ${handyWann(s.zuletzt)}` : 'Der erste Abgleich läuft') : 'Öffne Piks am Handy, im selben WLAN. Der Rest geht von selbst.'; const b = $('#hBalken'); b.classList.toggle('weg', !(s.anteil >= 0)); b.firstChild.style.transform = `scaleX(${Math.max(0, s.anteil)})`;
  $('#hWartet').classList.toggle('weg', !s.wartet); $('#hWartet span').textContent = menge(s.wartet, 'Eine Datei wartet auf das Handy', 'Dateien warten auf das Handy');
}
function handyKoppeln() {
  const code = h('input.feld', { placeholder: 'Code', maxlength: 12, autocomplete: 'off', spellcheck: false, 'aria-label': 'Code vom Handy', style: 'font-size:24px;letter-spacing:.12em;text-transform:uppercase;text-align:center;max-width:270px' }); const adr = h('input.feld', { placeholder: '192.168.0.23', maxlength: 15, 'aria-label': 'Adresse des Handys', style: 'max-width:200px' });
  const los = async () => { const a = await arbeit('handy/koppeln', { code: code.value, adresse: adr.value }); if (a) handyMalen(true); }; for (const f of [code, adr]) f.addEventListener('keydown', e => { if (e.key === 'Enter') los(); });
  return [h('div.kasten', h('h3', 'Handy verbinden'), h('p.matt', 'Handy und PC gleichen dann Favoriten, Alben, Momente und Namen von Personen ab, und du schickst Bilder und Videos in voller Qualität hin und her.'), h('ol.matt', { style: 'margin:0;padding-left:20px;display:grid;gap:6px' }, h('li', 'Öffne Piks am Handy, dort oben rechts das Menü und dann „Mein PC“.'), h('li', 'Tippe den Code hier ein. Beide müssen im selben WLAN sein.')), h('div.reihe', code, knopf('Verbinden', los, { gold: true })), klapp('Das Handy wird nicht gefunden', false, h('p.klein.matt', 'Im Gastnetz dürfen sich Geräte oft nicht sehen. Sonst hilft die Adresse, die am Handy unter dem Code steht.'), adr)),
    h('div.kasten', h('p.klein.matt', 'Alles bleibt in deinem WLAN und ist verschlüsselt. Der Tresor bleibt außen vor, und kein Gerät löscht Bilder auf dem anderen.'))];
}
function handyVerbunden(s) {
  const antwort = (f, name) => async () => { if (await versuch(() => api('handy/antwort', { a: f.a, b: f.b, name })) !== undefined) await versuch(erkanntLaden); };
  return [h('div.kasten', h('h3', { id: 'hStand' }), h('p.matt', { id: 'hText' }), h('div.balken.weg', { id: 'hBalken' }, h('i')), h('div.reihe.weg', { id: 'hWartet' }, h('span.matt.fuell'), knopf('Nicht mehr senden', () => versuch(() => api('handy/stopp')), { schmal: true })), h('div.reihe', knopf('Jetzt abgleichen', () => versuch(() => api('handy/jetzt'))), knopf('Ordner zeigen', () => versuch(() => api('ordnerZeigen', { was: 'handy' })), { symbol: 'ordner' }))),
    s.fragen?.length && h('div.kasten', h('h3', 'Wer ist das?'), h('p.matt', 'Diese Personen sehen auf beiden Geräten gleich aus, heißen aber verschieden.'), s.fragen.map(f => { const p = personVon(f.b); return h('div.reihe', { style: 'padding:8px 0' }, p && h('img', { src: gesichtUrl(p), alt: '', style: 'width:64px;height:64px;border-radius:50%;object-fit:cover' }), h('span.fuell', `Am PC „${f.pc}“, am Handy „${f.handy}“`), knopf(f.pc, antwort(f, f.pc)), knopf(f.handy, antwort(f, f.handy)), knopf('Zwei Personen', antwort(f, ''))); })),
    h('div.kasten', h('h3', 'So geht es'), h('p.matt', 'Vom PC: Bilder auswählen, dann „Mehr“ und „Aufs Handy“. Vom Handy: auswählen, „Mehr“ und „An den PC senden“. Was ankommt, liegt im Ordner „Vom Handy“ bei deinen Filmen.'), h('p.klein.matt', 'Abgeglichen wird nur, was auf beiden Geräten liegt. Gelöschte Bilder und aufgelöste Alben bleiben auf dem anderen Gerät stehen.')),
    h('div.kasten', h('div.reihe', h('span.matt.fuell', 'Bilder, Namen und Alben bleiben beim Trennen überall erhalten.'), knopf('Verbindung trennen', async () => { if (await frage('Vom Handy trennen?', 'Danach gleichen sich Handy und PC nicht mehr ab.', 'Trennen')) { await versuch(() => api('handy/trennen')); } })))].filter(Boolean);
}
async function aufsHandy(l) { if (!handyDa()) { seite('handy'); return false; } const r = await versuch(() => api('handy/senden', { ids: l.map(d => d.id) })); if (!r) return false; melde(r.zahl ? (stand.handy.verbunden ? `${menge(r.zahl, 'Eine Datei geht', 'Dateien gehen')} aufs Handy.` : `${menge(r.zahl, 'Eine Datei wartet', 'Dateien warten')}, bis Piks am Handy offen ist.`) : 'Davon lässt sich nichts senden.'); return true; }
hoerer.push(async (s, alt) => { if (!alt.handyNeu) return; if (JSON.stringify(s.handy) !== JSON.stringify(alt.handy)) { handyMalen(); if (s.handy.da !== alt.handy.da || s.handy.fragen.length !== alt.handy.fragen.length) leisteMalen(); if (alt.handy.da && !s.handy.da && s.handy.ergebnis) melde(s.handy.ergebnis); }
  if (s.handyNeu.nr !== alt.handyNeu.nr) melde(s.handyNeu.text, s.handyNeu.neu.length ? { knopf: 'Ansehen', tun: () => neuesZeigen(s.handyNeu.neu) } : {});
  if (s.handyNeu.merk !== alt.handyNeu.merk) { const m = await versuch(() => api('merk')); if (m) { D.fav = new Set(m.fav); D.alben = m.alben || {}; D.momente = m.momente || {}; auffrischen(); } } });
