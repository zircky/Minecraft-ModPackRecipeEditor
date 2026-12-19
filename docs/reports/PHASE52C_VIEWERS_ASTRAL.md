# Phase 52C, checkpoint 2

Offline analysis of B, `live-phase51-mekanism-b/wide.mresnapshot`, Desktop
`faa4e8f8`. No production changes. Local evidence lives in
`.manual-tests/phase52c/`. The temporary JavaFX fixture in `audit/` uses
the registry, tags and recipe payloads from this archive and local preview assets.

## Workstation candidates

[Review table](PHASE52C_MACHINE_CANDIDATES.csv) covers the 168 runtime types
with recipes, including types filtered out of the editor. Each nonempty item ID
exists in B. None of the mappings has been applied. Existence does not prove a
workstation relationship. Multiple machines can serve a category.

| Evidence | Types | Recipes |
|---|---:|---:|
| Same registry ID | 33 | 1,835 |
| Same path with GT tier prefix | 40 | 22,270 |
| Suggested association | 70 | 19,500 |
| No candidate | 25 | 770 |
| Total | 168 | 44,375 |

For generic dynamic layouts, DynamicRecipeEditor.java:141,170–173 tries
the configured item, then the runtime type ID and serializer ID if registered
as items. Otherwise it omits the icon. CreateRecipeView.java:123–135 uses
the catalog for its heading. Its step icons follow action type at lines 248–256.
Dedicated layouts may supply their own icons.

To override a heading, use the [user catalog](../recipe-type-presentation.md).
An entry replaces the entire matching description. Preserve existing layout,
scale and capacity settings you still need. Reload via the Recipes overflow menu.

## Optional Companion extension, proposal only

Local bytecode signatures in `viewer-api.txt` lines 1–9 cover EMI 1.1.24
and JEI 19.76.1.484 for NeoForge 1.21.1. Proposed collection points are
EmiRecipeViews.java:26–30,68–71 and JeiRecipeViews.java:38,72.

1. On the client thread after viewer readiness, query each distinct category once.
   EMI uses `EmiRecipeManager.getWorkstations(category)` and ingredient variants.
   JEI in this build uses `IRecipeManager.createRecipeCatalystLookup(category.getRecipeType()).getItemStack()`.
   Recipe input catalysts and category workstations must stay separate.
2. Send an optional versioned table keyed by viewer and category ID with item IDs
   and variant data. Join existing recipe observations by category and backing ID.
   Keep missing or ambiguous links explicit. Avoid duplicating stacks per recipe.
3. Keep explicit configuration first. Prefer a unique matching viewer item before
   the existing ID fallback. Show multiple candidates for review on disagreement.
   Store per snapshot and support clients that do not advertise the capability.
4. Estimated NeoForge effort is 3–5 developer days including both viewer adapters,
   snapshot compatibility, UI and comparison tests. No runtime measurements.

## Astral Sorcery 2.0.3

222 recipe IDs use the mod namespace. 34 use minecraft:crafting and are outside
the 188 custom recipes below. The temporary audit invokes RecipeBrowserView.select
and editingStatus for every custom recipe. See RecipeBrowserView.java:1528–1551,
2021–2040 and InferredRecipeSlots.java:76–86,233–261. Evidence files are
`astral.jsonl` (payload), `astral.tsv` (ID, serializer, badge, visible tiles,
active tiles and inferred paths), `audit.log` and `screens/astralsorcery-*.png`.

| Type | Recipes | Filled slots | Visible data and omissions |
|---|---:|---:|---|
| altar_crafting | 94 | 94 | Only outputs. Missing grid.key, pattern, relay_pattern and auxiliary requirements |
| focal_combine | 9 | 26 | 17 inputs and 9 outputs. Constellation and duration are properties |
| focal_transmutation | 11 | 0 | Fields only. Input predicates, display stacks and weighted output_states are not slots |
| infusion | 3 | 9 | Item, fluid ID and result. Consumption probability is a property |
| lightwell | 9 | 9 | Only input. generated_fluid is missing as an output |
| liquid_interaction | 6 | 6 | Result only. Missing reactant_a and reactant_b with nested fluid and amount |
| liquid_starlight | 15 | 15 | Only input. other_inputs and output_modifiers are not visualized as slots |
| lumen_crystallization | 27 | 27 | Component input. Missing lumen_to_crystallize and amount as a visual resource |
| lumen_generation | 14 | 19 | Inputs only. Lumen combinations and produced_lumen are not projected |

The browser reports DYNAMIC_EDITABLE for 177 recipes in eight types and
FIELDS_ONLY for 11 in one type. All 205 inferred references have LOW roles.
The 233 active tiles include 28 virtual additions for focal_combine.
The status tests whether at least one slot can be changed. It cannot establish
complete coverage or serializer acceptance. No mutations were performed.

All 94 altars have a 3×3 main pattern, 37 also use nonblank relay positions.
The four tiers have 48 illumination, 27 luminance, 15 resonance and 4 radiance
recipes. Nonempty requirements overlap across 34 additional-input, 25 fluid,
13 lumen and one starlight recipe. A single icon for all tiers is provisional.
For marble_bricks, four marble_raw inputs are encoded by one key used four
times. The current UI shows only the four resulting bricks. No Astral editor
changes are included.
