# Phase 52B · Описания типов и жидкостный слот

Основа — `phase-52a-slot-click`, коммит `1f5471da`. Проверки выполнены офлайн.

## Изменения

| До | После |
| --- | --- |
| Отдельного каталога представления не было | [Пять описаний](../../desktop-ui/src/main/resources/dev/recipeeditor/ui/recipe-type-presentation.json#L1), [приоритет файла пользователя и проверка схемы](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeTypePresentation.java#L25), [документация](../recipe-type-presentation.md). На этом этапе UI использует только implicitFluids. |
| `DynamicRecipeEditor.java:79–143,190–232` | [Чтение подтверждений и фильтрация полей](../../desktop-ui/src/main/java/dev/recipeeditor/ui/DynamicRecipeEditor.java#L77). Удалены диалог, баннер и подготовка примеров только для этого диалога. [Подтверждение и отзыв в модели проекта](../../desktop-ui/src/main/java/dev/recipeeditor/ui/ProjectSlotRoles.java#L33) сохранены. |
| `RecipeEditorSidebar.java:138,412` | [Одна секция Advanced properties](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeEditorSidebar.java#L138). При отсутствии дополнительных полей в динамической форме она скрыта. |
| `InferredRecipeSlots.java:366` | [Убран знак вопроса роли](../../desktop-ui/src/main/java/dev/recipeeditor/ui/InferredRecipeSlots.java#L377). [Объяснение конфликта](../../desktop-ui/src/main/java/dev/recipeeditor/ui/DynamicRecipeEditor.java#L119) сохранено. |
| Отсутствующее превью выводило знак вопроса | Подпись из пути ресурса только для распознанного динамического слота. [RecipeSlotView](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeSlotView.java#L139), [IngredientPreviewCarousel](../../desktop-ui/src/main/java/dev/recipeeditor/ui/IngredientPreviewCarousel.java#L57), [ResourcePreview](../../desktop-ui/src/main/java/dev/recipeeditor/ui/ResourcePreview.java#L134). |
| `RecipeBrowserView.java:507,1526,1980` | [Тип из наблюдения](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeBrowserView.java#L1730), [статус](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeBrowserView.java#L1525) и [просмотр](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeBrowserView.java#L1988) учитывают [числовые жидкости](../../desktop-ui/src/main/java/dev/recipeeditor/ui/ImplicitFluidSlots.java#L22). |
| `DynamicRecipeEditor.java:340`, `InferredRecipeSlots.java:180` | [Ввод количества](../../desktop-ui/src/main/java/dev/recipeeditor/ui/DynamicRecipeEditor.java#L259) и [замена только числа](../../desktop-ui/src/main/java/dev/recipeeditor/ui/InferredRecipeSlots.java#L185). |

## Данные и проверка

**[Подтверждено]** Прошли 106 юнит-тестов Desktop и 4 офлайн-теста JavaFX, без пропусков. 2 000 переключений рецептов без создания боковой панели черновика. Локальные результаты — `.manual-tests/phase52b/offline-javafx.xml:2–26` и `.manual-tests/phase52b/presentation-unit.xml:2–6`.

**[Подтверждено]** В `.manual-tests/phase51-jei/live-phase51-mekanism-b/wide.mresnapshot` есть 44 375 рецептов с codecPayload, 168 типов, 251 сериализатор. Использованы реестры из `live-r11-chemical-e2e/live-project-scope.mresnapshot` той же B. В каждом снимке 902 записи жидкостей. Для изображений использованы сохранённые превью B из `live-phase51-n3` (поколение 1) и ресурсы из резервной копии `backup-phase52-live`.

| Источник | Сериализаторы | Типы | Рецепты |
| --- | ---: | ---: | ---: |
| Точное совпадение с единственным путём зарегистрированной жидкости | 0 | 0 | 0 |
| Описание `immersiveengineering:coke_oven`, поле `/creosote` | 1 | 1 | 3 |

Совпали два ID — `immersiveengineering:creosote` и `gtceu:creosote`. Для выхода IE задан первый. В снимке `immersiveengineering:cokeoven/charcoal` даёт 250 мБ, `cokeoven/coke` — 500 мБ, `cokeoven/coke_block` — 5000 мБ. Автоправило проверяет только положительные целые числа верхнего уровня. Роль такого слота остаётся LOW.

* [Проверки схемы, неоднозначности и автоправила](../../desktop-ui/src/test/java/dev/recipeeditor/ui/RecipeTypePresentationTest.java#L13).
* [Обход снимка](../../desktop-ui/src/test/java/dev/recipeeditor/ui/Phase52OfflineSlotTest.java#L77), [изменение 500 → 750 и сравнение всего JSON](../../desktop-ui/src/test/java/dev/recipeeditor/ui/Phase52OfflineSlotTest.java#L152), [проверка конфликта и дополнительных полей](../../desktop-ui/src/test/java/dev/recipeeditor/ui/Phase52OfflineSlotTest.java#L327).
* [Адаптация теста ранее поддержанных форм](../../desktop-ui/src/test/java/dev/recipeeditor/ui/ModdedRuntimeReconciliationTest.java#L138).
* Локальные PNG сняты через [Node.snapshot](../../desktop-ui/src/test/java/dev/recipeeditor/ui/Phase52OfflineSlotTest.java#L397) в `.manual-tests/phase52b/screens/`. Это состояние до пунктов 3–7.

**[Неподтверждено]** Приём изменённого числа игровым сериализатором. Игра и Prism не запускались. Шкалы шансов и ёмкость групп ещё не измерялись.

## Повторение офлайн-проверки

Из корня проекта в PowerShell с сохранёнными данными B:

~~~powershell
$base = "$PWD/.manual-tests/phase51-jei"
$env:MRE_PHASE52_SNAPSHOT = "$base/live-phase51-mekanism-b/wide.mresnapshot"
$env:MRE_PHASE52_CHEMICALS = "$base/live-r11-chemical-e2e/live-project-scope.mresnapshot"
$env:MRE_PHASE52_ASSETS = "$base/backup-phase52-live"
$env:MRE_PHASE52_SCREENS = "$PWD/.manual-tests/phase52b/screens"
$env:MRE_DATA_HOME = "$base/live-phase51-n3/desktop-isolated"
$env:MRE_PHASE52_PREVIEW_SCOPE = "20089fb8a6045b078c9d00d0e34056408a1aced4820dc71c7e6deec048c0bd1d"
$env:MRE_PHASE52_PREVIEW_GENERATION = "1"
.\gradlew.bat --offline :desktop-ui:test :desktop-ui:integrationTest --tests '*Phase52OfflineSlotTest' "-PruntimeSnapshotFile=$env:MRE_PHASE52_SNAPSHOT" --rerun-tasks
~~~
