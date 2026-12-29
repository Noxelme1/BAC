# BigAhhhChunks – Karte des Projekts und unseres Chats

Client-Mod für Minecraft: berechnet das Land aus dem Seed und zeigt es weit über die Sichtweite hinaus (LODs).
Sichtbarer Name **BigAhhhChunks**, Mod-Id, Ordner und Konfiguration heißen weiter `seedhorizon`.
Diese Datei ersetzt das Nachlesen im Chat: zuerst hier schauen, dann im Code-Graphen suchen, erst dann Dateien öffnen.

## Regeln, die gelten
- Antworten auf Deutsch, kurz. Die Weltgenerierung des Spiels wird nicht verändert.
- Sichtbare Abstriche bei der Optik nur nach Rückfrage. Bäume sollen den echten entsprechen.
- Testspiele nur auf Bildschirm 2, stumm, höchstens 30 fps (Messungen 60–120, kurz), 3 GB RAM, eins zur Zeit. Spiele des Nutzers nie beenden.
- Auch mit Shadern testen. Fertige Jars nur nach `D:\seedhorizon\<version>\`.
- Kein fremder Code. SeedCrackerX ist MIT (Nennung bleibt). JJThunder: alle Rechte vorbehalten, nur auf Verträglichkeit testen, nie beilegen.
- Der Mod darf den Seed dem Spieler nicht verraten. Seeds, Serveradressen und Kontodaten gehören in kein Log und nicht hierher.

## Versionen
| Minecraft | Lader | Stand | Besonderheit |
|---|---|---|---|
| 26.4.1 | Fabric | 0.9.0 | Vulkan |
| 26.3 | Fabric | 0.9.0 | OpenGL mit Iris, `-Pmc=26.3` |
| 26.2 | Fabric | noch nicht veröffentlicht | `-Pmc=26.2`, Abweichungen in `versions/26.2` |
| 1.21.11 | Fabric | 0.8.7 | aus der Hauptversion erzeugt (`port/port.py`, `rules.py`, `new.py`) |
| 1.21.1 | NeoForge | 0.8.7 | ebenso |

Nebenausgaben: DHShaders 0.8.8 (`-Pfarshaders`), Gubby 0.8.9 (`-Pgubby`, nur 26.3).

## Wo was steht (`seedhorizon/src/main/java/dev/seedhorizon`)
- `LodManager` – welche Kachel in welcher Zellgröße (step 1, 2, 4 … 64+) gebaut wird, Reihenfolge, Threads. `draft` = grober Platzhalter, `rushed` = auf schnellem Boden.
- `SeedTerrain` – Kachel aus dem Seed: `tile` → Höhe, Höhlen, Biome, Oberfläche, Bäume, Gebäude. `crowns` und `forestTint` = Bäume aus der Ferne.
- `Guide` – findet die billige Funktion, deren Nullstelle der Boden ist. `Caves` – Höhlen. `Skin`, `Surface` – oberster Block, Farben, geschätzte Bäume je Biom.
- `Flora` – echte Bäume und Pflanzen (`near` genau, `far`/`bare` schnell). `Canopy` – echte Bäume zu Kästen je Zelle von 8/16 Blöcken.
- `Mesher` – Flächen einer Kachel. `Looks` – Farben und Texturen. `LodRenderer` – Zeichnen. `Veil` – Verdecktes auslassen.
- `Buildings` – Strukturen. `Explored`, `Capture` – besuchte Chunks auf Servern. `TileCache` – Kacheln auf der Platte.
- `Alpina`, `Tellus`, `Distant` – Gelände-Mods. `IrisFar` – Shader für die Ferne. `src/cracker` – Seedsuche auf Servern.
- Tests: `src/gametest`. Gleicher Blick als LOD und echt: `SameTest` (`build/tw.sh`); Boden gegen das Spiel: `LandBench` (`build/land.sh`).

## Ergebnisse, die feststehen
- **Sicherheit:** Die Seedsuche schickte unechte Abbau-Pakete (Gefahr von Kick/Bann); im Quelltext aller Versionen behoben, in allen veröffentlichten Jars bis 0.9.0 noch enthalten. Seed im Log, übergroße Chunks und kaputte Zwischenspeicher sind behoben.
- **JJThunder:** läuft auf 26.2, 1.21.11, 1.21.1. Auf 26.3/26.4.1 kann Minecraft selbst das Paket nicht laden. Kacheln in der Ferne: 260–400 ms → 17–68 ms.
- **Leistung:** Shader auf 26.3 82–87 → 91–94 fps, auf 26.4.1 20 % weniger Grafikzeit.
- **Bäume:** Ort, Größe und Art stimmen bis Zellgröße 16 mit den echten überein. Ab Zellgröße 32 und in noch unfertigen Kacheln gibt es pro Biom nur eine geschätzte Art (Wald = nur Eiche) → deshalb sind Arten aus der Ferne nicht zu unterscheiden.

## Offen
1. Baumarten aus der Ferne unterscheidbar: geschätzte Bäume aus echten Stichproben des Bioms statt einer festen Art.
2. JJThunder mit besten Einstellungen (`pixels` 1, `sharp` 128) zeigen.
3. Bessere Qualität ohne fps-Verlust, vorher/nachher gemessen.
4. Alle Versionen testen, auch mit Shadern; Änderungen in die Ports übernehmen.
5. Neue Jars 0.9.1 für alle Versionen, dazu DHShaders und Gubby.
