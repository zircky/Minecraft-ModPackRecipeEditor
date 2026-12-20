# Phase 53B — источники и типы рецептов

Офлайн-проверка JavaFX на B, архив live-phase51-mekanism-b/wide.mresnapshot, UUID f930b9ca-b7d3-4176-a8d2-7f032a8e1afc. Вход — 44 375 записей. RuntimeRecipeCatalog.java:118 сохраняет прежнее исключение 36 записей AE2. Передан пустой статический индекс, как в проверке Phase 53A. Проверены 44 339 уникальных Recipe ID в каждом режиме. Для каждого ID проверено членство ровно в одной группе и совпадение с пространством имён ID. Строка All не входит в сумму.

## Счётчики

| Мод | Source Mod | Recipe Namespace |
|---|---:|---:|
| minecraft | 1246 | 1246 |
| ae2 | 483 | 483 |
| apotheosis | 135 | 135 |
| apothic_enchanting | 59 | 59 |
| astralsorcery | 222 | 222 |
| create | 1721 | 1721 |
| enderio | 3411 | 3411 |
| gtceu | 32987 | 32987 |
| guideme | 0 | 0 |
| immersiveengineering | 1204 | 1204 |
| industrialforegoing | 201 | 201 |
| mekanism | 1634 | 1634 |
| mekanism_extras | 175 | 175 |
| patchouli | 0 | 0 |
| powah | 171 | 171 |
| rootsclassic | 84 | 84 |
| sophisticatedbackpacks | 77 | 77 |
| sophisticatedcore | 4 | 4 |
| twilightforest | 525 | 525 |
| **Всего** | **44 339** | **44 339** |

Различий между режимами нет. У всех записей неизвестен автор и пространство имён ID есть среди модов снимка. Переносов по явным данным происхождения, по одному лишь сериализатору и в UNKNOWN — по 0. Это результат проверки снимка без статического импорта JAR. При наличии данных об источнике результат может отличаться. Если явных владельцев несколько, выбирается совпадающий с Recipe ID, иначе первый по алфавиту (RecipeFilterIndex.java:74).

У 11 384 рецептов пространство имён сериализатора другое. В 53A эти рецепты входили в две группы, что давало 55 723 в сумме. Теперь у них есть подсказка на отдельной строке результата и в заголовке выбранного рецепта (RecipeBrowserView.java:1855, 1989).

## Почему в фильтре 244 пункта

После исключений в снимке 167 RecipeType и 247 сериализаторов. Фильтр берёт recipe.type().displayId() из определения, полученного редактором (RecipeFilterIndex.java:67). В зависимости от пути разбора это тип или сериализатор (RuntimeRecipeCatalog.java:124–126, 168, 425, 441–469).

165 ID общие для обоих наборов. Вместо minecraft:smithing и apotheosis:gem_cutting отображаются только их сериализаторы. Получается 167 − 2 + 79 = 244. У 11 238 записей displayId отличается от RecipeType, во всех этих случаях он равен сериализатору. Дублирования Recipe ID нет. Четыре сериализатора GT остались под общим minecraft:crafting (452 рецепта).

Рекомендация — сохранить отдельные форматы. Например, shaped и shapeless используют разную структуру крафта. Для общего поиска по RecipeType можно добавить отдельную группировку без потери выбора сериализатора. В 53B набор типов не менялся.

## Все 79 ID, которых нет в наборе RecipeType

| RecipeType | Дополнительный displayId (сериализатор) | Рецепты |
|---|---|---:|
| apotheosis:gem_cutting | apotheosis:purity_upgrade | 5 |
| apothic_enchanting:infusion | apotheosis:potion_charm_infusion | 1 |
| apothic_enchanting:infusion | apothic_enchanting:keep_nbt_infusion | 2 |
| immersiveengineering:arc_furnace | immersiveengineering:generated_list | 1 |
| immersiveengineering:bottling_machine | immersiveengineering:generated_list | 1 |
| immersiveengineering:mixer | immersiveengineering:generated_list | 1 |
| minecraft:crafting | ae2:quartz_cutting | 1 |
| minecraft:crafting | ae2:storage_cell_upgrade | 40 |
| minecraft:crafting | apotheosis:potion_charm_crafting | 1 |
| minecraft:crafting | astralsorcery:celestial_gateway_change_color | 1 |
| minecraft:crafting | astralsorcery:illumination_wand_change_color | 1 |
| minecraft:crafting | create:item_copying | 1 |
| minecraft:crafting | create:toolbox_dyeing | 1 |
| minecraft:crafting | enderio:shaped_entity_storage | 1 |
| minecraft:crafting | gtceu:crafting_shaped_strict | 1521 |
| minecraft:crafting | immersiveengineering:crafting_special_flare_bullet_color | 1 |
| minecraft:crafting | immersiveengineering:crafting_special_jerrycan_refill | 1 |
| minecraft:crafting | immersiveengineering:crafting_special_potion_bullet_fill | 1 |
| minecraft:crafting | immersiveengineering:crafting_special_speedloader_load | 1 |
| minecraft:crafting | immersiveengineering:earmuffs | 1 |
| minecraft:crafting | immersiveengineering:hammer_crushing | 26 |
| minecraft:crafting | immersiveengineering:ie_item_repair | 1 |
| minecraft:crafting | immersiveengineering:no_container_item | 3 |
| minecraft:crafting | immersiveengineering:powerpack | 1 |
| minecraft:crafting | immersiveengineering:revolver_assembly | 1 |
| minecraft:crafting | immersiveengineering:revolver_cycle | 1 |
| minecraft:crafting | immersiveengineering:rgb | 2 |
| minecraft:crafting | immersiveengineering:shader_bag | 1 |
| minecraft:crafting | immersiveengineering:shaped_fluid | 18 |
| minecraft:crafting | immersiveengineering:shapeless_fluid | 1 |
| minecraft:crafting | immersiveengineering:turn_and_copy | 8 |
| minecraft:crafting | mekanism:bin_extract | 1 |
| minecraft:crafting | mekanism:bin_insert | 1 |
| minecraft:crafting | mekanism:clear_configuration | 1 |
| minecraft:crafting | mekanism:mek_data | 146 |
| minecraft:crafting | mekanism_extras:bin_extract | 1 |
| minecraft:crafting | mekanism_extras:bin_insert | 1 |
| minecraft:crafting | minecraft:crafting_decorated_pot | 1 |
| minecraft:crafting | minecraft:crafting_shaped | 6608 |
| minecraft:crafting | minecraft:crafting_shapeless | 2629 |
| minecraft:crafting | minecraft:crafting_special_armordye | 1 |
| minecraft:crafting | minecraft:crafting_special_bannerduplicate | 1 |
| minecraft:crafting | minecraft:crafting_special_bookcloning | 1 |
| minecraft:crafting | minecraft:crafting_special_firework_rocket | 1 |
| minecraft:crafting | minecraft:crafting_special_firework_star | 1 |
| minecraft:crafting | minecraft:crafting_special_firework_star_fade | 1 |
| minecraft:crafting | minecraft:crafting_special_mapcloning | 1 |
| minecraft:crafting | minecraft:crafting_special_mapextending | 1 |
| minecraft:crafting | minecraft:crafting_special_repairitem | 1 |
| minecraft:crafting | minecraft:crafting_special_shielddecoration | 1 |
| minecraft:crafting | minecraft:crafting_special_shulkerboxcoloring | 1 |
| minecraft:crafting | minecraft:crafting_special_suspiciousstew | 1 |
| minecraft:crafting | minecraft:crafting_special_tippedarrow | 1 |
| minecraft:crafting | sophisticatedbackpacks:backpack_dye | 1 |
| minecraft:crafting | sophisticatedbackpacks:backpack_upgrade | 5 |
| minecraft:crafting | sophisticatedbackpacks:basic_backpack | 1 |
| minecraft:crafting | sophisticatedcore:ender_linker_clear | 1 |
| minecraft:crafting | sophisticatedcore:ender_linker_endpoint | 1 |
| minecraft:crafting | sophisticatedcore:upgrade_clear | 1 |
| minecraft:crafting | sophisticatedcore:upgrade_next_tier | 22 |
| minecraft:crafting | twilightforest:casket_repair_recipe | 1 |
| minecraft:crafting | twilightforest:emperors_cloth_recipe | 1 |
| minecraft:crafting | twilightforest:essence_repair_recipe | 1 |
| minecraft:crafting | twilightforest:magic_map_cloning_recipe | 1 |
| minecraft:crafting | twilightforest:maze_map_cloning_recipe | 1 |
| minecraft:crafting | twilightforest:moonworm_queen_repair_recipe | 1 |
| minecraft:crafting | twilightforest:scepter_repair | 4 |
| minecraft:crafting | twilightforest:travellers_gear_modifier_shaped_recipe | 22 |
| minecraft:crafting | twilightforest:travellers_gear_modifier_shapeless_recipe | 4 |
| minecraft:crafting | twilightforest:travellers_vest_gloves_merge_recipe | 1 |
| minecraft:smithing | apotheosis:add_sockets | 1 |
| minecraft:smithing | apotheosis:malice | 1 |
| minecraft:smithing | apotheosis:sized_upgrade_recipe | 27 |
| minecraft:smithing | apotheosis:socketing | 1 |
| minecraft:smithing | apotheosis:supremacy | 1 |
| minecraft:smithing | apotheosis:unnaming | 1 |
| minecraft:smithing | apotheosis:withdrawal | 1 |
| minecraft:smithing | minecraft:smithing_transform | 67 |
| minecraft:smithing | minecraft:smithing_trim | 18 |
| minecraft:smithing | sophisticatedbackpacks:smithing_backpack_upgrade | 1 |
| minecraft:smithing | twilightforest:no_template_smithing | 1 |

## Сериализаторы, которые не получили отдельный пункт

| Сериализатор | displayId | Рецепты |
|---|---|---:|
| gtceu:crafting_facade_cover | minecraft:crafting | 1 |
| gtceu:crafting_shaped_energy_transfer | minecraft:crafting | 447 |
| gtceu:crafting_shaped_fluid_container | minecraft:crafting | 3 |
| gtceu:crafting_tool_head_replace | minecraft:crafting | 1 |

## Офлайн-проверки

- RecipeFilterIndexTest.java:36–109 проверяет приоритет пространств имён, уникальность источника, UNKNOWN, архивы с несколькими модами и обновление счётчиков. GregTechRecipeVisualizationTest.java:139–146 проверяет появление gtceu без фиктивного мода fixture при подключении каталога.
- В первом совместном прогоне Phase52OfflineSlotTest.java:318 превысил тайм-аут одного задания JavaFX при серийном выборе рецептов. Изолированный запуск без изменения теста или тайм-аута с переменными из PHASE52B_PRESENTATION_0_2.md прошёл за 160,801 с. Все 4 теста выполнены, 7 открытий выбора ресурса, 2 000 переключений, 0 созданных панелей черновика при переключениях.
- Локальные артефакты в .manual-tests/phase53b — filters.tsv, rows.tsv, audit.log, screens/, slot.xml, slots/. Путь вывода PNG перенесён в отдельную папку для 53B. Игра не запускалась.
