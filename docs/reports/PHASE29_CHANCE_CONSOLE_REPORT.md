# Phase 29 — Recipe Chance Overlay and Developer Console

## Реализация

- Версия Desktop — `1.4.0-alpha`. Версия берётся из Gradle и попадает в метаданные, главное окно, About, журналы и упаковку Windows.
- Адаптеры заполняют вероятность отдельно для каждого выхода. Общий JavaFX-слот показывает зелёный процент в верхнем правом углу, количество остаётся в нижнем правом. Гарантированный выход обходится без бейджа. Неизвестная шкала оставляет слот без процента.
- GTCEu использует явный `maxChance` и проверенную шкалу по умолчанию для 7.1.4, 7.5.3 и сборки 8.0.0-SNAPSHOT с ревизией `e24b238`. Для Create процент относится к единице предмета, для Mekanism Sawmill — ко вторичному выходу. Для Blood Magic ARC указан шанс со стандартным множителем инструмента ×1 и формула для других инструментов.
- `gradlew.bat runDev` подключает дополнительный appender SLF4J/Logback. Он передаёт неизменяемые события в ограниченный буфер. JavaFX показывает их пакетами с интервалом 200 мс. Буфер по умолчанию хранит 10 000 событий и настраивается системным свойством `app.devLogCapacity` в диапазоне 1–50 000.
- Вместе работают точный уровень, подсистема и текстовый поиск. По умолчанию доступны DEBUG, INFO, WARN и ERROR. TRACE включается отдельно. При паузе и закрытии окна приём событий продолжается. Очистка истории окна сохраняет файловый журнал. Копирование и экспорт используют события после маскирования чувствительных значений.
- Companion виден через события подключения и обмена на стороне Desktop. Для передачи полных логов Minecraft потребовалось бы расширение протокола.

## Проверка

- `gradlew.bat clean build` и `gradlew.bat test` прошли. В чистом прогоне 545 тестов выполнены успешно и 2 проверки символических ссылок пропущены на этой Windows.
- Windows EXE, MSI и portable ZIP собраны локально. Проверены SHA-256 всех артефактов манифеста, полная версия `1.4.0-alpha` и версия Windows `1.4.0`. В комплект вошёл существующий Companion `0.1.2`.
- Windows и Java 21. Запуск `gradlew.bat runDev` подтвердил режим DEV. Автоматизация реальных JavaFX-окон проверила версию в главном окне и About в обоих режимах, поступление событий импорта, WARN с вложенными деталями, паузу, фильтры и повторное открытие. Production создал файловый журнал без DEV-окна, кнопки и appender.
- Test AI. Открыты существующий проект и SQLite Runtime Snapshot с 14 303 предметами и 55 069 рецептами. В пяти вариантах Raw Crystal Chip проверены `25%`, `85%`, скрытый `100%`, `85%` и `25%`. У Lapotron остались четыре страницы. Изменение шанса в одном рецепте сохранилось в индивидуальном ChangeSet, сохранило ключ группы и отменилось через Undo.
- Группировка 55 069 реальных рецептов построила 30 031 группу за 1 063 мс. Прогон на 110 138 записях после расширения каталога копиями с другими ID занял 1 011 мс. Это измерения отдельных запусков, включая разницу в прогреве JVM.
- Существующий SQLite-снимок ISG с 29 442 предметами и 98 937 рецептами загрузился за 12 659 мс. После прогрева сервис построил те же 91 042 группы за 194 и 72 мс с DEV-appender и за 55 и 50 мс в Production. В этом замере окно консоли не открывалось. Отдельный тест индекса на 50 000 синтетических предметов прошёл.
- Первый импорт 16 JAR в одном прогоне занял 578 мс в DEV и 794 мс в Production. Снимки используемой Java-кучи до и после прогона составили 24,9 → 41,8 МБ и 17,5 → 16,7 МБ соответственно. Максимальная наблюдавшаяся задержка выборочных JavaFX-задач составила 511 и 206 мс. DEV-прогон дополнительно открывал окно, снимал скриншоты и проверял обработку ошибки, поэтому эти показатели описывают два прогона и не измеряют изолированный overhead.
- Проверка генерации KubeJS использовала существующие тесты проверенного профиля GTCEu 7.1.4. Выполнение скриптов в Minecraft, массовый живой Preview, длительный живой экспорт и нагрузка на реальной сборке с 30 000+ предметов остались вне прогона.

## Изменённые файлы

| Область | Файлы |
| --- | --- |
| Версия и документация | `gradle.properties`, `CHANGELOG.md`, `README.md` |
| Вероятность | `ChanceFormat`, `RecipeMachineLayout`, `MachineRecipeAdapter`, `GregTechPresentation`, `GregTechRecipeVisualization`, `RuntimeRecipeCatalog`, `RecipeBrowserView`, `RecipeEditorSidebar`, `RecipeSlotView`, `ProcessingRecipeLayoutView`, `theme.css` |
| DEV Mode | `ApplicationMode`, `DeveloperDiagnostics`, `DeveloperConsoleAppender`, `DeveloperLogBuffer`, `DeveloperConsoleWindow`, `SafeLogMessageConverter`, `LogRedaction`, `RecipeEditorApplication`, `logback.xml`, корневой и app `build.gradle.kts` |
| Диагностика | `DefaultModpackImportService`, `DefaultStaticAnalysisService`, `FileProjectPersistence`, `CompanionConnectionService`, `RuntimeIntegrationView`, `InventoryPreviewProvider`, `RecipeExportService`, `companion-client/build.gradle.kts` |
| Тесты | `ChanceFormatTest`, `RecipeSlotViewTest`, `GregTechNativeLayoutTest`, `MachineRecipeAdapterTest`, `DeveloperDiagnosticsTest` |
