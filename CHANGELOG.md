# Changelog

## Unreleased

### Added

- Open structured drafts from observed NeoForge recipe payloads and create recipes from compatible observed examples.
- Validate drafts through the installed Forge or NeoForge serializer before saving and offer validated JSON to compatible export formats.
- Collect NeoForge codec key hints for registered serializers when available.
- Save and reopen dynamic recipe drafts offline. Validate the exact draft in Minecraft to enable export.
- Show Minecraft client FPS and estimated viewer capture time during runtime collection. Warn when the client reports fewer than 10 FPS.
- Show recipe viewer coverage for EMI alone, JEI alone and the accumulated observations separately, with recipe and type totals.
- Show which editor a recipe opens in, why a recipe has limited editing, and whether dynamic slots have matching successful checks.
- Project Immersive Engineering mineral ores and spoils and the generator fuel tag as visual slots. Slot actions still require successful serializer checks.
- Keep two runtime snapshot generations per fingerprint by default. Runtime exposes the generation limit, migration backup retention and the Optimize cache action.
- Discover Mekanism 10.7 chemicals and chemical tags from the runtime registry. Supported chemical fields use a distinct resource picker and the existing role and serializer checks.

### Changed

- NeoForge Companion 0.3.5 overlaps client localization with the base registry and recipe scan and adjusts the collection budget to client FPS and server tick duration.
- Label successful checks of Immersive Engineering tag slots as structure-only. Successful decoding can accept a tag that has no entries in the game.
- NeoForge Companion 0.3.6 negotiates a compact recipe viewer transfer with compatible Desktop versions. It preserves variant order, quantities, truncation flags and component markers.

### Fixed

- Generate the Companion identity resources without retaining a Gradle script reference in the task action.
- Preserve the original Forge and NeoForge loader conditions when exporting runtime-backed recipes as Datapack JSON or KubeJS JSON. Re-export older affected recipes to restore conditions that were omitted.
- Warn when the imported instance contains a competing datapack or KubeJS JSON definition, or a KubeJS script explicitly targets the same recipe ID.
- Explain which KubeJS operations still need manual review, including broad removal filters and computed recipe IDs.
- Reopen large runtime snapshots with full viewer coverage by budgeting decoded data per table and storing viewer observations separately from recipe JSON. Keep the latest compatible session for each viewer source for up to 30 days.
- Reuse compatible inventory preview PNGs across recipe, tag and recipe ID changes. The render scope uses registry and render inputs, including resource packs and asset overrides, and can read older PNGs when their scope is verified.
- Mark empty custom item renders and known Ender IO glass, quartz and painted model failures as unsupported with distinct diagnostics. Ender IO failures can still be retried manually.
- Forge Companion 0.2.1 validates GregTech 7.5.3 machine serializer aliases. The native KubeJS export was applied and read back for an Assembler recipe.

### Known limitations

- The large NeoForge test pack reopened with all 42,506 recipes and its full JEI overlay. Live Collect All still took 198–287 seconds across three measured runs on that pack.
- The archived preview replay reused 14,289 of 14,501 previously ready PNGs. Full reuse after a fingerprint change remains unverified.
- Forge Companion 0.2.0 rejects some GregTech 7 machine drafts in the generic validator. The updated 0.2.1 validator and in-game export were verified on Assembler. Other machine serializers need a separate in-game export check.
- Reopening or optimizing a legacy cache can leave a retained backup of about 770 MB. Runtime displays the backup retention policy.
- The Mekanism in-game export tests cover 26 serializers in both Datapack JSON and KubeJS JSON. Three utility serializers have no resource fields in the tested pack. Viewer sources can omit recipes or resource kinds, and chemical roles may require project confirmation and a successful serializer check.
- Verified the Mekanism Chemical Infusing workflow on NeoForge 1.21.1 from the Desktop chemical picker through live validation, project save and Datapack export to Companion readback.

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
