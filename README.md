# BigAhhhChunks – map of the project and of our chat

Client mod for Minecraft: works out the land from the seed and shows it far beyond the render distance (LODs).
The visible name is **BigAhhhChunks**; mod id, folders and config are still called `seedhorizon`.
This file replaces reading the chat again: look here first, then search the code graph, and only then open files.

## Versions
| Minecraft | Loader | State | Notes |
|---|---|---|---|
| 26.4.1 | Fabric | 0.11.2 | Vulkan |
| 26.3 | Fabric | 0.11.2 | OpenGL by default, `-Pmc=26.3` |
| 26.2 | Fabric | 0.11.2 | OpenGL by default, `-Pmc=26.2`, differences in `versions/26.2`; needs Sodium 0.9.3 together with Iris 1.11.4 |
| 1.21.11 | Fabric | 0.11.2 | generated from the main version (`port/port.py`, `rules.py`, `new.py`) |
| 1.21.1 | NeoForge | 0.11.2 | likewise |

Side editions: DHShaders (`-Pfarshaders`, 26.3 and 26.4.1), Gubby (`-Pgubby`, 26.3 only). Server plugin: `seedhorizon-server`. 1.21.11 and 1.21.1 have no anti-aliasing of ours, so no soft shadows over time either, and no land made by Tellus.

## Where things are (`seedhorizon/src/main/java/dev/seedhorizon`)
- `LodManager` – which tile is built at which cell size (step 1, 2, 4 … 64+), order, threads. `draft` = rough placeholder, `rushed` = on quick ground.
- `SeedTerrain` – a tile from the seed: `tile` → height, caves, biomes, surface, trees, buildings. `crowns` and `forestTint` = trees from afar.
- `Grove` – the trees of a biome, learned from real ones in a few places. Used where nobody has worked out the trees themselves.
- `Guide` – finds the cheap function whose zero is the ground. `Caves` – caves. `Skin`, `Surface` – top block, colours.
- `Flora` – real trees and plants (`near` exact, `far`/`bare` quick). `Canopy` – real trees as boxes per cell of 8/16 blocks.
- `Mesher` – faces of a tile. `Looks` – colours and textures. `LodRenderer` – drawing. `Veil` – leaves out what is hidden. `Joiner` – makes big faces of small ones. `Foliage` – leaves inside of real trees.
- `Buildings` – structures. `Explored`, `Capture` – visited chunks on servers. `TileCache` – tiles on disk.
- `Islands` – noise of the End islands. `Journal` – problem report. `Pace` – adapts to the speed of the machine.
- `Import` with `Rocks` (Voxy) and `Sqlite`, `Unpack` (Distant Horizons) – takes over what these mods have saved. `Replays` – Flashback. `Moulds` – chests and the like, `Beams` – beacon beams.
- `GivenSeed` – the seed from our server plugin (`../seedhorizon-server`).
- `Alpina`, `BigGlobe` (with `Quiet`), `Tellus`, `Distant` – terrain mods. In the older versions `df/Eroded` (FreeTerraForged) and `df/Diffused` (Terrain Diffusion). `IrisFar` – shaders for the distance. `src/cracker` – finding the seed on servers.
- Releases: `build/releases.sh` puts finished versions on GitHub. Tests: `src/gametest`. The same view as LOD and as real chunks: `SameTest` (`build/tw.sh`); ground against the game: `LandBench` (`build/land.sh`).

## Settled results
- **Security:** the seed search sent fake digging packets (risk of a kick or ban); fixed in 0.9.1 for all versions, still in every released jar up to 0.9.0. Seed in the log, oversized chunks and broken cache files are fixed.
- **Saved terrain:** tiles with sorts of plants but no plant were read wrongly and made again at every start (197 in one test run, now 0). `SafetyTest` checks writing against reading.
- **Speed 0.9.1 against 0.9.0 (26.4.1):** same fps, loading time and memory, graphics time the same or slightly lower (one run each, cap 90).
- **End (0.9.2):** with BetterEnd nothing was to be seen in the distance for about 50 s, now it is there after 0.2 s and sharp after 5-8 s instead of 56-59 s (26.3, one run each). Two causes: far ground looked for buildings although none are shown there (`SeedTerrain.heights`), and the noise of the islands was worked out 625 times per question (`Islands` remembers it, bit for bit the same).
- **Dark patches in the End** were the floors that close caves from below (`Mesher.bottom`); worlds without caves (`TileData.solid`) get none.
- **Own player ahead of the chunks (0.9.3):** the game draws nobody whose chunk section is not built, so in third person the player vanished above distant land. `EntityVisibleMixin` always lets through the player and what they ride. Test: `loading-self`, on 1.21.x `-Pprobe.self=true`.
- **Fewer faces (0.10.0):** `Joiner` may run one rectangle through cells that lie in solid ground, as nobody sees them: 9-12 % fewer faces, about 8 % less memory on the card, same picture (26.4.1, compared within one run). `Mesher.buried` says what counts as solid. Only for our own shader, not with packs.
- **Leaves (0.10.0):** `Foliage` leaves out faces between two leaf blocks of real chunks. `HIDDEN` (default) only where the leaf in front is closed in on all sides: 20 % of all near faces in a forest, no visible difference. `ALL` as in the video by xsoras: 48 %, but flat crowns look thinner. 26.3 with Sodium, Iris and a pack, near chunks only: 97 / 103 / 110 fps for off / hidden / all. Hooks: game, Fabric API (Indigo) and Sodium, one mixin each. Tests: part `foliage` of `PxTest` (stand low, real chunks have to be in reach), on 1.21.x `-Pprobe.foliage=true`.
- **Vulkan on Windows (0.10.0):** the normal output waits in `vkQueuePresentKHR` (render thread 6-10 ms). The game's own option "Prefer DXGI Present" avoids that (2.1-4.8 ms, about as fast as OpenGL); `directPresent` turns it on. Only 26.4.x has it. On 26.3 OpenGL held 118-120 fps where Vulkan came to 109-115 (cap 120, two runs each; one OpenGL run was disturbed at one spot), so since 0.10.1 both 26.3 and 26.2 leave the choice to the game, which takes OpenGL. Settings from before are changed once (`Config.changes`), a later choice of Vulkan stays.
- **Faster new chunks (0.10.2, only 1.21.1 and 1.21.11):** after Known Ground by Naka (Forge 1.20.1, MIT). `gen/SideBySide` gives several chunks their surface and caves at a time, `gen/SurfacePlan` sorts the surface rules by biome, `gen/SurfaceBiomes` remembers biomes within a chunk. Ground up to the caves, chunks a second (`build/chunks.sh`, cap of memory 2.6 GB, Ryzen 5 5600): 1.21.11 84-103 -> 145-201, with Terralith 30-48 -> 47-126, with BiomesOPlenty 49-51 -> 143-155; 1.21.1 67-78 -> 93-135, with Terralith 36-46 -> 79-130. The ground is the same block for block, also in the Nether and the End and with Terralith, Tectonic (1.21.11), BiomesOPlenty and Oh The Biomes. Oh The Biomes keeps one chunk after the other, there the sorted rules alone give 38-45 -> 63-70. C2ME itself changes the overworld a little; with it our part changes nothing. Whole chunks cannot be compared that way: trees and such come out a little different at every start even without it. Mods with an unknown part in these steps, and C2ME, leave it to the game (one line per world in the log says so). The first chunk goes alone, as some things are prepared only once. 26.3 and later do this themselves; 26.2 was not looked at.
- **Smoothing over time (0.10.4, 26.x, off by default, "Over time (TAA)" under anti-aliasing):** `Temporal` moves the projection of each picture by part of a pixel (`GameRendererMixin`, before the game and Sodium read it, so near blocks and distant land move alike) and mixes it with the earlier ones, which are shifted by depth (`core/temporal.fsh`). Before the hand is drawn; off with shader packs.
  - Seen from 900 blocks up, 2560x1440, detail 1: change between two pictures while turning slowly 19.1 -> 6.5, contrast between neighbouring pixels 24 -> 12.5 standing still. Nearby fewer pictures are mixed than far away, so that animals and water leave no trail; near leaves get a little softer while moving.
  - Costs about 0.1 ms of graphics time (26.4.1, Vulkan, from 20 repeats in one picture). With OpenGL the stamps showed 0.35 to 1.5 ms while the card was idling at 30 fps; not measured under full load.
  - Test: `TemporalTest` (`lodtest.only=temporal`, `lodtest.third` for the player in the picture), checked on 26.4.1, 26.3 with Sodium and Iris, 26.2.
- **End (0.10.3):**
  - *Broken blocks stayed visible, zoom emptied the picture, refining stopped:* a chunk without ground was waited for forever; the noise of the islands was asked too slowly (`Islands`); while zooming the next detail replaced the old one before it was there (`LodManager.edge`, `strip`). A chunk now also counts as "alone" when its neighbours are loaded but hidden (`LodRenderer.loose`).
  - *Holes in the sides of islands:* tiles knew only the top of each column. `TileData.under` and `deeper` hold the lower side and further layers (`SeedTerrain.below`, up to step 16), `Mesher.islands` draws walls and undersides, `Capture` records them in visited chunks (region files version 7), also on servers without a seed. Same shape and soft shadows as the real blocks. Costs about 0.4 ms of graphics time per picture there (2560x1440, detail 8: 0.51 -> 0.89 ms; detail 1: 1.01 -> 1.72 ms; with Complementary at detail 1: 15.5 -> 17.2 ms) as there is more to be seen; other dimensions stay the same.
  - *Chorus* has its real shape: stems, arms, knobs by the game's own chance, flowers (`Mesher.chorus`). Test: `ChorusTest`, with `lodtest.spots` any place as distant land and as real blocks.
  - On the main island zooming far shows only darkness beyond about 96 blocks: that is the game's own fog of the dragon fight.
- **Double water at the border (0.10.3):** for its distance check Sodium makes every section one block bigger on all sides. `LodRenderer.beside` and `deep` now use the same limit; before, chunks exactly there had both waters.
- **Leaves with MoreCulling (0.10.3):** hidden sides of leaves are left out there, too, and never the wrong ones.
- **Problem report (0.10.3):** `/bigahhhchunks log [note]` or the button on the performance page writes `logs/bigahhhchunks-*.txt` (`Journal`): settings, what is loaded and why something waits, a map of the chunks around, recent stutters. No seed, no server address.
- **Caves in the distance (0.11.0)** are off by default, once also for settings from before; the switch is in the options. Trial chambers and tunnels underground need them, too.
- **Rings of the End from high up (0.11.1):** up to 26.2 (and in 1.21.x) the game's own sum for the distance overflows, which leaves rings of islands and void from 370,000 blocks on. Sampled at one point per cell they made up a grid of circles that are not there. Cells of 512 blocks and more now get the share of islands in them, shown as brightness (`SeedTerrain.shares`, `Islands.ring`). From 26.3 on the game has no rings; there the same removes false stripes. Land of other mods is still sampled, at a scattered place in each cell (`Islands.cells`). Real chunks are untouched: `EndSameTest` (`lodtest.only=endsame`, once with `lodtest.plain`) gives the same fingerprints on 26.2, 26.3 and 26.4.1. The formula without the game: `build/rings.py`.
- **Portals (0.11.2):** a vertex buffer left over in a render pass crashes OpenGL in 26.2 as soon as land without one is drawn, so `LodRenderer.draw` empties the slot. `lod.vsh` takes a translation in the view matrix for an anchor of the zoom, so `prepare` sets it to exactly 0. Test: `lodtest.only=portal`, with and without a shader pack (`-Pshaders`), on every version; look at `lod-portal-back`.
- **Memory on the card, "Auto":** goes by what the driver says is free (`LodManager.free`): less detail when it runs short. The setting shows that number since 0.11.1; with Vulkan only inside a world.
- **Skip invisible detail (0.11.0, `Config.thrifty`, on by default):** tiles get no finer than what the eye can tell apart (`LodManager.eye`, 1.5 px), and refining ends at 2 px instead of 1. Zooming raises the limit at once, so a zoomed picture is the same as without it. Measured on 26.4.1 at 2560x1440: normal view 4-8 % fewer faces and about 10 % less memory on the card; after refining 1.5 GB instead of 4.6 GB on the card, half as many faces, 0.1-2 % of the pixels changed. Zoomed 5x: no pixel changed. With shader packs only the refining part helps. Test: `EyeTest` (`lodtest.only=eye`, `lodtest.wasteful` for the old behaviour); empty the tile cache of the test world before comparing times.
- **Curvature inwards (0.11.0):** a radius below 0 is the inside of a hollow ball. The formula is in `core/lod.vsh` (main and ports' base) **and** in the ports' own `pack.vsh`; if one of them misses it, the distant land vanishes there without an error. `Veil` is off while the land bends inwards.
- **Things and beams in distant land (0.11.0):** chests, beds, banners, shulker boxes, pots (`Moulds`) and beams of beacons (`Beams`). A beacon without a beam is forgotten only when seen so twice, as the game needs 4 s to work a beam out.
- **Beyond the world border (0.11.0):** the distance slider goes on past it.
- **Soft shadows over time (0.11.0, 26.x):** own step of the anti-aliasing setting, `core/temporal_shade.fsh`, 0.065 ms.
- Test games do not catch the mouse any more (`mixin/MouseMixin` of the tests). In the ports `-Pprobe.run="command;command"`, `-Pprobe.bend=-1000`, `-Pprobe.fov=30` and (1.21.1, 1.21.11) `-Pprobe.import=folder` set up what is to be seen. Stay at a place for at least 10 s after changing blocks: a chunk recorded while its light was still being worked out keeps it until the next visit.
- **Taking over Distant Horizons and Voxy (0.11.0):** ground the same as in chunks we recorded ourselves in 97.9 % (Distant Horizons) and 99.9 % (Voxy) of all columns. On 1.21.11 and 1.21.1 both kinds load as well (looked at, not compared column by column). Beams of beacons are not taken over.
- **Flashback (0.11.0):** replays show the distant land (`Replays`), checked on 26.4.1 only.
- **Server plugin (0.11.0):** hands only the seed to players who have this mod; the player is not shown it. Never run on a real server.
- **Things hanging in the air** in visited chunks were filled down to the ground when they were made of dripstone or terracotta: `Capture.grounded` counts only natural blocks as ground, and those two not at all.
- **Crash 0xC0000005 while loading resources** with the big test pack on 26.3 also happens without this mod (several runs with `-Pbare`).
- **Lithium** replaces `ServerChunkCache.getChunk`; a mixin into it needs a higher priority and `HEAD`, or the game crashes at the start. Each release has to start with the usual speed mods (Lithium, C2ME, FerriteCore, ScalableLux, ImmediatelyFast).
- **JJThunder:** works on 26.2, 1.21.11 and 1.21.1. On 26.3/26.4.1 Minecraft itself cannot load the pack. Far tiles: 260–400 ms → 17–68 ms.
- **Performance:** shaders on 26.3 82–87 → 91–94 fps, on 26.4.1 20 % less graphics time.
- **Trees:** place, size and kind match the real ones up to cell size 16. Beyond that and in unfinished tiles there was one guessed kind per biome (forest = only oak), so kinds could not be told apart. `Grove` replaces that guess: mean colours now match in eight biomes and birches show among oaks. Learning blocked all threads at the start (tree time 10.6 s → 44.7 s), so it only happens when idle: tiles are marked `guessed` and made again (`LodManager.polish`), start time as before (10.6 s).

## Generation mods
Land of their own:
- **Big Globe (26.3):** plants of a chunk are drawn in the mod's own order with its own random numbers, delayed trees grow afterwards in the order of the game's block entities. Entrances of caves are left out.
- **FreeTerraForged (1.21.1):** leaves holes in the functions of the land that only the game's own noise fills (`df/RandomState`). Close by the land is taken from its eroded squares (`df/Eroded`), further away from single points: ground off 0.00 blocks at step 1, 2.3 at step 8. Its land has to be switched on by a preset; without one it is the game's.
- **Terrain Diffusion (1.21.1, 1.21.11):** a neural network draws squares of 256 blocks, 0.7-3 s each on an RX 6700 XT. Up to step 4 these are used, beyond that the network's own coarse map (`df/Diffused`): off by 2.5-4 blocks on average, 2-30 ms a tile. Villages are not shown there from afar. Tested with land worked out beforehand by the real network, as both do not fit into the memory allowed for tests.
- **Tellus (26.x):** houses, streets, trees, the Eiffel Tower and the Golden Gate Bridge are set by the mod's own steps into our stand-in chunks (`Tellus.plant`). Its beaches look at the water in 289 columns around each one; with the mod's own table for that (`buildLodShorelineCache`) near Paris is there after 8-11 s once the maps are on disk, before it was not after 257 s. The first visit takes as long as the maps need to download (115 s in one run). Works on scale 1; far away (step 8 and up) there are no houses.
- **Carvers that spare the soil** (Lithosphere, 1.21.x): theirs may not dig through grass and dirt, ours did, so trees were missing (`SeedTerrain.spares`).
- **Biomes on a grid of 4** (Lithosphere, all up to 26.2): real chunks ask the climate through caches of 4x4 blocks, the direct way does not. `RandomState.sampler()` does it like the chunks.
- If a generator cannot be worked out at all, only explored land is shown (`SeedHorizon.own`).

How plants of mods get into the preview (`Flora`):
- Every feature that is not plainly small is tried (`trials`). Once it has set something solid above the ground it counts as a tree, after 48 tries with nothing but grass it no longer runs.
- Features get a stand-in world (`Stage`) and stand-in chunks (`Slate`). `ServerChunkCacheMixin` keeps them from loading real ones.
- Features that count floors or scan up and down (`probing`) see the real caves (`SeedTerrain.hollow`). Otherwise their random numbers run differently from the game's.
- Steps deep down (`marks`) run as well: WWOO writes blocks there that decide what grows above. For them the biomes of caves count, too.
- Patches of sand, moss, podzol and ponds are kept as `Voxels.soil` and laid into the ground (`SeedTerrain.soil`).
- Libraries that swap biomes by place (Biolith: Terrestria, Traverse, Promenade, Nature's Spirit) turn off the quick way to biomes (`sameBiomes`).
- In the End near land is searched in boxes 4 high like in the game (`nearSy`), else the ground is off by up to 2 blocks.

Tests, one mod at a time against the game itself: `build/getmods.py` (official downloads into `build/worldgen/<version>`, never part of the repository or a release), `build/gw.sh <version>` once, then `build/gm.sh <version> "slug slug"`. Older versions: `build/gp.sh`. While such a test runs, build no other 26.x version: Gradle deletes the classes of the version built before. Trace of a chunk: `-Dlodtest.trace=overworld:cx,cz`.

Share of tree blocks (trunks and leaves) that are the very same as in the game, at spots spread over the world. `-` = not tested there.

| Mod | 26.4.1 | 26.3 | 26.2 | 1.21.11 | 1.21.1 |
|---|---|---|---|---|---|
| none | 99.7 | 99.2-99.7 | 99.7 | 92-100 | 97-100 |
| Terralith | 89 | 98.7 | 98.0 | 82-100 | 84-100 |
| Tectonic | - | 100 | 100 | 100 | - |
| Biomes O' Plenty | 100 | 100 | 100 | 93-100 | 99-100 |
| Oh The Biomes We've Gone | - | - | - | 94-100 | 88-100, one grove 10 |
| Nature's Spirit | - | - | - | - | 100 |
| Regions Unexplored | - | - | - | - | 96-100 |
| Traverse | - | - | 100 | 95-100 | - |
| Terrestria | - | 100 | 100 | - | - |
| Promenade | - | 99.7 | - | - | - |
| Wilder Wild | - | 97.1 | 91.2 | 78-100 | - |
| Clifftree | 96.3 | 97.4 | 88.8 | - | - |
| Geophilic | - | 99.4 | - | - | - |
| Lithosphere | - | 96.8 | 94 | 98-100 | 99-100 |
| Big Globe | - | 94 | - | - | - |
| FreeTerraForged | - | - | - | - | 97-100 |
| Terrain Diffusion | - | - | - | 100 | 99-100 |
| Continents, Terrain Slabs | - | 100 | - | - | - |
| Nullscape | - | 99.7 | - | - | - |
| Ecologics | - | 99.9 | - | - | - |
| Natural Temperature | - | 96.5 | - | - | - |
| Improved More Biomes | - | 98.5 | - | - | - |
| Let's Do Blooming Nature | - | - | - | - | 75-99 |
| William Wythers' Overhauled Overworld | - | 78.5 | - | - | - |
| BetterEnd (End) | 57 | 65-94 | - | - | - |
| Larion | - | - | - | - | 45-77 |

On 26.3 also 95-99 %: Endercon, Stellarity Lite, Higher Heights, Moderner Beta (default world), Nyctophobia, Spooky Trees, Tellus (normal world), Towns and Towers. Nether mods load fine; distant land is not shown there.

Known limits:
- Big Globe: 26.3 needs a newer Fabric API than the one our tests use. On 1.21.11 (5.3.2) the ground is right in most places, but there are no trees. On 26.2 (6.5.2) no world opened in the test ("Missing registry"); not checked without our mod.
- Larion shifts lookups across chunk borders, where the game rounds differently per chunk: ground up to a block off, and trees with it.
- WWOO rebuilds its rock afterwards; about 900 ms a chunk.
- BetterEnd: refining far tiles with real trees and buildings takes seconds each, in the background. On 26.2 near tiles take 2-3 s each as well.
- JJThunder To The Max works on 26.2 and older only. Towns and Towers crashes by itself on 26.4.1.
- Biomes O' Plenty's Endscraper and StringyCobweb cannot be previewed on 26.4.1.

Ground rules of mods may ask the chunk for its slope (Nature's Spirit, Lithostitched). Up to 26.2 they get a stand-in (`Skin.Slope`), from 26.3 on the game hands over the slope itself.

## Open
1. Oh The Biomes We've Gone on 1.21.1: one grove (palisade_grove) is mostly wrong.
2. Larion: rounding per chunk of shifted lookups.
3. Big Globe: trees on 1.21.11, any world on 26.2.
4. 26.2: distant land takes about twice as long as on 26.3, no land behind portals with a shader pack.

## License
Copyright (C) 2026 Noxelme1. BigAhhhChunks is under the GNU Lesser General Public License, version 3 only (`COPYING.LESSER`, which builds on `COPYING`). This holds for all versions.

Parts by others keep their own licenses:
- The seed search on servers is an adapted SeedCrackerX by KaptainWutax and 19MisterX98, MIT (`LICENSE_seedcrackerX`): `src/cracker`, `src/port26_*`.
- Faster new chunks on 1.21.1 and 1.21.11 (`gen/`) follow Known Ground by Naka, MIT (`LICENSE_knownground`).
- The rabbit in the Gubby edition is "gubby" by amogusstrikesback2 on Sketchfab, CC BY 4.0, converted.
