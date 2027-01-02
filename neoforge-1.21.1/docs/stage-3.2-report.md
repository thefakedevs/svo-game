# Этап 3.2 — сохранение репортов, LittleMice и позиция записи

Дата: 2027-01-01. Продолжение 3.1. Выполнена вся интеграция, которую можно проверить по актуальным исходникам и локальными подменами. Живая сквозная проверка с Minecraft, Redis, PostgreSQL и реальным контроллером не заявляется.

## 1. Статус и фактические зависимости

- `svogame-auth/docs/reports-api.md` появился во время работы и сверен с `domains/reports/{mod,types,handlers,common}.rs`, `services/reports.rs`, миграцией и `tests/report_flows.rs`.
- `svogame-auth/stage-2-report.md` на момент финальной сверки отсутствует. Это не блокировало реализацию: действующий контракт подтверждён кодом, тестами и API-документацией.
- `Neoplay/stage-4a-report.md` также ещё отсутствует, но появились исходники и `stage-4a-artifacts/neoplay-0.0.7-1.21.1-neoforge-svo.5-all.jar`. Публичные JVM-сигнатуры проверены через `javap`, поэтому recording-интеграция реализована, а не оставлена заглушкой.
- Расхождений с handoff по полям POST/PUT, ролям, статусам и идемпотентности не найдено. Путь в OpenAPI использует имя placeholder `reportId`, а Axum route — `report_id`; это только имя параметра, фактический URL совпадает.
- `submittedAt` специально усекается до микросекунд PostgreSQL `timestamptz` и сериализуется ровно с шестью знаками дробной секунды. Сравнение ответа выполняется как `Instant`, а не как строка, чтобы форматирование не создавало ложный `409`.

## 2. HTTP-сохранение жалобы

`ReportHttpClient` использует существующие `backendBaseUrl`, `backendToken` и `timeouts.backend*Seconds`. Новых секретов и обязательных настроек нет. Токен передаётся только как `Authorization: Bearer …`; он не записывается в логи, отчёт или JAR. Redirects отключены.

- Сеть выполняется через OkHttp `enqueue`, а не блокирующий `execute` на потоке Velocity.
- POST: `POST /api/reports`; PUT: `PUT /api/reports/{reportId}/checks/{role}/delivery`.
- По умолчанию не более 3 попыток с задержкой `250 ms × attempt`. Повторяются только сетевые ошибки, HTTP 408, 429 и 5xx. HTTP 400/401/403/404/409 и другие окончательные ответы не повторяются.
- Тело создаётся один раз до цикла повторов. Повторы POST и PUT байт-в-байт идентичны: те же `reportId`, участники, `submittedAt`, `recordTick`, `checkId` и `failureReason`.
- `Stored` возвращается только после HTTP 200 и проверки ответа: canonical UUID, совпадение `id`, `matchId`, `submittedAt`, `recordTick`, ролей `reporter`/`reported`, их `playerUuid`, статусов и правил `checkId`.
- Окончательный отказ отображается как `REJECTED`. Потеря ответа, исчерпанные временные повторы и некорректный HTTP 200 дают `UNDETERMINED`: сервер мог записать данные, но подтверждения нет. В этом случае не вызываются follow-up проверки, не расходуется лимит, а игроку показывается ID и запрет на автоматический повтор.
- Отсутствие конфигурации даёт `UNAVAILABLE` без сетевого вызова и без списания лимита.

### JSON и ограничения

POST содержит только контрактные поля: `reportId`, `matchId`, `reporter`, `reported`, `map`, `mode`, `reason`, `submittedAt`, `recordTick`. Внутренние `teamName` и `recordingId` не сериализуются. Участник содержит `uuid`, `name`, `team`; в `team` передаётся стабильный `teamId` (`red`, `blue` и т.п.), а не display name.

Сверенные ограничения backend: имя и команда — 64 UTF-8 байта, карта и режим — 128, причина и `failureReason` — 4000. `recordTick` — неотрицательный `int64` или `null`. UUID во всех полях — canonical lowercase. PUT содержит только `status`, `checkId`, `failureReason`; ответ дополнительно сверяется по `role`, `playerUuid`, статусу, ID, причине и `updatedAt`.

## 3. LittleMice API 0.5 и follow-up

- В `proxy/build.py` добавлен сохранённый `LittleMiceControllerApi-1.0.0.jar` в compile classpath. В production JAR упаковываются ровно три класса `dev.baechka.littlemiceclient`; их байты сверены с исходным API JAR.
- SHA-256 API JAR: `f49dcdcb922192c181eee14dd9415e9eff4a7410aa54c0d0e36f327dbcae967a`.
- Контроллер, test consumer, Velocity, LuckPerms и Neoplay в consumer JAR не упаковываются. `littlemicecontroller` добавлен как optional dependency.
- `LittleMiceReportCheckRequester` использует actual wrapper с timeout 20 секунд. Пустой `Optional` даёт `CONTROLLER_ABSENT`; несовпавший UUID или нарушение правил ID даёт `PROTOCOL_ERROR` без чужого ID.
- `ACCEPTED` и `SEND_FAILED` требуют собственный ID. `BUSY`, `CONTROLLER_ABSENT`, `INVALID_PLAYER`, `PLAYER_NOT_FOUND`, `NOT_CONFIGURED` передаются без ID. Post-ID ошибки сохраняют только ID этого запроса. `failureReason` очищается от control-символов и ограничивается 4000 UTF-8 байтами.

`ReportFollowUpService` запускается только после `Stored` и коммита лимитов. Подтверждение игроку не ожидает проверки или материалы.

- Две роли обрабатываются независимо и параллельно; ошибка одной не отменяет другую.
- Роль с любым сохранённым статусом, отличным от `NOT_REQUESTED`, пропускается.
- Single-flight на `(reportId, role)` предотвращает двойной `requestCheck` при конкурирующих POST receipt.
- Результат кэшируется до PUT. Временный сбой PUT повторяет тот же результат и тот же `checkId`, не создавая новую проверку.
- HTTP 409 и окончательный отказ не перезаписывают сохранённый backend-результат. `UNDETERMINED` остаётся незавершённым для повтора тем же результатом при следующем receipt.

### Гарантии при перезапуске

Дедупликация follow-up и лимиты 3.1 находятся в памяти proxy и сбрасываются при перезапуске. Durable queue/recovery mechanism не добавлялся.

- Авария после POST, но до follow-up может оставить роли `NOT_REQUESTED`.
- Авария после `ACCEPTED` LittleMice, но до PUT может оставить созданную проверку без сохранённой связи. Однократное выполнение после аварии **не гарантируется**.
- Если backend уже содержит результат, повторный POST после перезапуска позволяет пропустить роль по актуальному `checks`.
- Если PUT завершился неопределённо и локальный результат потерян при перезапуске, ручной повтор может создать новую проверку. Для строгого exactly-once нужен отдельный durable recovery protocol; текущая сборка его не обещает.
- Consumer-side timeout также не позволяет извлечь ID из позднего ответа. Такой ID не выдумывается и не подбирается по времени.

## 4. Recording 4а через Redis и game server

Проверенные публичные сигнатуры из 4а JAR:

```java
FlashbackReportCapture ReplayRecorder.captureFlashbackReport(String reportId)
FlashbackMarkerResult ReplayRecorder.markFlashbackReport(FlashbackReportCapture capture)
```

`FlashbackReportCapture` содержит `UUID recordingId`, `String reportId`, `long tick`; результаты — `MARKED`, `ALREADY_MARKED`, `SOURCE_CLOSED`. Проверенный JAR:

`F:\projects\svocraft\mods&plugins&launcher&server\Neoplay\stage-4a-artifacts\neoplay-0.0.7-1.21.1-neoforge-svo.5-all.jar`  
SHA-256: `0cb7c20597c91415af14807e8949889c2e23323a667b526230e534031ca0f90f`.

### Компоненты

- В shared runtime добавлены versioned `ReportRecordingRequest/Response`, статусы и server-thread-confined `ReportRecordingSession`.
- Новые Redis v1 topics: `svo:game:request/response:report_recording_capture:v1` и `svo:game:request/response:report_recording_mark:v1` с reply suffix `requestId`.
- `RedisConnector` преобразует сообщения в `EventServerCommand`; `EventServerCommandRouter` выполняет handlers через существующий `MinecraftServerDispatcher`, то есть на авторитетной серверной нити.
- `MatchReplayRecording` использует lazy reflection только в game-модуле. Velocity не загружает Neoplay/Minecraft классы. Старая запись без новых методов не ломается на старте; ошибка появится только при unavailable capture.
- Proxy `RedisReportRecordingClient` делает не более двух попыток с identical payload и `redisReadMs` timeout. Потерянный capture возвращает исходный тик; повторный mark использует те же IDs и тик.

### Порядок и изоляция

1. `submittedAt` фиксируется при входе в `submit` и усекается до микросекунд.
2. После локальной проверки матча/участников, но **до LuckPerms и HTTP**, создаётся `reportId` и отправляется capture. Capture не пишет метку.
3. Отклонённая жалоба никогда не доходит до mark. `ReportReplayMarker.confirmAccepted` вызывается только после подтверждённого POST.
4. Game session сверяет `matchId`, `recordingId`, `reportId` и tick. Старая capture не переносится на следующую запись. После stop повторный capture возвращает исходный тик, а mark даёт `SOURCE_CLOSED`; новый `start` очищает старые captures.
5. Недоступность записи не отменяет уже сохранённую жалобу: в POST остаётся `recordTick = null`.

`submittedAt` и tick намеренно не связаны вычислением. Текущий API 4а фиксирует тик при обработке capture на серверной нити и не принимает исторический timestamp. Поэтому сетевая/scheduler задержка между командой и обработкой capture может сдвинуть тик; роль и HTTP на этот сдвиг уже не влияют. Строгое совпадение с физическим мгновением команды при такой задержке текущим API не доказывается и требует timestamp-aware capture в следующем контракте.

## 5. Проверки

Успешные финальные команды из `svo-game/neoforge-1.21.1`:

```text
python proxy/build.py --velocity4 --test
python proxy/build.py --velocity4
python proxy/build.py --velocity4 --integration
build.ps1 -Module runtime                         # JDK 21, PASS
build.ps1 -Module game -Mods <read-only mods>    # JDK 21, PASS
```

Integration driver только скомпилирован, не запущен. Для game использован существующий полный compile classpath профиля без изменения его файлов. Финальный script завершён portable PowerShell 7 с корректной обработкой native stderr; временные PowerShell, junction и intermediate `stage-*` каталоги удалены.

Автоматические проверки покрыли:

- все тесты 3.1 и прежние proxy-тесты;
- точный JSON, null tick, UTF-8 limits, микросекунды, canonical UUID и stable team ID;
- 400/401/403/404/409 без retry, 500/503, delayed response, потерю ответа после сохранения и неверный HTTP 200;
- один принятой репорт при 12 одновременных командах через real `ReportService` и локальный HTTP;
- PUT repeat с тем же телом, post-ID ошибку, conflict и mismatch ответа;
- двух участников с разными ID, controller absent, BUSY, PLAYER_LEFT, ранее сохранённую роль, независимый сбой и конкурирующие receipts;
- повтор временного PUT без нового `requestCheck`, conflict без перезаписи и неблокирующее scheduling;
- actual API 0.5 wrapper с fake controller present/absent, exact ID, BUSY и mismatch UUID;
- pure recording session: capture без mark, исходный тик при retry, SOURCE_CLOSED, изоляцию следующего матча и неверные IDs;
- fake Redis channel: identical retry payload, потерю capture response после game-side capture, mark только для той же записи;
- локальный путь POST → два LittleMice ID → два PUT → повторный POST → отсутствие новых проверок/PUT.

Все сетевые стенды использовали `127.0.0.1`, эпhemeral-порты и синтетические данные. Redis был fake channel. Это имитация, не доказательство production authorization, PostgreSQL, живой записи или реального Minecraft-клиента.

## 6. Изменённые файлы

### Runtime

- `runtime/src/main/kotlin/ru/lavafrai/svogame/shared/models/report/ReportRecordingModels.kt`
- `runtime/src/main/kotlin/ru/lavafrai/svogame/shared/models/report/ReportRecordingSession.kt`
- `runtime/src/main/kotlin/ru/lavafrai/svogame/shared/redis/RedisPaths.kt`

### Game

- `game/src/main/kotlin/ru/lavafrai/svogame/gameMod/bootstrap/runtime/EventServerRuntime.kt`
- `game/src/main/kotlin/ru/lavafrai/svogame/gameMod/common/network/EventServerCommand.kt`
- `game/src/main/kotlin/ru/lavafrai/svogame/gameMod/common/network/EventServerCommandRouter.kt`
- `game/src/main/kotlin/ru/lavafrai/svogame/gameMod/common/network/NetworkConnector.kt`
- `game/src/main/kotlin/ru/lavafrai/svogame/gameMod/common/network/redis/RedisConnector.kt`
- `game/src/main/kotlin/ru/lavafrai/svogame/gameMod/common/replay/MatchReplayRecording.kt`

### Proxy

- Новые: `ReportHttpClient.kt`, `RedisReportRecordingClient.kt`, `LittleMiceReportIntegration.kt` в `proxy/src/main/kotlin/ru/lavafrai/svogame/velocity/report/`.
- Изменены: `ReportModels.kt`, `ReportService.kt`, `ReportCommand.kt`, `SvoVelocityPlugin.kt`, `proxy/build.py`, `velocity-plugin.json`.
- Новые тесты: `ReportTestFixtures.kt`, `ReportHttpClientTest.kt`, `ReportFollowUpTest.kt`, `ReportRecordingIntegrationTest.kt`, `LittleMiceWrapperTest.kt`.
- Изменены тесты: `ReportServiceTest.kt`, `TriggerLobbyTest.kt`.
- Отчёт: `docs/stage-3.2-report.md`.

Предварительные правки `distribution/client-1.21.1.sha256` и `extensions/svo-entry` не изменялись. Соседние проекты не редактировались и не собирались.

## 7. Артефакты

### Velocity 3.2 — основной JAR

`F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\velocity4\stage-3.2\svo-velocity-plugin-1.3.0-test.4-report-3.2.jar`  
Размер: `8 866 645` байт.  
SHA-256: `1808f2cfac9cf9ce3052b2d99b2fc906ac8a64b8ae8f6f843b5a193abca12df4`.

### Обязательный game bridge

`F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\svocraft-1.3.0-test.4-1.21.1-neoforge.jar`  
Размер: `1 644 694` байта.  
SHA-256: `523cd29e2ad1eac047b068ba7146bcee70976ea5758a49b28f840eb7758bbf39`.

### Shared runtime

`F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\svoruntime-1.3.0-test.4-1.21.1-neoforge.jar`  
Размер: `6 157 595` байт.  
SHA-256: `e99a11b501dc28ca2dee2607b793fa014682fffb8c36ea785e075779ff735bb1`.

Для recording-интеграции все три артефакта должны использоваться согласованно. Проверено отсутствие Neoplay классов в game/runtime/proxy JAR и отсутствие controller/Velocity/LuckPerms/test classes в consumer JAR.

### Сохранённая сборка 3.1

`F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\velocity4\stage-3.1\svo-velocity-plugin-1.3.0-test.4.jar`  
SHA-256: `cd41aff7aa55aee3577201ba0ae16c5db10422e231d48644495a5f00edd6ce10`.

Этот файл намеренно сохранён для сравнения с 3.1 и не является временным backup’ом. Остальные временные каталоги текущей проверки удалены после успешной верификации.

## 8. Что осталось для следующего исполнителя

1. Взять согласованный набор из трёх JAR и провести изолированный живой тест с тестовым Redis, backend/PostgreSQL, LuckPerms, optional controller и записью 4а. Не переносить результаты имитации на production.
2. Настроить существующие `backendBaseUrl`/`backendToken` сервисом с правом reports; секреты не добавлять в исходники. Проверить absence controller и отсутствие Neoplay отдельно.
3. Сверить фактический тик с кадром записи при сетевой задержке. Если требуется строгое историческое положение команды, расширить контракт 4а timestamp-aware capture.
4. При требовании exactly-once после аварии спроектировать durable recovery для POST/follow-up/PUT; текущая in-memory дедупликация этого не заменяет.
5. Не развёртывать эту тестовую сборку на рабочем прокси по результатам локальных подмен.
