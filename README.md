# BigAhhhChunks – map of the project and of our chat

Client mod for Minecraft: works out the land from the seed and shows it far beyond the render distance (LODs).
The visible name is **BigAhhhChunks**; mod id, folders and config are still called `seedhorizon`.
This file replaces reading the chat again: look here first, then search the code graph, and only then open files.

## Rules that apply
- Answer the user in German, briefly. The world generation of the game is never changed.
- Visible compromises only after asking. Trees should match the real ones.
- Test games only on monitor 2, muted, at most 30 fps (measurements 60–120, short), 3 GB RAM, one at a time. Never close the user's games.
- Test with shaders too. Finished jars only go to `D:\seedhorizon\<version>\`.
- No code of others. SeedCrackerX is MIT (credit stays). JJThunder: all rights reserved, only tested for compatibility, never bundled.
- The mod must not tell the player the seed. Seeds, server addresses and account data belong in no log and not in here.
- Everything in this repository is in English.

## Versions
| Minecraft | Loader | State | Notes |
|---|---|---|---|
| 26.4.1 | Fabric | 0.9.0 | Vulkan |
| 26.3 | Fabric | 0.9.0 | OpenGL with Iris, `-Pmc=26.3` |
| 26.2 | Fabric | not released yet | `-Pmc=26.2`, differences in `versions/26.2` |
| 1.21.11 | Fabric | 0.8.7 | generated from the main version (`port/port.py`, `rules.py`, `new.py`) |
| 1.21.1 | NeoForge | 0.8.7 | likewise |

Side editions: DHShaders 0.8.8 (`-Pfarshaders`), Gubby 0.8.9 (`-Pgubby`, 26.3 only).

## Where things are (`seedhorizon/src/main/java/dev/seedhorizon`)
- `LodManager` – which tile is built at which cell size (step 1, 2, 4 … 64+), order, threads. `draft` = rough placeholder, `rushed` = on quick ground.
- `SeedTerrain` – a tile from the seed: `tile` → height, caves, biomes, surface, trees, buildings. `crowns` and `forestTint` = trees from afar.
- `Grove` – the trees of a biome, learned from real ones in a few places. Used where nobody has worked out the trees themselves.
- `Guide` – finds the cheap function whose zero is the ground. `Caves` – caves. `Skin`, `Surface` – top block, colours.
- `Flora` – real trees and plants (`near` exact, `far`/`bare` quick). `Canopy` – real trees as boxes per cell of 8/16 blocks.
- `Mesher` – faces of a tile. `Looks` – colours and textures. `LodRenderer` – drawing. `Veil` – leaves out what is hidden.
- `Buildings` – structures. `Explored`, `Capture` – visited chunks on servers. `TileCache` – tiles on disk.
- `Alpina`, `Tellus`, `Distant` – terrain mods. `IrisFar` – shaders for the distance. `src/cracker` – finding the seed on servers.
- Tests: `src/gametest`. The same view as LOD and as real chunks: `SameTest` (`build/tw.sh`); ground against the game: `LandBench` (`build/land.sh`).

## Settled results
- **Security:** the seed search sent fake digging packets (risk of a kick or ban); fixed in the source of all versions, still in every released jar up to 0.9.0. Seed in the log, oversized chunks and broken cache files are fixed.
- **JJThunder:** works on 26.2, 1.21.11 and 1.21.1. On 26.3/26.4.1 Minecraft itself cannot load the pack. Far tiles: 260–400 ms → 17–68 ms.
- **Performance:** shaders on 26.3 82–87 → 91–94 fps, on 26.4.1 20 % less graphics time.
- **Trees:** place, size and kind match the real ones up to cell size 16. Beyond that and in unfinished tiles there was one guessed kind per biome (forest = only oak), so kinds could not be told apart. `Grove` replaces that guess.

## Open
1. Test `Grove`: tree kinds from afar, load time, fps.
2. Show JJThunder with the best settings (`pixels` 1, `sharp` 128).
3. Better quality without losing fps, measured before and after.
4. Test all versions, also with shaders; carry the changes over to the ports.
5. New jars 0.9.1 for all versions, plus DHShaders and Gubby.
