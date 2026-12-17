# Phase 52A · Клик по слоту

Ветка `phase-52a-slot-click` создана от `origin/master` (`a903831e`). Локальный `master` отставал и не содержал Phase 51B. Версия Desktop осталась 1.21.0-alpha.

## Код до и после

| Поведение | До | После |
| --- | --- | --- |
| Клик и роль | `DynamicRecipeEditor.java:109`, `InferredRecipeSlots.java:71` | [Проверка формы и конфликтов](../../desktop-ui/src/main/java/dev/recipeeditor/ui/InferredRecipeSlots.java#L72), [EMI/JEI](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeViewerRoles.java#L154), [обработчик клика](../../desktop-ui/src/main/java/dev/recipeeditor/ui/DynamicRecipeEditor.java#L144). LOW остаётся отмеченной, а конфликт закрывает слот. |
| Picker и количество | `DynamicRecipeEditor.java:293`, `IngredientPicker.java:138` | [Прямой picker](../../desktop-ui/src/main/java/dev/recipeeditor/ui/DynamicRecipeEditor.java#L336), [ограничение количества](../../desktop-ui/src/main/java/dev/recipeeditor/ui/IngredientPicker.java#L93). Picker использует тип и текущее значение слота. Число доступно только при наличии пути количества. Составной ингредиент и BlockState правятся по своему пути в JSON. |
| Валидация | `RecipeEditorSidebar.java:458` и `:994` | [Проверка до применения](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeEditorSidebar.java#L989). При отказе исходный черновик остаётся прежним. Офлайн черновик сохраняется с признаком pending, который использует существующий барьер экспорта. |
| Просмотр | `RecipeBrowserView.java:1935` и `:2029` | [Встроенный вид слотов](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeBrowserView.java#L1980). Клик открывает черновик и нужный picker. Для настроек рецепта остаётся отдельная команда Edit properties. |
| Подтверждение роли и поля | `DynamicRecipeEditor.java:68` и `:347` | [Баннер с путями и отзывом](../../desktop-ui/src/main/java/dev/recipeeditor/ui/DynamicRecipeEditor.java#L108), [ввод полей](../../desktop-ui/src/main/java/dev/recipeeditor/ui/DynamicRecipeEditor.java#L378). Числовой ввод применяется через Enter или при потере фокуса. |

## Проверки

**[Подтверждено]** В офлайн JavaFX проверен штатный RecipeBrowserView. Рецепты взяты из сохранённого `live-phase51-mekanism-b/wide.mresnapshot`. Реестры и теги взяты из более позднего `live-r11-chemical-e2e/live-project-scope.mresnapshot` той же B, где Companion уже сохранял химикаты. Взяты шесть исходных payload. Наблюдения EMI/JEI для конфликтов подставлены в отдельном детерминированном тесте. [Проверка снимка](../../desktop-ui/src/test/java/dev/recipeeditor/ui/Phase52OfflineSlotTest.java#L45), [проверка конфликта](../../desktop-ui/src/test/java/dev/recipeeditor/ui/RecipeViewerRolesTest.java#L82).

| Рецепт | Слот | Окно и исходное значение |
| --- | --- | --- |
| `create:crushing/amethyst_block` | Вход | Item, `minecraft:amethyst_block` |
| `create:crushing/amethyst_block` | Выход | Item, `minecraft:amethyst_shard`, количество 3, предел 64 |
| `immersiveengineering:crusher/raw_ore_aluminum` | Вход | Item tag, `c:raw_materials/aluminum` |
| `enderio:sag_milling/cobblestone` | Выход | Item, `minecraft:gravel` |
| `mekanism:chemical_infusing/hydrogen_chloride` | Левый вход | Chemical, `mekanism:hydrogen` |
| `mekanism:evaporating/lithium` | Вход | Fluid tag, `c:brine` |
| `twilightforest:uncrafting/tipped_arrow` | `/key/A` | Item, `minecraft:arrow`. У данного архивного рецепта роль из контракта, без противоположного наблюдения. Отдельный JUnit-контроль подтверждает блокировку при противоречии. |

**[Подтверждено]** 2 000 вызовов штатного `RecipeBrowserView.select` на этом наборе не создали ни одной панели черновика. Фактический клик по слоту после выбора создал панель и открыл один picker. Другие JavaFX-проверки подтвердили сохранение офлайн-черновика без кэшированной проверки, отказ через тестовый ответ кодека без изменения JSON и ввод числового поля без Apply.

**[Неподтверждено в игре]** Minecraft, Prism, живое подключение Companion и экспорт с перезагрузкой мира не запускались. Отклонение кодеком проверено через тестовый ответ того же интерфейса валидации. Офлайн-проверка не измеряла время прокрутки полного каталога B.
