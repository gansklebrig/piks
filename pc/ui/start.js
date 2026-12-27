'use strict';
// Einstellungen, Update und Start
function einstSeite(m) {
  const o = h('div', { style: 'display:grid;gap:4px' }, D.ordner.map(p => h('div.ordner', sym('ordner'), h('span', { title: p }, h('bdi', p)), knopf('Entfernen', async () => { if (!await frage('Ordner nicht mehr zeigen?', `Piks zeigt „${p}“ nicht mehr an. Die Dateien darin bleiben unverändert.`, 'Nicht mehr zeigen')) return; const x = await versuch(() => api('ordner/weg', { ordner: p })); if (x) { D.ordner = x.ordner; seite('einst'); } }, { schmal: true }))));
  m.append(h('div.kopf', h('h1', 'Einstellungen')), h('div.seite',
    h('div.kasten', h('h3', 'Ordner'), h('p.klein.matt', 'Aus diesen Ordnern zeigt Piks Bilder, Videos und Musik, mit allen Unterordnern.'), o, h('div.reihe', knopf('Ordner hinzufügen', ordnerDazu, { symbol: 'plus' }), knopf('Neu einlesen', () => { api('neulesen'); melde('Piks liest die Ordner neu ein.'); }))),
    erkanntKasten(),
    h('div.kasten', h('h3', 'Fertige Filme'), h('div.ordner', sym('film'), h('span', { title: D.info.filmOrdner }, h('bdi', D.info.filmOrdner))), h('div.reihe', knopf('Anderer Ordner', async () => { const x = await versuch(() => api('ordner/filme')); if (x) { D.info.filmOrdner = x.ordner; if (ort === 'einst') seite('einst'); } }), knopf('Im Explorer zeigen', () => versuch(() => api('ordnerZeigen', { was: 'filme' }))))),
    h('div.kasten', h('h3', 'Update'), h('p.klein.matt', `Du hast Piks ${D.info.version}.` + (stand.update ? ` Fassung ${stand.update.name} ist geladen.` : '')), schalter('Automatisch aktuell halten', 'Piks lädt neue Fassungen im Hintergrund und spielt sie beim Beenden ein.', D.info.updateAn, an => { D.info.updateAn = an; versuch(() => api('update/an', { an })); }), h('div.reihe', stand.update ? knopf('Jetzt installieren', updateBlatt, { gold: true }) : knopf('Jetzt nachsehen', async () => { const x = await versuch(() => api('update/suchen')); if (x) melde(x.neu ? `Fassung ${x.neu} wird geladen.` : 'Du hast die neueste Fassung.'); }))),
    h('div.kasten', h('h3', 'Hilfe'), h('div.reihe', knopf('Tasten', tastenhilfe), knopf('Protokoll zeigen', () => versuch(() => api('ordnerZeigen', { was: 'daten' })))), h('p.klein.matt', 'Piks verschickt nichts. Alles bleibt auf diesem PC, nur nach Updates wird bei GitHub gesehen. Videos rechnet ffmpeg, die Lizenz liegt dem Programm bei.'))));
}
async function updateBlatt() { if (!stand.update) return; const n = stand.update.neu?.trim(); if (await frage(`Piks ${stand.update.name}`, (n ? n + '\n\n' : '') + 'Piks schließt sich kurz und öffnet sich danach von selbst wieder.', 'Jetzt installieren', 'Später')) { const r = await versuch(() => api('update/jetzt')); if (r) document.body.replaceChildren(h('div.leer', { style: 'grid-column:1/3' }, h('h2', 'Das Update wird installiert'), h('p', 'Piks öffnet sich gleich wieder.'))); } }

// Der Bildschirm bleibt an, solange ein Video oder Film läuft oder Piks rechnet (sonst ginge der PC mitten im Speichern schlafen)
let wachSperre = null, wachFrage = false; setInterval(async () => {
  const soll = !document.hidden && (stand.arbeit?.laeuft || stand.schlange?.l.length || window.__film?.schau.laeuft || [...document.querySelectorAll('video')].some(v => !v.paused && !v.ended));
  if (soll && !wachSperre && !wachFrage && navigator.wakeLock) { wachFrage = true; try { wachSperre = await navigator.wakeLock.request('screen'); wachSperre.addEventListener('release', () => { wachSperre = null; }); } catch { } wachFrage = false; } else if (!soll && wachSperre) { const w = wachSperre; wachSperre = null; w.release().catch(() => { }); }
}, 1500);

(async () => {
  const i = await versuch(() => api('start')); if (!i) return; D.info = i; D.fav = new Set(i.fav); D.alben = i.alben || {}; D.momente = i.momente || {}; D.einst = i.einst || {}; D.profile = i.profile || []; D.ordner = i.ordner; stand.tresor = i.tresor; await versuch(bestandLaden); await versuch(erkanntLaden); seite('galerie');
  let laedt = false, laedtE = false; hoerer.push(async (s, alt) => { if (s.lesen !== alt.lesen) { lesenZeigen(); if (!s.lesen && ort !== 'tresor') raster?.leer?.(); } if ((s.update?.name) !== (alt.update?.name)) leisteMalen(); if (alt.tresor?.offen && !s.tresor.offen && ort === 'tresor' && raster) tresorZu(); if (s.erkannt?.fassung !== alt.erkannt?.fassung && alt.erkannt && !laedtE) { laedtE = true; await versuch(erkanntLaden); laedtE = false; leisteMalen(); if (['personen', 'dinge'].includes(ort)) auffrischen(); } if (s.erkannt?.text !== alt.erkannt?.text) erkanntText(); if (s.bestand !== bestandFassung && !laedt) { laedt = true; await new Promise(f => setTimeout(f, 250)); await versuch(bestandLaden); laedt = false; auffrischen(); } });
  leitung(); let zuletzt = Date.now(); addEventListener('focus', () => { if (Date.now() - zuletzt > 60000) { zuletzt = Date.now(); api('neulesen').catch(() => { }); } });
  addEventListener('beforeunload', () => { tresorVerlassen(); });
})();
