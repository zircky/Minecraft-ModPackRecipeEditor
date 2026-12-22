# Phase 53E — Ender IO, пункт 1

Офлайн-проверка. Сборка B, Ender IO 8.2.14-beta. Архивные данные относятся к phase51-jei/live-phase51-n3. Новые результаты Minecraft здесь не заявлены.

## 832 пустых кадра

| Мод и модель | Записей | Основание |
|---|---:|---|
| Ender IO clear_glass | 336 | item → block/clear_glass → tinted_cube_all → tinted_cube, cutout |
| Ender IO fused_quartz | 336 | item → block/fused_quartz → tinted_cube_all → tinted_cube, cutout |
| Ender IO painted | 12 | собственный loader enderio:painted_block с reference |
| GT borderless_lamp | 16 | стандартные ключи предметов |
| GT borderless_lamp | 128 | 16 цветов × 8 комбинаций inverted, bloom, lit |
| AE2 | 4 | paint, matrix_frame, wrapped_generic_stack, cable_bus |

[Подтверждено] Исходная таблица в .manual-tests/phase51-R10-R14/preview-failure-ids.tsv. Для оставшихся 128 взят snapshot.db по пути из live-phase51-n3/baseline/snapshot-1.txt, generation=1. Из properties.codecPayload.outputs["gtceu:item"][0].content.ingredient берутся items и components в исходном порядке ключей. SHA-256 от строки item|components|SHA256(компактный JSON components)|64 совпадает с 128 именами файлов без расширения. См. InventoryPreviewProvider.java:284 и [все варианты](PHASE53E_LAMP_VARIANTS.tsv). Порядок полей влияет на старый ключ. Данные других сессий нельзя использовать для его точного восстановления без сверки.

## Модели

В JAR assets/enderio/models/item и assets/enderio/models/block проверено 684 цепочки. Ни одна из этих цепочек не указывает builtin/entity. EnderIOClient.lambda$registerItemColorHandlers$17 возвращает MapColor.col без альфы (.manual-tests/phase53e/client.txt:1025–1027). PaintedBlockColor.getColor(ItemStack,int) при отсутствии BLOCK_PAINT возвращает 0 (.manual-tests/phase53e/paint.txt, байт-код 40–41). PaintedBlockModel$ItemModel.isCustomRenderer() возвращает false, getQuads использует кэш (.manual-tests/phase51-R10-R14/enderio-painted-item.javap.txt:26–59). Собственный loader сам по себе не означает BlockEntityWithoutLevelRenderer.

[Неподтверждено] Число фактических квадов bakedModel на клиенте и влияние ресурс-паков. Из JSON нельзя вывести число вызовов BlockEntityWithoutLevelRenderer. Повтор в ClientInventoryCapture.java:342–356 выполняется только для пустого кадра обычного BlockItem без варианта и без custom renderer. OpaqueRgbTint.java:14–34 исправляет нулевую альфу, для отсутствующей краски использует белое умножение. Альфа текстуры сохраняется. При повторно пустом кадре сохраняется UNSUPPORTED (PersistentItemPreviews.java:150–162). Старые отказы доступны для повторного сбора через FAILED (InventoryPreviewProvider.java:1045–1047).

## Контрольные иконки

[Подтверждено] Проверены SHA-256, декодирование PNG и ненулевая альфа пикселей в архиве. Все 20 уже имели PNG. Привязка vat_fermenting → enderio:vat задана в recipe-type-presentation.json:35. Примеры тегов реагентов из data/c/tags/item/dusts в JAR — grains_of_pizeallity, grains_of_prescience, grains_of_the_end.

| enderio ID | Родитель или loader | PNG | Видимых пикселей |
|---|---|---|---:|
| vat | enderio:block/vat | 64x64 | 2744 |
| sag_mill | enderio:block/sag_mill | 64x64 | 2744 |
| alloy_smelter | enderio:block/alloy_smelter | 64x64 | 2744 |
| pulsating_powder | minecraft:item/generated | 64x64 | 1408 |
| prescient_powder | minecraft:item/generated | 64x64 | 1408 |
| ender_crystal_powder | minecraft:item/generated | 64x64 | 1888 |
| powdered_obsidian | minecraft:item/generated | 64x64 | 1408 |
| conduit | enderio:conduit_item | 64x64 | 1532 |
| conduit_binder | minecraft:item/generated | 64x64 | 1472 |
| conduit_probe | minecraft:item/generated | 64x64 | 1600 |
| conductive_alloy_ingot | minecraft:item/generated | 64x64 | 2112 |
| dark_steel_ingot | minecraft:item/generated | 64x64 | 2112 |
| end_steel_ingot | minecraft:item/generated | 64x64 | 2112 |
| energetic_alloy_ingot | minecraft:item/generated | 64x64 | 2112 |
| pulsating_alloy_ingot | minecraft:item/generated | 64x64 | 2112 |
| redstone_alloy_ingot | minecraft:item/generated | 64x64 | 2112 |
| soularium_ingot | minecraft:item/generated | 64x64 | 2112 |
| vibrant_alloy_ingot | minecraft:item/generated | 64x64 | 2624 |
| conduit_binder_composite | minecraft:item/generated | 64x64 | 1280 |
| grains_of_infinity | minecraft:item/generated | 64x64 | 1664 |

[Неподтверждено] Число восстановленных превью и показ в редакторе с новым Companion проверяются в пункте 3. Живая сборка не менялась.
