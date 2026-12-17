# Phase 52B presentation checks

The baseline is `0cc04b38`. Paths below are relative to
`desktop-ui/src/main/java/dev/recipeeditor/ui` unless marked as tests.

| Area | Before | After |
|---|---|---|
| Slot rendering and virtual positions | DynamicRecipeEditor.java:104 | DynamicRecipeEditor.java:129–197, DynamicSlotProfile.java:16,147 |
| Add, clear and validate | DynamicRecipeEditor.java:255, RecipeEditorSidebar.java:980 | DynamicRecipeEditor.java:332–402, DynamicSlotProfile.java:127,190, RecipeEditorSidebar.java:996–1026 |
| Configured layout | ProcessingRecipeLayoutView.java:79 | ProcessingRecipeLayoutView.java:80–100, RecipeLayoutRenderer.java:163 |
| Machine and result in the draft | DynamicRecipeEditor.java:86 | DynamicRecipeEditor.java:97–111,158–171 |
| Browser result and title | RecipeBrowserView.java:1699,1799,1951 | RecipeBrowserView.java:1699,1806,1959,1986, RecipeDisplayNameResolver.java:62, ResourcePreview.java:74 |
| Chance display and conversion | RecipeSlotView.java:168, IngredientPicker.java:31 | RecipeSlotView.java:168, IngredientPicker.java:32–55, SlotChance.java:8, DynamicSlotProfile.java:109 |
| Offline capture | Phase52OfflineSlotTest.java:141 (test) | Phase52OfflineSlotTest.java:147–260 (test), DynamicSlotProfileTest.java:20 (test) |

## Scope and results

The offline scan reads 44,375 recipe payloads in the saved B archive
`live-phase51-mekanism-b/wide.mresnapshot`. The UI fixture selects the example
serializers and additional picker controls, including one GT assembler recipe.
It uses the later B registry from `live-r11-chemical-e2e/live-project-scope.mresnapshot`
for chemicals, saved previews and local mod assets. No live validation ran.

* No automatic implicit fluid matches. Three Coke Oven recipes use the configured
  creosote mapping. The amount dialog changes 500 to 750 mB without editing the other keys.
* Bottling Machine shows three item inputs, three item outputs and one fluid input.
  The offline check adds the third result and clears it, comparing the complete
  JSON tree against the original. Unit tests cover the singular input transition.
* Vat Fermenting uses `left_reagent` (enderio:seeds), `input` (minecraft:water tag,
  1,000 mB), `right_reagent` (enderio:crops), arrow and `output`
  (enderio:fluid_hootch_still, 250 mB).
* The [distribution](PHASE52B_CHANCE.md) covers 12,685 values in 10,402 recipes.
  Of 49 serializers, 31 pass the fraction heuristic and 18 have unknown scale.
  These are data classifications. They do not override specialized GT controls.
  The Create picker writes 25% as 0.25. Mineral Mix shows six chance badges.
* The chemical result uses a flask glyph because the registry supplies no sprites.
  An unresolved resource or tag can still show a label. In the full-window
  captures other rows may still have pending icons.

Local PNGs are in `.manual-tests/phase52b/screens/final/`. Files ending in
`-browser.png` include the Result column. Companion and viewer data are unchanged.
