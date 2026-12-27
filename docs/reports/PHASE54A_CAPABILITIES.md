# Phase 54A — проверка возможностей

Основа `origin/master` — `5bb7c704ca0882572ad6b194a173ed1e6d18405b`. В `1a2e3c9b` перенесены изменения двух коммитов 53E (`7858d947`, `38fa166e`) без слияния веток. Изменения 53D в эту ветку не переносились. Версии Desktop и протокола сохранены.

## [Подтверждено] Локальные JAR

По одному файлу на каждое уникальное имя JAR в папках mods. Сигнатуры проверены через `javap -public` и Java 21 через `Class.forName(name, false, loader)` с изолированным загрузчиком на JAR, локальными mapped-зависимостями, Forge 47.4.10, NeoForge 21.1.268 и LDLib. Члены Material, MaterialEntry и UnificationEntry проверены через reflection. Публичные поля реестров проверены по байткоду. Реестры не инициализировались. Локальные файлы проверки находятся в `.manual-tests/phase54a/` (дампы javap, `Api.java`, `reflection-mapped.log`).

| JAR | Реестр | ID материала | Связь с формой | TagPrefix |
|---|---|---|---|---|
| gtceu-1.20.1-1.2.1.jar | materialManager | getResourceLocation | UnificationEntry (поля) | name |
| gtceu-1.20.1-1.4.0.jar | materialManager | getResourceLocation | UnificationEntry (поля) | name |
| gtceu-1.20.1-1.4.6.jar | materialManager | getResourceLocation | UnificationEntry (поля) | name |
| gtceu-1.20.1-1.5.4.jar | materialManager | getResourceLocation | UnificationEntry (поля) | name |
| gtceu-1.20.1-1.6.1.jar | materialManager | getResourceLocation | UnificationEntry (поля) | name |
| gtceu-1.20.1-1.6.3.jar | materialManager | getResourceLocation | UnificationEntry (поля) | name |
| gtceu-1.20.1-1.6.4.jar | materialManager | getResourceLocation | UnificationEntry (поля) | name |
| gtceu-1.20.1-7.0.0-SNAPSHOT+20250706-154755-23a5f2a.jar | materialManager | getResourceLocation | MaterialEntry (методы) | name |
| gtceu-1.20.1-7.1.3.jar | materialManager | getResourceLocation | MaterialEntry (методы) | name |
| gtceu-1.20.1-7.1.4.jar | materialManager | getResourceLocation | MaterialEntry (методы) | name |
| gtceu-1.20.1-7.4.1.jar | materialManager | getResourceLocation | MaterialEntry (методы) | name |
| gtceu-1.20.1-7.5.2.jar | materialManager | getResourceLocation | MaterialEntry (методы) | name |
| gtceu-1.20.1-7.5.3.jar | materialManager | getResourceLocation | MaterialEntry (методы) | name |
| gtceu-1.20.1-8.0.0-SNAPSHOT+20261104-224207-e24b238.jar | MATERIALS | getID / getResourceLocation | MaterialEntry (методы) | id() / name |
| gtceu-1.21.1-8.0.0-SNAPSHOT+20261204-083837-d49b430.jar | MATERIALS | getResourceLocation | MaterialEntry (методы) | id() / name |

## Границы проверки

- **[Подтверждено]** Пробы выбирают реестр, метод ID и способ доступа к форме независимо. В Runtime показаны количество и причины ошибок. `VERIFIED_VERSION` обозначает совпадение с известной версией при успешно завершившихся пробах. Другой хеш SNAPSHOT проходит те же пробы и получает `PROBED_COMPATIBLE`. Сбой необязательного API не удаляет базовый материал. Отказ чтения данных отображается отдельно от Retry для viewer.
- **[Подтверждено]** При открытии GT учитываются версия и загрузчик проекта и снимка. Для незнакомого Forge требуется сверка числа элементов по всем четырём группам, для NeoForge — полные согласованные данные кодека. Для старых черновиков сохранено прежнее имя источника. Строгие ограничения остаются у нативных скриптов, создания без образца и миграции, зависящих от известных контрактов. При неизвестной сборке KubeJS той же линии для допустимых операций JSON выдаётся предупреждение. Удаление рецепта обычным JSON недоступно.
- **[Неподтверждено] RUNTIME_NOT_VERIFIED.** Игра не запускалась. Для ручной проверки подключить соответствующий Companion, выполнить Collect All, проверить Materials, связи предметов и жидкостей, Runtime → Diagnostics, перезапуск офлайн, предупреждения мастера экспорта. На NeoForge дополнительно проверить иконки Ender IO, milk и химические ресурсы. Повторить с другим хешем GT и с отключённым GT.

## [Подтверждено] Сборка и тесты

- `gradlew.bat --offline --no-configuration-cache build --max-workers=3 --continue` — BUILD SUCCESSFUL, 3 мин 27 с. В XML основного проекта 864 теста, 861 успешный, 3 пропуска, ошибок нет. Часть задач переиспользована Gradle. Лог в `.manual-tests/phase54a/build.log`.
- Отдельный `stageCompanion` — BUILD SUCCESSFUL, 1 мин 33 с, два теста NeoForge, у вложенного Forge нет собственных тестов. Общие подставные классы проверяются в `MaterialApiTest.java:61–109`. Проверки другого хеша, неполного кодека и расхождения числа слотов находятся в `GregTech8RuntimeCatalogTest.java:45–51` и `GregTechRecipeVisualizationTest.java:106–118`. Предупреждение JSON проверяет `ManualExportFormatSelectionTest.java:138–142`.
- Пропуски — проверки символических ссылок в ExportFileWriterTest и ModScannerTest, опциональный Phase52OfflineSlotTest без MRE_PHASE52_SNAPSHOT и MRE_PHASE52_CHEMICALS. Сборка не подтверждает поведение в мире.

## Каталог Companion

JAR собраны на ревизии `15462855`. SHA-256 сверены с файлом `build/distributions/companion/companion-manifest.json` (генерируемый каталог).

- `forge/1.20.1/mre_companion-forge-1.20.1-0.2.2.jar` — `3465b6a030e023d1c09150612ac2514cbf643c32a721d173bf9ba8c9e0a8cd62`
- `neoforge/1.21.1/mre_companion-neoforge-1.21.1-0.3.8.jar` — `edaba95bec22d112b39f0f2f6e9fe3cd2ae4cecebe69e9a06997d569cec50f4e`

## Файлы и строки относительно основы

Начало каждого изменённого участка по `git diff -U0 5bb7c704`. Символ + обозначает вставку, − обозначает удаление. Сам отчёт добавлен отдельно.

| Файл | Строки до → после |
|---|---|
| [CHANGELOG.md](../../CHANGELOG.md) | + → 5, + → 13, + → 21 |
| [companion-client/src/main/java/dev/recipeeditor/companionclient/SnapshotLifecycle.java](../../companion-client/src/main/java/dev/recipeeditor/companionclient/SnapshotLifecycle.java) | 56 → 56 |
| [companion-protocol/src/main/java/dev/recipeeditor/companionprotocol/RuntimeData.java](../../companion-protocol/src/main/java/dev/recipeeditor/companionprotocol/RuntimeData.java) | + → 268 |
| [companion-server/src/main/java/dev/recipeeditor/companionserver/MaterialApi.java](../../companion-server/src/main/java/dev/recipeeditor/companionserver/MaterialApi.java) | + → 1 |
| [companion-server/src/main/java/dev/recipeeditor/companionserver/MaterialCollector.java](../../companion-server/src/main/java/dev/recipeeditor/companionserver/MaterialCollector.java) | + → 1 |
| [companion-server/src/test/java/dev/recipeeditor/companionserver/MaterialApiTest.java](../../companion-server/src/test/java/dev/recipeeditor/companionserver/MaterialApiTest.java) | + → 1 |
| [desktop-ui/src/main/java/dev/recipeeditor/ui/DynamicRecipeEditor.java](../../desktop-ui/src/main/java/dev/recipeeditor/ui/DynamicRecipeEditor.java) | + → 142, 168 → 183 |
| [desktop-ui/src/main/java/dev/recipeeditor/ui/GregTechMachineSlots.java](../../desktop-ui/src/main/java/dev/recipeeditor/ui/GregTechMachineSlots.java) | 41 → 41, + → 48, 49 → 57, 62 → 70 |
| [desktop-ui/src/main/java/dev/recipeeditor/ui/GregTechRecipeEditorProvider.java](../../desktop-ui/src/main/java/dev/recipeeditor/ui/GregTechRecipeEditorProvider.java) | 29 → 29, 158 → 158, 219 → 219 |
| [desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeBrowserView.java](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeBrowserView.java) | 1501 → 1501, 1524 → 1524 |
| [desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeEditorSidebar.java](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeEditorSidebar.java) | 1072 → 1072, 1291 → 1291 |
| [desktop-ui/src/main/java/dev/recipeeditor/ui/ResourceBrowserViewModel.java](../../desktop-ui/src/main/java/dev/recipeeditor/ui/ResourceBrowserViewModel.java) | + → 112, 187 → 188 |
| [desktop-ui/src/main/java/dev/recipeeditor/ui/ResourcePreview.java](../../desktop-ui/src/main/java/dev/recipeeditor/ui/ResourcePreview.java) | + → 36, + → 90 |
| [desktop-ui/src/main/java/dev/recipeeditor/ui/RuntimeIntegrationView.java](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RuntimeIntegrationView.java) | 1289 → 1289, 1297 → 1308 |
| [desktop-ui/src/main/java/dev/recipeeditor/ui/RuntimeRecipeCatalog.java](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RuntimeRecipeCatalog.java) | 92 → 92, 124 → 126, 126 → 128, 141 → 143, 369 → 371, 394 → 396, 407 → 409, 409 → 411 |
| [desktop-ui/src/test/java/dev/recipeeditor/ui/FluidChemicalBrowserTest.java](../../desktop-ui/src/test/java/dev/recipeeditor/ui/FluidChemicalBrowserTest.java) | + → 24 |
| [desktop-ui/src/test/java/dev/recipeeditor/ui/GregTech8RuntimeCatalogTest.java](../../desktop-ui/src/test/java/dev/recipeeditor/ui/GregTech8RuntimeCatalogTest.java) | + → 42, 65 → 75 |
| [desktop-ui/src/test/java/dev/recipeeditor/ui/GregTechNativeLayoutTest.java](../../desktop-ui/src/test/java/dev/recipeeditor/ui/GregTechNativeLayoutTest.java) | 132 → 132 |
| [desktop-ui/src/test/java/dev/recipeeditor/ui/GregTechRecipeVisualizationTest.java](../../desktop-ui/src/test/java/dev/recipeeditor/ui/GregTechRecipeVisualizationTest.java) | + → 106 |
| [desktop-ui/src/test/java/dev/recipeeditor/ui/RecipeIngredientPreviewResolverTest.java](../../desktop-ui/src/test/java/dev/recipeeditor/ui/RecipeIngredientPreviewResolverTest.java) | + → 40 |
| [desktop-ui/src/test/java/dev/recipeeditor/ui/StillFrameTest.java](../../desktop-ui/src/test/java/dev/recipeeditor/ui/StillFrameTest.java) | + → 1 |
| [docs/reports/PHASE53E_ENDER_IO.md](../../docs/reports/PHASE53E_ENDER_IO.md) | + → 1 |
| [docs/reports/PHASE53E_LAMP_VARIANTS.tsv](../../docs/reports/PHASE53E_LAMP_VARIANTS.tsv) | + → 1 |
| [docs/reports/PHASE53E_LIVE.md](../../docs/reports/PHASE53E_LIVE.md) | + → 1 |
| [docs/reports/PHASE53E_RENDER_RESULTS.tsv](../../docs/reports/PHASE53E_RENDER_RESULTS.tsv) | + → 1 |
| [exporters/src/main/java/dev/recipeeditor/exporters/ExportPlanner.java](../../exporters/src/main/java/dev/recipeeditor/exporters/ExportPlanner.java) | + → 92 |
| [exporters/src/main/java/dev/recipeeditor/exporters/GregTech8Export.java](../../exporters/src/main/java/dev/recipeeditor/exporters/GregTech8Export.java) | 26 → 26, + → 77 |
| [exporters/src/main/java/dev/recipeeditor/exporters/KubeJsCompatibility.java](../../exporters/src/main/java/dev/recipeeditor/exporters/KubeJsCompatibility.java) | 33 → 33 |
| [exporters/src/main/java/dev/recipeeditor/exporters/KubeJsDataExporter.java](../../exporters/src/main/java/dev/recipeeditor/exporters/KubeJsDataExporter.java) | 26 → 26 |
| [exporters/src/main/java/dev/recipeeditor/exporters/KubeJsJavaScriptExporter.java](../../exporters/src/main/java/dev/recipeeditor/exporters/KubeJsJavaScriptExporter.java) | 29 → 29 |
| [exporters/src/test/java/dev/recipeeditor/exporters/ManualExportFormatSelectionTest.java](../../exporters/src/test/java/dev/recipeeditor/exporters/ManualExportFormatSelectionTest.java) | + → 138 |
| [gradle.properties](../../gradle.properties) | 5 → 5 |
| [integrations/src/main/java/dev/recipeeditor/integrations/ModdedRecipeSchema.java](../../integrations/src/main/java/dev/recipeeditor/integrations/ModdedRecipeSchema.java) | 47 → 47, 63 → 63, 138 → 144 |
| [integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTech8Profile.java](../../integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTech8Profile.java) | 19 → 19, 23 → 32, 32 → 41, + → 61 |
| [integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechConditions.java](../../integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechConditions.java) | 53 → 53, 130 → 136 |
| [integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechIntegration.java](../../integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechIntegration.java) | + → 15, 18 → 30, 30 → 42, 44 → 56 |
| [integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechMachineCatalog.java](../../integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechMachineCatalog.java) | 88 → 88 |
| [integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechPresentation.java](../../integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechPresentation.java) | + → 82, 83 → 84 |
| [integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechRuntimeDraft.java](../../integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechRuntimeDraft.java) | + → 11, 18 → 22, + → 26 |
| [integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechSlotChance.java](../../integrations/src/main/java/dev/recipeeditor/integrations/gregtech/GregTechSlotChance.java) | 24 → 24 |
| [integrations/src/test/java/dev/recipeeditor/integrations/gregtech/GregTechSlotChanceTest.java](../../integrations/src/test/java/dev/recipeeditor/integrations/gregtech/GregTechSlotChanceTest.java) | 61 → 61 |
| [minecraft-companions/forge-1.20.1/src/main/java/dev/recipeeditor/forge/GregTechMaterialCollector.java](../../minecraft-companions/forge-1.20.1/src/main/java/dev/recipeeditor/forge/GregTechMaterialCollector.java) | 10 → 10, 14 → 14, 31 → 21, 58 → 24, 66 → 29, 79 → 34, 107 → 40, 152 → 44, 165 → −, 170 → 51, 176 → − |
| [minecraft-companions/forge-1.20.1/src/main/java/dev/recipeeditor/forge/GregTechRuntimeRecipeAdapter.java](../../minecraft-companions/forge-1.20.1/src/main/java/dev/recipeeditor/forge/GregTechRuntimeRecipeAdapter.java) | 30 → −, 36 → 34, + → 56, 166 → 193 |
| [minecraft-companions/forge-1.20.1/src/main/java/dev/recipeeditor/forge/ModdedRecipeObservation.java](../../minecraft-companions/forge-1.20.1/src/main/java/dev/recipeeditor/forge/ModdedRecipeObservation.java) | 13 → −, 19 → 18, 30 → 29, 48 → 43 |
| [minecraft-companions/forge-1.20.1/src/main/java/dev/recipeeditor/forge/RuntimeRecipeScanner.java](../../minecraft-companions/forge-1.20.1/src/main/java/dev/recipeeditor/forge/RuntimeRecipeScanner.java) | + → 29, 41 → 42, + → 51, + → 56 |
| [minecraft-companions/neoforge-1.21.1/build.gradle.kts](../../minecraft-companions/neoforge-1.21.1/build.gradle.kts) | + → 17, + → 21, + → 24, + → 33 |
| [minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/ClientInventoryCapture.java](../../minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/ClientInventoryCapture.java) | 321 → 321, + → 342, 471 → 487, 484 → 500 |
| [minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/ClientLocalization.java](../../minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/ClientLocalization.java) | + → 117 |
| [minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/GregTechMaterialCollector.java](../../minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/GregTechMaterialCollector.java) | + → 1 |
| [minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/NeoForgeSnapshotProvider.java](../../minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/NeoForgeSnapshotProvider.java) | + → 45, + → 215, + → 250, + → 284, 297 → 308 |
| [minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/OpaqueRgbTint.java](../../minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/OpaqueRgbTint.java) | 6 → 6, 12 → 12, 24 → 32 |
| [minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/RegistryCollector.java](../../minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/RegistryCollector.java) | + → 63, 120 → 121 |
| [minecraft-companions/neoforge-1.21.1/src/test/java/dev/recipeeditor/neoforge/OpaqueRgbTintTest.java](../../minecraft-companions/neoforge-1.21.1/src/test/java/dev/recipeeditor/neoforge/OpaqueRgbTintTest.java) | + → 1 |
| [registry/src/main/java/dev/recipeeditor/registry/RuntimeResourceResolver.java](../../registry/src/main/java/dev/recipeeditor/registry/RuntimeResourceResolver.java) | + → 35, 37 → 39 |
| [registry/src/main/java/dev/recipeeditor/registry/rendering/GregTechMaterialPreview.java](../../registry/src/main/java/dev/recipeeditor/registry/rendering/GregTechMaterialPreview.java) | 36 → 36 |
| [registry/src/test/java/dev/recipeeditor/registry/FluidTextureResolverTest.java](../../registry/src/test/java/dev/recipeeditor/registry/FluidTextureResolverTest.java) | + → 25 |
