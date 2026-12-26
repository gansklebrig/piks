# Piks – Testbericht

**9 von 13 Schritten in Ordnung**

| Schritt | Ergebnis | Hinweis |
|---|---|---|
| Erster Start: Design wählen, Zugriff erlauben | OK |  |
| Bildschirm bleibt beim Video an, auch ohne Berührung | OK | 32 s ohne Berührung an, nach dem Anhalten geht er aus |
| Autoschnitt: Schnitte auf dem Schlag, Drop, andere Version, Vorlage | OK | 8 Stücke, 0:13. Der Originalton ist aus. Schnitte [5.81, 7.74, 8.71, 9.68, 11.61, 12.58], neben dem Schlag [2, 2, 2, 2, 2, 2] ms, Drop im Film bei 5.809 s, Länge 13.53 |
| Autoschnitt: markierte Momente, Länge, Schnittzahl, Auflösung | OK | ['Länge: etwa 14 Sekunden', 'Schnitte: etwa 10']; Moment 1 von 1 bei 0:08,4; Moment 1 von 2 bei 0:06,6; Moment 1 von 1 bei 0:07,0, beendet den Film; [(8332, 8816, 0.5, 0, True), (6241, 7209, 1.0, 0, False), (6410, 7591, 1.0, 1, False)], 11 Stücke, Datei ['h264,1080,1350', '13.553433'] |
| Videocollage: vier Felder, Ansehen, Speichern, Felder einzeln | OK | ['video,1280,720', 'audio', '9.033333'], Farben [(148, 10, 24), (30, 132, 27), (149, 149, 149), (163, 140, 22)]; 49 Stücke in 4 Feldern, 0:19.; Schnitte je Feld [8, 10, 7, 12], neben dem Schlag höchstens 80 ms, Länge 19.4; einzeln 4 Videos |
| Videocollage: kleines Fenster im fertigen Film | FEHLER | 'NoneType' object is not subscriptable |
| Ränder: andere Aufnahmen neben einem Hochkant-Video | OK | {2: [(163, 140, 22), (160, 23, 23), (30, 132, 27)], 6: [(24, 119, 25), (24, 119, 25), (24, 119, 25)], 10: [(148, 10, 24), (168, 137, 19), (30, 132, 27)]} |
| Lied aus der Bandcamp-Sammlung, Originalton im Autoschnitt | OK | 3000 Hz aus dem Video ragt 5704-fach heraus |
| Medien: mehrere dazu, eine heraus, Rückgängig, neu schneiden | FEHLER | nur 0 Bild im Raster |
| Bearbeiten 1: rückwärts, Bumerang, Ausschnitt, Ersetzen, Würfeln, Sperren | FEHLER | fehlt: „Ersetzt“ – sichtbar: Alben, Neues Album, Favoriten, 0, Erstes Album anlegen, Bilder bleiben, wo sie s, Angefangene Filme, Weiter schneiden, wo du , 9, Ordner, Ordner Kamera, 41, Kamera, 41, Ordner Urlaub, 90, Urlaub, 90, Ordner Piks, 5, Piks, 5, Ordner WhatsApp, 3, WhatsApp, 3, Ordner Screenshots, 1, Screenshots, 1, Platz schaffen, Aufräumen, Fast gleiche und unschar, Privat und Papierkorb, Schließen, Film, 0:10, Rückgängig, Wiederholen, Speichern, Film-Vorschau, antippen , Stück 1, Video, Stück 2, Video, Stück hinz |
| Bearbeiten 2: Farben angleichen, Musik macht Platz, Wort für Wort, zweites Lied | FEHLER | fehlt: „Beide Lieder sind verbunden“ – sichtbar: Alben, Neues Album, Favoriten, 0, Erstes Album anlegen, Bilder bleiben, wo sie s, Angefangene Filme, Weiter schneiden, wo du , 10, Ordner, Ordner Kamera, 40, Kamera, 40, Ordner Urlaub, 90, Urlaub, 90, Ordner Piks, 6, Piks, 6, Ordner WhatsApp, 3, WhatsApp, 3, Ordner Screenshots, 1, Screenshots, 1, Platz schaffen, Aufräumen, Fast gleiche und unschar, Privat und Papierkorb, Schließen, Film, 0:16, Rückgängig, Wiederholen, Speichern, Film-Vorschau, antippen , Stück 1, Video, Stück 2, Video, Stück hin |
| Bearbeiten 3: gesperrtes Stück übersteht den Autoschnitt | OK | ['Stück 3 von 18: 2 Takte, 3,9 s, In die Zeitlupe hinein, gesperrt'] → ['    : Gesperrt in Stück 4: wahl1.mp4 ab 300, Schläge 8', '    : Autoschnitt 15 Stücke, Drop 23593.767365863732, Takt true'] |
| Mixer: ein Stück stumm, das andere doppelt so laut | OK | Stück 1 0.0000, Stück 2 5772.8105, aufgenommen 2891.8498 |

**willkommen**

![willkommen](01_willkommen.png)

**android_frage**

![android_frage](02_android_frage.png)

**A_galerie**

![A_galerie](03_A_galerie.png)

**wach**

![wach](04_wach.png)

**auto_blatt**

![auto_blatt](05_auto_blatt.png)

**auto_laenge**

![auto_laenge](06_auto_laenge.png)

**auto**

![auto](07_auto.png)

**auto_zwei**

![auto_zwei](08_auto_zwei.png)

**auto_effekte**

![auto_effekte](09_auto_effekte.png)

**vorlagen_leer**

![vorlagen_leer](10_vorlagen_leer.png)

**vorlage_name**

![vorlage_name](11_vorlage_name.png)

**vorlagen**

![vorlagen](12_vorlagen.png)

**vorlage**

![vorlage](13_vorlage.png)

**vorlage_an**

![vorlage_an](14_vorlage_an.png)

**mom_blatt**

![mom_blatt](15_mom_blatt.png)

**mom_leer**

![mom_leer](16_mom_leer.png)

**mom_vorschlag**

![mom_vorschlag](17_mom_vorschlag.png)

**mom_zeitlupe**

![mom_zeitlupe](18_mom_zeitlupe.png)

**mom_zwei**

![mom_zwei](19_mom_zwei.png)

**mom_video2**

![mom_video2](20_mom_video2.png)

**mom_blatt2**

![mom_blatt2](21_mom_blatt2.png)

**mom_regler**

![mom_regler](22_mom_regler.png)

**mom_fertig**

![mom_fertig](23_mom_fertig.png)

**mom_format**

![mom_format](24_mom_format.png)

**mom_speichern**

![mom_speichern](25_mom_speichern.png)

**feld_seite**

![feld_seite](26_feld_seite.png)

**feld_rand**

![feld_rand](27_feld_rand.png)

**feld_eins**

![feld_eins](28_feld_eins.png)

**feld_ansehen**

![feld_ansehen](29_feld_ansehen.png)

**feld_speichern**

![feld_speichern](30_feld_speichern.png)

**feld_musik**

![feld_musik](31_feld_musik.png)

**feld_fuellen**

![feld_fuellen](32_feld_fuellen.png)

**feld_gefuellt**

![feld_gefuellt](33_feld_gefuellt.png)

**feld_behalten**

![feld_behalten](34_feld_behalten.png)

**fenster_leer**

![fenster_leer](35_fenster_leer.png)

**fenster_da**

![fenster_da](36_fenster_da.png)

**fenster_geschoben**

![fenster_geschoben](37_fenster_geschoben.png)

**fehler_Videocollage_kleines_Fenster_i**

![fehler_Videocollage_kleines_Fenster_i](38_fehler_Videocollage_kleines_Fenster_i.png)

**rand_weich**

![rand_weich](39_rand_weich.png)

**rand_andere**

![rand_andere](40_rand_andere.png)

**bandcamp**

![bandcamp](41_bandcamp.png)

**handy_musik**

![handy_musik](42_handy_musik.png)

**bandcamp_suche**

![bandcamp_suche](43_bandcamp_suche.png)

**ton_blatt**

![ton_blatt](44_ton_blatt.png)

**ton_fertig**

![ton_fertig](45_ton_fertig.png)

**ton_musik**

![ton_musik](46_ton_musik.png)

**ton_mixer**

![ton_mixer](47_ton_mixer.png)

**ton_einzeln**

![ton_einzeln](48_ton_einzeln.png)

**ton_entwurf**

![ton_entwurf](49_ton_entwurf.png)

**ton_wieder**

![ton_wieder](50_ton_wieder.png)

**medien_zeile**

![medien_zeile](51_medien_zeile.png)

**medien_blatt**

![medien_blatt](52_medien_blatt.png)

**fehler_Medien_mehrere_dazu_eine_herau**

![fehler_Medien_mehrere_dazu_eine_herau](53_fehler_Medien_mehrere_dazu_eine_herau.png)

**neu_schnitt**

![neu_schnitt](54_neu_schnitt.png)

**neu_tempo**

![neu_tempo](55_neu_tempo.png)

**neu_rueck**

![neu_rueck](56_neu_rueck.png)

**neu_ausschnitt**

![neu_ausschnitt](57_neu_ausschnitt.png)

**neu_ersetzen**

![neu_ersetzen](58_neu_ersetzen.png)

**fehler_Bearbeiten_1_rückwärts_Bumeran**

![fehler_Bearbeiten_1_rückwärts_Bumeran](59_fehler_Bearbeiten_1_rückwärts_Bumeran.png)

**neu_text**

![neu_text](60_neu_text.png)

**neu_farben**

![neu_farben](61_neu_farben.png)

**neu_platz**

![neu_platz](62_neu_platz.png)

**neu_zweites**

![neu_zweites](63_neu_zweites.png)

**fehler_Bearbeiten_2_Farben_angleichen**

![fehler_Bearbeiten_2_Farben_angleichen](64_fehler_Bearbeiten_2_Farben_angleichen.png)

**neu_auto**

![neu_auto](65_neu_auto.png)

**neu_auto_gesperrt**

![neu_auto_gesperrt](66_neu_auto_gesperrt.png)

**mix_schnitt**

![mix_schnitt](67_mix_schnitt.png)

**mix_blatt**

![mix_blatt](68_mix_blatt.png)

**mix_stumm**

![mix_stumm](69_mix_stumm.png)

**mix_laut**

![mix_laut](70_mix_laut.png)
