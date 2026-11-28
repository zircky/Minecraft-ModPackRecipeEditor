# Phase 30 — Resource Registry Pollution and Installed Mod Validation

Desktop `1.4.1-alpha`, ветка `fix/phase-30-complete-item-rendering`. Проверочная сборка Test AI содержит Minecraft 1.20.1, Forge 47.4.28, GTCEu 7.5.3 и 16 модов из 16 JAR.

## Источник девяти записей

Все девять ссылок находятся в `malum-1.20.1-1.6.7.jar!/data/malum/tags/items/soul_hunter_weapon.json` и имеют `required: false`. Это `amethyst_rapier`, `artificer_cane`, `blood_staff`, `graybeard_staff`, `ice_staff`, `keeper_flamberge`, `lightning_rod`, `magehunter` и `spellbreaker` в пространстве `irons_spellbooks`. В установленном наборе и Item Registry снимка Test AI этого мода и этих предметов нет.

Старый индексатор создавал статическую запись из каждого значения тега и типизированной ссылки рецепта. Runtime Merge сохранял такие записи рядом с подтверждёнными. Фильтр Namespace считывал пространства имён из объединённого каталога. Предыдущая проверка списка установленных модов распространялась на Source Mod.

Технические блоки уже были правильными записями Block Registry. Представление `UnifiedResourceIndex.Type.ALL` добавляло туда блоки с доказанным отсутствием собственного предмета, а интерфейс обозначал результат как Items. В снимке `minecraft:bamboo_sapling`, `minecraft:big_dripleaf_stem`, `minecraft:bubble_column`, `minecraft:cave_air` и проверенные цветные `*_candle_cake` имеют только BLOCK. У обычных табличек, подвесных табличек, знамен, кровати, головы крипера, сундука и шалкерового ящика есть отдельные ITEM.

## Изменения

- Рецепты и теги сохраняют `ResourceReference` с оригинальным архивом и путём. Статический кандидат предмета должен иметь также модель в установленном архиве или в проверенных Vanilla assets. Ресурспак и ссылка сами по себе не создают предмет или жидкость.
- Полный доступный реестр Runtime является основанием для списка Items. Записи BLOCK доступны при явной навигации к блоку. Старые неподтверждённые позиции и устаревшие Runtime-записи не попадают в активный каталог. Модели, исходные рецепты, теги, снимки и сохранённые превью остаются доступными в своих хранилищах.
- Namespace и Source Mod предлагают один набор реально установленных ID. Первый фильтр сравнивает namespace, второй использует сведения о происхождении. Подтверждённые предметы с дополнительным namespace остаются в All и поиске. Index resources заново читает метаданные JAR перед индексацией и переносит изменения рецептов.
- Companion 1.20.1 уже собирает Forge Item Registry и Block Registry независимо. Связь BlockItem берётся из метаданных записи ITEM. Items и слоты рецептов используют общий кэш превью.
- Проверенные модели `item/generated` с обычным GUI-преобразованием выводятся из фактических слоёв без геометрической плоскости JavaFX 3D. Модели `builtin/entity`, включая часть знамен, голов и сундуков, требуют Minecraft Client ItemRenderer или его сохранённый PNG.

## Аудит Test AI

| Показатель | До | После |
| --- | ---: | ---: |
| Зарегистрированные предметы в сохранённом Runtime Snapshot | 14 303 | 14 303 |
| Строки в Items после загрузки снимка | 14 504 | 14 303 |
| Статические кандидаты без Runtime-записи в Items | 32 | 0 |
| Записи Block-only в Items | 169 | 0 |
| Ресурсы после статической индексации | 6 519 | 6 456 |
| Статические рецепты | 1 993 | 1 993 |

Все 169 технических блоков доступны по данным Block Registry из 7 175 записей. Индекс ссылок сохранил 10 493 вхождения. Диагностика выявила 76 вхождений 32 уникальных ID отсутствующих namespace, включая все девять ссылок Malum. Все диагностированные ID отсутствуют в подтверждённом каталоге Items.

Фактические варианты Namespace в Test AI берутся из импортированного списка.

```text
All, minecraft, ad_astra, ae2, botarium, curios, emi, expatternprovider,
glodium, gtceu, gtna, guideme, infiniverse, lodestone, malum, mre_companion,
resourcefulconfig, resourcefullib
```

## Проверки

- `gradlew.bat clean build` и `gradlew.bat test` завершились успешно на Java 21. Из 554 тестов прошли 552, два пропущены из-за условий Windows для символических ссылок.
- `gradlew.bat runDev` запустил JavaFX с версией `1.4.1-alpha`. Старый TestAIProject формата 1 открыт без миграции. Загрузились 55 069 рецептов сохранённого снимка и все 14 303 зарегистрированных предмета. В JavaFX проверен фактический список Namespace.
- После перезапуска процесса редактора и повторного открытия TestAIProject JavaFX показал `gtceu:aluminium_ingot` из `PERSISTENT_PREVIEW_CACHE` при отключённом Companion.
- В отдельном профиле JavaFX с пустым кэшем превью показал `minecraft:bamboo_sign` и `minecraft:bamboo_hanging_sign` из статических моделей.
- Проверка кэша сохранила 582 совместимых PNG для предметов. У 13 721 зарегистрированного предмета нет совместимого PNG в этом кэше. Часть этих предметов получает изображение из статической модели. Полный подсчёт предметов без доступного изображения после всех способов отрисовки не выполнен.
- Проверка живого Runtime и захват изображений текущим Minecraft Client не выполнены. TCP-порт Test AI был недоступен. Аудит реестров использует ранее сохранённый снимок.

## Изменённые файлы

| Модуль | Основные классы | Тесты |
| --- | --- | --- |
| app | `DefaultStaticAnalysisService`, `DeveloperConsoleAppender` | `StaticAnalysisServiceTest` |
| companion-client | `RegistryMergeService` | `RecipeMergeServiceTest`, `RegistryMergeServiceTest` |
| core | `InstalledMods` | |
| desktop-ui | `IngredientPicker`, `MainWindow`, `MaterialsBrowserView`, `RecipeBrowserView`, `ResourceBrowserView`, `ResourceBrowserViewModel`, `StaticInventoryRenderer` | `InstalledModFilterTest`, `ResourceBrowserStateTest`, `StaticInventoryRendererTest`, `UnifiedResourceBrowserTest` |
| registry | `RegistryIndex`, `ResourceEntryBuilder`, `ResourceReferenceCatalog`, `UnifiedResourceIndex` | `BlockRegistryNormalizationTest`, `ResourceIndexersTest`, `UnifiedResourceIndexTest` |

Обновлён `CHANGELOG.md`.

## Коммиты реализации

- `568cc6a` — `fix(registry): separate catalog entries from block and reference evidence`
- `961f459` — `fix(mods): restrict resource filters to installed mods`
- `b483fa0` — `fix(rendering): render verified flat inventory sprites directly`
- `ba64f45` — `test(resources): cover registry validation and absent mods`
