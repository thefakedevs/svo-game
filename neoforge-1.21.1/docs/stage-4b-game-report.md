# Этап 4б — Velocity, runtime и game (раздел B)

Дата: 2027-01-01. Выполнены B1–B5 и server-side часть B6. Реальный production API, PostgreSQL/S3 и интерактивный Flashback client playback не проверялись; это явно отделено ниже. Изменялся только `svo-game/neoforge-1.21.1`; backend, frontend, LM и Neoplay не редактировались. Предварительные чужие изменения в `distribution/client-1.21.1.sha256` и `extensions/svo-entry` не перезаписывались.

## 1. Фактический контракт

Финально сверены `svogame-auth/docs/reports-api.md` версии `2027-01-01/4b+2.5`, маршруты и реализации backend:

- `POST /api/reports` и повтор исходного creation с `recordTick: null` после отдельного сохранения тика.
- `PUT /api/reports/{reportId}/record-tick` с `{"recordTick":T}` и ответом `reportId`, `recordTick`, `updatedAt`.
- `PUT /api/reports/{reportId}/archive` только для `PROCESSING`, `FAILED`, `UNAVAILABLE` с `storageKey: null`.
- `PUT /api/reports/{reportId}/archive/content` с `application/zip`, точным `Content-Length`, `X-Match-Id`, `X-Recording-Id`, `X-Record-Tick`, `X-Archive-Sha256`.
- Подтверждённый `READY` устанавливает только backend после проверки и атомарной привязки файла. Клиент никогда не передаёт `READY` или `storageKey`.

`docs/stage-2-report.md` существует, но его старое описание архива не используется как актуальный контракт. `docs/stage-4b-backend-report.md` на момент финальной сверки ещё отсутствует; фактические routes и documentation уже присутствуют. Перед рабочим подключением нужно повторно сверить итоговый backend report.

## 2. B1 — поздний тик

- `ReportHttpClient` принимает ответ POST, где исходный тик был `null`, а backend уже вернул известный неотрицательный тик. Если исходный тик задан, требуется точное совпадение. Отрицательный ответ отклоняется; ноль не считается отсутствующим.
- Добавлен отдельный read-only `lookup(reportId, matchId)`. Он не вызывает `capture` и не может создать позицию на позднем тике.
- `ReportRecordingSession` различает первый capture, lookup, mark и `prepareExport`. Неподтверждённые позиции expire по TTL. Подтверждённые активные задачи и ограниченная история завершённых результатов хранятся раздельно; подробности — в B5.
- После Stored follow-up получает исходную позицию даже если POST содержал `null`. Если сайт ещё не имеет тик, выполняется `PUT record-tick` с тем же T. Ответ сверяется по reportId и тику.
- При 409, mismatch или окончательном отказе export не starts и существующий тик не перезаписывается. При `UNDETERMINED` export ждёт; следующий receipt повторяет тот же PUT, не создавая новую позицию или LittleMice проверку.
- `SOURCE_CLOSED` сохранён как отдельный исход: полная ZIP-метка не добавлена, но фрагмент исходной записи может продолжить экспорт.

## 3. B2 — закрытие записи и экспорт

- При первом capture game сохраняет `getFlashbackOutput()` исходного recorder вместе с `reportId`, `matchId`, `recordingId`, тиком и capture handle. Ссылка на future не теряется при stop/new start.
- Capture и mark выполняются на игровом потоке через существующий `MinecraftServerDispatcher`. Export validation также выполняется там; blocking output wait, ZIP export и HTTP выполняются вне игрового и writer потоков.
- `MatchReplayRecording.stop()` инициирует save один раз: повторный stop видит уже очищенный `active` и не вызывает второй save/callback. Worker получает уведомление о stop отдельно и не блокирует game thread.
- До B4 worker мог занимать единственный executor ожиданием output. Теперь accepted export сначала находится в pending map со статусом `PENDING`; output callback переводит его в bounded ready queue только после готовности исходника. Таймаут закрытия starts at `onRecordingStop`, а не при submit.
- Worker требует `SAVED`, совпадающий `recordingId`, непустой регулярный файл и корректный размер. Late output после уже завершённого timeout не меняет финальный результат и не создаёт upload.
- Late mark после stop/new start возвращает `SOURCE_CLOSED` и никогда не вызывает новый recorder. Export исходной записи при этом разрешён только для уже подтверждённой жалобы.
- Экспорт вызывается через lazy reflection `FlashbackExporter.export(input, T, reportId, output)` вне игрового и writer потоков. Окно: `[max(0,T-2400), min(totalTicks,T+1200))`, `markerTick=T-startTick`.
- Два report ID в один тик получают разные ZIP. Повтор `(recordingId, reportId)` дедуплицируется. Существующий файл никогда не перезаписывается.
- Sidecar хранит IDs, окно, статус, SHA-256 и размер. READY sidecar переиспользуется только после повторной проверки hash/размера. Незавершённый sidecar позволяет проверить metadata, marker и CRC всех entries перед reuse. Файл без sidecar не перезаписывается и даёт явную ошибку.
- Исходная запись только читается и никогда не удаляется. Отсутствие Neoplay/Flashback, empty output, отмена и ошибка экспортёра дают конечный `UNAVAILABLE` или `FAILED` без фиктивного ZIP.

## 4. B3 — доставка с game host

- ZIP читается и отправляется именно с хоста, где он создан. Velocity не получает байты, локальные пути или классы Neoplay.
- `OkHttpReportArchiveClient` использует отдельные game-настройки `reportArchive.backendBaseUrl` и `reportArchive.backendToken`. Токен должен принадлежать тому же `service_system_name`, что и жалоба; proxy token через Redis не передаётся.
- Upload повторяется ограниченно с тем же файлом, hash и identifiers. Content-Length выставляется OkHttp из фактического файла. Клиент дополнительно проверяет non-empty file, размер ≤256 MiB и lowercase SHA-256.
- `PROCESSING` отправляет game worker только после готовности output и постановки задачи в ready queue, а не при первоначальном принятии export. `FAILED`/`UNAVAILABLE` отправляет game worker при ошибке output/export/upload. Proxy отправляет статус только когда capture/game confirmation или export request ещё не принят game.
- `READY` возвращается worker только после HTTP 200 с `status: READY` и `ready: true`. При 409, временной ошибке или потере ответа используется `UNDETERMINED`, без отката возможного READY и без ложного FAILED.
- Неудачную доставку можно повторить тем же export request. PROCESSING/READY дедуплицируются; FAILED/UNAVAILABLE/UNDETERMINED допускают новую попытку с тем же проверенным фрагментом.

## 5. B4/B5 — follow-up исправления

### B4. Долгий матч и stop burst

- `ReportArchiveWorker.submit()` регистрирует accepted export по `(matchId, recordingId, reportId)` в pending map, не занимает export thread и не запускает timeout записи. Redis response о принятии работы отделён от статуса публикации: новый запрос получает `PENDING`.
- `output.whenComplete` планирует обработку на отдельном state executor. Callback атомарно заявляет `PENDING → PROCESSING`, проверяет `SAVED` и только затем ставит задачу в single-thread bounded executor; HTTP `PROCESSING` отправляется уже в worker. При заполнении ready queue state executor ждёт освобождения места (backpressure), поэтому принятые позиции не отклоняются из-за stop burst.
- `onRecordingStop(matchId)` фиксирует время первого stop и запускает timeout только для ожидающих output этой записи. Повторные callback/requests дедуплицируются; late output не переводит READY в FAILED.
- Воспроизведение до исправления дало: `long-match: Worker started PROCESSING while match was active: [processing, failed]` и `stop-burst: Accepted export was rejected during stop burst`.
- После исправления тот же `ReportFollowupDefectsTest.kt` проходит. Burst-регрессия расширена до шести одновременно готовых фрагментов с одинаковым тиком и разными reportId: все шесть получают `READY`, по одному upload и отдельному ZIP; queue capacity в сценарии равна 1.
- Отдельно проверены stop timeout, late output после timeout, повторный stop, поздний уже готовый output и отсутствие upload до stop.
- Финальный audit выявил ещё один дефект: повторный `onRecordingStop` перезаписывал timestamp и продлевал timeout. Новый тест воспроизвёл `Repeated stop extended the original close timeout`; после fix первый timestamp сохраняется через `getOrPut`, а callback атомарно переводит только `PENDING → PROCESSING`, исключая повторную постановку уже готового export. Регрессия проходит.

### B5. Повторное использование server между матчами

- `ReportRecordingSession` разделяет `captures` (active pending work) и `history` (completed results). Обе коллекции ограничены независимо; `stateCounts()` возвращает `(active, history)` для проверки границ.
- При завершении тяжёлый capture handle sanitizируется. Для READY output дополнительно заменяется пустым completed future: повтор использует immutable result и проверенный sidecar/SHA-256, а не тяжёлый handle/future.
- Для retryable результатов original output сохраняется намеренно, поэтому повтор использует те же recordingId, tick и bytes. История expire по `resultRetentionSeconds`; при переполнении сначала удаляются старые завершённые результаты, активное подтверждённое задание не вытесняется.
- Добавлены `PENDING`, `abandon`/`abandonStatus` и `resultRetentionSeconds`. Конфликт тика/статуса завершает позицию через abandon вместо вечного pending; поздний повтор не маркирует следующий recorder.
- Воспроизведение до исправления дало: `completed-capacity: Completed READY captures permanently exhausted maxCaptures`.
- После исправления пройдены три последовательных матча при `maxCaptures=2`, 300 завершённых жалоб при лимите 256, late lookup/mark без нового capture, повторный stop, abandon и shutdown. Следующая валидная позиция остаётся доступной, active/history не превышают лимиты.

## 6. B6 — реальный isolated Both

Финальный прогон `PASS` после repeated-stop fix выполнен на новом disposable runtime с final JAR, не на старом профиле:

- NeoForge `21.1.268`, JDK `21.0.9`, отдельные `gameDir`, `natives`, configs, logs, Redis и loopback HTTP receiver. Перед стартом проверены `win_args.txt`, main class/`--launchTarget forgeserver`, cwd и JVM. Старый profile использовался только как read-only источник части mods; его catalog не был gameDir.
- Финальный Neoplay 4а SHA-256 `0cb7c20597c91415af14807e8949889c2e23323a667b526230e534031ca0f90f`; game SHA-256 `f14b54dad6bfa6760a2b46a150ab502fba9441eac60cb7ddf0cec603fac91f5d`, runtime SHA-256 `1ae8254e4f6b2a92c73e64b8dea627541fe84a7bfe3eabc81c355c44f285b216` совпали с final артефактами ниже.
- Через реальный Redis `PrepareGameRequest` поднят CTF match, затем сработал настоящий `MatchReplayRecording.start()`. Выполнены capture → mark → export через Redis/game bridge, а не только прямой Neoplay API.
- Export принят как `PENDING`; после ожидания дольше `exportTimeoutSeconds=2` до stop не было PROCESSING, FAILED или HTTP upload. После `svoctf win attack` save/output завершился, fragment загружен один раз. Повтор export вернул `READY` без второго upload.
- В Both сохранены MCPR и выбран именно `both-flashback.zip`; чистый KubeJS probe получил `getFlashbackOutput()` до stop и затем `SAVED` с тем же recordingId. Source/fragment total ticks: `70`, marker tick `1`, description совпадает с reportId; CRC source и fragment пройден.
- SHA-256 экспортированного fragment и принятого HTTP тела совпали: `68939ae1b27f481068a0797367a2b173743f0dba57f8ad32332b2e3fef33dc38`; независимая проверка также подтвердила byte equality и hashes proof-копий. Source Flashback SHA-256 `5fd8bdd9ae3400e6d365467613fee793abe87ff938c2e2479e020a94af6b2931`, MCPR SHA-256 `552b73f36821185d9c1de0b7d7b416969d1c72b489c3736e6179965d8a14b704`.
- matchId `89091488-8eb7-426c-b844-5073d12aefed`, reportId `f350662d-1771-464e-81ef-83c9ad7e0d80`, recordingId `fae51006-bf1e-4f06-9b17-51fd6e460d0a`, tick `1`.

Final proof намеренно сохранён в:
`F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\stage-4b-final\both-proof`
Там находятся `README.md`, `summary.json`, `verification.json`, `precheck.json`, HTTP/status events, logs, source Flashback ZIP, MCPR, exported fragment, sidecar и `uploaded.zip`. Временный runtime после успеха удалён; пути внутри `summary.json` описывают исходный disposable runtime, а proof-копии находятся в указанном catalog. Предыдущий proof `build/stage-4b-fix/both-proof` также сохранён и относится к предыдущему JAR, не к final hash.

Границы B6: HTTP receiver был synthetic loopback, не production site/PostgreSQL/S3. LittleMice controller не запускался. Flashback client playback, интерактивные открытие, перемотка, переход к метке и конец — `NOT TESTED`: безопасный изолированный клиентский стенд не поднимался. Это не считается проверкой реального API сайта. В server log остаются unrelated client-mixin/map-display warnings; финальный probe содержит только `STAGE4B_PENDING` и `STAGE4B_OUTPUT ... SAVED` для указанного matchId.

## 7. Конфигурация без секретов

Секция `svo_game_config.json` (по умолчанию интеграция выключена):

```json
"reportArchive": {
  "enabled": false,
  "backendBaseUrl": "",
  "backendToken": "",
  "workDir": "reports/exports",
  "queueCapacity": 4,
  "exportTimeoutSeconds": 300,
  "uploadTimeoutSeconds": 60,
  "uploadAttempts": 3,
  "captureRetentionSeconds": 600,
  "resultRetentionSeconds": 3600,
  "maxCaptures": 256,
  "recordingsDir": "recordings/chunks",
  "recoveryEnabled": true,
  "replay": {
    "port": 25864,
    "token": "",
    "keystore": "",
    "keystorePassword": ""
  }
}
```

Для включения нужны фактический backend URL и dedicated game token того же владельца. Значения секретов в отчёт не включены. OkHttp/Okio добавлены в `bundled`, поэтому `prepareDeps` помещает их в `build/deps/runtime` для game.

### Рестарт и очистка

- Capture/dedupe state находится в памяти game. После рестарта автоматической durable queue нет; final ZIP и sidecar сохраняются, но не считаются достаточным доказательством для автоматического нового export. Нужна повторная подтверждённая сессия/reconciliation.
- Активные при shutdown export получают `UNDETERMINED`, а не ложный READY/FAILED. Подтверждённый backend READY не откатывается.
- `close()` останавливает worker и удаляет только собственные `.report-*.tmp` файлы. Final ZIP, sidecar и исходная запись сохраняются.
- Потеря ответа upload не считается доказательством ошибки; повтор использует те же bytes и identifiers.

## 8. Проверки и их границы

Успешные команды из `svo-game/neoforge-1.21.1`:

```text
gradle.bat prepareDeps --no-daemon                       # Gradle 8.14.3, BUILD SUCCESSFUL
python proxy/build.py --velocity4 --test                # PASS, final после six-fragment burst и repeated-stop fix
python proxy/build.py --velocity4                       # PASS
python proxy/build.py --velocity4 --integration         # PASS, только компиляция driver
build.ps1 -Module runtime                               # JDK 21, PASS (runtime не менялся в final fix)
build.ps1 -Module game -Mods <read-only mods>           # предыдущая итерация, JDK 21, PASS
python test/verify-trigger-proxy.py --velocity4 --smoke # финальный повтор после repeated-stop fix, PASS
```

Для final game fix `build.ps1` под Windows PowerShell 5 остановился на Kotlin warning как native-command error. Тот же сгенерированный `build/game.args` был запущен напрямую через JDK 21: Kotlin exit `0`; затем `javac` для 25 Java sources с тем же classpath exit `0`; `python package.py game svocraft` — PASS. Состав final JAR сверен с предыдущим: 761 entry, отсутствующих classes нет; изменились только 18 classes из `ReportArchiveWorker.kt`. Временный backup старого build сохранялся до успешной проверки и удалён после final cleanup.

Smoke поднял только disposable Redis на `127.0.0.1`, mock squads HTTP и Velocity 4. Результат: native plugin loading, Brigadier from console и lobby API sender/scoped reply/offline rejection — PASS. Процессы остановлены, созданные smoke catalog удалены. Полный `TriggerDriver` не запускался; `--integration` подтверждает компиляцию, не сквозной сценарий. `git diff --check` останавливается на pre-existing trailing whitespace в `extensions/svo-entry/src/main/resources/META-INF/neoforge.mods.toml:7`; этот чужой файл не изменялся. Отдельная проверка изменённых worker/test/report files trailing whitespace не нашла.

Автоматические проверки покрыли:

- все тесты 3.1/3.2 и прежние proxy-тесты;
- POST null → потеря ответа → известный тик, повтор POST null, zero, negative и mismatch tick;
- PUT record-tick retry, 409, mismatch ответа и follow-up reconciliation;
- read-only lookup, TTL незавершённых позиций, maxCaptures и отсутствие нового late capture;
- реальный `FlashbackExporter` 4а на read-only ZIP: тики 6000/6001, два независимых ZIP в один тик, pending output и repeat без повторного export;
- SOURCE_CLOSED и late mark после нового start без вызова нового recorder, а также чужой recordingId;
- NO_FLASHBACK, CANCELLED, FAILED, EMPTY, disabled integration, ошибка exporter и переполнение очереди;
- отдельный Java-процесс без Neoplay JAR: `UNAVAILABLE`, без ZIP/READY и без linkage failure;
- binary upload: headers, Content-Length, SHA-256 тела, retry, 409/401/500, empty и sparse 256 MiB+1;
- status JSON только PROCESSING/FAILED/UNAVAILABLE с `storageKey: null` и без client READY;
- actual LittleMice API wrapper и все прежние проверки лимитов;
- B4 long match, stop timeout/late output, repeated-stop timeout и six-fragment backpressure; B5 three matches, 300 completed reports, abandon и bounded state;
- реальный isolated Both server scene из раздела 6.

Это локальные подмены, реальный exporter и один реальный isolated game server, не production end-to-end. Реальный backend/PostgreSQL/S3, живой site API и Flashback playback не запускались. Инцидент `Neoplay/stage-4a-artifacts/server-proof/incident/incident.json` учтён; старый профиль как gameDir и forward-slash gameDir/natives не использовались.

## 9. Изменённые файлы

### Runtime и сборка

- `build.gradle` — OkHttp в `bundled` для game runtime.
- `runtime/.../configs/ReportArchiveSettings.kt` — dedicated game archive settings, `resultRetentionSeconds` и validation.
- `runtime/.../models/report/ReportRecordingModels.kt` — lookup/export/archive models, `PENDING`, abandon fields.
- `runtime/.../models/report/ReportRecordingSession.kt` — capture/lookup/mark/prepareExport/abandon, active/history lifecycle, output future, TTL и dedup.
- `runtime/.../redis/RedisPaths.kt` — capture/mark/export v1 topics.

### Game

- `game/.../common/config/ServerConfig.kt` — `reportArchive` и validation.
- `game/.../bootstrap/runtime/EventServerRuntime.kt` — lookup/export/abandon handlers и worker shutdown.
- `game/.../common/network/EventServerCommand.kt`, `EventServerCommandRouter.kt`, `NetworkConnector.kt`, `redis/RedisConnector.kt` — lookup/export/abandon transport.
- `game/.../common/replay/MatchReplayRecording.kt` — single save, original output future и export lifecycle.
- `game/.../common/replay/ReportArchiveClient.kt` и `ReportArchiveWorker.kt` — game-host upload, pending/ready queues, stop timeout и backpressure.

### Velocity и тесты

- `proxy/.../report/ReportModels.kt`, `ReportService.kt`, `ReportHttpClient.kt`, `RedisReportRecordingClient.kt`, `LittleMiceReportIntegration.kt` — late tick, reconciliation, archive status, export/abandon.
- `proxy/.../SvoVelocityPlugin.kt` — версия `1.3.0-test.4-report-4b-fix` и wiring.
- `proxy/build.py` — game worker только в test sources, Neoplay только в test classpath, linkage process без Neoplay.
- `proxy/src/main/resources/velocity-plugin.json` — версия 4b-fix.
- Новые/обновлённые тесты `ReportLateTickTest.kt`, `ReportArchiveWorkerTest.kt`, `ReportArchiveClientTest.kt`, `ReportArchiveLinkageTest.kt`, `ReportFollowupDefectsTest.kt`; обновлены recording/HTTP fixtures и `TriggerLobbyTest.kt`.

## 10. Артефакты

### Предыдущие 4b (сохранены без перезаписи)

- Velocity: `build/velocity4/stage-4b/svo-velocity-plugin-1.3.0-test.4-report-4b.jar`, размер `8 935 170`, SHA-256 `191dfa5d290aa26c85ce0d542526cb1e057478aeefb87c12e45a50e539e17b81`.
- Game: `build/stage-4b/svocraft-1.3.0-test.4-1.21.1-neoforge.jar`, размер `1 737 172`, SHA-256 `37981bf4e0e07a69db08729b80e3cddfdcd64fa30502601a49bbbcdca8d7ff0e`.
- Runtime: `build/stage-4b/svoruntime-1.3.0-test.4-1.21.1-neoforge.jar`, размер `7 322 150`, SHA-256 `78f018ba7ff4a3a1153b92186051649a4934bf390eab5f5f08fc3e31dffe5986`.

### Исправленные stage-4b-fix

- Velocity: `F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\velocity4\stage-4b-fix\svo-velocity-plugin-1.3.0-test.4-report-4b-fix.jar` — `8 944 699` байт, SHA-256 `330d02d80b402a817691c673a73f2514d09fbd3f31942d2891fd7f09004b215e`.
- Game: `F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\stage-4b-fix\svocraft-1.3.0-test.4-1.21.1-neoforge.jar` — `1 743 723` байта, SHA-256 `3a34a0d0376728b6ed6e94a89aad892b8b91ff89aa13f3ebca0560a63f22881d`.
- Runtime: `F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\stage-4b-fix\svoruntime-1.3.0-test.4-1.21.1-neoforge.jar` — `7 326 305` байт, SHA-256 `1ae8254e4f6b2a92c73e64b8dea627541fe84a7bfe3eabc81c355c44f285b216`.

### Финальные stage-4b-final (repeated-stop fix)

- Velocity: `F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\stage-4b-final\svo-velocity-plugin-1.3.0-test.4-report-4b-fix.jar` — `8 944 704` байта, SHA-256 `ed23caa30916b47d4dd601509b646e50ff19e79e0091011aee7aef6c534606ad`.
- Game: `F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\stage-4b-final\svocraft-1.3.0-test.4-1.21.1-neoforge.jar` — `1 744 028` байт, SHA-256 `f14b54dad6bfa6760a2b46a150ab502fba9441eac60cb7ddf0cec603fac91f5d`.
- Runtime: `F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\stage-4b-final\svoruntime-1.3.0-test.4-1.21.1-neoforge.jar` — `7 326 305` байт, SHA-256 `1ae8254e4f6b2a92c73e64b8dea627541fe84a7bfe3eabc81c355c44f285b216` (runtime source не менялся).

Проверено: API 0.5 wrapper byte-identical, OkHttp присутствует в runtime, Neoplay отсутствует во всех production JAR, controller/Velocity/LuckPerms/test classes отсутствуют в Velocity JAR. У final game JAR 761 entry, как у предыдущего; missing classes нет, изменились только 18 classes из `ReportArchiveWorker.kt`. Артефакты 3.1, 3.2, прежние 4b и stage-4b-fix сохранены отдельно и не перезаписывались.

## 11. Оставшиеся проверки перед рабочим подключением

1. Дождаться и сверить `docs/stage-4b-backend-report.md`, затем повторно сверить финальный A контракт.
2. Провести живой сценарий с тестовыми backend/PostgreSQL/S3: два LM ID, record-tick, закрытие матча, upload, superuser download и совпадение SHA-256.
3. На новом изолированном клиентском стенде проверить открытие fragment, перемотку, переход к метке и конец в совместимом Flashback; текущий результат — `NOT TESTED`.
4. Проверить restart и потерю ответа upload на живом backend. При требовании автоматического recovery после рестарта нужен отдельный durable queue/protocol; текущая in-memory dedupe его не заменяет.
5. При требовании строго исторического тика команды учесть сетевую задержку текущего capture API; late lookup специально не создаёт замену на новом тике.

## 12. Cleanup

После успешных проверок удалены созданные для задачи временные `pwsh-7.4.6`, `PowerShell-7.4.6-win-x64.zip`, junction `svo-mods` (только junction, не target profile), isolated runtime, smoke catalog, временные build scripts/argfiles/logs/backup и промежуточные failure-логи. Pinned `embedded-redis-1.4.3.jar` оставлен как ignored test dependency в `build/deps`; его SHA-256 `ffbc63265c60d25dee453d6f656b527d98200d98657c6a0ab4dec4ea2c3a5cd6` совпадает с проверкой script. Final B6 proof catalog сохранён по абсолютному пути в разделе 6 для аудита hashes, ZIP/MCPR и logs; предыдущий `build/stage-4b-fix/both-proof` также сохранён как evidence предыдущей итерации. Pre-existing backup `F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\stage-game-da3c486ffd9a4419bb540406dcf75f83.previous` не удалялся: он существовал до final fix и может принадлежать другой работе.
