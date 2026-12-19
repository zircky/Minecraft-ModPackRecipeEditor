# Phase 52D live recipe verification

On 2026-12-19, the test ran against a temporary copy of the B world through Prism, Minecraft 1.21.1 NeoForge and Companion 0.3.6. The test used the editor services, including the grid edit helpers and GT slot editor, on the Phase 52C compiled classes. It did not automate pointer clicks or run a packaged 1.22 installer. The final Desktop catalog and offline fallback have separate tests.

The first run timed out during registry collection at the standard 300-second deadline. It restored B before retrying. The retry lowered render distance to 2, simulation distance to 5 and the frame cap to 45. Only the test client's base collection deadline was extended to 900 seconds. Both successful collections finished within the original deadline at 122.123 and 96.251 seconds. All launches temporarily disabled pausing on focus loss. The retry used two launches to reload the same world after installing the exported datapack.

The test changed the same eight IDs, called VALIDATE_RECIPE for each, saved and reread the project, generated Datapack JSON and reloaded the test world. Both snapshots contained 44,375 recipes. For these eight IDs the game accepted all eight changes and the decoded JSON matched the exports after excluding any loader-only conditions. No in-game crafting or KubeJS export was tested.

| Recipe ID | Change | Serializer | Readback |
| --- | --- | --- | --- |
| `immersiveengineering:bottling/grindingdisk` | Added iron nugget as third result | OK | Match |
| `immersiveengineering:cokeoven/coke` | Creosote 500 to 750 | OK | Match |
| `enderio:fermenting/fluid_hootch_still` | Right reagent from `enderio:crops` to `c:dusts/redstone` | OK | Match |
| `create:mechanical_crafting/crushing_wheel` | Center cell from stone tag to diamond | OK | Match |
| `create:sequenced_assembly/precision_mechanism` | Weight 120 to 135 and loops 5 to 6 | OK | Match |
| `astralsorcery:altar/altar_luminance` | Center emerald and upper-left relay diamond | OK | Match |
| `immersiveengineering:mineral/alluvial_sift` | First two ore chances from 20/40 to 25/35 percent | OK | Match |
| `gtceu:assembler/assemble_nether_bricks_into_wall` | Output count 1 to 2 | OK | Match |

Local evidence is in `.manual-tests/phase51-jei/live-phase52d-retry/`. See `prepare-collection.log:228–251`, `readback-latest.log:691`, `readback-collection.log:175–186`, `comparison.tsv` and `orchestration.log:20`. Both inventories had the same SHA-256 digest. The launcher script verified restoration of 98 mod files, one Companion config file and options.txt. The failed run is recorded separately in `live-phase52d/prepare-collection.log:10`.
