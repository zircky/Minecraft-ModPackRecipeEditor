# Phase 51B · Mekanism в сборке B

## Снимок

**[Подтверждено]** Prism запустил B с Minecraft 1.21.1, Mekanism 10.7.19.85 и временным Companion 0.3.5. Рукопожатие прошло по протоколу 1 с `recipe-validation-v1`. Базовый снимок сохранён и повторно прочитан с проверкой контрольных сумм. Базовый сбор занял 87,9 с. [Журнал Companion](../../.manual-tests/phase51-jei/live-phase51-mekanism-b/wide-collection.log#L193), [проверка снимка при сохранении](../../companion-client/src/main/java/dev/recipeeditor/companionclient/RuntimeSnapshotService.java#L73).

| Группа | Рецептов | Наблюдаемых Recipe Type | Serializer ID |
| --- | ---: | ---: | ---: |
| Вся B | 44 375 | 168 | — |
| `mekanism:*` по сериализатору, с `codecPayload` | 1 515 | 26 | 29 |
| `mekanism_extras:*` по сериализатору, с `codecPayload` | 2 | 1 | 2 |

## Живая проверка правок и экспорта

**[Подтверждено]** В каждом из восьми черновиков изменено одно поле. Все восемь принял родной сериализатор через `VALIDATE_RECIPE`. Штатные экспортёры записали Datapack JSON и KubeJS JSON. Каждый формат загружен отдельным перезапуском тестового мира. После каждого перезапуска Companion перечитал рабочие рецепты по тем же ID. Во всех 16 сравнениях совпали изменённое значение и весь `codecPayload`. [Допуск черновиков](../../.manual-tests/phase51-jei/live-phase51-mekanism-b/wide-preparation.tsv#L2), [Datapack JSON](../../.manual-tests/phase51-jei/live-phase51-mekanism-b/wide-datapack-results.tsv#L2), [KubeJS JSON](../../.manual-tests/phase51-jei/live-phase51-mekanism-b/wide-kubejs-results.tsv#L2).

| Recipe ID | Поле | До → после | Datapack | KubeJS JSON |
| --- | --- | ---: | --- | --- |
| `mekanism:crushing/bone` | `/output/count` | 6 → 7 | Применилось | Применилось |
| `mekanism:crushing/blaze_rod` | `/output/count` | 4 → 5 | Применилось | Применилось |
| `mekanism:enriching/clay_ball` | `/output/count` | 4 → 5 | Применилось | Применилось |
| `mekanism:enriching/glowstone_dust` | `/output/count` | 4 → 5 | Применилось | Применилось |
| `mekanism:sawing/bookshelf` | `/secondary_output/count` | 3 → 4 | Применилось | Применилось |
| `mekanism:sawing/bamboo_block` | `/main_output/count` | 9 → 10 | Применилось | Применилось |
| `mekanism:metallurgic_infusing/clay_to_slime_ball` | `/chemical_input/amount` | 10 → 11 | Применилось | Применилось |
| `mekanism:metallurgic_infusing/clay_to_slime_block` | `/output/count` | 4 → 5 | Применилось | Применилось |

**[Подтверждено]** В отдельном запуске Desktop каталог из 44 375 рецептов открылся офлайн. По одному рецепту каждого из четырёх проверенных типов выбрано в `RecipeBrowserView`, доступность редактирования подтверждена для всех четырёх. Правки в живом прогоне выполнены через черновики и сервисы приложения из тестового драйвера. Ввод значений через визуальный слот имеет статус **[Неподтверждено]**. [Журнал Desktop](../../.manual-tests/phase51-jei/live-phase51-mekanism-b/editor-ui.log#L28), [проверка доступности редактирования](../../desktop-ui/src/main/java/dev/recipeeditor/ui/RecipeBrowserView.java#L1482), [валидация](../../companion-client/src/main/java/dev/recipeeditor/companionclient/CompanionConnectionService.java#L497), [Datapack Recipe Exporter](../../exporters/src/main/java/dev/recipeeditor/exporters/DatapackRecipeExporter.java#L33), [KubeJS Data Exporter](../../exporters/src/main/java/dev/recipeeditor/exporters/KubeJsDataExporter.java#L51).

**[Неподтверждено]** Экспорт остальных сериализаторов Mekanism, экспорт Mekanism Extras и нативный JavaScript KubeJS. Источники viewer в этот прогон не собирались. Выборка 51034 не затронута.

## Восстановление сборки

**[Подтверждено]** Исходный `0.3.2` заменён на `0.3.5` только на время теста. SHA‑256 обоих JAR зафиксированы. После прогона сверены и восстановлены 98 файлов `mods` и один файл конфигурации. Восемь временных JSON KubeJS удалены, тестовый мир перемещён к журналам. JEI остался активен, EMI отключён. Сборка A не использовалась. [Резервная копия и восстановление](../../.manual-tests/phase51-jei/live-phase51-mekanism-b/orchestration.log#L35).
