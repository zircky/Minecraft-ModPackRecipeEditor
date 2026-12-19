# Phase 52C — Astral Sorcery offline editor

This follows the [snapshot inventory](PHASE52C_VIEWERS_ASTRAL.md). Use **+ Create**, select a captured Astral serializer and a recipe template, enter an unused ID and confirm the copy. The template supplies the complete JSON including mod-specific properties. Save the recipe and then save the project to persist the draft.

The altar uses a 3×3 crafting grid and a 5×5 relay grid with a reserved center. Both use the same symbol dictionary. Changing a single cell preserves other occurrences of its symbol, including occurrences in the other grid. A symbol is removed only after its last use. The relay center constraint comes from AltarRecipeGrid in Astral Sorcery 2.0.3.59.

## Snapshot B

Offline JavaFX rendered all 188 recipes in the nine Astral serializers from wide.mresnapshot. The test created one copy per serializer through the creation dialog, compared the saved JSON tree with its template, reopened the draft in memory and saved a scalar change through the sidebar. The 34 vanilla crafting recipes from this mod are outside this count.

| Serializer | Recipes |
|---|---:|
| altar_crafting | 94 |
| lumen_crystallization | 27 |
| liquid_starlight | 15 |
| lumen_generation | 14 |
| focal_transmutation | 11 |
| focal_combine | 9 |
| lightwell | 9 |
| liquid_interaction | 6 |
| infusion | 3 |

Complex predicates, block states and modifiers use scoped JSON editing. Lumen identifiers use resource ID fields. Offline checks do not establish native serializer acceptance. Game loading, export and reopening the project from disk were not exercised.

Local evidence under `.manual-tests/astral/` includes `astral.tsv`, `javafx.xml`, `unit.xml`, `altar-codec.txt` and 21 PNG files under `screens/`. The committed AstralRecipeViewTest covers cell edits and resource mutations.
