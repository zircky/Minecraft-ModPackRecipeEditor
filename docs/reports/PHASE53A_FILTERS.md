# Phase 53A — офлайн-проверка фильтров

База — d94bd1da24da444ac9fc0e9a17c7dc9b6923b24f. Использован сохранённый снимок B «live-phase51-mekanism-b/wide.mresnapshot» (f930b9ca-b7d3-4176-a8d2-7f032a8e1afc). Minecraft не запускался.

В архиве 44 375 определений. RuntimeRecipeCatalog исключил 33 ae2:matter_cannon и по одному ae2:add_item_upgrade, ae2:remove_item_upgrade и ae2:facade. В интерфейсе 44 339 определений. В снимке у этих рецептов 167 разных RecipeType. В списке редактора 244 разных displayId, в том числе отдельные сериализаторы крафта.

Проверка использовала Runtime без статических определений. В снимке автор неизвестен. Source Mod учитывает пространства имён ID и сериализатора с устранением повторов внутри одного мода. Суммировать строки Source Mod для подсчёта уникальных рецептов нельзя. Recipe Namespace учитывает только ID рецепта. Счётчики сверены отдельно по recipes.jsonl. Прочерк означает отсутствие пункта в списке.

| Мод | Source Mod, рецепты | Типы | Recipe Namespace, рецепты | Типы |
|---|---:|---:|---:|---:|
| ae2 | 483 | 13 | 483 | 13 |
| apotheosis | 135 | 17 | 135 | 17 |
| apothic_enchanting | 62 | 4 | 59 | 4 |
| apothic_spawners | 26 | 1 | — | — |
| astralsorcery | 222 | 13 | 222 | 13 |
| create | 1721 | 25 | 1721 | 25 |
| enderio | 3411 | 15 | 3411 | 15 |
| gtceu | 32987 | 66 | 32987 | 66 |
| guideme | 0 | 0 | 0 | 0 |
| immersiveengineering | 1204 | 43 | 1204 | 43 |
| industrialforegoing | 201 | 9 | 201 | 9 |
| mekanism | 1755 | 33 | 1634 | 33 |
| mekanism_extras | 175 | 23 | 175 | 23 |
| minecraft | 12443 | 24 | 1246 | 24 |
| patchouli | 0 | 0 | 0 | 0 |
| powah | 171 | 5 | 171 | 5 |
| rootsclassic | 84 | 5 | 84 | 5 |
| sophisticatedbackpacks | 77 | 6 | 77 | 6 |
| sophisticatedcore | 26 | 5 | 4 | 4 |
| twilightforest | 540 | 20 | 525 | 20 |

## Время JavaFX, мс

Один проход после подготовки каталога. Смена мода измерена от постановки выбора в очередь JavaFX до применения результата и проверки состояния (опрос через 15 мс). Включает группировку и обновление таблицы. Открытие — от show() до CSS и layout, без записи PNG. Значения зависят от прогрева и нагрузки. Сравнения с предыдущей версией нет.

| Режим | Мод | Смена мода | Открытие списка типов |
|---|---|---:|---:|
| Source Mod | gtceu | 1162.4 | 162.0 |
| Source Mod | create | 357.4 | 111.6 |
| Source Mod | mekanism | 126.1 | 86.9 |
| Source Mod | enderio | 281.5 | 68.8 |
| Source Mod | immersiveengineering | 98.4 | 98.7 |
| Source Mod | ae2 | 71.6 | 60.4 |
| Source Mod | astralsorcery | 217.2 | 50.2 |
| Source Mod | Открытие списка модов | — | 151.0 |
| Recipe Namespace | gtceu | 120.6 | 83.7 |
| Recipe Namespace | create | 187.8 | 50.8 |
| Recipe Namespace | mekanism | 202.5 | 44.3 |
| Recipe Namespace | enderio | 175.1 | 76.8 |
| Recipe Namespace | immersiveengineering | 56.4 | 61.4 |
| Recipe Namespace | ae2 | 125.5 | 41.9 |
| Recipe Namespace | astralsorcery | 30.4 | 45.4 |
| Recipe Namespace | Открытие списка модов | — | 76.2 |

В каждом режиме проверены 7 модов. После выбора gtceu:assembler и перехода к Create выбран All types. Для всех 14 переключений проверены количество строк рецептов до группировки и размер списка типов. Локальные артефакты сохранены в .manual-tests/phase53a (audit.log, filters.tsv, screens/).
