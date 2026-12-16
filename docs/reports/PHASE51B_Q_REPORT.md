# Phase 51B · Q и готовность к слиянию

Desktop **1.20.0-alpha**, Companion **0.3.5 NeoForge / 0.2.0 Forge**, протокол **1**. Сборка B временно использовала 0.3.5. После проверки сверены SHA-256 всех 94 файлов в `mods` и одного файла `mre_companion`. Восстановлены исходный Companion 0.3.2, активный JEI и отключённый EMI. Сборка A не менялась. [Версии](../../gradle.properties#L4), [журнал восстановления B](../../.manual-tests/phase51-jei/live-phase51-q/orchestration.log).

## Q1 · Источники конфликтов KubeJS

**[Подтверждено]** Мастер строит предупреждения из реальных файлов `kubejs/server_scripts` через `RecipeLoadOrder` и `ScriptRecipeIndex`. Поиск находит явные `event.remove({id: ...})`, `custom(...).id(...)`, `shaped(...).id(...)` и `replaceInput({id: ...}, ...)`. В текущем файле B `kubejs/server_scripts/gregtech/test3.js` строка 4 содержит точное удаление `gtceu:assembler/acacia_boat`. Регрессионные тесты проходят через планировщик и проверяют источник диагностики на `test3.js` и на другом вложенном скрипте `local/automation/rewrite_conveyors.js` с другими ID. Предыдущее живое сравнение обоих форматов увидело для acacia boat фактический выход 1 при ожидаемых 2. [Поиск и предупреждение](../../exporters/src/main/java/dev/recipeeditor/exporters/RecipeLoadOrder.java#L72), [регрессии мастера](../../exporters/src/test/java/dev/recipeeditor/exporters/ExportPlannerTest.java#L66), [сравнение после загрузки](../../.manual-tests/phase51-jei/live-wide-20261208-120955/wide-differences.tsv#L2).

Охват ограничен статически распознаваемыми операциями с явным ID. Мастер отдельно предупреждает о `remove` по `output`, `mod` или `type`, вычисляемых ID и динамической логике. Предупреждение указывает на потенциальное вмешательство скрипта. Приоритет фактической загрузки подтверждается сравнением с RecipeManager. [Текст предупреждения](../../exporters/src/main/java/dev/recipeeditor/exporters/RecipeLoadOrder.java#L105).

## Q2 · Покрытие viewer

**[Подтверждено]** В Runtime показаны отдельные строки и колонки для покрытия при наличии только EMI, только JEI и накопленных наблюдений. Рецепт с данными обоих источников входит в каждый индивидуальный счётчик и один раз в накопленный. Тип считается покрытым при наличии хотя бы одного связанного наблюдения с непустыми слотами. [Расчёт](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeViewerCoverage.java#L13), [панель](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RuntimeIntegrationView.java#L267), [тест перекрытия источников](../../desktop-ui/src/test/java/dev/recipeeditor/ui/RecipeViewerRolesTest.java#L104).

Пересчёт парных архивов EMI и JEI от 7 декабря на 42 506 рецептах и 143 типах. Наблюдения EMI добавлены только при совпадении ID, типа, сериализатора и исходного JSON. Различия идентичности найдены у трёх рецептов, один из них имел EMI-наблюдение в общих ID.

| Источник | Типы со слотами | Рецепты со слотами | Доля | Рецепты без слотов |
| --- | ---: | ---: | ---: | ---: |
| EMI | 77 / 143 | 38 438 / 42 506 | 90,4% | 4 068 |
| JEI | 46 / 143 | 17 538 / 42 506 | 41,3% | 24 968 |
| Накопленные | 115 / 143 | 41 863 / 42 506 | 98,5% | 643 |
| Перекрытие на одном Recipe ID | 8 / 143 | 14 113 / 42 506 | 33,2% | — |

Ранее упоминавшиеся **623** пропуска относятся к другому состоянию кэша и в этой архивной паре не воспроизвелись. В архиве не хватало всех 84 `enderio:sag_milling`. В более свежем полном снимке JEI с Companion 0.3.5 подтверждены **84 из 84 SAG Mill**, в целом **17 770 рецептов из 47 типов**. Это покрытие отображения. Разрешение на редактирование определяется отдельно. [Сводка архивной пары](../../.manual-tests/phase51-Q/audit-coverage-and-inventory.log), [разбивка по типам](PHASE51B_Q_VIEWER_BY_TYPE.tsv), [устранение пропуска SAG Mill](PHASE51B_I_K_REPORT.md#k-jei-валидация-и-gregtech).

## Q3 · Статусы редактирования

**[Подтверждено]** Колонка **Editing** и выбранная страница рецепта показывают один из шести уровней. Для строки, объединяющей несколько рецептов, причина показывается на выбранной странице. Уровень редактирования вычисляется из маршрута редактора и сохранённых проверок, технический результат парсинга доступен в Diagnostics. Технический агрегат Companion «without a verified editor projection» убран из панели Runtime. Он считал статус проекции Companion, а Desktop далее выбирал собственный маршрут с учётом исходных определений и адаптеров. [Критерии статуса](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeBrowserView.java#L1510), [панель](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RuntimeIntegrationView.java#L1277), [статус Companion](../../minecraft-companions/neoforge-1.21.1/src/main/java/dev/recipeeditor/neoforge/NeoForgeSnapshotProvider.java#L293).

| Уровень | Критерий |
| --- | --- |
| Специализированный редактор | Редактор открывается через существующий специализированный маршрут. |
| Динамический, слоты редактируемы | Есть динамический маршрут и хотя бы одно действие слота с совпадающей успешной проверкой. |
| Динамический, слоты только для чтения | Слоты видны. Для действия требуется подтверждение роли или успешная проверка сериализатором. |
| Только поля | Динамическая форма доступна, распознанных визуальных слотов нет. |
| Редактировать нечего | JSON сериализатора содержит только служебные поля. |
| Нет редактора | Маршрут недоступен. Показана конкретная причина, например конфликт источника или отсутствие JSON сериализатора. |

В JavaFX проверены ванильный `minecraft:stick` со специализированным редактором и пять собственных рецептов IE, Ender IO и Industrial Foregoing с причинами динамического режима. Проверка UI выполнена на копии снимка, из которой убраны 724 записи viewer для лимита чтения. Проверяемые рецепты не входили в удалённые записи. Эта копия использовалась только для визуального контроля, её **17 046** связанных ID не подменяют полное покрытие из Q2. [Журнал UI](../../.manual-tests/phase51-Q/offline-ui-fixture.log).

**[Подтверждено, блокер]** Полный исходный SQLite-кэш L был успешно записан, но не открылся через `loadLatest`. Декодированные данные занимают **269 891 712 байт** при лимите **268 435 456**. Это отдельный случай после успешной проверки совместимости схемы 1. Замер проводился чтением исходного кэша и на отдельной копии. Лимит в Q не менялся. [Отказ чтения](../../.manual-tests/phase51-Q/offline-ui.log#L11), [замер объёма](../../.manual-tests/phase51-Q/ui-fixture.log#L1), [проверка лимита](../../companion-client/src/main/java/dev/recipeeditor/companionclient/SqliteSnapshotStore.java#L668).

## Q4 · Формы Immersive Engineering

**[Подтверждено]** Для `mineral_mix` внешний путь `/ores/N` или `/spoils/N` определяет слот, а замена записывается внутрь `output` без изменения `chance` и остальных полей. `generator_fuel` сохраняет `/fluidTag` как строковый ID жидкостного тега и не предлагает количество. Роли подтверждены декларативными контрактами по классам `MineralMix.getRandomOre/getRandomSpoil` и `GeneratorFuel` из JAR IE 12.4.2-194. Без контрактов форма определяется, но роль остаётся LOW без подтверждения. Изменения проходят прежний путь проверок `SlotCapabilityChecks → VALIDATE_RECIPE`. [Формы](../../desktop-ui/src/main/java/dev/recipeeditor/ui/InferredRecipeSlots.java#L197), [контракты](../../desktop-ui/src/main/resources/dev/recipeeditor/ui/recipe-role-contracts.json), [тесты пути и сохранения JSON](../../desktop-ui/src/test/java/dev/recipeeditor/ui/InferredRecipeSlotsTest.java#L36), [байткод установленного IE](../../.manual-tests/phase51-Q/ie-serializer-bytecode.txt#L79).

| Группа | Типы / рецепты | Путь | Живая мутация B |
| --- | --- | --- | --- |
| Собственный IE | 1 / 1 | `/ores/0` | Принято |
| Тот же рецепт IE | 0 дополнительных / 0 дополнительных | `/spoils/0` | Принято |
| Собственный IE | 1 / 1 | `/fluidTag` | Принято |
| Ваниль | 0 / 0 | — | Вне этой выборки |

Родной сериализатор отклонил незарегистрированный предмет. Две пробы с отсутствующим **тегом** кодеки приняли, поэтому успешное декодирование не доказывает, что тег имеет членов в игре. Проба замены в приложении берёт тег с непустым списком участников из реестра. [Живая проверка](../../.manual-tests/phase51-jei/live-phase51-q/ie-validation.log), [выбор проб](../../desktop-ui/src/main/java/dev/recipeeditor/ui/SlotCapabilityChecks.java#L124).

## Q5 · Holdout 51034

**[Подтверждено: предусловие отсутствует]** Резервная копия B от seed 51033 содержит **33 JAR/отключённых JAR и 64 физических файла** с метаданными. Текущая B содержит **48 JAR/отключённых JAR и 94 физических файла**. Разница имён — 16 добавлений и 1 удаление, включая замену JAR Companion. Во всех 16 добавленных архивах **0 JSON-рецептов**. Сравнение реестров B с JEI в обоих снимках показало те же **378 записей RecipeType и RecipeSerializer**, новых или удалённых записей **0**. Подходящих новых модов **0 из 3**, собственных типов **0**, рецептов для новой разметки **0 из 45**. Замороженные 51031–51033 не изменялись. [Инвентарь и реестры](../../.manual-tests/phase51-Q/audit-coverage-and-inventory.log), [проверка каждого добавленного JAR](PHASE51B_Q_51034_ELIGIBILITY.tsv).

**[Неподтверждено]** Метрики 51034 для EMI, JEI, объединения и мутаций. Seed не засчитывался на ранее установленных модах. Для этого holdout нужны три новых мода хотя бы с 15 собственными рецептами каждый.

### R7 · Повторная проверка 51034

**[Подтверждено по JAR]** С момента Q в B добавлены два активных архива. Сейчас 50 JAR, из них 47 активны. Из 18 архивов, добавленных по сравнению с 51033, два содержат JSON-рецепты. Ниже считаются файлы в `data/*/recipe` и `data/*/recipes` и различные значения `type`. Тип отнесён к собственным, если его пространство имён совпадает с `modId` из метаданных архива. Общие типы из разных строк могут пересекаться.

| Новый мод и версия | Собственные типы / JSON | Заимствованные типы / JSON | Минимум 15 собственных JSON |
| --- | ---: | ---: | --- |
| Mekanism `10.7.19.85` | 29 / 1 975 | 4 / 240 | Да |
| Mekanism Extras `1.4.2` | 2 / 2 | 23 / 247 | Нет |

**[Неподтверждено в игре]** Регистрация этих типов и число загруженных рецептов после условий и скриптов. Статически подходит **1 мод из 3**. Выборки 51031–51033 сохранены. 45 рецептов для 51034 пока не размечались. Метрики EMI, JEI, объединения и мутаций остаются открытыми. [Инвентарь JAR и значения `type` по строкам](../../.manual-tests/phase51-Q/r7-inventory.log).

## Q6 · Таблица готовности

| Фаза и область | Статус | Доказательство и предел |
| --- | --- | --- |
| 45 · Каталог, выбор и установка Companion | IMPLEMENTED | [Отчёт Phase 45](../../.manual-tests/phase45/PHASE45_REPORT.md), [проверка актуального обновления](PHASE51B_L_P_REPORT.md#p--companion). |
| 45 · Сохранение жидкостей, метаданные машин и прогрев | PARTIAL | Кэш жидкостей подтверждён тестом. У всех жидкостей и машин полный набор runtime-метаданных не проверялся. [Phase 45](../../.manual-tests/phase45/PHASE45_REPORT.md), [тест резолвера](../../registry/src/test/java/dev/recipeeditor/registry/FluidTextureResolverTest.java). |
| 46A/B · Нативные превью, кадрирование и прозрачность GT | PARTIAL | На B готовы 14 501 из 15 333 целей, 832 ошибки рендера. Офлайн переиспользовано 14 289 PNG. [Phase 46B](../../.manual-tests/phase46b/PHASE46B_REPORT.md), [R3](PHASE51B_R3_R6_REPORT.md#r3--кэш-превью). |
| 47 · Редактирование и создание GT8, нативный KubeJS | PARTIAL | [Жизненный цикл](../../app/src/test/java/dev/recipeeditor/app/project/GregTech8RecipeLifecycleTest.java), [проверка ID Builder API](../../exporters/src/test/java/dev/recipeeditor/exporters/GregTechNativeJavaScriptExporterTest.java#L30). Живой экспорт 33 / 34 в каждом из Datapack и KubeJS JSON, acacia boat перекрыт в B. [15 сериализаторов](../../.manual-tests/phase51-jei/live-wide-20261208-120955/wide-summary.tsv). |
| 48 · Единый выбор ингредиентов, AE2 и сохранение структуры | IMPLEMENTED | [Код редактора ингредиентов и контейнеров](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeEditorSidebar.java), [проверки AE2](../../integrations/src/test/java/dev/recipeeditor/integrations/StorageCellDisassemblySchemaTest.java), [Entropy](../../integrations/src/test/java/dev/recipeeditor/integrations/EntropyRecipeSchemaTest.java). |
| 49 · Сетка Assembly Line, Scanner и Research Station | IMPLEMENTED | [Тесты research, связанное сохранение и размещение](../../desktop-ui/src/test/java/dev/recipeeditor/ui/AssemblyLineResearchTest.java), [CHANGELOG](../../CHANGELOG.md). |
| 50 · Обновление Desktop, Companion и упаковка Windows | IMPLEMENTED | [Проверки канала и SHA](../../companion-client/src/test/java/dev/recipeeditor/companionclient/update/GitHubUpdatesTest.java), [сборка и ротация в packaged EXE](PHASE51B_L_P_REPORT.md#o--сборка-windows). Публикация GitHub Release не входила в прогон. |
| 51 · Обнаружение, динамические формы, сериализатор, создание и сохранение | PARTIAL | [Доказательства NeoForge и Forge](PHASE51_DYNAMIC_RECIPE_SCHEMA_REPORT.md). Произвольные кодеки и семантика модов не дают гарантированной визуальной модели или создания. |
| 51B · Покрытие ролей, два источника, подтверждения и безопасные правки | PARTIAL | [Контракты, роли и Q2–Q5](#q2--покрытие-viewer). У теговых форм IE статус сообщает предел проверки кодека. [Отрицательные контроли и R6](PHASE51B_R3_R6_REPORT.md#r6--проверка-ie). |
| 51B · Отмена, офлайн-кэш проверок, stack limits | IMPLEMENTED | В живом UI JEI зафиксировано 15 667 принятых действий для 9 545 слотов. 34 исторические ошибки количества предотвращены до вызова сериализатора. [UI, отмена, офлайн и лимиты](PHASE51B_I_K_REPORT.md#k-jei-валидация-и-gregtech). |
| 51B · Условия и приоритет источников, сверка после экспорта | PARTIAL | B подтвердила ложное условие и оба приоритета. За пределами B приоритеты не перепроверялись. [Живые результаты B](../../.manual-tests/phase51-jei/live-priority-20261208-120119/priority-results.tsv), [KubeJS и acacia boat](#q1--источники-конфликтов-kubejs). |
| 51B · Бюджеты базового сбора, viewer и Desktop | PARTIAL | Полный JEI-снимок подтверждён. R4 измерил 197,5–286,6 с от Collect All до готовности слотов, цель E–H не восстановлена. [Collect All](PHASE51B_L_P_REPORT.md#l--базовый-сбор), [R4](PHASE51B_R3_R6_REPORT.md#r4--замеры-desktop). |
| 51B · SQLite v1/v2, миграция, резервная копия, Optimize cache | IMPLEMENTED | Open Cached Snapshot открыл все 42 506 рецептов B с 17 770 привязками JEI. Optimize cache сократил копию реальной БД с 773 566 464 до 46 739 456 байт, сохранив два поколения. [Фикстуры и откат](PHASE51B_M_REPORT.md), [R1–R2](PHASE51B_R1_R2_REPORT.md). |
| 51B · Повторное использование превью и нестабильные ID GT | PARTIAL | Рецепты и теги исключены из идентичности рендера. Переиспользование всех 14 501 PNG пока не подтверждено. [R3](PHASE51B_R3_R6_REPORT.md#r3--кэш-превью), [объяснение ID GT](PHASE51B_I_K_REPORT.md#k-jei-валидация-и-gregtech). |
| 51B · Forge 1.20.1, GT 7.5.3 | PARTIAL | Рукопожатие, снимок 55 069 рецептов, миграция, специализированный редактор и генерация KubeJS подтверждены. Два машинных черновика отклонены универсальным валидатором Forge. Загрузка сгенерированных скриптов остаётся непроверенной. [R5](PHASE51B_R3_R6_REPORT.md#r5--forge-1201-и-gt-753). |
| 51B · Mekanism в живом экспорте | PARTIAL | В B подтверждены 8 рецептов, 4 сериализатора и полное совпадение `codecPayload` у обоих форматов. [Живой отчёт Mekanism](PHASE51B_MEKANISM_B_REPORT.md). |
| 51B · GT energy_transfer/equipment_foundry/fluid_container в живом экспорте | NOT VERIFIED | Для этих трёх сериализаторов живого прогона нет. |
| 51B · Holdout 51034 | NOT VERIFIED | [Статически подтверждён один подходящий мод из трёх](#r7--повторная-проверка-51034). |

Блокер чтения полного SQLite-кэша закрыт на реальном снимке B. Открыты время Collect All, полное переиспользование превью, универсальная валидация машин GT на Forge, живой экспорт указанных сериализаторов и 51034. Desktop **1.20.0-alpha**, NeoForge Companion **0.3.5**, Forge Companion **0.2.0**, протокол **1**. Оба SHA-256 сверены с локальным каталогом артефактов. Текущая сборка B содержит **0.3.2**. [Версии проекта](../../gradle.properties#L4), [SHA-256 и каталог артефактов](PHASE51B_L_P_REPORT.md#p--companion), [CHANGELOG](../../CHANGELOG.md), [итог Gradle R3–R6](../../.manual-tests/phase51-R36/gradle-final.log#L65).
