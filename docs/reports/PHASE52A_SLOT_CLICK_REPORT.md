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

В этом офлайн-прогоне отклонение кодеком проверено через тестовый ответ интерфейса валидации. Время прокрутки полного каталога B не измерялось.

## Живая проверка на B через Prism

**[Подтверждено]** Прогон на Desktop `500e7ce1`, Minecraft 1.21.1 NeoForge, JEI и Companion 0.3.6. Оснастка JavaFX активировала штатные контролы в подключённом Desktop. Из свежего снимка в браузере открыты четыре рецепта. Четыре прямых клика открыли picker с исходным значением без промежуточного выбора операции и без подтверждения роли. [Журнал Desktop](../../.manual-tests/phase51-jei/live-phase52-live-retry/desktop-ui.log#L116).

| Рецепт | Слот | Picker и исходное значение |
| --- | --- | --- |
| `create:crushing/amethyst_block` | Вход | Item, `minecraft:amethyst_block` |
| `create:crushing/amethyst_block` | Выход | Item, `minecraft:amethyst_shard` |
| `mekanism:evaporating/lithium` | Вход | Fluid tag, `c:brine` |
| `mekanism:chemical_infusing/hydrogen_chloride` | Левый вход | Chemical, `mekanism:hydrogen` |

**[Подтверждено]** В `mekanism:pigment_extracting/terracotta/white` контрольный `neoforge:intersection` принят. После правки `/input` через **Edit slot JSON** реальный `VALIDATE_RECIPE` отклонил неизвестный `mre_phase52:missing_ingredient` с ошибкой реестра `neoforge:ingredient_serializer`. Desktop показал причину. JSON черновика совпал с исходным, **Save recipe** осталась недоступна, проект содержал 0 изменений. Первый прогон дошёл до отправки того же черновика, но получил тайм-аут. Повторный запуск прошёл с временно отключённой паузой при потере фокуса. [Ответ кодека и проверка черновика](../../.manual-tests/phase51-jei/live-phase52-live-retry/desktop-ui.log#L119), [тайм-аут первого прогона](../../.manual-tests/phase51-jei/live-phase52-live/desktop-ui.log#L122).

**[Подтверждено]** Для Chemical Infusing через picker заменён `/left_input/chemical` с `mekanism:hydrogen` на `mekanism:oxygen`. Валидация приняла правку слота и полный черновик при сохранении. Проект сохранён с одной правкой, мастер перечитал его с диска и экспортировал один рецепт и `pack.mcmeta`. После загрузки datapack и перезапуска копии мира прочитанный `codecPayload` целиком совпал с экспортом. [Сохранение и экспорт](../../.manual-tests/phase51-jei/live-phase52-live-retry/desktop-ui.log#L123), [обратное чтение](../../.manual-tests/phase51-jei/live-phase52-live-retry/readback-collection.log#L172).

**[Подтверждено]** В B по SHA-256 восстановлены 98 файлов `mods`, один файл `config/mre_companion` и `options.txt`. Исходный Companion 0.3.2 возвращён. JEI включён, EMI отключён. Закрыты только процессы прогона, сборка A не менялась. [Восстановление](../../.manual-tests/phase51-jei/live-phase52-live-retry/orchestration.log#L21).
