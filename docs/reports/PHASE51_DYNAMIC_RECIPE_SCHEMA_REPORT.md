# Phase 51 — Dynamic recipe schemas

**Status:** Partial implementation. The Twilight Forest serializer was verified in NeoForge GameTest.

## Architecture

```text
Runtime registry + loaded codec JSON / matching Forge datapack JSON
  → Instance-scoped Runtime Snapshot
  → RuntimeRecipeCatalog → DynamicRecipeSchemas
  → Existing recipe browser → DynamicRecipeEditor
  → Authenticated Companion serializer check
  → RecipeEditorService + ChangeSet → Existing JSON exporters
```

The previous investigation identified three independent gates. Runtime projections depended on known adapters, the creation picker offered unknown serializers without templates, and modded export required a declared schema. The current code resolves a specialized projection before trying runtime JSON (`desktop-ui/src/main/java/dev/recipeeditor/ui/RuntimeRecipeCatalog.java:94`), adds observed examples to creation (`desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeBrowserView.java:1253`), and checks exact runtime validation before export (`exporters/src/main/java/dev/recipeeditor/exporters/ModdedExportSupport.java:14`). Vanilla and GregTech retain their specialized paths.

## Changed components

| Area | Files |
| --- | --- |
| Protocol | `MessageType`, `SnapshotProvider`, `ReadOnlyCompanionServer`, `CompanionConnectionService` |
| Minecraft | `ForgeSnapshotProvider`, `NeoForgeSnapshotProvider`, NeoForge `RegistryCollector` |
| Runtime catalog | `RuntimeRecipeCatalog`, `DynamicRecipeSchemas`, `MainWindow`, `RuntimeIntegrationView` |
| Editing | `RecipeBrowserView`, `RecipeEditorSidebar`, `DynamicRecipeEditor`, `DynamicRecipeSource`, `RecipeValidator`, `RecipeEditorService` |
| Export | `ModdedExportSupport` uses the existing Datapack JSON, KubeJS JSON and compatible KubeJS JavaScript paths |
| Tests | `CompanionConnectionServiceTest`, `ModdedRuntimeReconciliationTest`, `Minecraft1211DatapackTest` |

The game-side request checks the captured snapshot ID and generation. It calls the NeoForge codec or the registered Forge serializer on the game thread. The request does not register recipes or run a datapack reload. Validation proof accompanies the replacement provenance and is bound to the exact JSON, recipe ID and modpack scope. No schema or protocol version migration is required. Use the `recipe-validation-v1` capability to detect the new optional request.

The structured editor supports primitives, nested objects and arrays. It reuses the existing item/fluid pickers and renders editable slots with the shared recipe layout when the source explicitly describes resource groups. Slot addresses refer to the original array indices even when an ambiguous element was omitted from the visual layout. Machine slot roles, enumerations, chances, constraints and ingredient consumption are not inferred from arbitrary field names. NeoForge codec keys are advisory. Forge datapack examples can seed new recipes even when the effective runtime definition cannot be reconstructed safely.

## Evidence

- A copied SQLite snapshot from Minecraft 1.21.1 opened without Minecraft. The snapshot had 35,338 recipes, 75 observed manager types, 120 observed serializer IDs and 122 descriptors in the combined registry catalog.
- The offline run produced 35,304 visible recipes, 15 template serializers and 75 dynamic authoring candidates before live validation. These are additional candidates from the new path. The previous dynamic codec-authoring path had zero. Specialized coverage is separate.
- The isolated run built the catalog in 27,941 ms. A synthetic doubling of the real snapshot to 70,676 recipes built the catalog in 61,388 ms and produced 150 dynamic bases. Both runs used an empty static index. These timings describe catalog construction and exclude JavaFX rendering.
- An example from the real snapshot was `twilightforest:relinquish_keepsakes` with serializer `twilightforest:uncrafting`. Its observed structure includes numeric `cost`, item reference `input` and nested `key` and `pattern`. There is no dedicated uncrafting adapter in the editor.
- Unit tests verified an unknown fixture serializer, exact nested JSON in generated datapack output, a rejection after editing the validated payload, a rejection when moving to another instance, and valid and invalid responses over the Companion test transport. The export fixture produced `custom_recipes/data/test/recipe/dynamic/fixture.json` for `fixture:press`, preserving `minecraft:custom_data` and the unknown `opaque` object.
- An isolated Minecraft 1.21.1 client with NeoForge 21.1.268 and Companion 0.3.0 negotiated protocol 1 and advertised `recipe-validation-v1`. The full modpack snapshot timed out while collecting localized registry presentation.
- A headless NeoForge GameTest loaded Twilight Forest 4.8.3345 and called the Companion validation provider on an actual registered serializer. It accepted an uncrafting payload with `cost: 1`, rejected `"invalid"`, and checked that the candidate ID remained absent from the running recipe manager.
- The desktop project service saved and reopened the validated recipe in project format 1. Export generated `custom_recipes/data/phase51/recipe/new_uncrafting.json` and `pack.mcmeta`.
- A second NeoForge GameTest loaded the exported JSON as `phase51:new_uncrafting`, confirmed `cost: 1` and the original ingredient mapping, accepted a second draft with `cost: 2` and rejected an invalid string. The tests used the actual Twilight Forest JAR. Packaged worlds outside the test copy were untouched.
- A final GameTest used an authenticated Companion listener against the running server. Desktop synchronized 3,715 registry records, 1,028 tags and 1,832 recipes in 9,170 ms. It found 38 registry descriptors and 14 dynamic codec example serializers. The live socket accepted `phase51:uncrafting/test_copy` with `cost: 2`, rejected the string value, and produced the second datapack export. The GameTest and Desktop client both exited successfully.

| Capability | Evidence |
| --- | --- |
| View | 122 discovered descriptors. A descriptor may represent an empty registration. |
| Edit | 75 dynamic draft bases covering the 15 template serializers in the offline run. |
| Create | 15 dynamic serializers exposed as template candidates in the offline run. |
| Validate | The authenticated connection accepted and rejected drafts through the registered Twilight Forest serializer on NeoForge. Forge GameTest exercised the registered Vanilla shapeless serializer through the Companion provider. |
| Export | Datapack fixture passed and Minecraft loaded the exported Twilight Forest recipe. KubeJS data JSON and JavaScript both loaded in NeoForge GameTest. |

Candidate counts come from the copied snapshot. Live validation and the three export formats were verified for one dynamic serializer, `twilightforest:uncrafting`. An exhaustive live capability count for that modpack is `RUNTIME_NOT_VERIFIED`.

## Verification and limits

- `gradlew.bat clean build --offline --max-workers=2` and the separate `gradlew.bat test --offline --max-workers=2` passed after the offline draft change. Unit and integration reports contained 743 cases with zero failures and two skips. Architecture check passed for all 12 modules.
- The first standard configuration-cache build reported execution-time Gradle script and Project references. Generation tasks now capture their output providers, verification suites capture their test inputs, and the architecture check operates on the captured dependency graph.
- Forge 1.20.1 Companion 0.2.0 passed the standalone build and reobfuscation. NeoForge 1.21.1 Companion 0.3.0 passed the standalone build.
- A Forge 47.4.10 GameTest passed on Minecraft 1.20.1. The real `minecraft:crafting_shapeless` serializer accepted a valid draft, rejected an empty ingredient array with `No ingredients for shapeless recipe`, and left the validation-only ID absent from the recipe manager. Third-party serializers and the full Forge Companion exchange remain `RUNTIME_NOT_VERIFIED` on Forge.
- At the time of this report, Desktop remained at 1.20.0-alpha because the complete Phase 51 acceptance criteria had not been reached. The final Phase 51B release is 1.21.0-alpha.
- Still open: full client snapshot synchronization on the large modpack, full semantic forms for arbitrary scripts and dynamic mechanics, JEI/EMI metadata, and interactive performance measurements on large projects. Offline snapshots support browsing and editing. Use Save draft without export, then Save Project, to persist an unvalidated draft. Save recipe checks the stored revision and unlocks export after successful game validation.
- The mod serializer can verify decoding, including supported registry references and encoded value constraints. Gameplay rules implemented outside the serializer, including recipe behavior derived from scripts or external state, require separate evidence. Empty registrations remain discoverable, with no template-based creation until a trustworthy payload is available.


## Offline drafts and KubeJS loading

- Pending drafts are stored by the existing project format and can be reopened, revised or duplicated. Duplicates get a new ID and pending state. Project storage proof does not carry over to a different revision or ID.
- Datapack, KubeJS JavaScript and KubeJS data exporters refuse a pending draft with an explicit validation reason. A matching runtime proof enables the compatible exporter.
- NeoForge 21.1.268 with KubeJS `2101.7.2-build.381` and Twilight Forest `4.8.3345` loaded both Desktop-generated files in GameTest. The recipe manager contained `phase51:kube_script` from `event.custom` and `phase51:kube_data` from the generated JSON. Both retained the ingredient mapping and `cost: 1`. KubeJS reported zero failed recipes.
