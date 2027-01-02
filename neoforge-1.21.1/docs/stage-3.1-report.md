# Этап 3.1 — команда `/report`, участники и ограничения

Дата: 2027-01-01. Выполнена только независимая часть 3.1. Интеграция 3.2, HTTP-транспорт, LittleMice, сайт и метка записи не реализовывались.

## Результат

В актуальный Velocity-модуль добавлена команда:

```text
/report <ник> <причина из нескольких слов>
```

- Имя цели ищется без учёта регистра; саморепорт определяется по UUID, а не по написанию ника.
- Оба участника должны находиться в одном `MatchView` с фазой `IN_GAME`, совпадающими `matchId` и `OngoingGame.gameId`, без `result`.
- Оба UUID должны присутствовать в `OngoingGame.players`. `spectatorTeam` и `roster.spectators` исключены с обеих сторон.
- Команда каждого участника должна однозначно определяться по актуальному `matchBootSpec.roster`; для старого CTF-состояния используется `ctfRoster()`. Это proxy-представление тех же сторон, которые игровой сервер разрешает через `SvoTeamResolver`.
- Цель проверяется через свежий `LuckPerms UserManager.loadUser(UUID)` с таймаутом 10 секунд. Группа `admin` учитывается как primary group и среди inherited groups, без учёта регистра.
- Отсутствие LuckPerms, таймаут, ошибка загрузки или невозможность загрузить API означает `ROLE_UNCONFIRMED`, а не «цель не администратор». Участие без однозначной команды также отклоняется.
- Все отклонения до доставки не расходуют лимиты. Отклонение по cooldown/duplicate не вызывает повторную проверку роли и доставку.

## Принятие, доставка и атомарность

`ReportService` отделён от Brigadier-команды и от будущих проверок LittleMice. Единственная граница сохранения — тестируемый `ReportDelivery`:

```kotlin
fun interface ReportDelivery {
    suspend fun deliver(report: ReportSubmission): ReportDeliveryResult
}
```

- `ReportDeliveryResult.Stored` разрешено возвращать только после durable-сохранения либо идемпотентного подтверждения того же `reportId`.
- `ReportDeliveryResult.Failed` и исключение дают `DELIVERY_NOT_SAVED`; лимиты не коммитятся.
- В 3.1 в `SvoVelocityPlugin` установлен `UnavailableReportDelivery`. Поэтому текущий production-JAR не сообщает об успешном сохранении и не расходует лимит.
- Для каждого отправителя используется striped `Mutex` (64 полосы). Проверка лимитов, async-доставка и коммит находятся в одной критической секции отправителя, поэтому одновременные повторы не проходят оба.
- Cooldown равен 180 секундам по monotonic clock: 179 секунд отклоняется, ровно 180 разрешено. Он следует за UUID отправителя при смене матча.
- Повтор запрещён по ключу `(sender UUID, target UUID, match UUID)`. Другой отправитель имеет независимый лимит и может пожаловаться на ту же цель.
- Лимиты пока находятся в памяти proxy и сбрасываются при перезапуске. Durable-историю и восстановление лимитов нужно согласовать с хранилищем 2.1/3.2.
- После async-проверки роли состав и контекст матча проверяются повторно. Смена матча/команды до вызова доставки даёт `MATCH_CHANGED` без расхода лимита. Момент последней проверки перед `deliver` является точкой принятия; завершение матча во время уже начатой durable-доставки не должно удалять историческую жалобу. Повторная доставка должна использовать тот же `reportId`.

## Контракт данных для 3.2

`ReportSubmission` иммутабелен и содержит:

| Поле | Тип | Семантика |
|---|---|---|
| `reportId` | `UUID` | Стабильный UUID жалобы; создаётся до доставки и сохраняется при её повторах. |
| `matchId` | `UUID` | UUID общего активного матча. |
| `reporter`, `target` | `ReportParticipant` | UUID, актуальное имя, `teamId` и display name команды каждого игрока. |
| `mapId` | `String` | Карта из `OngoingGame.mapInfo.mapId`. |
| `modeId` | `String` | Режим из `OngoingGame.modeId.value`. |
| `reason` | `String` | Trimmed причина; внутренние пробелы и несколько слов сохраняются. |
| `submittedAt` | `java.time.Instant` | UTC-момент поступления команды, а не завершения записи в хранилище. |
| `recordingTick` | `Long?` | Тик записи отдельно от UTC; `null`, если фактический тик недоступен. Proxy его не выдумывает. |

Результат `ReportService.submit` — `ReportOutcome.Accepted(report)` либо `ReportOutcome.Rejected(status, report?, retryAfterSeconds?, deliveryError?)`. Статусы отказов перечислены в `ReportRejectionStatus`; принятый `ReportSubmission` передаётся в 3.2 без потери identifiers.

### Что сделать в 3.2

1. Реализовать `ReportDelivery` по фактическому контракту 2.1 и подставить его вместо `UnavailableReportDelivery` в `SvoVelocityPlugin`. Транспорт подстроить под результаты 2.1 и этапа 1; сейчас никаких HTTP-вызовов нет.
2. Возвращать `Stored` только после подтверждённого сохранения. При retry передавать тот же immutable `ReportSubmission` и `reportId`, чтобы backend мог дедуплицировать запись.
3. Проверки 0.5 запускать после принятия/сохранения и независимо для обоих UUID; точные `checkId` связывать с этим `reportId`. Не добавлять логику в `LittleMiceController`.
4. Передавать фактический `recordingTick` через provider `ReportService`, если транспорт записи его предоставляет; иначе оставлять `null`. Не вычислять тик из UTC.
5. Сохранить compile-only границу LuckPerms: API не упаковывать в plugin JAR. Зависимость `luckperms` в `velocity-plugin.json` остаётся optional.

## Изменённые файлы

Новые основные файлы:

- `proxy/src/main/kotlin/ru/lavafrai/svogame/velocity/report/ReportModels.kt`
- `proxy/src/main/kotlin/ru/lavafrai/svogame/velocity/report/ReportService.kt`
- `proxy/src/main/kotlin/ru/lavafrai/svogame/velocity/report/ReportCommand.kt`
- `proxy/src/main/kotlin/ru/lavafrai/svogame/velocity/report/VelocityReportIntegration.kt`

Новые тесты:

- `proxy/src/test/kotlin/dev/svocraft/test/ReportServiceTest.kt`
- `proxy/src/test/kotlin/dev/svocraft/test/ReportLinkageTest.kt`

Изменённые файлы:

- `build.gradle` — конфигурация `proxyProvided` и `net.luckperms:api:5.5` для `prepareDeps`.
- `proxy/build.py` — compile-only classpath LuckPerms и отдельный linkage-тест без API JAR.
- `proxy/src/main/kotlin/ru/lavafrai/svogame/velocity/SvoVelocityPlugin.kt` — создание сервиса и регистрация `/report`.
- `proxy/src/main/resources/velocity-plugin.json` — optional dependency `luckperms`.
- `proxy/src/test/kotlin/dev/svocraft/test/TriggerLobbyTest.kt` — запуск report-тестов в штатном test target.
- `docs/stage-3.1-report.md` — этот отчёт.

Предварительные правки `distribution/client-1.21.1.sha256` и `extensions/svo-entry` не изменялись. Не изменялись `game`, `runtime`, `LM`, `Neoplay`, старый `velocityPlugin`, `clients/neoplay-test` и `LittleMiceController`.

## Проверки

Все тесты используют синтетические UUID/имена, fake clock, fake roles и fake delivery. Реальные игроки, секреты, Redis, БД, HTTP backend и рабочие серверы не использовались.

Успешные команды из `F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1`:

```text
gradle.bat prepareDeps --no-daemon       # Gradle 8.14.3, BUILD SUCCESSFUL
python proxy/build.py --velocity4 --test # PASS
python proxy/build.py --velocity4        # PASS, JAR собран
python proxy/build.py --velocity4 --integration # PASS, driver скомпилирован
```

`--test` покрыл:

- контракт всех полей, multi-word reason, регистр ника и отдельный recording tick;
- lobby, чужой матч, отсутствие участника и однозначной команды;
- зрителя как автора и как цель, self-report по UUID;
- `admin`, ошибку/недоступность роли и отсутствие расхода лимита после отказов;
- другого отправителя, смену матча между командами и во время async-проверки роли;
- границы 179/180 секунд, duplicate за матч и сброс пары только в новом матче;
- 16 одновременных повторов одного отправителя — ровно одна доставка;
- независимую одновременную доставку двух отправителей;
- ошибку доставки и штатный `UnavailableReportDelivery`: повторный запрос снова доходит до доставки, а не получает лимит от несохранённой жалобы;
- отдельный Java-процесс без `api-5.5.jar`: factory загрузки ролей безопасен, проверка завершается fail-closed;
- все прежние proxy-тесты из `TriggerLobbyTestKt`.

Дополнительно проверен состав JAR: классы `/report` присутствуют; пакетов `net/luckperms`, `dev/baechka/littlemice` и `com/miofeather/neoplay` внутри нет.

## Артефакт

```text
F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\velocity4\svo-velocity-plugin-1.3.0-test.4.jar
```

- Размер: `8 701 354` байта.
- SHA-256: `cd41aff7aa55aee3577201ba0ae16c5db10422e231d48644495a5f00edd6ce10`.
- Это тестовая сборка 3.1 с недоступным хранилищем, не предназначенная для развёртывания как готовый приём жалоб.
- `build/velocity4/velocity-driver.jar` — только скомпилированный integration driver, не production-артефакт; integration-scenario с Redis не запускался.

## Ограничения стенда

- До подготовки зависимостей исходный `python proxy/build.py --velocity4 --test` останавливался на отсутствующем `build/deps/velocity4/velocity.jar`. Для проверки были скачаны официальные Velocity 4.4.2 (SHA-256 сверена), MiniPlaceholders 3.2.0 и LuckPerms API 5.5 в ignored `build/deps`; JAR из `clients/neoplay-test` и `LM` не использовались.
- Родной `..\gradlew.bat` не запустился в пути с `&` и указывает на старый wrapper 8.4. Поэтому `prepareDeps` проверен отдельным официальным Gradle 8.14.3. Временный дистрибутив после успешной проверки удалён.
- В оболочке отсутствует исполняемый `apply_patch`; исходники изменялись встроенными `write`/`edit`, не через PowerShell-скрипты.
- Реальный LuckPerms provider и реальный Velocity-server smoke не запускались. Fail-closed поведение при отсутствии API/provider проверено изолированно; группу `admin` на рабочем сервере нужно проверить на отдельном стенде перед 6.2.
