# Phase 27 — Извлечение содержимого рецептов GTCEu

Ветка `feat/phase-27-dynamic-gregtech-recipe-types`. Desktop `1.2.1-alpha`. [Изменённые файлы](PHASE27_EXTRACTION_FILES.txt).

## Диагностика

Установлен GTCEu `8.0.0-SNAPSHOT+e24b238` для Minecraft 1.20.1. SHA-256 JAR `448E1CCA586DEC48005BBA818151B056AC2C00D23C1A421376BA3E16214AA2FD`. Установленный в ISG Companion имел SHA-256 `3CEB19BCA6B4979292F12D2DC177C72517E305EDFDDF28656D837861FB4E6EAA`. Он отличался от сборки в рабочем каталоге ещё до текущего исправления.

Проверен SQLite `e0fb68a7-32a3-444f-a519-b5d5b883bfb6` с 98 937 рецептами. В нём `gtceu:assembly_line/wetware_mainframe_uhv` и `gtceu:alloy_blast_smelter/adamantine` имеют фактический класс `com.gregtechceu.gtceu.api.recipe.GTRecipe`, сериализатор `gtceu:machine`, адаптер `generic` и пустое `properties`. В снимке записано `GTCEu runtime adapter requires 7.1.4`. Первое место потери данных — выбор адаптера в Companion до создания DTO. У SQLite и Desktop на входе уже отсутствовали слоты, длительность, энергия и исследование. Нулевое содержимое записи не означает нулевое количество ресурсов у рецепта.

| Историческая ISG | Значение |
| --- | ---: |
| Зарегистрировано типов GTCEu, включая аддоны | 95 |
| Типы с обнаруженными рецептами | 86 |
| Рецепты этих типов | 64 566 |
| Полноценно или частично извлечено в старом снимке | 0 |
| Пустое содержимое в старом снимке | 64 566 |
| Визуализировано из содержимого старого снимка | 0 |

Разбивка по всем типам содержится в [таблице покрытия исторического снимка](PHASE27_EXTRACTION_COVERAGE.tsv). Она включает Assembly Line, Alloy Blast Smelter, Assembler, Chemical Reactor, Mixer, Electrolyzer, Electric Blast Furnace и зарегистрированные типы IndustrialSorceryGreg. Покрытие нового runtime-сбора пока не измерено.

## Исправление

- Bytecode установленного JAR подтвердил `GTRecipe.inputs`, `outputs`, `tickInputs`, `tickOutputs`, `conditions`, `duration` и `data`. JEI использует `GTRecipeType.getRecipesInCategory`. Сбор Companion охватывает `RecipeManager`, категории зарегистрированных `GTRecipeType` и proxy recipes. JEI и EMI не требуются для сборщика.
- Companion читает живые карты в порядке слотов и сверяет количество записей с `GTRecipeSerializer.CODEC`. Извлечение работает и при недоступности полного кодека. Для отдельных capabilities используются `IContentSerializer.codec()` и штатный `toJson`. Сохраняются шансы и логика шансов, условия, `ResearchCondition.getData()`, NBT и энергия. Неподдержанная сериализация даёт сведения о классе, позиции, этапе и исключении. Полный runtime codec payload остаётся доступен в Raw JSON.
- `gtExtraction` сохраняется в существующем `RuntimeData.Recipe.properties`. Схема SQLite и версия протокола сохраняются. Вкладка Diagnostics показывает состояние извлечения и счётчики отдельно от возможности редактировать рецепт. Проверенный профиль авторинга 7.1.4 сохраняется. GTCEu 8 остаётся доступен для просмотра при наличии данных, его KubeJS-авторинг не подтверждён.
- `Refresh GregTech Data` может сохранить отдельный снимок GTCEu после замены Companion, даже когда полный снимок имеет другой fingerprint. Для остальных типов используются статические данные проекта. Прежний SQLite и файлы превью сохраняются. Сбор без полезного содержимого блокируется до публикации снимка.

## Проверенный офлайн-пример

В реальном историческом снимке GTCEu 7.1.4 рецепт `gtceu:assembly_line/research_station` содержит 8 входных предметных слотов, 2 входных жидкостных слота и 1 выходной предмет `gtceu:research_station`. Длительность 1200 тиков, потребление 100 000 EU/t, условие исследования `1x_gtceu_luv_scanner`. Этот рецепт проверяет чтение сохранённых данных Assembly Line. Состав и внешний вид двух целевых рецептов ISG GTCEu 8 ещё требуют нового снимка.

В этом снимке схемы ресурсов офлайн построены у 26 096 рецептов всех 56 использованных типов. Тест протокола проверил передачу предметного входа, выхода жидкости, tick-энергии и условия через отдельный сбор, а также повторное чтение из SQLite. `clean build` и `test` прошли на Java 21 в изолированном Gradle build directory. Forge Companion собирался отдельно на Java 17.

**Runtime Verification: NOT VERIFIED.** На порту существующей сессии ISG слушателя не было. Для проверки установленной сборки требуется запуск с обновлённым Forge Companion и `Runtime → Refresh GregTech Data`.
