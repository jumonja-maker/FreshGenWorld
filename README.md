**[⬇ Download the latest version / Скачать последнюю версию](https://github.com/jumonja-maker/FreshGenWorld/releases/latest)**

# FreshGenerator

FreshGenerator reshapes terrain, climate and drainage in Minecraft Java 26.4. It adds living forests, an interactive per-world generator editor, wind-driven falling leaves and physical rain, wetlands and regional village centres connected by roads.

**[English](#english) · [Русский](#русский)**

---

## English

### Install 1.0.0

1. Use Minecraft Java **26.4**, Java **25+**, Fabric Loader **0.20.1+** and Fabric API **0.169.0+** for 26.4 (built and tested with `0.169.3+26.4`).
2. Back up your world and stop both client and server. Remove any older FreshGenerator JAR from `mods` and place [FreshGenerator-Fabric-26.4-1.0.0.jar](https://github.com/jumonja-maker/FreshGenWorld/releases/download/v1.0.0/FreshGenerator-Fabric-26.4-1.0.0.jar) on both client and server. Keep only one copy.
3. Start a new **FreshGenWorld** world for the full release, or click **Customize** on the World tab before creating the world to tune relief, climate, trees, villages, biomes, ores and mod compatibility. Existing chunks in worlds created with `0.9.9.5 BETA` are preserved; with the **Default** preset, terrain height matches `0.9.9.5 BETA` except for minor 1-block riverbank edge adjustments (`0.49%` of surface columns changed across a `256×256` seed-42 window, `max_depth = 1`, `0` raised/lowered ground blocks), while newly generated chunks receive the updated soils, coastal flora, nocturnal azaleas and cave dressing.

- File: `FreshGenerator-Fabric-26.4-1.0.0.jar` (`3,042,777` bytes)
- SHA-256: `d4b377428f2ee476830e13ab90c583c87bf188d4d203b6aace9237964af54e7c`

**Compatibility and existing worlds.** FreshGenerator replaces the `minecraft:normal` world preset (displayed as **FreshGenWorld**). By default it disables native cave carvers and uses its own marine, village (`freshgenerator:villages`) and pillager outpost (`freshgenerator:pillager_outposts`) structure sets. In `1.0.0`, the **Compatibility** tab in the world editor detects installed worldgen, biome, tree, structure, season and performance mods and lets each world yield Overworld relief (`Yield Relief to Mod`), delegate structure sets (`Yield Structure Sets`), toggle `Geological Ores`, disable `Climate Snow Line` for season mods, run living trees/wind/rain on external terrain (`Living Trees on Mod Relief`), or allow **TerraBlender** biome mods (*Biomes O' Plenty*, *Regions Unexplored*, *Nature's Spirit*) to inject biomes onto `freshgenerator:highlands_v2`. **Distant Horizons 3.4.0 / 3.4.1** (`RoughSurface`, `BIOMES`, `SURFACE`, `FEATURES`) and **C2ME** remain supported. Because FreshGenerator registers persistent living-tree blocks and per-chunk tree state, removing the mod or downgrading below `0.9.9.5` can lose those blocks. Per-world editor settings are stored inside each save in `<world>/freshgenerator_world.json` and do not affect other worlds.

### Changes since 0.9.9.5 BETA

Baseline artifact: `v0.9.9.5-beta` · `FreshGenerator-Fabric-26.4-0.9.9.5-beta.jar` (`2,656,293` bytes, SHA-256 `6537d0b1600b5e63a734bf65ccea0fa9e0d8ac75a803de632b35d93c4d0057b2`).

**Interactive World Editor (`FreshGenWorld`)**

- Renamed the `minecraft:normal` world type label to **FreshGenWorld** and enabled the **Customize** button on the Create World screen, opening a 7-tab editor (`Default`, `Relief & Water`, `Climate XYZ`, `Trees`, `Villages`, `Biomes & Ores`, `Compatibility`) with a one-click **Default** preset and live profile summary.
- **Relief & Water:** toggle `Mountain System` and `Rivers & Lakes`, scale `Mountain Height` (`0%–250%`), `Foothills` (`25%–200%`) and `Relief Contrast`, enable `Soft Peak Ceiling below Y = 319` so extreme peaks compress smoothly instead of clipping flat, and shift `Surface Flooding` to raise continents or flood archipelagos while keeping `sea_level = 63` intact for caves, coasts and structures.
- **Climate XYZ:** tune `Global Temperature`, `Global Moisture`, `Climate Zone Scale`, independent `Climate Stretch X` / `Z`, `Altitude Cooling (Y)` and `Snow Line Y Offset`. Custom relief and climate parameters compile once per world through a runtime density-graph rewriter (`FreshDensityRewriter`) without duplicating datapack files.
- **Trees:** toggle `Living Trees`, scale `Avg. Tree Height` (`50%–160%`), toggle `Live Sapling Growth` and `Forest Self-Seeding`, and set individual population density sliders (`0%–200%`) for all 12 species (oak, dark oak, birch, poplar, spruce, pine, jungle, acacia, cherry, mangrove, pale oak, lunar azalea).
- **Villages:** choose `Village Growth` mode (`Vanilla`, `Compact`, `Default`, `Large Towns`), adjust `Village Frequency` (`0%–200%`), and toggle `Village Roads` and `Walls & Village Details`.
- **Biomes & Ores:** toggle `Geological Ores` (restores vanilla/modded ore placement when disabled), `Climate Snow Line`, `FG Land Biomes` and `FG Cave Biomes`, plus a searchable per-biome or global (`*`) decoration filter covering 6 categories (`Talus & Rock Debris`, `Shrubs & Understory`, `Grass & Wildflowers`, `Fungi, Moss & Litter`, `Water & Shore Decor`, `Cave Dressing`).
- **Compatibility & TerraBlender:** added automatic mod detection (`ModCompatDetector`), one-click `Auto-Configure for Installed Mods`, foreign-terrain support for living trees/wind/leaves/rain, and a **TerraBlender** region bridge (`data/terrablender/tags/dimension_type/overworld_regions.json` + `TerraBlenderCompatMixin`).

**Wind, Aerodynamic Falling Leaves & Physical Rain (Client)**

- Added a continuous world-space wind model (`WindField`) shared between falling foliage and precipitation rather than local camera-only drift.
- Added aerodynamic 3D falling leaves, conifer needles and blossom petals (`LeafFallEngine`, `LeafAerodynamics`, `ObstacleDeflection`, `ChunkCanopyIndex`) with species-matched shapes, updrafts, block/trunk deflection and full-horizon canopy indexing so leaf fall is visible across distant trees.
- Added wind-tilted physical rain (`PhysicalRainEngine`, `PhysicalRainRenderer`, `RainSpectrum`, `RainTrace`) with multi-spectrum droplet sizes, storm mist/drizzle transitions, shelter raycasting and synchronized splashes.
- Added **FreshGen Particles...** directly to Minecraft's **Options** screen (`FreshParticlesScreen`) with toggles and sliders for leaf amount and render distance, rain density, render distance and splashes, and azalea fireflies.

**Living Trees, Nocturnal Azalea & Pale Oak**

- Removed decorative ground azalea bushes/saplings from FreshGenerator's surface and underground biome decoration passes so forest floors and caves stay clear.
- Added a nocturnal cycle for living **Lunar Azalea** trees (`AzaleaNocturnalCycle`, `AzaleaCrownLightMixin`, `AzaleaFireflyEngine`): saplings grow and self-seed sparsely at night on the surface (capped to keep trees rare and prevent underground spread), while mature azalea crowns emit a soft glow and host subtle, size-scaled fireflies until dawn.
- Added dynamic branch axis and thickness checks for Pale Oak **Creaking Hearts** and resin spread (`PaleHeartSupportMixin`, `PaleResinSupportMixin`).
- Added deterministic conversion of baked-in vanilla trees inside Minecraft 26.4 `minecraft:abandoned_camp/*` templates into rooted living trees without altering camp poles or campfires (`StructureTrees`), plus cherry architecture/ecology refinements.

**Soils, Coastal Lowlands, Surface Patches & Lava Tubes**

- Added slope- and moisture-aware soil catenas (`BiomeSoil`, `AridHighlandsSoil`, `CloudForestSoil`, `SemiDesertSoil`) and habitat ground cover (`HabitatDecor`, `MountainRelief`, `CloudMoisture`) across FreshGenerator's transitional land biomes, and resolved micro-biome surface islands before river carving (`SurfacePatches`).
- Fixed the off-by-one coastal elevation check (`g < 63`) in `BiomeMicroDecor` so dry coastal flats at `Y = 62` (such as `dry_woodland` and `monsoon_forest`) receive full ground flora and understory instead of staying bare, and broke up circular vanilla clay/sand/gravel disk rings on shallow coastal flats (`WaterDisks`).
- Improved volcanic underground dressing (`MagmaVents`, `TubeInterior`, `LavaTubes`): magma vent deposits read actual heat sources after veins and channels finish, and collapsed lava-tube skylights use the exact tube model during `FEATURES`.
- **Clean release packaging:** removed the generated build provenance manifest (`freshgenerator-worldgen-manifest.json`) from the game JAR (validated from `build/generated/worldgen/` during build/CI) and kept all audit/smoke/test observers out of the shipped JAR.

**Verification & limitations**

- **Build & automated tests:** `gradle clean check build` passed `1,070 / 1,070` Java tests (`0` failed, `0` skipped; `878` generated worldgen resources), `validate_release.py` passed, Python suite passed `162` tests (`15` skipped), and pure-model forest (`64` seeds × `1,048,576` positions) and cave (`2,000,000` sites) supplemental checks passed.
- **Final JAR runtime audit (Meteo-zond, Minecraft 26.4, Fabric Loader 0.20.1, Fabric API 0.169.3+26.4, Java 25, seed `42`):** exact final JAR booted cleanly (`0` errors, `73` Overworld biomes on `freshgenerator:highlands_v2`, `Y [-112, 319]`), `audit_area` over `192×192` at `(0, 0)` reported `0` surface defects across all detectors (`fluids`, `water`, `survival`, `shapes`, `leaves`, `gravity`, `trees`, `floating`, `seams`).
- **Paired TerraBlender check (Meteo-zond):** verified `FreshGenerator` + `TerraBlender 26.3.0.0.10` + `GlitchCore 26.3.0.0.6` + `Biomes O' Plenty 26.3.0.0.31` registering all `59` BOP Overworld biomes (`44.3%` coverage across `40` distinct BOP biomes + `16` FreshGenerator land biomes on `freshgenerator:highlands_v2`).
- **Limitations:** two global `noise_settings` terrain generators cannot merge their density graphs simultaneously in one Overworld — use **Yield Relief to Mod** to pick an external terrain generator while retaining FreshGenerator's living trees, wind/leaves/rain and fireflies. Custom sky/volumetric cloud experiments are not included in `1.0.0` (standard vanilla sky/clouds and external shaders such as Iris/Photon work normally).

### In 0.9.9.5 BETA

**Trees and forests**

- Added living trunks, branching crowns and surface and underground roots. Natural trees and saplings use 12 growth profiles covering oak, dark oak, pale oak, birch, poplar, spruce, pine, jungle, acacia, cherry, mangrove and azalea.
- Tree height, trunk taper and crown shape now depend on species, light, exposure, slope and forest maturity. Sheltered forest interiors can grow taller trees. Natural seedlings compete for light, moisture and space.
- Roots can reach groundwater and river banks. Water access affects growth through 15 stages. Branches distribute moisture to leaves. Mature crowns gradually fill gaps, and individual shoots can recover or die back. Flooding, erosion, fire and lightning can damage trees.
- Cutting and explosions follow connected branches. Wood drops reflect the volume cut and whether bark was stripped. Tracked fallen wood decays in stages. Removed separate decorative log piles from forest floors. Tree decorations avoid exposed roots.
- Snow on leaves now responds to wind and branch support. Canopy density and temperature affect snow on the ground underneath.

**Water and terrain**

- Swamp margins now slope into flooded hollows between raised patches. Mangrove root arches adapt to water depth. Oaks grow on hummocks. Lily pads, seagrass, ferns, moss and firefly bushes follow local water and soil conditions.
- Corrected water levels in chains of connected lake basins. River banks rise gradually by up to five blocks where downstream water backs up above surrounding ground. Added hillside springs with rock-lined pools.
- Added local details to riverbeds, waterfall spray zones, backwaters, dry channels, beaches and tide pools. Improved reef coverage around atolls, reduced grass strips on fjord walls and excluded inland pockets from marine structure placement.
- Forest cover responds to volcanoes and impact craters. Woodland edges, treelines, mires, cloud forests, salt flats and highlands gained distinct ground cover.
- Cave water is now placed after other cave decoration. Underground pools require at least six cells and two openings above the water. Ceiling roots grow down from surface trees. Reduced stray light in deep ice halls and kept glow lichen away from icicles.

**Villages and roads**

- Some village sites now become local centres during generation. Two villages stay ordinary. A medium centre needs neighbours on opposing sides within 1,152 blocks and 56 blocks of elevation. Large centres require at least four well-distributed neighbours and compete within 2,560 blocks.
- Centres add houses from existing templates where terrain permits. Street position, slope and nearby buildings guide placement and separate workshops. Residents need available beds and clear spawn space. Fixed unsupported lights and broken door placement.
- Medium villages target two golems and mix lanterns with torches. Large villages target three golems and use lanterns. Plains village squares, including abandoned ones, can now have a living oak.
- Roads favour centres while respecting slope and crossing limits. Added hanging lanterns on fence posts along wooded roads and rare stone markers at high mountain passes.

**Performance and compatibility**

- Reduced repeated calculations for terrain heights, aquifers, surface rules, caves, ores, branches, leaves and village sites. Bounded tree updates per tick and improved cache cleanup when worlds close.
- Added a chunk hash optimization for the verified Distant Horizons 3.4.1 build. Disabled the overlapping aquifer optimization when C2ME or relevant modules are present.
- Added persistent tree blocks and per-chunk tree state. Removing the mod or downgrading can lose those blocks.

### In 0.9.8 (beta)
- **Minecraft 26.4 port:** updated to **Minecraft 26.4** (Fabric Loader 0.20.1+, Fabric API 0.169.3+26.4, Java 25, Gradle 9.8.2) with native 26.4 underground ice blocks (`icicle`, `ice_crystal`, `brittle_ice`, `powder_snow`) and cold mob variants (`frostbite`, `stray`, no slimes in upper ice caves).
- **Two-tier Ice Underworld (~60% depth, 1:2 upper/lower):**
  - **Climate-governed permafrost lens:** covers ~60% of the underground column (tapering from ~52% at cold fringes to ~70% in Arctic/mountain cores, retreating above geothermal rock) and splits 1:2 into the upper `freshgenerator:ice_caves` (~20%) and native 26.4 `minecraft:ice_caves` (~40%).
  - **Seamless transitions:** 32-block gradual ramp of `packed_ice`, `blue_ice`, and inclined `calcite` seams approaching the tier boundary, plus lateral and lower edge feathering (`edgeBlend`) where tunnels exit `minecraft:ice_caves` (no abrupt 1-block walls).
  - **Varied, unpredictable ice halls & deep cathedrals (`Hall.style`):** 4 distinct upper ice hall archetypes (glacial rift, terraced grotto, alpine cavern, split-straddling chamber) and 4 deep cathedral archetypes (colonnade nave, sunken rotunda, twin-vault cathedral, ribbed basilica) with per-style columns, frozen waterfalls, and floor stalagmites.
  - **Walkable, winding inter-tier passages (`IcePassage`):** 4 passage archetypes (winding ramp, soaring narrow fissure, pinch-and-swell pocket chain, stepped cascade) with 3 smooth segments, upward-only ceiling vaulting (no sunken turn bowls), and walkable floor grades (`<= 0.54`).
  - **Sloping mountain skylights:** 27°–39° downhill glacial fractures on mountain flanks with overhanging ice cornices instead of vertical chimneys; non-skylight mountain halls stay properly inside the ice band without stranding high in peaks.
  - **Organic fissures, traps & dark cathedrals:** V-shaped ice-lined floor crevasses (kept clear of `IcePassage` walkways), anchored `brittle_ice` bridges over `powder_snow` landing cushions, symmetric ice-clad through-slits and recessed wall clefts, 3 glowing `ice_crystal` floe forms in pitch-dark `DEEP_ICE` cathedrals (zero `glow_lichen`, zero hot/melted icicles), and +15–25% permafrost ore boost (including deepslate ores on calcite).
  - **Cave-connected lava collapses (`IceLavaCraters`):** rare, asymmetric volcanic collapses at the deepest frozen floor connected to real deep caves/cathedrals, featuring rounded 3D thermal domes (`>= 13.5` blocks from every ice/snow/icicle block) and chunk-order resilience against step-7 `sculk`/`amethyst`.
- **Four new transitional land biomes (vanilla blocks):** **alpine heath** (`alpine_heath`), **dry woodland** (`dry_woodland`), **fen** (`fen`, minerotrophic lagg collar around swamps and mires), and **monsoon forest** (`monsoon_forest`, tropical-to-savanna transition), plus relaxed boreal **mire** thresholds and 3D ecotone/strata alignment.
- **Climate, terrain & village fixes:**
  - **Salt flats & endorheic basins:** `salt_flat` now strictly obeys arid/semi-arid climate rules (no salt flats in cool green savannas); river-fed endorheic basins fill consistently; mountain ridge and escarpment height caps no longer double-flatten summits.
  - **Watertight village farms:** hillside and terraced village farm plots and troughs (`VillageWaterContain`) are sealed within their columns so water no longer leaks onto village paths or down slopes.
  - **Biome & worldgen polish:** `CoastForms` gated cleanly in open sea (`OpenSea`), sunlit mushrooms removed from open biomes, `CaveSpot` excludes `powder_snow` from `/locate` standing spots, and `IcicleStability` runs thread-safely in `FEATURES` before `LIGHT`.
- **Performance & compiler optimizations:** bit-exact 2D Perlin slice, ASM-compiled flat 2D density samplers, uniform aquifer slab optimization, lock-free caches (`IceLavaCraters`, `IceSprings`, `GeologyOres.chunkIceBoost`), and two-tier emitter heat checks (`IcicleStability`, `IceDecor`), recovering the ice underworld overhead so mountains and ice caves generate faster than the `iter54` 26.4 baseline.

### What was in 0.9.7 (beta)
- **True snow line (server & client):** snow and ice at worldgen, in snowfall, in river/lake freezing and on tree canopies follow regional climate and ground height instead of biome borders, with ragged margins and client chunk sync.
- **Mountain belts and snowy biomes:** snowy biomes (grove, snowy slopes, snowy plains, peaks, ice spikes) appear only where snow actually lies; mountain belts (cherry grove, cold steppe, forest, taiga, meadow, snow) blend along noisy ecotones without straight contour wedges or speckling.
- **Two new transitional biomes:** open cold **tundra** with gravel polygons at the polar edge and mossy peat **mire** with pools in boreal lowlands (built from vanilla blocks).
- **Fjords, skerries and sea cliffs:** deep U-shaped fjords in cold high coasts, stone skerry archipelagos, sea cliffs with wave-cut benches, coves and sea stacks, plus tidal mudflats in sheltered bays.
- **Tower karst, coral reefs and atolls:** tropical karst towers and sea stacks (rivers, valleys and estuaries route around towers instead of cutting them), fringing and barrier coral reefs, and sand-motu atolls with ocean lagoons.
- **River mouths, oxbow lakes and terraces:** branching deltas with silt and reeds, funnel estuaries, crescent oxbow lakes with lilies beside wide lowland rivers, gravel/sand river bars and river terraces.
- **Geological rock strata:** visible rock layers by geological province (folded mountain belts, granite cratons, limestone plateaus, volcanic zones, desert redbeds) on steep slopes, escarpments, canyon walls and sea cliffs, leaving soil, ores and underwater reefs untouched.
- **Surface landforms and details:** scree slopes under cliffs, glacial moraines, cirque steps (riegels), cascading hot springs with colourful microbial mats on dormant/extinct volcanoes, desert oases, weathered desert arches and landslides on steep humid slopes.
- **Distant Horizons 3.4.0 support:** full compatibility across LOD generation modes (`RoughSurface`, `BIOMES`, `SURFACE`, `FEATURES`) with crashes/OOM fixed and fast biome lookup, keeping blocks identical with or without Distant Horizons.
- **Faster generation (bit-exact):** sky-air skipping in chunk fill, fast aquifer and height caches, flattened surface rules, sparse ore-vein checks, rewritten lake flooding (7–8x faster), compiled splines and lock-free climate/hydrology tables (~11% faster on plains, ~28% on lowlands and ~33% on mountain massifs with identical blocks).
- **Worldgen fixes:** closed sea-level lakes keep a single biome and solid ice, submarine canyons no longer leave vertical walls on tight bends, desert basins stay dry, beaches and stony shores stay strictly beside real water, glaciers/igloos/snowy villages follow the snow line, small icebergs avoid pillars to the sea floor, springs stay off crater and karst walls, and debris stays clear of roads and villages.

### In 0.9.6
- **Living caves:** caves are dry at noise stage and get water only where it belongs: lakes in hollows held by the rock, drips under rivers and lakes, underground rivers with falls. Ordinary caves are dressed by climate and place (dripstone, roots and vines under forests, lichen and soil near entrances); hot depths have basalt and blackstone walls with magma veins. Cave biomes have their own halls: azalea gardens, ice halls with columns and frozen falls, dripstone cathedrals, a deep dark that climbs the walls, lava tubes. No more "pools" hanging out of cave walls.
- **Underground and ocean:** big underground lakes across chunk borders, karst sinkholes and springs where underground rivers come out, submarine canyons, guyots and sea caves, ores by geology.
- **Mountains by climate:** dry ranges have a steep front, a gentle pediment and gullies; humid tropical ones sharp ridges and V-valleys; glacial ones troughs, cirques with small lakes and arêtes; valleys branch down the slopes instead of a comb. Long ranges with higher saddles, and no flat tables cut by the top of the world.
- **Seven transitional biomes from vanilla blocks:** volcanic field, cold steppe, semi-desert, salt flat, arid highlands, páramo and cloud forest, each with a real ground profile in depth.
- **Logical biome neighbours:** birch forest → oak forest → sparse jungle → jungle instead of jungle against birches; mangroves only by the sea; no swamps against snow; no windswept savanna or flowering meadows in cold zones; volcanic fields not in deserts; small biome islands inside another biome are gone; no beach sand or stony shore far from the sea.
- **Water and landforms:** big waterfalls on wide rivers, ragged lake shores, three kinds of rifts (gorges, grabens, fissures), icebergs in drifts and four sizes, fewer odd lakes in savannas.
- **Villages, roads and bridges:** roads avoid sinkholes and fissures, stone bridges, more natural paths; a village plan lost to a failure no longer leaves a road decision behind.
- **Stability and speed:** many fixes from independent audits; generation speed is about the same as 0.9.5.

### In 0.9.5
- **Land heights:** the general land floor is lower and mountains and ranges a little higher, so meadows no longer sit up near the clouds and snow caps stand on real mountains, not on hills. Ranges stay continuous instead of breaking into single peaks.
- **Snow lands:** the frozen belt has mountains, ranges and a wide spread of heights again instead of a flat plain, with a drier frozen core. **Ice spikes** are taller (9-17 blocks, rare giants on a pillar), and giant spikes stand on their pillar down to the ground instead of hanging in the air. No snow layers are left on ice along chunk borders, and springs no longer pour out of ice spikes.
- **Deep ocean and coasts:** the open ocean is deep (an abyssal floor far below the old shallow shelf); ocean monuments sit on the real sea floor. Stony shores no longer line flat plains, and no small "oceans" are trapped inland as ponds.
- **Volcanoes by stage:** active, dormant and extinct volcanoes; older ones are lower and more worn, with forest climbing up their valleys. A cone is no longer a perfect body of revolution (lobes, shoulders, uneven sides). One live lava flow glows on an active volcano, older flows are cold and crusted; fresh ash falls downwind. Calderas have scalloped rims with a lake held by their lowest saddle. Young cones soak up rain, so they have almost no streams, and caves never open on a volcano.
- **Impact craters and rifts:** craters are simple bowls with an irregular outline and an asymmetric ejecta blanket. Rifts break into tilted fault blocks with steps and ramps. Volcanoes, craters and rifts are a bit rarer and vary in abundance across the world.
- **Water:** springs start in a gentle hollow and widen as they run, never right on the edge of a fall; fewer odd lakes and waterfalls on high ground; plunge pools grow with the size of the stream. In a frozen stream the water under spruce crowns freezes too, instead of staying liquid and running over the ice.
- **Caves:** a sloping cave entrance either opens as a gorge or has a roof at least 5 blocks thick: no thin overhanging crescents in snowy hills.
- **Stability and speed:** a rare crash during long pre-generation and a stuck `/locate biome` search are fixed; chunks generate faster, with the same world.

### In 0.9.4
- **Generation fixes:** a valley floor under a very high icy peak could read its biome from above the top of the world. In 26.3 this stopped the area from ever generating (`Exception generating new chunk`) or wrote the cave biome `deep_dark` into the gorge, with grass on the ice. The bug was also in the published 0.9.3. A small volcanic vent could stop the generation of its chunk; fixed.
- **Steep mountain streams** run in a V-shaped rocky gully instead of a slot with vertical walls 20+ blocks high. Rivers from 5 blocks wide get the river biome (before: 7), and frozen rivers follow the cold at the water's own height.
- **Fewer villages, no clusters:** villages stand at least ~340 blocks apart (no more several villages on one meadow), and each cell of the village layout holds a village only with a 60% chance: neighbours and wide empty stretches alternate at random instead of a village every so many cells. Houses are never built on rivers, lakes or the sea; a village whose centre would stand on water is not built at all. Streets crossing water keep the native plank rule, but only where they join inhabited parts of a village: dead-end plank piers are gone. Pillager outposts, igloos, jungle and desert temples, trail ruins and land ruined portals are not placed on water either.
- **Roads between villages:** about half of the villages are joined to a neighbour by a worn path of native village street blocks (dirt path, smooth sandstone in deserts) that winds with the terrain, breaks off and resumes, climbs mountains in switchbacks or not at all, and never reaches island villages. The path stays walkable (no steps higher than a block), crosses streams instead of running along their banks, keeps off ruined portals and other structures, never meets a lava pool, and is not built in worlds with structures turned off.
- **Bridges** of native blocks where a road meets a river: a fallen log, stepping stones, plank boardwalks, wooden and stone bridges — intact, worn or ruined. A bridge spans the river across its channel and leads onto both banks (stairs down to a low bank, a step cut into a high one); every block of a worn or ruined bridge rests on a support, and the wood matches the biome.
- **No lava holes on the surface:** the native surface lava lakes are gone (underground ones stay). Instead, rare volcanic vents: a small elongated basalt cone with lava in its crater in deserts, a lava pit sunk into the ground in badlands.
- **Mountain ranges:** long continuous ranges with spurs, passes and through-valleys instead of single mountains standing in a field; single knobs away from the belts became hills.
- **Wider deserts:** the hot belt is about twice as large; deserts are big continuous regions with sand seas of real dunes (prevailing wind per world), rocky tablelands and inselbergs.
- **Natural snow and forest borders:** the snow and taiga borders break into lobes and outliers and follow the relief (hills first), instead of ruled lines.
- **Volcanoes and impact craters:** rare volcanic provinces with stratovolcanoes (the rare giant reaches ~300), shields, calderas with lakes and cinder fields; impact craters of three ages, cut as a crescent into a slope, with a burnt, felled forest around fresh ones.
- **Active volcanoes:** a third of the cones are active: a crusted lava lake in a pit on the crater floor, fresh black lava flows traced down the real slopes (they follow gullies and valleys, spread wide on flat ground, end in lobes and can dam a valley), bare ash on the upper cone, a belt of charred standing trunks below it, no snow on the crater and the fresh flows. No village, outpost or temple is built on a volcano's cone, in a fresh crater or by a rift.
- **Volcanic islands and seamounts:** volcanoes on the sea floor rise as bare volcanic islands with beaches (some active, with a lava lake) or stay under the sea as seamounts of basalt and tuff with glowing vents.
- **Rifts:** chasms from a few hundred blocks to three kilometres long and up to 170 deep, never below Y8. Their floor follows the low ground along their line, so a rift crossing a mountain splits it. They cross plains as well as mountains, stay dry inside and away from the sea; rivers and lake outlets pour into them as waterfalls into a plunge pool on the floor (icefalls in the frozen north).
- **Deeper world and new caves (new worlds only):** the world reaches Y-112. Cave levels that come and go and tilt, spongework, vadose canyons, pits, mazes and great breakdown chambers with dozens of passages leaving their walls. Cave entrances stay rare (ground H ≥ 73).
- **Escarpments:** cliff bands on plateau edges and mountain flanks, where rivers fall as waterfalls.
- **Big waterfalls:** a stream that meets a steep face leaves its top as one waterfall of 12-40 blocks (two or three in a row on a long face) over a plunge pool in a short gorge, instead of running down the face in riffles. In frozen mountains the whole curtain is an icefall.
- **Village details** such as lamps and flower beds stand on the ground: none hangs in the air above a graded slope.
- **Water and landforms agree:** no walls of sea water beside rifts or in craters and calderas below sea level (a closed bowl stays dry or holds its own lake), no moat round a volcano, no springs or lava pouring out of rift walls, dry domes in the great chambers without lava falls at their edges, no cliffs across a valley side below a waterfall.
- **Volcanic islands** carry land biomes (forest, taiga, beaches), also for `/locate biome`; shipwrecks, ocean ruins and monuments stay in the water around them.

### In 0.9.3
- **Rivers, lakes and waterfalls:** a drainage model of the whole landscape (flow routing, catchments, lake basins) decides where water runs. Streams start at real channel heads, join into rivers that widen downstream and reach the sea through broad valleys; lakes fill closed basins up to a level proven watertight block by block; waterfalls sit at real drops. The model is computed when chunks generate and is never saved: the same seed always gives the same water.
- **Climate shape:** caves share the climate of the surface above them, climate borders meander instead of running straight, and a small island takes the climate of most of its land.
- **Search:** `/locate biome minecraft:river` finds wide rivers (7+ blocks) within about 2 km of the player at any height and reports the river itself.

### In 0.9.2
- **Much faster generation:** chunks generate about 4–14 times faster. The disabled vanilla cave carvers no longer query the climate of ~289 neighbouring chunks for every chunk; the generated blocks are identical.
- **Snow line by height:** mountain biomes switch along height contours — snowy slopes from about Y168 and peaks from Y212 (25 blocks lower in cold regions), whatever the local erosion. Snowy slopes and peaks no longer stand next to forest, meadow or cherry groves at the same height, and grove or snowy slopes no longer sit in low valleys.
- **Warm mountains:** rocky stony peaks from about Y157 with snowy summits above them; a forest never appears above a rocky summit.
- **Logical frozen regions:** frozen land is snowy plains, snowy taiga or snowy beach right up to the climate border — no more ring of rainy taiga and rainy stony shores along every frozen region, and no green, rainy windswept hills or forests inside snowy taiga.
- **Glaciers:** ice caps on high cold plateaus keep real thickness (up to ~18 blocks) under snow; glaciers lie on the real ground instead of burying snow and ice inside mountain slopes; no spruces growing on glacier ice; snow cover returns where a crevasse was removed.
- **Oceans:** shipwrecks and ocean ruins keep clear of monuments; seagrass and kelp check their real water depth next to structures on the floor; no sand/clay seam between lukewarm and warm oceans.
- **Caves:** surface mountain belts no longer change deep cave biomes (deep dark, sulfur caves); deep caves use the same climate as the native aquifer guard.
- **Debug screen:** F3 shows `FG lookup E` / `FG lookup W`, the erosion and weirdness the biome table really uses.

### In 0.9.1
- **Great snow massifs:** large cold regions rise into ranges of varied peaks in their cores; small snowy regions stay hills.
- **Mountain biomes follow real height** in every mountain: forest and meadow below, snowy slopes and grove above, frozen and jagged peaks on the summits.
- **Logical cold transitions:** forests and plains reach snowy plains through a belt of taiga; cold coasts are snowy beaches; very humid frozen land is snowy taiga instead of rainy taiga; cool high plateaus carry montane forest instead of savanna or jungle beside snow.
- **New oceans:** abyssal basins, trenches, mid-ocean ridges and seamounts; basalt on volcanic ground, clay in basins, sediment several blocks thick; seagrass, kelp and reefs follow light and ground; fewer underwater structures, monuments stand on their native pillars.
- **Better coasts and giant mountains:** no 80-block sea walls, gentler giant flanks, bare rock instead of soil on near-vertical walls.
- **Caves:** collapse dolines and winding potholes sit on real junctions of two galleries and are sized in blocks; no more long rifts or shafts broken into closed pockets.
- **Villages:** smooth banks at the water's edge.

### How the generator works

The build compiles density functions, noise and material rules into a datapack. Runtime code handles forests, glaciers, waterways and village roads. Drainage sets initial water levels. Minecraft handles subsequent fluid updates.

**Terrain.** One continuous height envelope replaces the native 3-D surface noise, so there are no floating islands or overhanging slabs. On top of that envelope:
- regional landforms: massifs, ridges, plateaus with broad foothill aprons, and rare giant mountain provinces that rise on wide flanks instead of sheer walls;
- great snow massifs in the cores of large cold regions: the deeper inside the cold zone, the higher the mountains (a small snowy region gets hills, a large one a range of varied peaks), with altitude belts of snowy plains and taiga, snowy slopes and grove, then frozen and jagged peaks; all mountains follow such belts, so peaks no longer stand next to forest at the same height;
- coasts that climb inland under a coastal ceiling: resistant rock keeps steep sea cliffs, soft coasts slope gently, with no 80-block walls straight out of the sea;
- quiet eroded lowlands;
- a smooth height ceiling instead of a flat cut.

Wetlands can dip below the water table. Steep grassy slopes expose bare rock.

**Biome-defined relief.** Where the climate selects a landform biome, the terrain follows the same climate fields:
- badlands become stepped mesas, with benches of +24/+50/+80 blocks and canyons between them, and layered terracotta cliffs;
- windswept areas become real hills, up to +44 blocks.

**Climate.** Temperature and humidity regions are wide, so a biome covers a real region instead of small speckles. A smooth mid-scale bend keeps their borders natural. Temperature drops with altitude.
- **Ecological niches:** rainforest reaches desert only through a narrow belt of savanna and dry forest; swamps and mangroves stay near the water surface; cool high plateaus just below the snow line carry montane forest, not savanna or jungle; forests and plains reach snowy plains through a belt of taiga.
- **Large and small biomes:** large climate biomes (plains, forests, taiga, deserts, oceans, snowy plains) form large regions; special ones (mushroom fields, cherry groves, pale garden, ice spikes) stay small and rare. Climate zones are very large, so hot deserts and badlands can be many kilometres away from spawn — on purpose, as in real geography.

**Caves: a karst system** modelled on real limestone caves.
- **Three stacked levels** like former water tables: upper ~Y 6, main ~Y −24, deep ~Y −47.
- **Galleries** follow two shared "joint plan" noises, so passages are continuous and meet at junctions. Main galleries are 14–18 blocks wide, opening into domed halls 40–60 wide with full-height stone pillars.
- **Transitions down** go through bell-shaped pits on the passages and rare great shafts through all levels.
- **Main level:** vadose "keyhole" canyons cut below its floor. **Deep level:** anastomotic maze zones and native lava lakes at the very bottom.
- **Rare entrances (about 0.2–0.5 per km²)**, only on dry ground above Y 73, so sea-level water never meets an open cave. Three kinds:
  - round collapse dolines over a junction of two galleries;
  - inclined passages that start as a roofless gorge;
  - potholes on high plateaus that wind downward like real deep shafts: the shaft swings around a slow, irregular spiral, so short drops alternate with ledges instead of one straight fall.
- Everywhere else at least 14 blocks of rock cover the caves. Native carvers are disabled; this prevents caves breaking the surface and leaving hanging water.

**Forests.** Climate and terrain guide species selection across biome boundaries. Supported trees use connected branches and roots with native foliage. Unrecognized tree configurations can retain their original placement.

**Oceans.** The shelf stays a quiet sedimentary plain; the deep floor is split into abyssal basins with rare trenches, mid-ocean ridge networks with a central rift, and isolated rounded seamounts of different heights that rise toward the light. Ridges and seamounts are young volcanic ground: their walls and crests expose smooth basalt. Elsewhere steep underwater walls expose rock, slopes carry gravel, flats hold sand (warm seas), gravel (cold seas) and clay, which collects in deep basins; the sediment lies several blocks thick. Seagrass, kelp and warm reefs thin out with depth; kelp grows in patchy forests on hard ground, and reefs prefer rock. Shipwrecks, ocean ruins and monuments are rarer; monuments keep their native foundation pillars down to the sea floor.

**Glaciers and icebergs.**
- Mountain ice fills cold, sheltered valleys, with moraines and crevasses.
- Icebergs follow a continuous temperature curve with no cut at ocean borders.

**Villages.** Village plots are graded smoothly into the terrain, without dams over water; a raised plot at the water's edge gets a short natural bank instead of a vertical step.

### Build from source

Java 25, Gradle 9.8.2:

```bash
gradle build
```

If a dependency cannot be resolved, add `--init-script scripts/central-fallback.init.gradle` (the same fallback CI uses). The JAR is written to `build/libs`. The build compiles the worldgen pack (`src/tool`) and runs all Java tests; the published JARs in `dist/` are fixtures of those tests. `src/audit` and `src/smoke` contain test-only server observers.

---

## Русский

### Установка 1.0.0

1. Нужны Minecraft Java **26.4**, Java **25+**, Fabric Loader **0.20.1+** и Fabric API **0.169.0+** для 26.4 (сборка и проверки выполнены с `0.169.3+26.4`).
2. Сделайте резервную копию мира и остановите клиент и сервер. Удалите старый JAR FreshGenerator из папки `mods` и положите [FreshGenerator-Fabric-26.4-1.0.0.jar](https://github.com/jumonja-maker/FreshGenWorld/releases/download/v1.0.0/FreshGenerator-Fabric-26.4-1.0.0.jar) на клиент и сервер. В папке должна остаться ровно одна копия мода.
3. Для всех нововведений создайте новый мир типа **«FreshGenWorld»**; при желании нажмите **«Настроить»** на вкладке «Мир», чтобы задать рельеф, климат, деревья, деревни, биомы, руды и совместимость с другими модами. Существующие чанки миров `0.9.9.5 BETA` сохраняются: с пресетом **«По умолчанию»** высоты рельефа совпадают с `0.9.9.5 BETA` за исключением точечных правок кромки берегов на 1 блок (`0,49%` поверхностных колонок в окне `256×256` на сиде `42`, `max_depth = 1`, `0` поднятых/опущенных блоков суши), а новые чанки получат обновлённые почвы, прибрежную растительность, ночные азалии и оформление пещер.

- Файл: `FreshGenerator-Fabric-26.4-1.0.0.jar` (`3 042 777` байт)
- SHA-256: `d4b377428f2ee476830e13ab90c583c87bf188d4d203b6aace9237964af54e7c`

**Совместимость и старые миры.** FreshGenerator заменяет пресет мира `minecraft:normal` (отображается как **«FreshGenWorld»**). По умолчанию он выключает нативные карверы пещер и использует собственные наборы морских построек, деревень (`freshgenerator:villages`) и аванпостов разбойников (`freshgenerator:pillager_outposts`). В `1.0.0` вкладка **«Совместимость»** редактора мира распознаёт установленные моды на рельеф, биомы, деревья, структуры, сезоны и производительность и позволяет для каждого мира отдельно уступить рельеф внешнему моду («Уступить рельеф моду»), передать сетки структур («Уступить сетки структур»), отключить геологические руды или климатическую снеговую линию, оставить живые деревья, ветер, листопад и дождь поверх чужого рельефа («Живые системы на чужом рельефе») или подключить биомные моды **TerraBlender** (*Biomes O' Plenty*, *Regions Unexplored*, *Nature's Spirit*) прямо на рельеф `freshgenerator:highlands_v2`. Поддержка **Distant Horizons 3.4.0 / 3.4.1** (`RoughSurface`, `BIOMES`, `SURFACE`, `FEATURES`) и **C2ME** сохранена. Поскольку мод регистрирует собственные блоки живых деревьев и их состояние в чанках, удаление мода или откат ниже `0.9.9.5` может привести к потере этих блоков. Настройки редактора сохраняются внутри конкретного мира в `<world>/freshgenerator_world.json` и не влияют на другие сохранения.

### Изменения с 0.9.9.5 BETA

Эталон для сравнения: `v0.9.9.5-beta` · `FreshGenerator-Fabric-26.4-0.9.9.5-beta.jar` (`2 656 293` байт, SHA-256 `6537d0b1600b5e63a734bf65ccea0fa9e0d8ac75a803de632b35d93c4d0057b2`).

**Интерактивный редактор мира («FreshGenWorld»)**

- Тип мира `minecraft:normal` переименован в **«FreshGenWorld»**, а на экране создания мира активирована кнопка **«Настроить»**, открывающая редактор из 7 вкладок (**«По умолчанию»**, **«Рельеф и вода»**, **«Климат XYZ»**, **«Деревья»**, **«Деревни»**, **«Биомы и руды»**, **«Совместимость»**) со сбросом в пресет **«По умолчанию»** и сводкой параметров.
- **Рельеф и вода:** переключатели горной системы и рек/озёр, ползунки высоты гор (`0%–250%`), предгорий (`25%–200%`) и контраста рельефа, плавное сжатие вершин ниже `Y = 319` без плоского среза и настройка затопленности поверхности (опускает низины в архипелаги или поднимает сушу при сохранении `sea_level = 63` для пещер, берегов и структур).
- **Климат XYZ:** общая температура, общая влажность, масштаб климатических поясов, раздельное растяжение по `X` и `Z`, высотное охлаждение (`Y`) и сдвиг снеговой линии. Изменения рельефа и климата применяются один раз при загрузке мира через компилятор графа плотностей (`FreshDensityRewriter`) без дублирования файлов датапака.
- **Деревья:** включение живых деревьев, средняя высота крон (`50%–160%`), живой рост саженцев, самосев леса и индивидуальные ползунки популяции (`0%–200%`) для всех 12 пород (дуб, тёмный дуб, берёза, тополь, ель, сосна, тропическое дерево, акация, вишня, мангровое дерево, бледный дуб, лунная азалия).
- **Деревни:** выбор режима роста деревень («Ванильные», «Компактные», «По умолчанию», «Крупные города»), частота появления (`0%–200%`), переключатели дорог между деревнями, подпорных стен и мелких деталей.
- **Биомы и руды:** переключатели геологических руд (выключение возвращает стандартное или модовое распределение руд), климатической снеговой линии, наземных и пещерных биомов FreshGenWorld, а также фильтр декора по конкретному биому или глобально (`*`) в 6 категориях (осыпи и камни, кусты и подлесок, трава и цветы, грибы/мох/подстилка, водный и береговой декор, пещерный декор).
- **Совместимость и TerraBlender:** автоматическое определение сторонних модов (`ModCompatDetector`), кнопка автонастройки под установленные моды, работа живых деревьев и погодных частиц на чужом рельефе и мост для регионов **TerraBlender** (`data/terrablender/tags/dimension_type/overworld_regions.json` + `TerraBlenderCompatMixin`).

**Ветер, аэродинамический листопад и физичный дождь (клиент)**

- Добавлено непрерывное мировое поле ветра (`WindField`), единое для падающей листвы и осадков вместо локального дрейфа только у камеры.
- Добавлены 3D-частицы падающих листьев, хвойных иголок и лепестков (`LeafFallEngine`, `LeafAerodynamics`, `ObstacleDeflection`, `ChunkCanopyIndex`) с формами по породам, подхватом порывами, огибанием стволов и блоков и индексацией крон на всю дальность обзора, чтобы листопад был виден и на удалённых деревьях.
- Добавлен физичный наклонный дождь (`PhysicalRainEngine`, `PhysicalRainRenderer`, `RainSpectrum`, `RainTrace`) с разными режимами осадков от мелкой мороси и штормовой взвеси до ливня, трассировкой укрытий и согласованными брызгами.
- В стандартное меню **«Настройки»** Minecraft добавлена кнопка **«Частицы FreshGen...»** (`FreshParticlesScreen`) с отдельными настройками плотности и дальности листвы, плотности, дальности и брызг дождя, а также светлячков азалий.

**Живые деревья, лунная азалия и бледный дуб**

- Убраны декоративные кусты и саженцы азалии из наземного и подземного декора биомов FreshGenerator, чтобы не засорять поверхность и пещеры.
- Добавлен ночной цикл **лунной азалии** (`AzaleaNocturnalCycle`, `AzaleaCrownLightMixin`, `AzaleaFireflyEngine`): саженцы растут и редко самосеются ночью на поверхности (с ограничением дистанции, без бесконтрольного разрастания под землёй), а кроны взрослых деревьев мягко светятся и собирают вокруг себя аккуратных светлячков, число которых зависит от размера дерева.
- Добавлены проверки связанности и толщины живых ветвей бледного дуба для работы **скрипучего сердца** и распространения смолы (`PaleHeartSupportMixin`, `PaleResinSupportMixin`).
- Встроенные ванильные деревья из шаблонов `minecraft:abandoned_camp/*` в Minecraft 26.4 детерминированно преобразуются в укоренённые живые деревья без изменения столбов палаток и костров (`StructureTrees`); уточнены архитектура и экология вишни.

**Почвы, прибрежные низины, патчи поверхности и лавовые трубки**

- Добавлены почвенные катены (`BiomeSoil`, `AridHighlandsSoil`, `CloudForestSoil`, `SemiDesertSoil`) и покров по уклону и влажности (`HabitatDecor`, `MountainRelief`, `CloudMoisture`) для переходных биомов суши, а также предварительная очистка мелких островков биомов до прорезания рек (`SurfacePatches`).
- Исправлена ошибка порога высоты на 1 блок (`g < 63`) в `BiomeMicroDecor`, из-за которой сухие прибрежные равнины на `Y = 62` (например, `dry_woodland` и `monsoon_forest`) оставались без травы и подлеска; на мелководных отмелях разбиты искусственные круглые пятна глины, песка и гравия (`WaterDisks`).
- Доработано оформление вулканических пещер (`MagmaVents`, `TubeInterior`, `LavaTubes`): отложения у магмовых жерл опираются на фактические источники жара после прокладки жил и каналов, а провалы в своде лавовых трубок определяются по точной модели трубки.
- **Чистый игровой JAR:** сборочный манифест `freshgenerator-worldgen-manifest.json` исключён из игрового JAR (проверяется из `build/generated/worldgen/` при сборке и в CI), а тестовые, аудиторские и дымовые наблюдатели не попадают в релизный артефакт.

**Проверки и ограничения**

- **Сборка и автотесты:** `gradle clean check build` — прошли `1 070 / 1 070` Java-тестов (`0` ошибок, `0` пропусков; `878` сгенерированных ресурсов датапака), пройден `validate_release.py`, прошли `162` Python-теста (`15` пропущено) и чистые модельные проверки леса (`64` сида × `1 048 576` точек) и пещер (`2 000 000` точек).
- **Проверка финального JAR (Метео-зонд, Minecraft 26.4, Fabric Loader 0.20.1, Fabric API 0.169.3+26.4, Java 25, сид `42`):** финальный артефакт запустился без ошибок (`0` записей `ERROR`, `73` биома Верхнего мира на `freshgenerator:highlands_v2`, `Y [-112, 319]`), сканирование `audit_area` на окне `192×192` в `(0, 0)` показало `0` поверхностных дефектов по всем детекторам (`fluids`, `water`, `survival`, `shapes`, `leaves`, `gravity`, `trees`, `floating`, `seams`).
- **Парная проверка с TerraBlender (Метео-зонд):** проверена связка `FreshGenerator` + `TerraBlender 26.3.0.0.10` + `GlitchCore 26.3.0.0.6` + `Biomes O' Plenty 26.3.0.0.31` — зарегистрированы все `59` биомов BOP Верхнего мира (`44,3%` площади в `40` различных биомах BOP + `16` наземных биомов FreshGenerator поверх `freshgenerator:highlands_v2`).
- **Ограничения:** два глобальных генератора рельефа (`noise_settings`) не могут одновременно объединять свои графы плотности в одном Верхнем мире — используйте переключатель **«Уступить рельеф моду»**, если нужен рельеф стороннего мода с сохранением живых деревьев, ветра, листопада, дождя и светлячков FreshGenerator. Экспериментальные рендеры неба и объёмных облаков в `1.0.0` не входят (работают стандартное небо/облака Minecraft и внешние шейдеры вроде Iris/Photon).

### В 0.9.9.5 BETA

**Деревья и леса**

- Появились живые стволы, ветвящиеся кроны, поверхностные и подземные корни. Для природных деревьев и саженцев предусмотрено 12 вариантов роста. У дуба, тёмного и бледного дубов, берёзы, тополя, ели, сосны, тропического дерева, акации, вишни, мангрового дерева и азалии своя форма роста.
- Высота, сужение ствола и форма кроны зависят от породы, света, ветра, уклона и возраста леса. В защищённой глубине леса деревья могут вырастать выше. Самосев ограничен доступом к свету, влаге и свободному месту.
- Корни могут достигать подземных вод и берегов рек. Доступ к воде влияет на прохождение 15 стадий роста. Ветви распределяют влагу между листьями. Взрослая крона постепенно заполняет просветы, отдельные побеги могут восстанавливаться или усыхать. Затопление, подмыв, пожар и молния повреждают дерево.
- При рубке и взрывах учитывается связь ветвей. Добыча зависит от объёма срезанной древесины и наличия коры. Древесина упавших деревьев постепенно разлагается. Убраны отдельные декоративные выкладки брёвен в лесу. Декор деревьев обходит выступающие корни.
- Удержание снега на листве зависит от ветра и опоры ветвей. На снег под деревьями влияют густота кроны и температура.

**Вода и рельеф**

- Края болот плавно переходят в затопленные низины между кочками. Высота корневых арок мангров зависит от глубины воды. На кочках растут дубы. Кувшинки, морская трава, папоротники, мох и светлячковые кусты размещаются с учётом воды и грунта.
- Исправлены уровни воды в цепочках связанных озёрных котловин. Когда подпор ниже по течению поднимает реку над землёй, берега плавно приподнимаются до пяти блоков. На склонах появились родники с каменными чашами.
- Добавлены детали речного дна, зон брызг у водопадов, заводей, сухих русел, пляжей и приливных луж. Уточнены границы рифов у атоллов, сокращены полосы травы на стенах фьордов. Морские постройки больше не ставятся в изолированных внутренних водоёмах.
- Вулканы и метеоритные кратеры влияют на густоту леса. Опушки, верхняя граница леса, мари, облачные леса, солончаки и высокогорья получили характерный наземный покров.
- Вода в пещерах размещается после остального декора. Для подземного водоёма нужны хотя бы шесть ячеек и два открытых места над водой. Корни на потолках растут от деревьев на поверхности. В глубоких ледяных залах стало темнее, светящийся лишайник размещается дальше от сосулек.

**Деревни и дороги**

- При генерации часть деревень становится местными центрами. Пара деревень остаётся обычной. Для среднего центра нужны соседи с противоположных сторон в радиусе 1 152 блоков с перепадом высот до 56 блоков. Для крупного нужны минимум четыре соседа с разных сторон. Кандидаты в крупные центры конкурируют в радиусе 2 560 блоков.
- Там, где позволяет рельеф, в центрах появляется больше домов из существующих шаблонов. При выборе места учитываются положение на улице, уклон и соседние здания. Мастерские стараются разнести. Число жителей ограничено кроватями и свободным местом для появления. Исправлены светильники без опоры и ошибки установки дверей.
- Для средних деревень предусмотрены два голема и смешанное освещение из фонарей и факелов. Для крупных — три голема и фонари. На площадях равнинных деревень, включая заброшенные, теперь может расти живой дуб.
- Дороги чаще ведут к центрам с учётом ограничений уклона и переправ. У лесных дорог появились подвесные фонари на стойках из заборов, на высоких перевалах — редкие каменные указатели.

**Производительность и совместимость**

- Сокращены повторные вычисления высот, подземных вод, поверхностных слоёв, пещер, руд, ветвей, листвы и площадок деревень. Ограничено число обновлений деревьев за тик. При закрытии мира улучшена очистка кэшей.
- Добавлена оптимизация хеширования чанков для проверенной сборки Distant Horizons 3.4.1. При наличии C2ME или соответствующих модулей отключается пересекающаяся оптимизация подземных вод.
- Появились собственные блоки деревьев и сохранение их состояния в чанках. Удаление мода или откат версии может привести к потере этих блоков.

### В 0.9.8 (beta)
- **Переход на Minecraft 26.4:** обновление под **Minecraft 26.4** (Fabric Loader 0.20.1+, Fabric API 0.169.3+26.4, Java 25, Gradle 9.8.2) с использованием нативных подземных ледяных блоков (`icicle`, `ice_crystal`, `brittle_ice`, `powder_snow`) и холодных вариантов мобов (`frostbite`, `stray`, без слизней в верхнем ярусе).
- **Двухъярусное ледяное подземелье (~60% глубины, 1:2 верх/низ):**
  - **Климатическая линза мерзлоты:** занимает ~60% подземной толщи (от ~52% на окраине холодной зоны до ~70% в арктическом/горном ядре, отступая над геотермальной глубиной) и делится в пропорции 1:2 на верхний `freshgenerator:ice_caves` (~20%) и ванильный `minecraft:ice_caves` (~40%).
  - **Бесшовные переходы:** плавный 32-блочный градиент плотного льда, синего льда и наклонных полос кальцита к границе ярусов, плюс внешнее и нижнее размывание каймы (`edgeBlend`) в иней/кальцит/сланец на выходе из `minecraft:ice_caves` (без резких 1-блочных стен).
  - **Разнообразные и непредсказуемые залы и соборы (`Hall.style`):** 4 архитектурных стиля верхних ледяных залов (ледяной разлом, террасный грот, альпийская зала, камера на стыке ярусов) и 4 стиля глубоких соборов (неф с колоннадой, утопленная ротонда, двухсводчатый собор, ступенчатая базилика) со своими колоннами, ледяными водопадами и сталагмитами.
  - **Извилистые проходимые переходы (`IcePassage`):** 4 архетипа 3-сегментных ходов (пологий спуск, высокая узкая щель, череда сужений и карманов, ступенчатый каскад) с линейным профилем свода строго вверх (без ям на поворотах) и проходимыми уклонами (`<= 0.54`).
  - **Наклонные горные световые разломы:** наклонены под 27°–39° вниз по горному склону с нависающим ледяным карнизом вместо вертикальных шахт; залы без открывшегося разлома не зависают высоко в пиках.
  - **Трещины, ловушки, тьма соборов и руды:** V-образные обвязанные льдом напольные трещины (не режут пол `IcePassage`), закреплённые мостики из хрупкого льда (`brittle_ice`) над подушками рыхлого снега, симметричные ледяные щели в стенах и глухие расселины, 3 формы светящихся кристальных глыб в тёмных соборах `DEEP_ICE` (полностью без `glow_lichen` и горячих сосулек), а также бонус +15–25% к рудам в мерзлоте (включая глубинные руды в кальците).
  - **Пещерно-связанные лавовые провалы (`IceLavaCraters`):** редкие асимметричные вулканические обвалы на самом холодном дне, выходящие в реальные глубокие пещеры/соборы, с округлым 3D термальным куполом (`>= 13.5` блоков до любого льда/снега/сосулек) и защитой от разрыва на границе чанков рядом со `sculk`/`amethyst`.
- **Четыре новых переходных биома суши (из ванильных блоков):** **альпийская пустошь** (`alpine_heath`), **сухое редколесье** (`dry_woodland`), **низинное болото / фен** (`fen`, переходный пояс вокруг болот и марей) и **муссонный лес** (`monsoon_forest`), а также расширенные условия для бореальной **мари** и согласованные 3D-переходы биомов и страт.
- **Исправления климата, рельефа и деревень:**
  - **Солончаки и бессточные котловины:** `salt_flat` теперь строго следует засушливому климату (не появляется в прохладных зелёных саваннах), бессточные котловины с реками корректно заполняются водой, а высокие горные хребты и эскарпы не срезаются двойным потолком высоты.
  - **Герметизация ферм в деревнях:** вода на террасных грядках и в желобах на склонах (`VillageWaterContain`) надёжно удерживается в своих колонках и не разливается по дорожкам и склонам.
  - **Полировка мира и потокобезопасность:** `CoastForms` ограничены открытым морем (`OpenSea`), убраны освещённые грибы в открытых биомах, `/locate` (`CaveSpot`) не ставит точку в `powder_snow`, а `IcicleStability` перенесён в синхронную стадию `FEATURES` до расчёта света.
- **Производительность:** побитово точный 2D-шум Перлина, ASM-компиляция плоских 2D-узлов плотности, однородная оптимизация аквифера, lock-free кэши (`IceLavaCraters`, `IceSprings`, `GeologyOres.chunkIceBoost`) и двухуровневая проверка нагрева в `IcicleStability`/`IceDecor` полностью перекрыли цену ледяного подземелья (горы и ледяные пещеры генерируются быстрее базы `iter54` 26.4).

### Что было в 0.9.7 (beta)
- **Настоящая снеговая линия (сервер и клиент):** снег и лёд при генерации, снегопаде, замерзании рек/озёр и на кронах деревьев определяются климатом зоны и реальной высотой земли, а не границами биомов, с размытой кромкой и синхронизацией чанков с клиентом.
- **Горные пояса и снежные биомы:** снежные биомы (роща, снежные склоны, равнина, пики, ледяные шипы) ставятся только там, где действительно лежит снег; горные пояса (вишнёвая роща, холодная степь, лес, тайга, луг, снег) переходят друг в друга естественными шумовыми экотонами без прямых клиньев и мелкой ряби.
- **Два новых переходных биома:** открытая холодная **тундра** с гравийными полигонами у полярного края и моховая торфяная **марь** с бочажками в бореальных низинах (из ванильных блоков).
- **Фьорды, шхеры и морские клифы:** глубокие U-образные фьорды в холодных высоких берегах, архипелаги каменных шхер, морские клифы с волноприбойной платформой (бенчем), бухтами и кекурами, а также илистые осушки в закрытых заливах.
- **Башенный карст, коралловые рифы и атоллы:** тропические карстовые башни и морские башни-острова (реки, долины и эстуарии огибают их, не срезая), окаймляющие и барьерные коралловые рифы, песчаные атоллы с моту и морской лагуной.
- **Устья рек, старицы и террасы:** ветвящиеся дельты с наносами и тростником, воронкообразные эстуарии, серповидные старицы с кувшинками у широких равнинных рек, гравийные/песчаные отмели и речные террасы.
- **Геология и пласты горных пород:** видимые слои пород по геологическим провинциям (складчатый пояс, гранитный щит, известняковое плато, вулканические районы, красноцветы пустынь) на крутых склонах, эскарпах, стенах каньонов и клифов, не затрагивая почву, руды и подводные рифы.
- **Формы рельефа и детали поверхности:** осыпи под обрывами, ледниковые морены, каровые ступени (ригели), каскады горячих источников с цветными матами бактерий на спящих и потухших вулканах, оазисы и выветренные скальные арки в пустынях, оползни на крутых влажных склонах.
- **Полная поддержка Distant Horizons 3.4.0:** совместимость со всеми режимами генерации LOD (`RoughSurface`, `BIOMES`, `SURFACE`, `FEATURES`), исправлены вылеты и нехватка памяти, добавлен быстрый точечный поиск биомов; мир с Distant Horizons и без него совпадает блок в блок.
- **Ускорение генерации без изменения мира:** отсечка небесного воздуха в заполнении чанков, быстрые ветки аквифера и кэш высот, уплощение правил поверхности и разреженная проверка рудных жил, переработанная заливка озёр (в 7–8 раз быстрее), компиляция сплайнов и lock-free таблицы (на ~11% быстрее на равнинах, ~28% в низинах и ~33% в горных массивах при полном совпадении блок в блок).
- **Исправления по аудитам:** замкнутые озёра на уровне моря получают единый биом и цельный лёд, подводные каньоны не оставляют отвесных стенок на петлях, пустынные котловины остаются сухими, пляжи и каменистые берега держатся строго у воды, ледники/иглу/снежные деревни следуют снеговой линии, малые айсберги не ставят столбов до дна, родники не льются со стен кратеров и башен, а обломки и морены обходят дороги и деревни.

### В 0.9.6
- **Живые пещеры:** пещеры сухие на стадии шума, а вода появляется только где ей место: озёра в ложбинах, которые держит порода, капель под реками и озёрами, подземные реки с водопадами. Обычные пещеры отделаны по климату и месту (натёки, корни и лианы под лесом, лишайник и почва у входов); на горячей глубине — стены из базальта и чернокамня с жилами магмы. У пещерных биомов свои залы: сады азалий, ледяные залы с колоннами и замёрзшими водопадами, капельниковые соборы, глубокая тьма по стенам и сводам, лавовые трубки. Больше нет «бассейнов», торчащих из стен пещер.
- **Подземный мир и океан:** большие подземные озёра через границы чанков, карстовые поноры и родники на выходах подземных рек, подводные каньоны, гайоты и морские гроты, руды по геологии.
- **Горы по климатам:** у засушливых хребтов крутой фронт, пологий педимент и овраги; у влажных тропических — острые гребни и V-долины; у ледниковых — троги, кары с маленькими озёрами и арэты; долины ветвятся вниз по склону, а не идут гребёнкой. Длинные хребты с более высокими седловинами, без плоских столов, срезанных верхом мира.
- **Семь переходных биомов из ванильных блоков:** вулканическое поле, холодная степь, полупустыня, солончак, сухое высокогорье, парамо и облачный лес — у каждого настоящий разрез грунта по глубине.
- **Логичные соседства биомов:** березняк → дубовый лес → редкие джунгли → джунгли вместо джунглей вплотную к берёзам; мангры только у моря; нет болот у снега; нет ветреной саванны и цветущих лугов в холодных зонах; вулканические поля не в пустынях; мелкие островки биомов внутри другого биома убраны; нет пляжного песка и каменистого берега вдали от моря.
- **Вода и формы рельефа:** большие водопады на широких реках, изрезанные берега озёр, три вида расщелин (ущелья, грабены, трещины), айсберги скоплениями и четырёх размеров, меньше странных озёр в саваннах.
- **Деревни, дороги и мосты:** дороги обходят поноры и трещины, каменные мосты, тропы естественнее; потерянный из-за сбоя план деревни больше не оставляет за собой решение о дороге.
- **Надёжность и скорость:** много исправлений по независимым аудитам; скорость генерации примерно как в 0.9.5.

### В 0.9.5
- **Высоты суши:** общий пол суши ниже, горы и хребты немного выше: луга больше не стоят под облаками, а снежные шапки лежат на настоящих горах, а не на холмах. Хребты остаются связными и не распадаются на одиночные вершины.
- **Снежные земли:** в морозном поясе снова горы, хребты и большой разброс высот вместо плоской равнины, с более сухим морозным ядром. **Ледяные шипы** выше (9–17 блоков, редкие гиганты на столбе), и гигантский шип стоит на столбе до самой земли, а не висит в воздухе. На льду у границ чанков не остаётся слоёв снега, из ледяных шипов не льются родники.
- **Глубокий океан и берега:** открытый океан глубокий (абиссальное дно далеко ниже прежней мелкой полки), океанские монументы стоят на настоящем дне. Каменистые берега больше не тянутся вдоль равнин, внутри суши нет запертых «океанов»-прудов.
- **Вулканы по стадиям:** действующие, спящие и потухшие; старые ниже и сильнее разрушены, лес поднимается по их долинам. Конус — не идеальное тело вращения (лопасти, плечи, неровные стороны). На действующем вулкане раскалён один живой поток лавы, старые потоки холодные, с коркой; свежий пепел ложится по ветру. Кальдеры с фестончатым краем, их озеро держит самая низкая седловина. Молодые конусы впитывают дождь — ручьёв на них почти нет, и пещеры на вулканах не открываются.
- **Кратеры и расщелины:** кратеры — простые чаши с неровным контуром и несимметричным выбросом. Расщелины распадаются на наклонённые блоки сбросов со ступенями и рампами. Вулканы, кратеры и расщелины стали немного реже, и их обилие меняется по миру.
- **Вода:** родник начинается в пологой ложбине и расширяется по течению, а не на самой кромке обрыва; меньше странных озёр и водопадов на возвышенностях; чаша под водопадом растёт с размером потока. В замёрзшем ручье вода под кронами елей тоже замерзает, а не остаётся жидкой и не течёт по льду.
- **Пещеры:** наклонный вход в пещеру либо открыт ущельем, либо под кровлей не тоньше 5 блоков: нет тонких нависающих полумесяцев на снежных холмах.
- **Надёжность и скорость:** исправлены редкий сбой при долгой прегенерации и зависший поиск `/locate biome`; чанки генерируются быстрее, мир тот же.

### В 0.9.4
- **Исправлены сбои генерации:** дно долины под очень высоким ледяным пиком могло читать биом из ячейки выше верха мира. В 26.3 участок из-за этого не генерировался никогда (`Exception generating new chunk`) или в ущелье записывался пещерный биом `deep_dark` с травой посреди льда. Ошибка была и в опубликованной 0.9.3. Малое вулканическое жерло могло остановить генерацию своего чанка — исправлено.
- **Крутые горные ручьи** текут в каменной V-образной промоине вместо щели с отвесными стенами в 20 с лишним блоков. Биом реки получают русла от 5 блоков (было от 7), замёрзшая река определяется холодом на высоте самой воды.
- **Меньше деревень, без скоплений:** не ближе ~340 блоков друг к другу (больше нет нескольких деревень на одном лугу), и каждая клетка раскладки получает деревню лишь с шансом 60%: соседние деревни и широкие пустые места чередуются случайно, а не «через столько-то клеток». Дома не строятся на реках, озёрах и море; деревня, центр которой оказался бы на воде, не строится. Улицы через воду — по ванильному правилу, из досок, но только как переход между жилыми частями деревни: тупиковых дощатых пирсов больше нет. Аванпосты разбойников, иглу, храмы джунглей и пустыни, руины троп и наземные разрушенные порталы тоже не ставятся на воду.
- **Дороги между деревнями:** примерно половина деревень соединена с соседней протоптанной дорогой из блоков деревенских улиц (тропа, в пустыне гладкий песчаник); она следует рельефу, обрывается и продолжается, в горы поднимается серпантином или не идёт вовсе, к островным деревням не ведёт. По тропе можно пройти без прыжков выше блока, ручьи она пересекает, а не идёт по их кромке, разрушенные порталы и другие постройки обходит, в лаву не ведёт; в мире с выключенными структурами дорог нет.
- **Мосты** из ванильных блоков там, где дорога встречает реку: упавшее бревно, камни брода, мостки, деревянные и каменные мосты — целые, изношенные и разрушенные. Мост ложится поперёк русла и выводит на оба берега (ступени вниз к низкому берегу, ступень в край высокого), каждый блок изношенного и разрушенного моста держится на опоре, дерево — по биому.
- **Нет лавовых дыр на поверхности:** родные поверхностные лавовые озёра убраны (подземные остались). Вместо них редкие вулканические жерла: в пустыне небольшой вытянутый базальтовый конус с лавой в кратере, в бедлендах — лавовая воронка, уходящая в землю.
- **Горные хребты:** длинные связные хребты с отрогами, перевалами и сквозными долинами вместо одиночных гор посреди поля; одиночные бугры вдали от поясов стали холмами.
- **Шире пустыни:** жаркий пояс примерно вдвое больше; пустыни — большие цельные области с песчаными морями из настоящих дюн (ветер свой у каждого мира), каменистыми плато и останцами.
- **Естественные границы снега и леса:** граница снега и тайги распадается на лопасти и острова и следует рельефу (холмы первыми), а не идёт по линейке.
- **Вулканы и метеоритные кратеры:** редкие вулканические провинции со стратовулканами (редкий гигант до ~300), щитовыми вулканами, кальдерами с озёрами и полями шлаковых конусов; кратеры трёх возрастов, на склоне вырезанные полумесяцем, вокруг свежих — выжженный поваленный лес.
- **Активные вулканы:** треть конусов активна: лавовое озеро с коркой в яме на дне кратера, свежие чёрные потоки лавы, которые стекают по настоящему рельефу (идут по ложбинам и долинам, на ровном растекаются, кончаются лопастями и могут запрудить долину), голый пепел на верхнем конусе, ниже — пояс обгоревших стоящих стволов; на кратере и свежих потоках не лежит снег. На конусе вулкана, в свежем кратере и у расщелины не строятся деревни, аванпосты и храмы.
- **Вулканические острова и подводные горы:** вулканы на морском дне поднимаются голыми вулканическими островами с пляжами (часть активна, с лавовым озером) или остаются под водой подводными горами из базальта и туфа со светящимися жерлами.
- **Расщелины:** пропасти длиной от нескольких сотен блоков до трёх километров и глубиной до 170, не ниже Y8. Их дно идёт по низкой земле вдоль линии, поэтому расщелина, пересекающая гору, разрезает её. Они пересекают и равнины, и горы; внутри сухо, к морю они не выходят; реки и стоки озёр падают в них водопадами в чашу на дне (на морозном севере — ледопадами).
- **Мир глубже и новые пещеры (только новые миры):** дно на Y−112. Уровни ходов, которые то есть, то нет, и наклоняются; губчатые полости, каньоны, колодцы, лабиринты и огромные залы-обрушения с десятками ходов из стен. Входы по-прежнему редкие (земля H ≥ 73).
- **Эскарпы:** полосы обрывов на краях плато и склонах гор, с них реки падают водопадами.
- **Большие водопады:** ручей, дошедший до крутого склона, срывается с его кромки одним водопадом на 12–40 блоков (на длинном склоне — двумя-тремя подряд) в чашу короткого ущелья, а не сбегает по склону перекатами. В замёрзших горах вся струя — ледопад.
- **Мелкие детали деревень** — фонари и клумбы — стоят на земле, а не висят над выровненным склоном.
- **Вода и формы рельефа согласованы:** нет стен морской воды у расщелин и в кратерах и кальдерах ниже уровня моря (замкнутая чаша сухая или со своим озером), нет рва вокруг вулкана, из стен расщелин не льются родники и лава, купола огромных залов сухие и без лавопадов по краю, ниже водопада нет поперечного обрыва на склоне долины.
- **Вулканические острова** получают биомы суши (лес, тайга, пляжи), в том числе для `/locate biome`; кораблекрушения, подводные руины и монументы остаются в воде вокруг них.

### В 0.9.3
- **Реки, озёра и водопады:** модель стока всего ландшафта (направления течения, водосборы, котловины озёр) решает, где течёт вода. Ручьи начинаются в настоящих истоках, сливаются в реки, которые расширяются вниз по течению и выходят к морю широкими долинами; озёра заполняют замкнутые котловины до уровня, проверенного на герметичность по блокам; водопады стоят на настоящих уступах. Модель считается при генерации чанков и не сохраняется: один и тот же сид всегда даёт ту же воду.
- **Форма климата:** пещеры получают климат поверхности над ними, климатические границы извиваются, а не идут прямыми линиями, маленький остров получает климат большей части своей суши.
- **Поиск:** `/locate biome minecraft:river` находит широкие реки (от 7 блоков) примерно в 2 км от игрока с любой высоты и указывает на саму реку.

### В 0.9.2
- **Генерация намного быстрее:** чанки создаются примерно в 4–14 раз быстрее. Выключенные ванильные карверы пещер больше не опрашивают климат ~289 соседних чанков на каждый чанк; блоки мира те же самые.
- **Снеговая линия по высоте:** горные биомы меняются по изолиниям высоты — снежные склоны примерно с Y168, пики с Y212 (в холодных регионах на 25 блоков ниже) при любой эрозии. Снежные склоны и пики больше не стоят рядом с лесом, лугом или вишнёвой рощей на той же высоте, а снежный ельник и снежные склоны — в низких долинах.
- **Тёплые горы:** каменистые пики примерно с Y157, выше — снежные вершины; лес выше скальной вершины не появляется.
- **Логичные морозные регионы:** морозная земля — снежная равнина, снежная тайга или снежный пляж до самой климатической границы: больше нет кольца дождливой тайги и дождливых каменистых берегов вокруг каждого морозного региона и зелёных дождливых ветреных холмов и лесов посреди снежной тайги.
- **Ледники:** ледниковые шапки на высоких холодных плато получают настоящую толщину (до ~18 блоков) под снегом; ледники лежат на настоящей поверхности, а не замуровывают снег и лёд внутрь горных склонов; ели на льду ледника не растут; снег возвращается туда, где убиралась трещина.
- **Океаны:** затонувшие корабли и подводные руины не стоят рядом с монументами; морская трава и kelp проверяют настоящую глубину воды рядом со структурами на дне; нет шва песок/глина между умеренно тёплым и тёплым океаном.
- **Пещеры:** горные пояса на поверхности больше не меняют биомы глубоких пещер (глубокая тьма, серные пещеры); в глубине тот же климат, что у нативной защиты водоносного слоя.
- **Экран отладки:** в F3 есть `FG lookup E` / `FG lookup W` — эрозия и странность, которые реально использует таблица биомов.

### В 0.9.1
- **Огромные снежные массивы:** большие холодные регионы поднимаются в середине хребтами из разных вершин; маленькие снежные регионы остаются холмами.
- **Горные биомы по реальной высоте** во всех горах: внизу лес и луга, выше снежные склоны и ельник, на вершинах ледяные и острые пики.
- **Логичные холодные переходы:** леса и равнины переходят к снежным равнинам через пояс тайги; холодные берега — снежные пляжи; очень влажная морозная земля — снежная тайга, а не дождливая; на прохладных высоких плато у снега растёт горный лес, а не саванна или джунгли.
- **Новые океаны:** абиссальные котловины, желоба, срединные хребты и подводные горы; базальт на вулканических поднятиях, глина в котловинах, осадки слоем в несколько блоков; морская трава, kelp и рифы зависят от света и грунта; подводных структур меньше, монументы стоят на нативных сваях.
- **Берега и гигантские горы:** нет стен по 80 блоков из моря, склоны гигантов мягче, на почти отвесных стенах голая скала вместо почвы.
- **Пещеры:** воронки и винтовые колодцы стоят на настоящих пересечениях двух галерей, размеры заданы в блоках; длинных разломов и колодцев, рассыпанных на замкнутые карманы, больше нет.
- **Деревни:** плавные берега у воды.

### Как устроен генератор

При сборке функции плотности, шумы и правила материалов компилируются в датапак. Во время игры мод управляет лесами, ледниками, водоёмами и дорогами между деревнями. Модель стока задаёт начальный уровень воды. Дальнейшие обновления жидкости выполняет Minecraft.

**Рельеф.** Нативный трёхмерный шум поверхности заменён единой непрерывной оболочкой высоты, поэтому нет висящих островов и нависающих плит. Поверх неё:
- региональные формы: массивы, хребты, плато с широкими предгорьями и редкие провинции гигантских гор, которые поднимаются широкими склонами, а не отвесными стенами;
- огромные снежные массивы в ядрах больших холодных регионов: чем глубже внутри холодной зоны, тем выше горы (маленький снежный регион получает холмы, большой — хребет из разных вершин), с поясами по высоте: снежная равнина и тайга, снежные склоны и ельник, ледяные и острые пики; такие пояса есть во всех горах, поэтому пики больше не стоят рядом с лесом на той же высоте;
- побережья поднимаются вглубь суши под береговым пределом: на прочной породе остаются крутые морские утёсы, мягкие берега пологие, стен по 80 блоков прямо из моря нет;
- спокойные эродированные низины;
- плавный потолок высоты вместо ровного среза.

В болотах низины могут опускаться ниже уровня воды. На крутых травянистых склонах обнажается камень.

**Рельеф по биомам.** Там, где климат выбирает биом, определяемый формой рельефа, высота строится по тем же климатическим полям:
- бедленды — ступенчатые столовые горы с уступами +24/+50/+80 блоков, каньонами и слоистыми терракотовыми обрывами;
- ветреные холмы — настоящие холмы до +44 блоков.

**Климат.** Области температуры и влажности широкие, поэтому биом занимает настоящий регион, а не россыпь пятен. Плавный изгиб границ делает их естественными. С высотой становится холоднее.
- **Экологические ниши:** тропический лес переходит в пустыню только через узкий пояс саванны и сухого леса; болота и мангры остаются у воды; на прохладных высоких плато у снеговой линии растёт горный лес, а не саванна или джунгли; леса и равнины переходят к снежным равнинам через пояс тайги.
- **Крупные и мелкие биомы:** крупные климатические биомы (равнины, леса, тайга, пустыни, океаны, снежные равнины) образуют большие регионы; особые (грибные острова, вишнёвые рощи, бледный сад, ледяные шипы) остаются маленькими и редкими. Климатические зоны очень крупные, поэтому жаркие пустыни и бедленды могут быть в нескольких километрах от спавна — это сделано намеренно, как в реальной географии.

**Пещеры — карстовая система** по образцу реальных известняковых пещер.
- **Три яруса** на уровнях бывших грунтовых вод: верхний около Y6, главный около Y−24, нижний около Y−47.
- **Галереи** идут по двум общим шумам-«планам трещин», поэтому ходы непрерывны и пересекаются. Главные галереи шириной 14–18 блоков переходят в залы 40–60 блоков с куполом и каменными колоннами во всю высоту.
- **Переходы вниз:** колоколообразные провалы на ходах и редкие огромные шахты через все ярусы.
- **Главный ярус:** каньоны «замочная скважина» под полом. **Нижний ярус:** лабиринтные участки и нативные лавовые озёра у самого дна.
- **Редкие входы (около 0,2–0,5 на км²)**, только на сухой земле выше Y73, поэтому вода у моря не встречается с открытой пещерой. Три вида:
  - круглые провальные воронки над пересечением двух галерей;
  - наклонные ходы, начинающиеся открытым ущельем;
  - колодцы на высоких плато, которые вьются вниз, как настоящие глубокие шахты: ствол медленно и неровно закручивается, поэтому короткие отвесы чередуются с уступами вместо одного прямого падения.
- В остальных местах над пещерами не меньше 14 блоков породы. Нативные карверы отключены: это защищает от пещер, выходящих на поверхность, и от зависшей воды.

**Леса.** Климат и рельеф влияют на выбор породы на границах биомов. У поддерживаемых деревьев связанные ветви и корни с ванильной листвой. Для нераспознанных конфигураций деревьев может сохраняться исходный способ размещения.

**Океаны.** Шельф остаётся спокойной равниной с осадками; глубокое дно делится на абиссальные котловины с редкими желобами, сети срединных хребтов с рифтом и одиночные округлые подводные горы разной высоты, поднимающиеся к свету. Хребты и подводные горы — молодая вулканическая порода: на их стенах и вершинах выходит гладкий базальт. В остальных местах на подводных отвесах выходит скала, на склонах — гравий, на ровном дне — песок (тёплые моря), гравий (холодные) и глина, которая собирается в глубоких котловинах; осадки лежат слоем в несколько блоков. Морская трава, kelp и тёплые рифы редеют с глубиной; kelp растёт пятнами-лесами на твёрдом грунте, рифы предпочитают скалу. Затонувших кораблей, руин и монументов меньше; монумент стоит на нативных сваях до самого дна.

**Ледники и айсберги.**
- Горный лёд заполняет холодные защищённые долины, с моренами и трещинами.
- Айсберги следуют непрерывной кривой температуры, без среза на границе океанов.

**Деревни.** Участки плавно вписываются в рельеф, без насыпных дамб над водой; приподнятый участок у воды получает короткий естественный берег вместо отвесного уступа.

### Сборка из исходников

Java 25, Gradle 9.8.2:

```bash
gradle build
```

Если зависимость не скачивается, добавьте `--init-script scripts/central-fallback.init.gradle` (тот же запасной источник, что в CI). JAR появляется в `build/libs`. Сборка компилирует датапак генерации (`src/tool`) и запускает все Java-тесты; опубликованные JAR в `dist/` — образцы для этих тестов. В `src/audit` и `src/smoke` — тестовые наблюдатели для проверок на сервере.

---

License: see [`LICENSE`](LICENSE) and [`NOTICE.md`](NOTICE.md).
