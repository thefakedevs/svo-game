# SvoCraft для Minecraft 1.21.1

В этой папке собраны исходники для NeoForge 21.1.268 и Velocity 4. Проект в корне репозитория сохраняет прежнюю версию.

## Матчи 1.3.0-test.3

[Команды и порядок обновления](docs/matches/README.md) · [Настройки](docs/matches/SETTINGS.md) · [Баланс команд](docs/matches/BALANCE.md) · [API лобби](docs/matches/LOBBY.md)

Прокси поддерживает ручной запуск и публичный набор по расписанию. Пять примеров в [каталоге пресетов](docs/matches/presets) связывают карту, режим, число сторон и правила. Для публичной игры подключите интерфейс лобби к API. Для ручных итогов Trigger нужен [обработчик статистики](https://github.com/thefakedevs/svogame-auth/blob/master/docs/metrics.md) с поддержкой `reason=manual`.

## Обновление зон и экипажа

Протокол SVO 7 требует одновременно обновить клиент, оба сервера и плагин Velocity. Порядок настройки баз описан в [руководстве по зонам](ZONES.md). В [примере двух карт](docs/maps-live.example.json) показаны дополнительные поля подготовки. При переносе в существующий каталог сохраните остальные карты и настройки. [Настройки клиента](deploy/gml-client-defaults/README.md) сохраняют выбор игрока.

## Что где находится

| Модуль | Назначение |
|---|---|
| [game](game) | [Карта и планшет](MAP.md), [Trigger](TRIGGER.md), CTF, [границы и зоны](ZONES.md) |
| [runtime](runtime) | Общие типы данных, библиотеки, обмен между игровыми серверами и прокси |
| [shop](shop) | Игровой магазин и киты. [Примеры раскладки](deploy/shop) |
| [metrics](metrics) | Статистика матчей и координаты игроков |
| [proxy](proxy) и [startup](startup) | Плагин Velocity и утилита подготовки карты |
| [extensions](extensions) | SvoEntry, SvoObserve, исправления MCSP и Skyfront |
| [distribution](distribution) | Список контрольных сумм модов и стартовые настройки клиента |
| [test](test) | Проверки логики, стенды и вспомогательный мод |

Версии магазина и метрик в этой папке совпадают с публикациями [SvoShop](https://github.com/thefakedevs/svo-score/tree/master/neoforge-1.21.1) и [SVO Metrics](https://github.com/thefakedevs/svo-metrics/tree/master/neoforge-1.21.1). Лицензии отдельных модулей лежат в их каталогах.

## Сборка

Нужны PowerShell, JDK 21, Gradle 8.14.3, Python 3.11 и установленный в PrismLauncher экземпляр 1.21.1 с NeoForge 21.1.268. В папке модов должны быть зависимости сборки, включая KotlinForForge 5.13.0. Сверить имена и хеши можно по [манифесту](distribution/client-1.21.1.sha256). Для другого пути к модам передайте параметр `-Mods` скрипту сборки.

```powershell
gradle prepareDeps
.\build.ps1 -Module all -WithTests
.\test\verify-map-shortcut.ps1
.\test\verify-map-contours.ps1
.\test\verify-trigger-logic.ps1
```

Готовые JAR находятся в `build`. `suite-probe.jar` используется только на тестовом стенде. Публикуемый JAR карты может иметь в имени суффикс с хешем, чтобы лаунчер однозначно заменял предыдущий файл. На каждом узле нужна одна копия `svocraft`.

### Velocity

Поместите API и плагин в `build/deps/velocity4/velocity.jar` и `build/deps/velocity4/plugins/MiniPlaceholders-Velocity-3.2.0.jar`. После сборки основных модулей выполните

```powershell
python proxy/build.py --velocity4
python proxy/build.py --velocity4 --startup
python proxy/build.py --velocity4 --test
python proxy/package_matches.py
```

Для серверов есть [примеры конфигураций](docs). Рабочие учётные данные, миры, логи и сторонние бинарные файлы в исходники не входят.
