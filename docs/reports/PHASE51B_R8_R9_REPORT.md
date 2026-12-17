# Phase 51B · R8–R9

## R8 · Профиль Desktop

Тестовый корпус — сохранённая копия B с **42 506 рецептами, 143 типами, 17 770 привязками Recipe ID и 32 099 наблюдениями JEI**. База сравнения — `c233ab24`, где код Desktop идентичен `4ea0cf25`. После изменения измерены классы из `38425e6f` поверх тех же зависимостей. Для JFR использовались Java 21, `-Xmx2g` и `settings=profile`. У собранного Windows-дистрибутива в `MinecraftRecipeEditor.cfg` тоже указан `-Xmx2g`. R4 измерялся с `-Xmx1950m`. Профили воспроизводят чтение готовой БД, построение каталога и сохранение базы офлайн. Время подготовки измерено на маршруте объединения реестров, рецептов и `RuntimeRecipeCatalog.prepare`. В него не входят отрисовка, формирование списков JavaFX и полная цепочка Collect All. [Сборка Windows](../../gradle/windows-packaging.gradle.kts#L161), [живые замеры R4](PHASE51B_R3_R6_REPORT.md#r4--замеры-desktop).

**[Подтверждено]** Профили выделили разные источники нагрузки:

| Этап | Что оказалось горячим |
| --- | --- |
| Каталог | `RuntimeRecipeCatalog.prepare`, `GregTechRecipeVisualization.project`, копирование JSON в `Recipe.propertiesWithoutViewer`, многократная компиляция регулярных выражений в `ResourceLocation`. |
| Вывод ролей | `RecipeViewerRoles.collect` парсит данные viewer, `RuntimeData.location` проверяет ID каждого варианта и раньше заново компилировал шаблон. В первом профиле только массивы `boolean[]` и `int[]` под `RuntimeData.location` дали около 2,7 ГиБ суммарного веса выборки аллокаций. Это поток аллокаций, а не размер живой кучи. |
| Открытие | `SqliteSnapshotStore.readRows/readRecipes`, строгий `ProtocolCodec.value`, распаковка и повторная запись строки JSON в `Recipe.withStoredViewerRows`. |
| Сохранение | В выборке JVM лидируют `RecipePropertiesAdapter.write`, `SqliteSnapshotStore.writeRows` и `writeViewerRows`. За три записи вес выборки аллокаций `byte[]` из этих двух методов SQLite — около 939 МиБ. Первый commit занял 2,0 с, повторный — 0,6 с. |

В Desktop шаблоны проверок ID теперь переиспользуются. Допустимые символы, границы валидации и JSON не изменились. [Проверка ID ядра](../../core/src/main/java/dev/recipeeditor/core/ResourceLocation.java#L10), [проверка ID протокола](../../companion-protocol/src/main/java/dev/recipeeditor/companionprotocol/RuntimeData.java#L305), [JFR по горячим методам](../../.manual-tests/phase51-R89/jfr-catalog-first.log).

| Метрика без игры | База, три замера, с | С переиспользованием шаблонов, три замера, с |
| --- | --- | --- |
| Чтение архивного SQLite в свежей JVM | 12,64 / 13,51 / 16,19 | 15,70 / 12,50 / 22,08 |
| Подготовка каталога с объединением реестра и рецептов | 28,17 / 32,34 / 59,47 | 28,53 / 38,33 / 26,23 |
| Сохранение базы, первый и два повторных прохода | 18,48 / 3,23 / 12,16 | 26,72 / 2,78 / 8,17 |
| Сохранение viewer | 2,20 / 1,93 / 1,70 | 1,59 / 1,53 / 2,07 |
| Открытие только что сохранённого полного снимка SQLite | 29,17 / 14,10 / 10,40 | 11,37 / 10,18 / 9,69 |

Третий базовый запуск каталога перекрывался с разбором предыдущих JFR. Его значение оставлено в таблице для прозрачности. Все шесть повторов SQLite проверили полное равенство исходного и прочитанного снимков. В офлайн-профилях не было Full GC. Вес выборки аллокаций при выводе ролей снизился примерно на **71%**, с 6 213–6 224 до 1 779–1 878 МиБ. Для каталога он снизился примерно на **25%**, с 6 587–6 700 до 4 973–5 044 МиБ. В первом повторе сохранения новой БД сам commit занял **17,6 с**, а запись — **8,8 с**. Это объясняет выброс записи в этом повторе. [Профиль каталога](../../.manual-tests/phase51-R89/catalog-1.log), [SQLite до](../../.manual-tests/phase51-R89/storage.log), [SQLite после](../../.manual-tests/phase51-R89/optimized-storage.log), [JFR до](../../.manual-tests/phase51-R89/jfr-baseline.log), [JFR после](../../.manual-tests/phase51-R89/jfr-optimized.log).

**[Неподтверждено]** Стабильные цели 30 с на каталог и 20 с на открытие. В двух из трёх запусков уложились по каждой метрике изолированно. Вся цепочка Collect All на B после изменения не прогонялась. Эти результаты не сравниваются напрямую со временем от клика до открытых слотов из R4. [Профили после изменения](../../.manual-tests/phase51-R89/optimized-1.log).

**[Подтверждено по коду и журналам]** Между E–H (`17cd5c9b`) и R4 код `RuntimeRecipeCatalog` не менялся. Статусы Q3 вычисляются в браузере для видимых строк и деталей, а не в основном цикле подготовки каталога. Панель покрытия парсит viewer отдельной задачей. Q3 добавила сводку по уже подсчитанным типам. Вывод ролей существовал в E–H, позднее он получил защиту от усечённых вариантов и теговых форм. Объём входа viewer вырос с 65,2 до 103,1 МБ. Старый повторный overlay мог хранить те же наблюдения дважды, в JSON рецепта и в отдельной таблице. R1 убрал дублирование при записи. В R4 одновременная работа со старым каталогом и проверкой превью увеличивала давление на кучу. Пять полных GC дали около 6,2–6,4 с суммарной паузы и объясняют лишь часть разницы. **[Неподтверждено]** Изолированный вклад каждого изменения в полное время Collect All. [История дубля overlay](PHASE51B_R1_R2_REPORT.md#r1--полный-снимок-b), [статус Q3](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeBrowserView.java#L1960), [задача панели](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RuntimeIntegrationView.java#L1283), [вывод ролей](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeViewerRoles.java#L100).

## R9 · Forge 1.20.1 и GT 7.5.3

**[Подтверждено]** Для машинного черновика `codecPayload.type` содержит `gtceu:assembler`, а поле `serializer` самой runtime-записи — `gtceu:machine`. В JAR GT 7.5.3 `GTRecipeTypes.register` регистрирует новый `GTRecipeSerializer` под ID машины, а `GTRecipe.getSerializer()` возвращает статический `GTRecipeSerializer.SERIALIZER`, зарегистрированный под `gtceu:machine`. `GTRecipeSerializer.fromJson` разбирает машинный `type` через реестр GT. Старая проверка Forge 0.2.0 сравнивала эти разные экземпляры по ссылке. [Байткод кодека GT](../../.manual-tests/phase51-R36/gt753-serializer.javap.txt#L499), [проверка alias в Forge](../../minecraft-companions/forge-1.20.1/src/main/java/dev/recipeeditor/forge/ForgeSnapshotProvider.java#L71).

Forge 0.2.1 оставляет вызов родного сериализатора. Для несовпадающей ссылки проверяет пространство `gtceu`, точное совпадение декодированного типа, совпадение класса alias с зарегистрированным `gtceu:machine` и возврат именно этого общего экземпляра. Для прочих сериализаторов сохраняется проверка исходной идентичности. **[Подтверждено в игре]** В Prism получен снимок **55 069 рецептов и 118 типов**. Правка Assembler принята. Контроль с `duration: "invalid"` отклонён с `Not a number`. Проект с правкой сохранён и прочитан, штатный экспортёр записал KubeJS JavaScript с `event.remove` по полному ID и `.duration(101)`. [Сборка Forge](../../.manual-tests/phase51-R89/forge-build.log), [валидация и проект](../../.manual-tests/phase51-jei/live-phase51-r9-forge/before-collection.log), [экспорт сохранённого проекта](../../.manual-tests/phase51-jei/live-phase51-r9-forge/offline-export.log).

**[Подтверждено]** После перезапуска копии мира KubeJS загрузил скрипт. Forge Companion вернул тот же ID `gtceu:assembler/assemble_nether_bricks_into_wall` с длительностью **101 вместо 100**. Объём проверки — **1 тип и 1 рецепт**. Полный JSON отличается только представлением схемы 13. Builder обернул `gtceu:circuit` в `gtceu:sized` с `count: 1`, сохранив `configuration: 13` во вложенном ингредиенте. Ввод в визуальный слот и изготовление предмета в самой машине в R9 **[Неподтверждено]**. Правка выполнена через `RecipeEditorService.update` и `FileProjectPersistence`. [Загрузка скрипта](../../.manual-tests/phase51-jei/live-phase51-r9-forge-after/kubejs-server.log#L11), [повторное чтение](../../.manual-tests/phase51-jei/live-phase51-r9-forge-after/after-collection.log), [фактический diff](../../.manual-tests/phase51-R89/forge-codec-diff.txt).

В обоих прогонах восстановлены **37 файлов mods и один конфиг**, исходный Forge Companion 0.1.4 возвращён, временный скрипт удалён. SHA‑256 проверенного тестового JAR 0.2.1 — `dfc5c65a200a3dd7dfdcae86588bbf2c1d689878c5cf6e66da696e3ac9965599`. JAR собран на `c233ab24` с исправлением из `3cc4c4f6`. [Байткод регистрации alias](../../.manual-tests/phase51-R89/gt753-alias.javap.txt#L767), [журнал восстановления](../../.manual-tests/phase51-jei/live-phase51-r9-forge-after/orchestration.log#L11).

### Сравнение с версией до Phase 45

Исторический срез проверен по `e4717839` (Desktop 1.17.0-alpha, Forge Companion 0.1.4). Живой прогон этого Desktop в R9 не повторялся.

| Возможность | До Phase 45 | R9 |
| --- | --- | --- |
| Редактирование GT | Специализированный маршрут и локальные проверки `GregTechRecipeMapper`. | Маршрут сохранён. Успешная живая проверка кодеком дополнительно подтверждена отдельно. |
| Запрос проверки в Forge | Возможность `recipe-validation-v1` ещё отсутствовала. | 0.2.1 принимает подтверждённый машинный alias и отклоняет невалидный черновик. |
| Нативный KubeJS | Уже существовал Forge-адаптер для GT 7.5.3 / KubeJS 2001.6.5-build.26. | Использован тот же продуктовый маршрут `GregTechNativeJavaScript` с сохранением Recipe ID. |

[Журнал Gradle для Core, Companion Protocol, Companion Client, Desktop UI и Exporters](../../.manual-tests/phase51-R89/desktop-tests.log).
