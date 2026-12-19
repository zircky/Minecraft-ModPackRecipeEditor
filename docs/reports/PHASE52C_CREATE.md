# Phase 52C, checkpoint 1

Base branch `phase-52b-presentation`, commit `f82e7420ab1010f935a613d26a05871d1cebe119`.
The paths below use the package `dev.recipeeditor.ui` in Desktop.

| Area | Baseline | Current |
|---|---|---|
| Catalog and precedence | RecipeTypePresentation.java:22,32,65,103 | RecipeTypePresentation.java:22–52,71,85,123 and recipe-type-presentation.json:14–15 |
| Reload and warnings | RecipeBrowserView.java:234 | RecipeBrowserView.java:234–252 |
| Zero-only samples | DynamicSlotProfile.java:101,113 | DynamicSlotProfile.java:101,113–114 and SlotChance.java:25 |
| Clear hint | RecipeSlotView.java:125,189 | RecipeSlotView.java:127,192–194 |
| Shared grid | ShapedCraftingEditorView.java:24–34 | ShapedCraftingEditorView.java:25–40 and CreateRecipeView.java:49–116 |
| Sequence and picker | DynamicRecipeEditor.java:133 | DynamicRecipeEditor.java:142, CreateRecipeView.java:137–278 and SlotCapabilityChecks.java:146 |
| Draft validation | RecipeEditorSidebar.java:998 | RecipeEditorSidebar.java:1002 and RecipeBrowserView.java:2021 |
| Offline tests | Phase52OfflineSlotTest.java:63,176 | Phase52OfflineSlotTest.java:63,180–209,269–284 and CreatePresentationTest.java:9,27,40 |

## Saved B snapshot

The source is `live-phase51-mekanism-b/wide.mresnapshot`. Local evidence under
`.manual-tests/phase52c/` includes the seven selected payloads in `examples.jsonl`,
bytecode excerpts in `create-codec.txt`, and JavaFX node captures in `screens/`.
The capture fixture uses saved B registries and cached item previews.

* Four mechanical recipes contain `type`, `category`, `pattern`, `key`, `result`,
  `accept_mirrored` and optional `show_notification`. Rows contain single-character
  symbols or spaces. Key values are item or tag objects. Results have an ID and count.
  The grid grows at its right or bottom edge. Shrinking discards that edge.
  Create 6.0.10 calls `ShapedRecipePattern.setCraftingSize(9, 9)` in AllRecipeTypes.
* Three assembly recipes contain `ingredient`, `transitional_item`, `sequence`,
  `results`, `type` and optional `loops`. Each step has a type, ingredients and
  results. The first ingredient can contain alternatives. Sturdy Sheet consumes
  500 mB of lava through a NeoForge single fluid ingredient.
* The nine steps comprise five deploying, three pressing and one filling.
  Cutting has a mapping test only. The editor leaves step count and order fixed.
* Create defaults both missing weight and missing loop count to one. Precision
  Mechanism has five loops, three deployers and nine outcomes with weights
  120, 8, 8, 5, 3, 2, 2, 1, 1. Changing 120 to 30 changes the probability from
  120/150 to 30/60. The weight input preserves the other eight outcomes.

No Minecraft session ran. The connected validator path uses the existing draft
validation callback. Actual acceptance by the installed serializers is unverified.
