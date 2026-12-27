# Changelog

## Unreleased

### Added

- Forge Companion 0.2.2 and NeoForge Companion 0.3.8 probe GTCEu material registries, IDs, forms and optional metadata. Runtime reports the selected API, collection failures and material counts. A missing optional API can leave usable material records in a partial snapshot.

- NeoForge Companion 0.3.7 supplies explicit fluid source flags alongside available still and flowing IDs, a 16×16 milk sprite fallback, and Mekanism chemical icon IDs and tints. Desktop uses these fields when available and accepts older snapshots.

### Fixed

- Vat reagent slots preview members of known item tags when no item has the same ID.

- NeoForge Companion retries completely transparent Ender IO glass, fused quartz and unpainted block previews with corrected vertex tints. The original render is retained whenever it contains visible pixels.

- Runtime recipes can open when Create expands the first assembly step or compound ingredients, or when a verified serializer default differs in representation. Original loader conditions are retained. Conflicting sources show differences, and static recipes gated by missing mods identify the required mod.

### Changed

- Existing recipes can use captured codec and shape evidence on other mod builds. GT snapshot families ignore build metadata for presentation. Native script generation still requires a verified API. For unverified KubeJS builds in the same API family the export planner warns when using JSON data.

- Fluids hides the empty registry entry and flowing variants by default. Show flowing restores the variants. Cards include namespaces, and the resource scanner also checks the local NeoForge archive for milk sprites.

### Added

- Astral Sorcery recipes use pack textures for lumen and constellation symbols, altar tiers, machines and chalices. Altar crafting places the main grid inside the relay grid and shows recorded requirements. Generation and crystallization have dedicated cards.
- Liquid interactions show the result chance for the selected fluid amounts. Edit an integer weight or enter a percentage that can be represented by an integer weight.
- Chemicals lists registered chemical resources, localized names, tag membership and available sprites. Search by name, ID, category or tag. Where metadata is incomplete, category hints identify their evidence and tile colors are illustrative.

### Fixed

- Runtime recipes can open when Create expands the first assembly step or compound ingredients, or when a verified serializer default differs in representation. Original loader conditions are retained. Conflicting sources show differences, and static recipes gated by missing mods identify the required mod.

### Changed

- Fluids hides the empty registry entry and flowing variants by default. Show flowing restores the variants. Cards include namespaces, and the resource scanner also checks the local NeoForge archive for milk sprites.

## 1.22.1-alpha

### Changed

- Recipe filters count recipes by source mod or recipe namespace, show item-only mods in gray and narrow the type list to the selected mod. Valid selections survive catalog updates. An incompatible type resets to All types.
- Filter widths adapt to their labels. Tooltips show full names and IDs.

### Fixed

- Source Mod counts each recipe once. It uses explicit source metadata first, then a recipe namespace matching an installed or snapshot mod, then the serializer namespace, and finally UNKNOWN. Recipe Namespace continues to use the recipe ID alone.
- When the inferred recipe namespace differs from the serializer namespace, the recipe tooltip identifies the serializer namespace.

## 1.22.0-alpha — 2026-12-19

### Changed

- Create and edit recipes for the nine Astral Sorcery serializers observed in the active snapshot. Choose a starting recipe in **+ Create**. Edit the altar and relay grids, fluid reactants, item stacks and lumen settings. Complex predicates, component ingredients and modifiers use scoped JSON controls. Offline drafts still require validation in Minecraft.
- Edit Create mechanical crafting recipes in a resizable grid. Reuse ingredient symbols and remove unused keys when editing cells.
- View Create assembly steps in order. Edit ingredients, fluids, results, loop counts and output weights. The editor recalculates probabilities from the total weight.
- Reload recipe descriptions from the Recipes menu. Report invalid user files with their path, support trailing wildcards, and distinguish zero-only observations from evidence of a fraction scale. Clearable slots now include a right-click hint.
- Open the matching item, fluid or chemical picker directly from inferred input and output slots, with the current value and quantity preselected. Use the same interaction from the recipe preview and the draft editor.
- Apply dynamic field edits on Enter or focus loss. Hide duplicate slot properties and the role banner while retaining saved project roles. Conflicting viewer roles remain read-only with a reason. Compound ingredients and block states open a slot-scoped JSON editor.
- Configure machine icons, group order, capacities, implicit fluids and chance scales in [recipe type presentation](docs/recipe-type-presentation.md). Show the main dynamic result and quantity in the browser and editor.
- Add resources from empty slots using observed serializer examples. Clear optional slots from their context menu. Empty placeholders never enter exported JSON.
- Edit known chances in percentages and keep the original scale on save. Show ambiguous values in their original units.
- Validate connected slot changes before applying them. Offline changes are saved as unverified drafts and still require serializer validation before export.

### Fixed

- A timeout or a request to reconnect and synchronize leaves the change in an unverified draft. A serializer rejection keeps the previous value. Unverified drafts still need validation before normal export.

### Known limitations

- Create sequenced assembly shows the existing step order and number of steps. Both are read-only.
- Machine icons cover part of the catalog. A shared icon can represent more than one recipe type. Chemical resources lack textures.
- GregTech chances use `gtDivide` (divide the stored value by 100 for display as a percentage).
- Live serializer checks on Minecraft 1.21.1 covered eight examples in pack B. These were IE grinding disk bottling, coke and alluvial sift, Ender IO hootch, Create crushing wheel and precision mechanism, Astral Sorcery luminance altar and GT nether brick wall assembly. Acceptance of other recipes depends on their installed serializers.

## 1.21.0-alpha — 2026-12-17

### Added

- Runtime Companion Manager supports checking versions and updating separately from Desktop. The matching builds are NeoForge Companion 0.3.6 for Minecraft 1.21.1 and Forge Companion 0.2.1 for Minecraft 1.20.1.
- Collect recipe slots from EMI and JEI. Merge compatible observations across collections and show EMI-only, JEI-only and combined coverage by recipe and type.
- Open structured drafts from observed NeoForge recipes and create recipes from compatible examples. The dynamic editor distinguishes HIGH and LOW slot roles, supports confirming a role in the project, and explains available editing modes and read-only slots.
- Check proposed slot changes and saved drafts with the game's native serializer. Batch slot checks show progress and support cancellation. Successful checks can be reused offline for matching slots. Offline drafts need live validation before export. Quantity checks use Companion stack limits.
- Expose Mekanism 10.7 chemicals and chemical tags in a dedicated picker. Add visual slots for Immersive Engineering mineral ores, mineral spoils and generator fuel tags. The Mekanism Chemical Infusing slot edit was verified from the Desktop picker through live validation, project save, Datapack export and Companion readback.

### Changed

- Collect NeoForge codec key hints from registered serializers where available. Label checks of Immersive Engineering tag slots as structure-only because decoding can accept an unresolved tag.
- Show client FPS and a collection estimate, with a warning below 10 FPS. The latest compatible session from each viewer source can be reused for up to 30 days.

### Fixed

- Preserve the original Forge and NeoForge loader conditions in runtime-backed Datapack JSON and KubeJS JSON exports. Re-export older affected recipes to restore omitted conditions. Warn about competing datapack or KubeJS definitions and explicit script targets. Broad filters and computed recipe IDs still need manual review.
- Fix the Forge validator for GregTech 7.5.3 machine serializer aliases. Validation, native KubeJS export and Companion readback were verified with Assembler.
- Reuse item previews when render inputs match. The render key uses item and render inputs, including resource packs and asset overrides, and excludes recipe IDs, recipe payloads and tags. Classify known Ender IO glass, quartz and painted model failures separately and allow manual retries.
- Rotate application logs in Windows paths containing special characters. Generate Companion identity resources without retaining the Gradle script in the task action.

### Performance

- Collect JEI in bounded client frames, retain the base snapshot when optional viewer collection fails, and report omitted viewer data. NeoForge overlaps client localization with base collection and adjusts the capture budget to client FPS and server tick time.
- Negotiate compact viewer transfer with compatible clients. The archived JEI replay preserved 32,099 observations and reduced the payload from 103.1 MB to 51.2 MB. Read large snapshots row by row and store viewer rows separately from recipe JSON.
- Reuse compiled ID patterns during catalog preparation and role inference. Offline JFR showed lower sampled allocations for both paths and no full garbage collections in those profiles. SQLite save, catalog preparation and snapshot opening still varied between runs.

### Compatibility and migration

- Migrate SQLite cache schema 1 to 2 with a backup and compressed shared payloads. Keep two generations per fingerprint by default. **Optimize cache** prunes old generations, rewrites eligible rows and compacts the database.
- Verified migration backups are kept for seven days by default and cleaned up during subsequent cache maintenance. Unfinished migration backups are retained. Older Desktop versions cannot open schema 2 caches.

### Known limitations

- Collect All still takes several minutes on large packs and depends on client FPS. Three recorded runs on the large NeoForge pack took 198–287 seconds. Consistent catalog and snapshot opening targets were not confirmed.
- EMI and JEI cover different sets of mods and recipes. Slots without corroborating role evidence remain LOW and require confirmation before editing. The single-mod 51034 holdout covered Mekanism only, and its 20 chemical slots remained LOW. Separate Mekanism export runs covered 26 serializers in both JSON formats. Three utility serializers had no resource fields.
- The archived preview audit identified 684 Ender IO empty renders in families that now report UNSUPPORTED. The archived preview replay reused 14,289 of 14,501 ready PNGs. Full reuse after a fingerprint change remains unverified.
- Forge Companion 0.2.1 was verified on one GregTech machine type and one recipe. Other GT machine serializers still need in-game export checks. Legacy cache maintenance can leave a backup of about 770 MB during the retention period.
- Phase 52 plans direct slot editing without first opening **Edit recipe**.

## 1.20.0-alpha — Unreleased

### Added

- Check GitHub Releases automatically or on demand, with Stable and Preview channels and verified Windows downloads.
- Download compatible Companion updates independently and install them after Minecraft closes.
- Update the Windows portable package through an external helper that retains and can restore the previous application.
- Generate a versioned update manifest and build release artifacts through a manually dispatched Windows workflow.

## 1.19.0-alpha — Unreleased

### Added

- Edit Assembly Line Scanner and Research Station research from the recipe sidebar, with linked recipe saving and Undo/Redo.
- Create and edit AE2 Charger, Crafting Unit Transform and Storage Cell Disassembly recipes on supported installations.
- Create and edit additional AE2, vanilla, Sophisticated Backpacks/Core and Twilight Forest recipes on verified Minecraft 1.21.1 installations.

### Changed

- Display Assembly Line item inputs in a 4×4 grid with fluid inputs alongside and the output centered.
- Preserve linked research definitions in repeated KubeJS exports.
- Show Storage Cell Disassembly variants together in the grouped recipe browser.

### Removed

- Hide AE2 Facade, Add Item Upgrade and Remove Item Upgrade from the recipe browser and creation picker.

## 1.18.1-alpha — Unreleased

### Fixed

- Merge GregTech per-tick item and fluid slots into the ordinary input and output grids.
- Edit ingredient timing in the resource picker while retaining the original codec content and machine limits.
- Preserve per-tick recipe data in JSON and use scoped per-tick builder calls in native GT8 KubeJS export.

## 1.18.0-alpha — Unreleased

### Added

- Enable recipe creation and slot editing for captured GregTech 8 machines on Minecraft 1.21.1 NeoForge with GTCEu build `d49b430`.
- Support exact resources, tags, circuits, slot chances, uniform quantity ranges and simple data-component predicates in the machine editor.
- Export GT8 codec JSON to datapacks and KubeJS data packs, and generate native KubeJS scripts for mapped fields.

### Fixed

- Preserve unedited GT8 recipe fields, original recipe IDs and managed script revisions across project saves and repeated exports.

## 1.17.2-alpha — Unreleased

### Fixed

- Isolate NeoForge inventory foil buffers from the shared GUI vertex buffer and selectively retry failed GUI renders with Companion 0.2.1.
- Preserve compatible offline previews when updating the NeoForge renderer and validate staged PNGs before replacing cache entries.
- Keep empty stacks out of preview retries and ingredient selection. Report them separately from rendering failures.
- Enable preview recovery by default, retain explicit choices, and bound retries for temporary queue pressure.
- Show registry namespace and physical ownership as independent coverage views.
- Use the client batched GUI model path for GTCEu cables and surface rocks. Recapture those families instead of enlarging incomplete images or using previous renderer fallbacks.
- Recover opaque GTCEu cable and container faces that render RGB with zero alpha. Preserve transparent background and reuse unrelated previews.

## 1.17.1-alpha — Unreleased

### Fixed

- Refresh Companion metadata from the current project's mods folder after installation or update. Validate the running build separately from content mods before publishing a runtime snapshot.
- Keep the content fingerprint stable across Companion-only changes and reopen exact legacy fingerprints when available.

## 1.17.0-alpha — Unreleased

### Added

- Detect installed Companion versions from mod metadata and show bundled, installed and connected versions in Runtime.
- Verify project compatibility before an explicit install or update. Keep the previous JAR outside the active mods folder and restore it if the replacement fails.
- Capture GregTech heating coils and active fluid texture hashes with NeoForge Companion 0.2.0.

### Fixed

- Persist fluid sprite samples for offline use and key previews by the captured visual metadata.

## 1.16.0-alpha — Unreleased

### Changed

- Normalize Forge and NeoForge GregTech recipes into the shared recipe and slot models before rendering. Keep each original codec payload for diagnostics.
- Capture GregTech slot limits, machine icons, tier thresholds and chance scales from registered NeoForge recipe types. Capture client fluid sprite references, tint and localized name components.

### Fixed

- Read GregTech 8 item, circuit and fluid wrappers, component-based stacks and NeoForge tag intersections. Display and group recipes by their decoded fluid outputs.
- Restore localized names already captured by older NeoForge Companion builds when the snapshot identifies the language and rendered name.

## 1.15.1-alpha — Unreleased

### Added

- Discover biomes, resolved biome tags and dimensions from the active world on Forge and NeoForge. Search the applied snapshot or the current project's static declarations offline.
- Build the Create Recipe catalog from project recipes and captured registries. Explain unavailable templates and verify native GregTech templates against the KubeJS exporter.
- Edit Ad Astra Compressing, Cryo Freezing and AE2 Charger using the shared modded recipe schema.

### Fixed

- Center the shared recipe header and align all machine properties together.
- Resolve recipe type labels independently of the retained serializer IDs.
- Use Grouped for ambiguous legacy view preferences and preserve explicit choices made in the new setting.
- Reconcile supported Ad Astra and AE2 changes against the actual loaded serializer payload after synchronization.

## 1.15.0-alpha — Unreleased

### Added

- Edit Ad Astra 1.15.21 Alloying inputs, results, time and energy using a confirmed Forge 1.20.1 serializer schema. Export via datapack JSON or compatible KubeJS.
- Explain supported GregTech 7.5.3 conditions with examples and a live preview from the KubeJS emitter. Select cleanroom types from the captured registry when available.
- Switch between ticks and decimal seconds in the GregTech editor. Exclude and restore saved recipe revisions from the export queue.

### Changed

- Group recipes by type and primary result, and display the GregTech machine icon, title and paging controls together.
- Limit resource and recipe filters to project content. Display the observed voltage tier beside energy usage.

### Fixed

- Keep nested Forge NBT ingredients visible and preserve strict stack data during quantity edits and native GregTech 7.5.3 export.
- Reconcile formatted legacy GregTech scripts against their verified manifest and saved recipe revisions.

## 1.14.1-alpha — Unreleased

### Fixed

- Restore editable GregTech 7.5.3 baselines when an installed legacy KubeJS export matches the historical byte checksum after formatting and the runtime snapshot shows the verified legacy codec result.
- Preserve verified Runtime revision evidence when updating managed scripts so a cached snapshot can still be reconciled offline.

## 1.14.0-alpha — Unreleased

### Added

- Edit supported GregTech 7.5.3 recipe conditions in Advanced properties and export them through native KubeJS methods.

### Fixed

- Hide acknowledged revisions for the selected export profile and verified target file while retaining all project changes.
- Recover runtime recipe edits when the same verified original JSON is serialized with a different object key order.
- Remove duplicate GregTech input, output, circuit and energy fields from Advanced properties.

## 1.13.0-alpha — Unreleased

### Added

- Native KubeJS JavaScript export for GTCEu 7.5.3 on Forge 1.20.1 with KubeJS 2001.6.5-build.26.
- Export machine builders from saved Runtime recipes, including evidenced add-on schemas, chance settings, uniform ingredient ranges, energy and supported conditions.

### Changed

- Preserve exact GregTech recipe IDs when replacing managed script blocks. Report unsupported properties in the Export Wizard.

## 1.12.3-alpha — Unreleased

### Fixed

- Ingredient Picker tracks exact resource IDs separately from tag IDs and uses the current project's reverse tag index.
- Unknown, empty and incompatible tags cannot be confirmed. Switching mode preserves quantity and consumption settings.

## 1.12.2-alpha — Unreleased

### Fixed

- Enable all captured GregTech item and fluid slots, independent of the number of ingredients already present.
- Validate draft capacity separately for item inputs, fluid inputs, item outputs and fluid outputs.

## 1.12.1-alpha — Unreleased

### Fixed

- Resolve NeoForge difference ingredients against the indexed members of both operands and preserve their recipe JSON.
- Cycle through available ingredient previews and distinguish unresolved tags from missing item images.

## 1.12.0-alpha — Unreleased

### Added

- Recipe previews for Twilight Forest Drying Rack and Sophisticated Core next-tier upgrades.

### Fixed

- Recipe slots report the rendered image status and can show a labeled base-item icon when the exact stack preview is unavailable.
- Recipe slots recognize single-item NeoForge component predicates, including the water bottle in Tannin.
- The recipe type filter uses localized serializer names and keeps technical IDs in tooltips.
- Offline previews use NeoForge's installed common tags and identify models shown without their runtime tint.

## 1.11.0-alpha — Unreleased

### Added

- Выбор существующего KubeJS-скрипта, локальное обновление или добавление рецептов по ID и сравнение версий файла в Preview.

### Fixed

- Анализ существующего JavaScript восстанавливает границы явно распознаваемых legacy-рецептов без полной первоначальной выборки экспорта.

## 1.10.5-alpha — Unreleased

### Fixed

- Источники проекта отделены от подтверждённых файлов экспорта. Обновление Runtime сохраняет исходную базу при подтверждённой экспортированной правке.
- Повторный экспорт сохраняет состав общего KubeJS-скрипта, проверяет хеши и отслеживает ревизии по файлу.

### Changed

- JavaScript-экспорт использует нативные методы KubeJS для поддерживаемых Vanilla-рецептов. Поля, требующие исходного кодека, сохраняются через `event.custom`.

## 1.10.4-alpha — Unreleased

### Fixed

- Сохранённые изменения восстанавливают связь с перемещённым исходным архивом при однозначном совпадении. Датапак с уже установленной копией правки больше не блокирует эту правку.
- Export Wizard отдельно показывает конфликты источников и файлов, позволяет сравнить определения и повторно применить сохранённую правку.
- KubeJS JSON проверяет оригинальную запись ресурса и сохраняет её namespace, вложенные каталоги и версионный сегмент `recipe` или `recipes`.

## 1.10.3-alpha — Unreleased

### Fixed

- Явный формат и целевой путь в Export Wizard применяются ко всем выбранным рецептам. Настройки отдельных рецептов используются в Automatic.
- При смене формата мастер очищает старый план. Перед записью экспортёр перепроверяет формат, адаптер и набор файлов.
- Планы разных форматов сохраняют уже экспортированные файлы друг друга.

## 1.10.2-alpha — Unreleased

### Added

- Ручной выбор Datapack JSON, KubeJS JSON и KubeJS JavaScript с отдельными колонками запрошенного и разрешённого форматов.
- Экспорт Vanilla-рецептов для NeoForge 1.21.1 с KubeJS 2101.7.2-build.381 и подготовка JavaScript в staging при отсутствии зависимости.

### Changed

- Datapack и JavaScript по умолчанию используют имя `custom_recipes`. Мастер показывает настройки назначения для выбранного формата.

### Fixed

- Экспорт повторно проверяет исходные Vanilla-архивы по метаданным Minecraft Launcher, включая клиентский JAR PrismLauncher вне экземпляра.
- Preview и Dry Run могут сформировать файлы в памяти до подтверждения прямой записи.

## 1.10.1-alpha — Unreleased

### Fixed

- Пустой выбор в Export Wizard больше не запускает проверку записи или очистку ранее экспортированных файлов.
- Export Wizard предлагает сохранить изменения перед экспортом, показывает конкретную причину блокировки и использует для AUTO путь подтверждённого формата.

### Changed

- Минимальная версия Minecraft — 1.16. Редактирование, экспорт и Runtime зависят от доступных адаптеров.

## 1.10.0-alpha — Unreleased

### Added

- NeoForge Companion для Minecraft 1.21.1. Сбор реестров, тегов, эффективных рецептов, локализации и нативных превью использует общий протокол и офлайн-хранилище.
- Мастер Runtime выбирает совместимый JAR из манифеста и проверяет SHA-256 перед установкой.

### Changed

- JavaFX использует общую модель Runtime для Forge 1.20.1 и NeoForge 1.21.1. Data Components входят в идентификатор варианта изображения и сохраняются в схемах стека.

### Fixed

- Сбор NeoForge продолжает работу при паузе локального мира из-за переключения на редактор.

## 1.9.0-alpha — Unreleased

### Added

- Minecraft 1.21.1 использует общий визуальный редактор Vanilla-рецептов с поддержкой stack `id`, компонентов и структуры датапака `recipe`.
- Экспорт поддерживаемых рецептов Minecraft 1.21.1 использует Datapack JSON с форматом пакета 48.

### Fixed

- Проекты без проверенного адаптера редактирования открываются в общем каталоге рецептов с отключёнными действиями редактирования.

## 1.8.1-alpha — Unreleased

### Fixed

- AUTO разрешается в конкретный формат. Для заблокированных рецептов мастер показывает причину вместо формата файла AUTO.
- Экспорт Autoclave поддерживает проверенные схемы GTCEu 7.5.3 и 8.0.0-SNAPSHOT+e24b238 с KubeJS 2001.6.5-build.26, включая проверенный вариант cleanroom.
- Мастер показывает результат и актуальный путь, обновляет план после изменения настроек и открывает содержимое файлов в отдельном окне Preview.
- Для записи внутрь модпака проверяются итоговые пути. Подготовка скрипта для будущей установки KubeJS доступна через отдельный режим staging.

## 1.8.0-alpha — Unreleased

### Added

- Профили экспорта сохраняют корневую папку, настройки форматов и индивидуальные пути рядом с проектом.
- Мастер показывает итоговый путь при вводе. Цели можно менять по одному рецепту или для нескольких выбранных строк. Поддерживаемые форматы можно сочетать в одном плане.

### Changed

- Столбцы Status и Change показывают цветные метки с полными значениями и диагностикой во всплывающих подсказках.

### Fixed

- Стрелка и выходной слот верстака выравниваются по центру сетки при изменении размера слотов.
- План экспорта блокирует выход за пределы корня, коллизии имён Windows и подмену идентификаторов JSON-рецептов. Несколько операций KubeJS, направленных в один скрипт, записываются вместе.

## 1.7.0-alpha — Unreleased

### Changed

- Глобальные действия и команды Recipes занимают по одной строке. Дополнительные команды и фильтры находятся в меню, а состояние проекта и счётчики рецептов перенесены в строку состояния.
- Picker использует виртуализированную сетку с режимами Icons и Names. Добавлены фокус поиска при открытии, клавиатурная навигация и подтверждение двойным кликом.

## 1.6.0-alpha — Unreleased

### Added

- Picker проверенных слотов GregTech редактирует количество, шанс расходования или получения и нерасходуемый режим. Вероятность вводится в процентах.
- Схема GregTech показывает оранжевый шанс расходования, зелёный шанс выхода и метку NC. Длительность, доступные энергетические поля и температура редактируются в черновике.

### Fixed

- Техническая форма GregTech перенесена в дополнительные свойства. Изменения основной схемы сохраняются командой Save recipe.

## 1.5.0-alpha — Unreleased

### Added

- Входные и выходные слоты проверенных рецептов открывают выбор прямо в панели Recipes. Черновик можно сохранить в проект или отменить.
- Поддерживаемые рецепты Vanilla 1.20.1 Forge можно преобразовывать между крафтом, печами и камнерезом. Для перехода к одному входу редактор запрашивает выбор и показывает, какие входы не будут перенесены.
- Проверенные слоты машин GregTech открывают выбор предмета, жидкости или конфигурации схемы. Доступные машины берутся из сохранённого снимка.

### Fixed

- Picker выделяет существующий предмет по полному ID и открывает каталог с поиском по его пути. Пустой слот открывается без выбранного предмета.

## 1.4.6-alpha — Unreleased

### Fixed

- About и Open Logs Folder теперь находятся рядом с названием раздела. Верхняя панель занимает две строки. При недостатке ширины дополнительные действия доступны через меню.

## 1.4.5-alpha — Unreleased

### Fixed

- Windows Installer восстанавливает зарегистрированный каталог при обновлении и удаляет предыдущую версию внутри транзакции MSI.
- Новая установка по умолчанию отделяет программу от локальных данных. Удаление нового пакета обрабатывает установленные компоненты без рекурсивной очистки каталога. Обновление с 1.4.4 требует подтверждения резервной копии из-за поведения старого пакета.

## 1.4.4-alpha — Unreleased

### Fixed

- Recipes сохраняет подготовленные строки, фильтры и выбранную страницу при переключении разделов. Поиск с задержкой ввода, фильтрация и сортировка больших каталогов выполняются в фоне.
- Каталог обновляет затронутые строки и группы после изменений. Raw JSON, происхождение и диагностика готовятся по запросу. Строки таблицы используют общий офлайн-кэш изображений.
- Чтение SQLite использует существующий индекс поколения и декодирует каждый исходный JSON из полученных байтов. Формат снимка прежний.

## 1.4.3-alpha — Unreleased

### Fixed

- Массовый сбор превью проверяет состояние Companion до отправки пакета. При потере соединения редактор сохраняет частичный результат и продолжает сбор недостающих изображений после восстановления совместимой сессии.
- Forge Companion повторно использует нативный буфер вершин между захватами. Таймауты рендера и ошибки отдельных предметов отображаются отдельно от разрыва соединения.

## 1.4.2-alpha — Unreleased

### Fixed

- Проверенные игровые превью сохраняются при переподключении Companion и создании нового снимка той же сборки. Совместимые изображения из старого снимка переносятся при чтении.
- Собранный PNG проверяется после записи и повторного чтения. Сэмплы из атласа больше не используются вместо изображения динамического предмета.
- Forge Companion 0.1.3 восстанавливает текстурное состояние после рендеринга и отдельно сообщает сбои подготовки кадра, рендера, чтения пикселей и кодирования.

## 1.4.1-alpha — Unreleased

### Fixed

- Полная синхронизация заполняет Preview Cache по всему runtime-каталогу и наблюдавшимся NBT-вариантам. Совместимые PNG на 64 и 128 px повторно используются в любом размере слота.
- При открытии проекта автоматически проверяется кэш совпадающего снимка. Кратковременные ошибки рендерера оставляют запись доступной для повторного сбора.
- Проверка кэша декодирует PNG и исключает повреждённые и пустые изображения из покрытия. Подтверждённые спрайты жидкостей хранятся отдельно от ItemStack.
- Статическая подстановка материалов GregTech учитывает подтверждённые схемы шаблонов и tint. Неподдерживаемые варианты остаются доступными для захвата через общий ItemRenderer.
- Items строится по реестру предметов. Технические блоки и ссылки рецептов или тегов доступны для анализа отдельно. Полный Runtime Snapshot убирает неподтверждённые статические записи из активного каталога.
- Фильтры Namespace и Source Mod берут варианты из текущего списка установленных модов. Index resources заново читает метаданные модпака и сохраняет RecipeChangeSet.
- Подтверждённые плоские модели, включая Vanilla Sign и Hanging Sign, рисуются из слоёв фактической модели с сохранением прозрачности.

## 1.4.0-alpha — Unreleased

### Added

- Вероятность отображается отдельно на каждом подтверждённом выходе GregTech, Create, Mekanism Sawmill и Blood Magic ARC. Гарантированные выходы обходятся без индикатора, а подробности доступны во всплывающей подсказке.
- DEV Mode открывает окно Developer Console с поиском, фильтрацией, деталями исключений, паузой, копированием и экспортом событий Logback.

### Changed

- Добавлены агрегированные события импорта, индексации, работы с проектами, Runtime Snapshot, превью и экспорта.

## 1.3.1-alpha — Unreleased

### Fixed

- Рецепты одного типа с одинаковыми выходными ресурсами и вариантами ItemStack объединяются независимо от количества, шанса и параметров производства.
- Шанс результата отображается на странице конкретного рецепта. После правки, которая сохраняет идентичность выхода, выбранный вариант остаётся доступен в прежней группе.

## 1.3.0-alpha — Unreleased

### Added

- Группировка рецептов по типу и сигнатуре всех выходов с учётом данных ItemStack, дополнительных результатов и вероятностей.
- Навигация по вариантам группы в Recipe Browser и сохранение выбранного режима Grouped или Individual Recipes.
- Отображение базового шанса для вариантов с подтверждённой шкалой вероятности.

### Changed

- Поиск и фильтры применяются к отдельным рецептам перед построением групп. Выбранный вариант определяет содержимое вкладок и доступные действия.
- При переходе с несохранённой страницы редактор предлагает сохранить или отбросить изменения либо отменить переход.

### Fixed

- Варианты с различной вероятностью выхода, NBT или Data Components отображаются раздельно.
