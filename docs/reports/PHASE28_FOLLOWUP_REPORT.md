# Phase 28 — Companion и фильтры установленных модов

Desktop `1.2.2-alpha`, Minecraft Forge 1.20.1, Companion Protocol 1. Ветка `fix/phase-28-client-companion-rendering-compatibility`.

## Клиентский рендеринг

Повторный аутентифицированный handshake с запущенным Test AI вернул Companion `0.1.0` по протоколу 1. В handshake и PONG отсутствовало поле `capabilities`. Прежняя проверка того же установленного JAR подтвердила готовый локальный сервер и 14 303 записи `ITEM`, в том числе все пять запрошенных Vanilla и GregTech ID. Загрузка реестра совместима с отсутствием клиентского рендерера.

| Артефакт | Версия | Build ID / Git | SHA-256 | Клиентский рендерер |
| --- | --- | --- | --- | --- |
| Установленный в Test AI | 0.1.0 | Старый handshake не передаёт идентификатор | `FC6BF41E1E9C903CD0E13BADDBBD711ABE4E85951B2FCDD95A1A112178D100F4` | Оба клиентских класса отсутствуют |
| Прежняя локальная сборка | 0.1.0 | Git не встроен | `61A5358FEC440894D1FA961356F549292D2AB411291921120E3BFB5CE1295FC6` | Оба клиентских класса присутствуют |
| Запущенный Test AI | 0.1.0 | SHA и Git не передаются | UNKNOWN по wire-протоколу | Capability не объявлена |
| Новая сборка и копия в `build/distributions/companion` | 0.1.1 | Git `6d426500a32a67de9606adefcb84823807c19208` | `799A39900F8CB11FDBEC2A90E7A8C27A90725F3561057F733583E057C52094F9` | Оба клиентских класса присутствуют |

Версия `0.1.0` обозначала два разных JAR. Старый JAR в модпаке не может ответить PNG и метаданными клиентского ItemStack. Установка Companion в `mods` выполняется отдельно. Windows release собирает отдельный JAR рядом с EXE, MSI и ZIP. Теперь в комплект попадает сборка из `stageCompanion`. Перед копированием Gradle требует оба класса клиентского рендера. Windows manifest учитывает только Companion текущей версии. Прежние JAR на диске сохранены.

Новый Companion `0.1.1` передаёт SHA-256 загруженного JAR и Git SHA, если доступен, а также версии среды и состояние рендера. Контракт протокола остался совместим с версией 1. При подключении к старой реализации Desktop сбрасывает возможности предыдущего соединения.

**Runtime Verification 0.1.1 — NOT VERIFIED.** Minecraft и установленный JAR оставлены как есть. Запросы PNG к новому Companion, отображение в JavaFX, действительный перевод ItemStack и повторное открытие его кэша после отключения требуют загрузки нового JAR в Minecraft. Старые данные реестра и тестовые PNG этого не подтверждают. Фактический рендер на GTCEu 7.5.3 и 8.0.0-SNAPSHOT также не подтверждён.

## Фильтры и изоляция

- Раньше фильтр Source Mod извлекал значения непосредственно из метаданных индекса. Поэтому ID из источников могли попасть в меню независимо от того, какие моды распознал импортёр. Теперь список Mod формируется из тех же `ModDefinition`, что и раздел Mods, с отдельным пунктом Minecraft. Items, Blocks, Fluids, Materials, Recipes и выбор ингредиента или результата используют этот список. Namespace берётся из индекса. В Recipe Type Browser, Analyzer и GregTech Capabilities отдельного фильтра установленных модов нет.
- Runtime-запись сохраняет доступное статическое происхождение. Для ресурса без сведений об источнике доступны общий список и поиск по namespace. Runtime без сведений о владельце не определяет его по ID.
- При смене проекта редактор разрывает соединение, очищает представления и отбрасывает отложенный результат старого проекта. Session-файл другой сборки отклоняется до соединения. SQLite используется только с совпавшим отпечатком. Для переносимого `.mresnapshot` проверяются путь, версия загрузчика и версии распознанных модов, а для GTCEu — SHA, когда он есть в снимке. У старого переносимого снимка нет полного отпечатка, поэтому эта проверка слабее проверки SQLite.
- JavaFX-тест проверяет варианты Mod для проектов A и B, повторное создание представления B и независимый namespace `pack_data`. TCP-тест проверяет отклонение чужого session-файла. Тесты SQLite проверяют различение текущего, устаревшего и повреждённого снимка. Тест слияния проверяет сохранение источника и перевода.

### Test AI 1.20.1

Импорт в режиме чтения обнаружил 16 определений модов в 16 JAR. В выпадающем списке Mod 18 записей с учётом Minecraft и All. Статически проиндексировано 6 511 ресурсов, 19 namespaces и 1 993 рецепта. Среди namespace без соответствующего установленного Mod ID есть `born_in_chaos_v1`, `enderio`, `hexerei`, `immersiveengineering`, `irons_spellbooks`, `mythicbotany`, `occultism`, `rftoolsutility`, `techreborn`, `tetra`, `travelanchors` и `undergarden`. Эти значения остаются доступны в режиме Namespace. Статический аудит нашёл 0 ресурсов без сведений о моде-источнике и 0 ID из сведений об источнике, отсутствующих в списке модов. Эти счётчики относятся к статическому индексу.

В отдельном импорте ISG обнаружено 72 определения модов в 71 JAR, 74 варианта Mod вместе с Minecraft и All, 56 namespaces, 15 235 ресурсов и 11 490 статических рецептов. Например, `create` входит в namespaces этого индекса, но отсутствует среди импортированных Mod ID. В обоих импортах Minecraft использовался как отдельный базовый пункт.

## Сборка и тесты

- Java 21: `clean build` и `test` успешны. Выполнено 398 модульных и 121 интеграционный тест, 2 теста символических ссылок пропущены, ошибок нет.
- Java 17: Forge Gradle build и `stageCompanion` успешны. Регистрация возможностей и PNG-кэш покрыты тестами Desktop с тестовым провайдером.
- Собраны Windows EXE, MSI, portable ZIP и `release-manifest.json`. Проверено, что manifest содержит ровно один Companion, его SHA-256 совпадает со сборкой и с отдельной копией в комплекте. Запуск установщиков и проверка нового Companion в игре не выполнялись.

## Изменённые файлы

- Импорт и реестр: `InstalledMods.java`, `DefaultStaticAnalysisService.java`, `DiscoveryResult.java`, `RegistryEntry.java`, `RegistrySearchService.java`, `RegistryMergeService.java`.
- Desktop UI: `ModFilterCells.java`, `IngredientPicker.java`, `MainWindow.java`, `MaterialsBrowserView.java`, `RecipeBrowserView.java`, `ResourceBrowserView.java`, `ResourceBrowserViewModel.java`, `RuntimeIntegrationView.java`.
- Companion: `CompanionConnectionService.java`, `SnapshotLifecycle.java`, `CompanionIdentity.java`, `ForgeSnapshotProvider.java`.
- Тесты: `InstalledModFilterTest.java`, `CompanionConnectionServiceTest.java`, `RegistryMergeServiceTest.java`.
- Сборка: корневые `build.gradle.kts` и `gradle.properties`, `gradle/windows-packaging.gradle.kts`, `minecraft-companions/forge-1.20.1/build.gradle`, `README.md`.

## Коммиты

- `5454e30` — общий список модов, источник ресурсов и фильтры.
- `2dd4f77` — разделение подключений и снимков проектов.
- `6d42650` — версия, идентификация и поставка Companion.
