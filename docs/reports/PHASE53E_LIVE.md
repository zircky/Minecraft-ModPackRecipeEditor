# Phase 53E — результаты проверки B

NeoForge 1.21.1, Ender IO 8.2.14-beta, Mekanism 10.7.19.85. Источники ниже находятся в .manual-tests/phase51-jei. Проверялся отдельный мир через Prism. Сборка A не использовалась для проверок.

## Снимок и реестры

Снимок live-53e/live.mresnapshot, 44 375 рецептов. Разбор live-53e/resources.tsv. Числа учитывают реестр целиком, включая minecraft:empty.

| Пространство имён | Жидкостей | isSource=true | С обеими ссылками |
|---|---:|---:|---:|
| astralsorcery | 2 | 1 | 2 |
| create | 8 | 4 | 8 |
| enderio | 22 | 11 | 22 |
| gtceu | 776 | 388 | 776 |
| immersiveengineering | 21 | 11 | 20 |
| industrialforegoing | 20 | 10 | 20 |
| mekanism | 36 | 18 | 36 |
| mekanism_extras | 8 | 4 | 8 |
| minecraft | 7 | 3 | 6 |
| sophisticatedcore | 2 | 1 | 2 |
| Всего | 902 | 451 | 900 |

RegistryCollector.java:63–69 добавляет isSource по defaultFluidState, прежние sourceFluid и flowingFluid доступны для FlowingFluid. Без пары остались minecraft:empty и immersiveengineering:potion. ResourceBrowserViewModel.java:112 сначала проверяет новый флаг. Для minecraft:milk передаётся первый кадр neoforge:block/milk_still, 16×16, 1024 байта ABGR, 1368 символов Base64. ClientLocalization.java:115–131, ResourcePreview.java:36–50,90–101. Desktop использует переданный кадр в первую очередь. При отсутствии валидного кадра остаётся прежний путь.

У всех 64 химикатов Mekanism и 13 Mekanism Extras были icon и tintColor. RegistryCollector.java:121–136 получает их через необязательный API, RuntimeResourceResolver.java:30–40 применяет цвет к ресурсу. При отсутствии текстуры остаётся условная плитка.

## Рендер

[704 результата](PHASE53E_RENDER_RESULTS.tsv). Первый запрос тестовой программы с пакетом из 8 остановлен ограничением клиента 4 (live-53e/desktop-ui-errors.log). Во втором запуске использованы пакеты по 4. Четыре тайм-аута при старте затронули 16 запросов, затем проверка повторена. Всего 720 отправок, 704 уникальных ID, 692 PNG с видимыми пикселями, 12 пустых. Источники live-53e2/desktop-ui.log, renders.tsv и .manual-tests/phase53e/pixels-live.txt.

| Семейство | Готовых до | Готовых после |
|---|---:|---:|
| Clear Glass | 0 | 336 |
| Fused Quartz | 0 | 336 |
| Painted Block | 0 | 0 из 12 |
| Контроль, включая Vat | 20 | 20 |

Повторная отрисовка с исправлением альфы восстановила 672 из 684. Painted Block остаются EMPTY_ITEM_RENDER в Companion и UNSUPPORTED в Desktop (PersistentItemPreviews.java:150–162). Дополнительное подключение JavaFX во втором запуске завершилось EOF. Для UI выделен отдельный запуск.

## Сборка

NeoForge 0.3.7, SHA-256 95e21eac633c96700ce0d804613d7677e83bf0a65738438e748b59460349231c. Forge 0.2.1 без изменения. Сервис CompanionInstallation.inspect вернул UPDATE_AVAILABLE, CompanionArtifacts.install создал резервную копию 0.3.6. См. install.log и orchestration.log. Каталог build/distributions/companion/companion-manifest.json. Сборка NeoForge прошла отдельно. Повторный stageCompanion с готовыми JAR и тесты выполнены с --no-configuration-cache из-за ошибки сериализации Gradle в первой попытке. .manual-tests/phase53e/build2.log:32 и final.log:63. 133 теста Desktop, 73 registry и 2 Companion.

## Окна JavaFX

В третьем запуске Vat был виден, но поля реагентов показывали названия. DynamicRecipeEditor.java:145–160,188 теперь использует известный непустой тег для отображения реагента, если предмет с таким ID отсутствует. Запись рецепта не меняется. Фиксированная задержка в проверке захватила состояние LOADING у молока и трёх предметов. Финальная проверка дождалась загрузки.

В четвёртом запуске JavaFX загрузил снимок первого сбора, подключился к активной игре и показал 20 предметов Ender IO, 19 разных связанных рецептов и отдельно Vat Fermenting (fluid_hootch_still). Для тегов seeds и crops появились изображения. Проверены milk и пять химикатов — hydrogen, bio, clean_iron, pink, oxygen. Внутренний статус NOT_COLLECTED у химикатов относится к инвентарному рендеру, изображения получены из локальных спрайтов. Доказательства в live-53e4/desktop-ui.log:5–98, screens и recipes. Передано 63 PNG без ошибок. Интерфейс проверялся программным управлением JavaFX. Живой экспорт и изменение рецептов не проверялись.

После каждого запуска сверены 98 файлов mods, 1 файл конфигурации и options.txt. Последний запуск — live-53e4/orchestration.log:1–14. Обратно установлен исходный 0.3.6, JEI включён, EMI выключен. Проверка Desktop после изменения тегов — .manual-tests/phase53e/regression.log.
