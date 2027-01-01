# Этап 6 — game / Velocity (раздел B)

Дата: 2027-01-01/02. Общий статус раздела: **PARTIAL, NOT READY для production**.

Независимые B6/long Flashback playback и mock archive transport пройдены. Затем выполнен реальный изолированный матч с двумя клиентами: клиентский `/report`, live scoped backend, два независимых LM checkId, export после остановки, совпадение local/stored/downloaded SHA-256 и playback именно скачанного ZIP — **PASS для основного flow**. Дополнительно выполнены короткие матчи и граничные сценарии, опубликованы short reportId до finish, проверены clipping, LM BUSY/неполные материалы/missing recording. В recovery-итерации реализованы durable journal, проверяемый snapshot исходника, per-report lock, bounded retry и автоматическое восстановление при старте game: реальный новый отчёт `b4241488-bd0e-497d-bcab-aa58a4b77866` восстановлен после остановки game на `PROCESSING` и перезапуска только game без нового матча; второй реальный перезапуск сохранил `CONFIRMED`/`READY`; старый случай `ce315456-223a-4a80-88f5-c23c2d87d23c` восстановлен отдельным ручным импортом после проверки идентификаторов/метки/CRC/исходника. Ограничения: причина чёрного `screenshot2` не установлена, полная registry/content/entity fidelity не доказана, два одновременных активных матча и точный real-time 180.000 не подтверждены, terminal LM timeout на persistent LiveApp не воспроизведён, exactly-once доставка не заявляется, joint browser acceptance C не выполнен. Production, deploy, commit и push не использовались.

## 1. Итоговая матрица

| Проверка | Статус | Доказательство / граница |
|---|---|---|
| SHA-256 обязательных artifacts | **PASS** | Pinned `stage-4b-final` Game/Runtime/Velocity, Neoplay `svo.5`, LM `0.5-api`, NeoForge `21.1.268`, PCF `1.3.1`, LuckPerms `5.5.0`, authlib-injector `1.2.8` build 56. |
| Standalone B6 opening / first / marker / return / end / natural sentinel | **PASS** | Реальный minimal Flashback client, 5 PNG и `client-b6.log`; catalog `build/stage-6/flashback-client-proof/`. |
| Standalone long natural crossing 6000 | **PASS** | 20 последовательных source ticks 5991..6010, 7 PNG и `client-long-final.log`. |
| Реальный общий CTF матч и клиентский `/report` | **PASS** | Match `be04ed1a-aa25-44f0-b10a-c83c9fd1c20f`; реальный reporter client отправил команду один раз, без Redis/API-подмены. Действие инициировано KubeJS driver, не человеком. |
| Live owner-bound `svca_…` upload | **PASS** | Реальный game HTTP client → backend → PostgreSQL/RustFS; owner token остался на Velocity/LM, game получил только scoped credential. |
| Две независимые LM проверки | **PARTIAL** | Оба checkId `ACCEPTED` / `READY` / `passed`, главные screenshots валидны и различны; оба AWT desktop `screenshot2` идентичны и чёрные. |
| Export window, MCPR/Flashback inventory, CRC | **PASS** | Source total 7044, report tick 4965, fragment 2565..6165, marker 2400, duration 3600; source MCPR + Flashback ZIP инвентаризованы. |
| Local / RustFS / admin-downloaded byte equality | **PASS** | 6 664 780 bytes, SHA-256 `2e136566e653fb72bab1d2a386dd7d134255b4b540bf9faa3915575fc19e7a6c`; stored object count 1. |
| Playback именно скачанного common ZIP | **PASS** | Новый isolated 53-mod client; first/marker/back/end, natural crossing report tick и natural end sentinel; allowlist только на `common-downloaded.zip`. |
| Полная modded content/registry fidelity | **NOT TESTED** | Полный совместимый набор из 53 client mods загружен, но в logs есть unknown registry keys, `minecraft:none`, MCSP parse errors и profile-key/realms errors. Navigation playback не доказывает fidelity всего content. |
| Edge matrix | **PARTIAL** | Self/admin/spectator/outside-roster/duplicate/LM BUSY/missing recording и rejected-limit проверены на изолированном стенде; два активных матча, exact real 180.000 и terminal LM timeout ограничены. Подробно — раздел 8. |
| Short matches и frontend transitions | **PASS** | Два reportId опубликованы до finish; PENDING → PROCESSING → READY и двухстороннее clipping short2 `0..1360`, marker `324`. |
| Restart и incomplete export | **PASS для recovery fix** | Pre-fix interrupt `ce315456-...` сохранён как доказательство отсутствия авто-восстановления. Новая сборка: реальный новый отчёт `b4241488-...` автоматически восстановлен после остановки game на `PROCESSING` и перезапуска только game; второй реальный restart сохранил `CONFIRMED`/`READY`; local/RustFS/download byte-equal; legacy случай восстановлен отдельным ручным импортом. Exactly-once не заявляется. |
| Совместная browser-приёмка A+B+C | **NOT TESTED** | Реальный A+B flow и опубликованные short reportId не заменяют проверки frontend C. |
| Game archive HTTP transport на mock | **PASS** | Реальный `OkHttpReportArchiveClient`, PROCESSING + два идентичных ZIP PUT; это отдельный transport-only результат. |
| Регрессионный proxy suite | **PASS** | `python proxy/build.py --velocity4 --test`. |
| Production release readiness | **NOT TESTED** | Общий этап **PARTIAL**; этап 7 не запускался. |

## 2. Проверенные артефакты

| Компонент | Путь / версия | SHA-256 |
|---|---|---|
| Velocity | `svo-game/neoforge-1.21.1/build/stage-4b-final/svo-velocity-plugin-1.3.0-test.4-report-4b-fix.jar` | `ed23caa30916b47d4dd601509b646e50ff19e79e0091011aee7aef6c534606ad` |
| Game | `svo-game/neoforge-1.21.1/build/stage-4b-final/svocraft-1.3.0-test.4-1.21.1-neoforge.jar` | `f14b54dad6bfa6760a2b46a150ab502fba9441eac60cb7ddf0cec603fac91f5d` |
| Runtime | `svo-game/neoforge-1.21.1/build/stage-4b-final/svoruntime-1.3.0-test.4-1.21.1-neoforge.jar` | `1ae8254e4f6b2a92c73e64b8dea627541fe84a7bfe3eabc81c355c44f285b216` |
| Neoplay | `Neoplay/stage-4a-artifacts/neoplay-0.0.7-1.21.1-neoforge-svo.5-all.jar` | `0cb7c20597c91415af14807e8949889c2e23323a667b526230e534031ca0f90f` |
| LM Controller | `LM/stage0-artifacts/0.5-api/LittleMiceController-1.0-SNAPSHOT-api.jar` | `b27faf88e75569ea5c9ea73446b241b7a5b4415d250e19a57ddc23c4f2f409b1` |
| NeoForge installer | `21.1.268` | `6e9da1f350ab34b303ebdec2d446389bd176632d84b61f7ba52eb5a80086c8ff` |
| Proxy Compatible Forge | `1.3.1` | `ea541aff6276970d98506965c8e71bd4ad7329452f631b2f45eb08edea425271` |
| LuckPerms Velocity | `5.5.0` | `c8c7f04ff02db89578ebe41b8cda2de47185784af5bc9b04e772b1df264f1478` |
| authlib-injector | `1.2.8`, artifact build `56` | `9c7f4343e6c82034958ffb48c14a2cb0c85928be7283103ce17da00c6d5a7b10` |
| B6 ZIP | `svo-game/neoforge-1.21.1/build/stage-4b-final/both-proof/f350662d-1771-464e-81ef-83c9ad7e0d80.zip` | `68939ae1b27f481068a0797367a2b173743f0dba57f8ad32332b2e3fef33dc38` |
| Long ZIP | `Neoplay/stage-1-artifacts/long-6300.zip` | `607dc84c35dfab453d83cd09a93a7a72ae9eb434a3400a7784cc7e6f88b51718` |

B6 ZIP: 155 686 bytes, 70 ticks, marker 1. Long ZIP: 3600 ticks, chunks 2100+1500, marker 2400 = `stage1-long-6300`, offset 3900. Оба ZIP прошли CRC и metadata checks. Старые `stage-4b-fix` JAR не использовались и не перезаписывались; слово `fix` в имени pinned Velocity JAR является исторической частью имени файла из `stage-4b-final`.

## 3. Независимый isolated Flashback proof

### Runtime и изоляция

Для standalone B6/long создан новый runtime из официальных NeoForge/Mojang/Modrinth файлов: NeoForge 21.1.268, JDK 21.0.9, Flashback 0.39.10 + Flashback NeoForge Fixed 1.0.27, Sinytra Connector и Forgified Fabric API, официальные assets/libraries/Windows natives и новый flat world. Старые профили и gameDir не использовались. Writable paths, natives, logs, TMP/TEMP/USERPROFILE/APPDATA/LOCALAPPDATA находились в новом temp root.

В этом **standalone minimal** client использовался `--offlineDeveloperMode`; network quick-play и Mojang session login не требовались. Для общего матча и нового common-downloaded playback этот режим **не использовался**: применялись isolated session provider, authlib-injector и реальная client session. Launch выполнен через direct argv с production-подобным classpath.

Setup attempts не скрыты: backslash argfile escaping, slim/srg duplicate modules, KubeJS class filter, stale stop job и seek/pause tracer исправлены до final scenario. Ошибки setup не выдаются за playback results.

### B6 и long results

B6 IDs: reportId `f350662d-1771-464e-81ef-83c9ad7e0d80`, matchId `89091488-8eb7-426c-b844-5073d12aefed`, recordingId `fae51006-bf1e-4f06-9b17-51fd6e460d0a`, tick 1. Ready/first/back — local 0, marker — 1, end — 69, natural sentinel — 70 при total 70. Пять PNG визуально проверены.

Long proof после seek local 2090 (`sourceTick=5990`) получил 20 последовательных natural source ticks `5991..6010`; boundary 6000, marker source 6300, return source 3900 и end source 7499 проверены отдельно. Семь PNG визуально проверены. Structured results: `b6-scenario.json`, `long-scenario.json`; logs: `client-b6.log`, `client-long-final.log`.

Minimal standalone client не содержал SvoCraft/TaCZ/SuperbWarfare/Warborn modpack, поэтому его результат не доказывает полную modded fidelity. В B6/long logs есть warnings `FlashbackNeoForgeFixed: Skipping replay registry minecraft:recipe_serializer`.

## 4. Реальный общий матч: изоляция и разделение действий

### Идентификаторы и runtime

- Report ID: `c1e014ef-10d2-4257-8eaa-8aad1ff0c2d6`.
- Match ID: `be04ed1a-aa25-44f0-b10a-c83c9fd1c20f`.
- Recording ID: `2357494f-32e5-4c66-a8ab-2a5d882850db`.
- Reporter: `Stage6Reporter`, UUID `30000000-0000-4000-8000-000000000001`, team `attack`.
- Reported: `Stage6Reported`, UUID `30000000-0000-4000-8000-000000000002`, team `defense`.
- Runtime: `C:\Users\baechka\AppData\Local\Temp\opencode\stage6-b-common`; endpoints опубликованы в `svogame-auth/docs/stage-6-stand.md`.

Использованы реальные Velocity, Redis, LuckPerms, LM Controller, NeoForge game/lobby и Neoplay Both. Оба full clients содержали совместимый набор из 53 mods на отдельных Windows desktops. `svoentry`, `f5blocker` и `PatPat` исключены; trimmed-наборы не подошли из-за потери required TacZ channels и были откачены к полному совместимому набору. Connect выполнялся allowlisted `ConnectScreen` к `127.0.0.1:53256` только после markera `Game took`.

Identity работала через isolated session provider: Velocity `online-mode=true`, modern forwarding, PCF/CrossStitch, join/hasJoined self-test PASS. Из-за неподписанных provider keys в disposable стенде установлены `force-key-authentication=false` и backend `enforce-secure-profile=false`; `--offlineDeveloperMode` не использовался. authlib-injector задан как `-Dauthlibinjector.profileKey=ENABLED`, provider возвращает 404 для certificates, что исключило dummy unsigned key и ошибку `Invalid signature for profile public key`. Это тестовая identity-граница, не production security configuration.

### Кто какие действия выполнил

| Действие | Фактический исполнитель | Граница доказательства |
|---|---|---|
| Подключение двух клиентов | Allowlisted KubeJS driver → real `ConnectScreen` | Automated connection, не человеческий ввод; оба UUID подтверждены backend. |
| Подготовка/завершение матча | Velocity/game console driver | `svo match finish` выполнен драйвером после required post-report ticks. |
| Установка flag stand | Driver console teleport + reported client `placeFlagStand` | **Driver-assisted:** `tp Stage6Reported 250.5 4.0 -20.5`; game подтвердил `Updating defense flag stand position ... x=250, y=4, z=-20`. Не выдается за самостоятельное действие игрока. |
| `/report Stage6Reported stage6 common match multi word reason` | Реальный reporter client, один вызов `mc.player.connection.sendCommand`, инициированный KubeJS job `common-report-1` | Команда прошла через настоящий client command connection и game/Velocity/backend. Redis capture, synthetic API request или mock не использовались. Это не человеческий ввод. |
| Tick probes | Read-only KubeJS server driver | Фиксируют recording ticks; не подменяют `recordTick` backend. |
| LM materials | Реальные два client + real LM Controller | Новые независимые checkId; preprovisioned IDs не использовались. |
| Admin download | Backend API driver с admin JWT | Админская авторизация и реальный HTTP download; JWT не сохранён в proof. |
| Playback seek/pause/capture | KubeJS driver в реальном Flashback client | Только allowlisted downloaded ZIP; `commandAfter` и `position` запрещены. |

Mock использовался только в отдельном ранее описанном archive transport driver. В основном общем `/report` flow mock Redis/API не было.

## 5. Report timing и LittleMice materials

### Tick sequence

| Событие | Факт |
|---|---:|
| Tick probe перед report | 4179 |
| Backend `recordTick` жалобы | **4965** |
| Probe перед finish | 6419 |
| Тиков после report на probe | **1454** (minimum 1200) |
| Source total ticks после finish | 7044 |
| Export start / end | **2565 / 6165** |
| Fragment marker / duration | **2400 / 3600 ticks** |

Окно совпало с `[max(0,T-2400), min(totalTicks,T+1200))`: `T=4965`, therefore `2565..6165`. Export ZIP отсутствовал и перед report (`pre-report-export.json`), и перед finish (`pre-finish-verification.json`). Жалоба создана at `2027-01-01T14:09:42.125212Z`, archive initially `PENDING`; checks обновлены в `14:09:42.253130Z` и `14:09:42.255087Z`; archive стал `READY` only at `2027-01-01T14:11:32.537985Z` после остановки и upload.

### Независимые проверки

| Role | checkId | Delivery / materials / LM | Client upload | Main screenshot SHA-256 |
|---|---|---|---|---|
| Reporter | `2f4cba4c-b8ff-4317-ba6f-48e5e1b9aec8` | `ACCEPTED` / `READY` / `passed` | 595 ms | `ee84f403210398fbc6f43dfa1354d4d7bd597b4368036f7c38f403cbbb346b18` |
| Reported | `b6db7914-02ea-43bf-917a-0b620f717388` | `ACCEPTED` / `READY` / `passed` | 614 ms | `17ae8481f3f13a8f50cb5a5e31b8609ad95d4bb7dfdf73fd84b4dea9cc7fbf6b` |

Velocity подтвердил оба `completed successfully`. Главные PNG имеют размер 1100×700, валидны, визуально различны и принадлежат разным checkId/UUID.

**Ограничение PARTIAL:** AWT `screenshot2` на двух non-interactive Windows desktops получился полностью чёрным и byte-identical: 3840×1083, 12 195 bytes, SHA-256 `26601be8dd5cc8fe5dce66aa6113b9d0f3e105568a0dd1717511eb4f7883fd2f`. Он не доказывает независимый desktop capture. Этот дефект не скрыт/backend `passed` не заменяет визуальную проверку. Evidence: `lm-materials-verification.json` и `lm-materials/`.

## 6. Export, stored object и playback скачанного ZIP

### Source и fragment

Source directory: `game/recordings/chunks/match-be04ed1a-aa25-44f0-b10a-c83c9fd1c20f`.

| Source file | Bytes | SHA-256 |
|---|---:|---|
| `2027-01-01--23-05-31-both-flashback.zip` | 6 666 842 | `04891d6088e9747c2e5ba58127baed097230d6d4b90b5855b996fe5aa64ab89d` |
| `2027-01-01--23-05-31-both-replay_mod.mcpr` | 19 473 481 | `acd67b10baf18e83e1bb9a4e31115ceb61b0db7a8cc1b1ea89b1c4d467a41fcc` |

Source metadata: total 7044, marker 4965 с description = reportId. Export sidecar подтверждает recordingId/reportId, `recordTick=4965`, `sourceTotalTicks=7044`, `startTick=2565`, `endTick=6165`, `markerTick=2400`. Fragment metadata: total 3600, marker 2400 с тем же reportId; ZIP CRC и safe-entry paths PASS. Подробно: `zip-window-verification.json`.

### Local / stored / downloaded

- Local export: `reports/exports/2357494f-32e5-4c66-a8ab-2a5d882850db/c1e014ef-10d2-4257-8eaa-8aad1ff0c2d6.zip`.
- Direct RustFS read: ровно один expected object в private bucket; storage key намеренно не копирован в proof.
- Admin download: `downloads/common-downloaded.zip`, `application/zip`, Content-Length 6 664 780.
- Все три copies byte-equal: **6 664 780 bytes**, SHA-256 **`2e136566e653fb72bab1d2a386dd7d134255b4b540bf9faa3915575fc19e7a6c`**.

Evidence: `download-verification.json`, `stored-object-verification.json`.

### Новый compatible playback client

Создан новый `playback-client` с 53 mods и новым flat world. В `test-replays/` помещена копия именно `downloads/common-downloaded.zip`; перед launch и в final scenario повторно проверены bytes/SHA-256. Allowlist разрешает только `test-replays/common-downloaded.zip`; arbitrary `commandAfter`/`position` запрещены. `--offlineDeveloperMode` и `--quickPlayMultiplayer` отсутствуют. Итоговые результаты берутся из runs `r2` и `r3`; более ранние probe attempts не засчитаны.

| Проверка | Результат |
|---|---|
| First / marker / back / end | local `0 / 2400 / 0 / 3599`, total `3600`, paused=true |
| Natural crossing report | Monotonic sampled source ticks `4956..5016`, включая точно `sourceTick=4965` при local `2400`, paused=false |
| Natural end | Seek local 3580 → natural playback; last content source `6164`; sentinel `reason=replay-end`, local `3600`, source `6165` |
| Tail | local `3600`, total `3600`, paused=true; PNG валиден и визуально не blank |
| Fail markers | В final `r2`/`r3` scenarios нет `STAGE6PLAY_CHECK_FAIL`, `STAGE6PLAY_JOB_ERROR`, `STAGE6PLAY_QUEUE_ERROR` |

PNG сохранены в `common-proof/playback/screenshots/`; structured evidence: `playback-scenario-r2.json`, `playback-natural-end.json`, logs `playback.log`, `playback-natural-end.log`. Playback client остановлен, repeat `running=false`.

## 7. Failed attempts и непроверенные границы

Два первых матча сохранены как failed attempts и **не засчитаны** в успешный flow:

| Match ID | Причина |
|---|---|
| `18926583-a2e5-4643-bf87-90660983c2e0` | `Defense flag stand is not placed by game start` → technical victory Attack. |
| `6469987e-dee9-4805-b87b-950be85d621f` | Та же причина → technical victory Attack. |

Успешный третий матч использовал `flagStandSupply=ALWAYS`, `preparationSeconds=300` и отдельное driver-assisted размещение stand, описанное выше.

Не подтверждены и не помечены как PASS:

- полная modded registry/content/entity fidelity: navigation работает, но independent registry/Display warnings и отсутствующие MCSP overrides ограничивают доказательство;
- два одновременных активных матча: подтверждён только игрок вне состава текущего матча (lobby);
- точный real-time 180.000: есть real bracket 2.078 s и отдельный fake-clock exact-180 PASS;
- terminal `failed_timeout` для no-LM client на persistent LiveApp: expiry worker в этом harness не запускается;
- exactly-once доставка: не заявляется даже при идемпотентности backend; automatic recovery новой сборки подтверждён отдельно в разделе 11, pre-fix отсутствие восстановления сохранено в разделе 8.3;
- причина чёрного `screenshot2`, совместная browser-приёмка C и production release readiness.

Ранние admin attempts без группы/активного матча, `send lobby` с сохранением target в roster, cooldown по DB `createdAt` и первые два recovery interrupt считаются **invalid/inconclusive**, а не доказательствами. Валидные результаты — только clean/adaptive/fast-stop серии из раздела 8.

## 8. Оставшиеся проверки этапа 6

### 8.1 Edge matrix на изолированном стенде

| Сценарий | Статус | Фактические доказательства и границы |
|---|---|---|
| Саморепорт | **PASS** | `stage6 edge self clean` → «Нельзя пожаловаться на себя»; backend count 0. |
| Цель в LuckPerms `admin` | **PASS** | Группа создана через `lpv creategroup admin`, parent подтверждён, `stage6 edge admin clean` → «Нельзя отправить жалобу на администратора»; backend count 0. Group и parent links удалены после теста. |
| Зритель reporter | **PASS** | A переведён в `spectators`; `spectator reporter clean` → «Зрители не могут отправлять жалобы и быть их целью»; backend count 0. |
| Зритель target | **PASS** | B переведён в `spectators`; `spectator target clean` → тот же отказ; backend count 0. |
| Игрок вне текущего матча | **PARTIAL** | C был online только в lobby: target → «Игрок не участвует в вашем активном матче», reporter → «Вы не участвуете в активном матче»; оба backend count 0. Два одновременных активных матча **NOT TESTED**. |
| Повтор на ту же цель | **PASS** | Adaptive probe получил `DUPLICATE_TARGET`; backend count 0 для probe reason. |
| Лимит 180 секунд | **PARTIAL** | Последний COOLDOWN на `179.496 s` с `retryAfter=1`, первый duplicate на `181.574 s`; real bracket `2.078 s`. Внутренний nanoTime не раскрыт. Fake-clock `ReportServiceTest` отдельно подтверждает 179 → COOLDOWN и ровно 180 → allowed. |
| Отклонённые жалобы не расходуют лимит | **PASS** | После clean series self/admin/spectator/outside-roster принята `20904225-f175-495c-85f5-3dd25a379ae6`. После duplicate в новом матче принята `73902bea-b37e-486b-a560-01c0fc9eec88` примерно через 150 s, поэтому duplicate не запустил новый cooldown. |
| LittleMice BUSY | **PASS** | Manual pending + immediate report `c917b001-d6b5-4eef-a98c-25c047eef64f`: reporter `BUSY`, `checkId=null`, `UNAVAILABLE`; target независимо `ACCEPTED/READY/passed`. |
| LittleMice unavailable | **PARTIAL** | Target без `littlemicelib` (52 mods) дал `ACCEPTED/PENDING`, reporter READY, archive READY. Terminal `failed_timeout` не наступил: persistent `LiveApp` не вызывает `spawn_littlemice_expiry_worker`. Controller-absent покрыт unit test, не выдан за live result. JAR восстановлен. |
| Неполные материалы одного участника | **PASS** | BUSY report сохранён и archive стал READY при `materialsReady=false`; no-LM report также сохранён с PENDING у target. |
| Отсутствие записи | **PASS** | Штатный `replay disable` во время активного матча: report `ac51eee4-6cd9-49b8-a1cb-4c17d2817c67` сохранён с `recordTick=null`, archive `FAILED`, ZIP отсутствует, download → 409; обе LM roles READY. `replay enable` восстановлен. |

Cleanup series и accepted cards: `edge-backend/accepted-clean.json`, `duplicate-free.json`, `busy-two-card.json`, `busy-two-ready.json`, `lm-unavailable-limitation.json`, `missing-recording-card.json`, `missing-recording-download.json`. Client outcomes — в UTF-8 `edge-logs/`.

### 8.2 Короткие матчи и публикация для frontend

До finish опубликованы:

- `9cac8d11-fb91-46b7-ac2a-9f46b9828797`, `recordTick=1134`, archive PENDING → READY at `2027-01-01T15:05:23.061182Z`;
- `1d70e732-0d55-4479-a7d9-e3c2ebb19786`, `recordTick=324`, PENDING → PROCESSING at `15:11:54.928899Z` → READY at `15:12:00.242176Z`.

Для второго ZIP доказано двухстороннее clipping: `T=324`, `sourceTotal=1360`, `start=max(0,324-2400)=0`, `end=min(1360,324+1200)=1360`, `marker=324`, duration `1360`. Local/download byte-equal, SHA-256 `15d5cc0611bf576ca67ae3155d0e60eef691c1a697fa55befa9ba9380b776a5a`, CRC/metadata PASS. Evidence: `short-match-frontier.json`, `short2-match-frontier.json`, `short-report-ready.json`, `short2-report-ready.json`, `short2/zip-window-verification.json`, `short2/download-verification.json`.

### 8.3 Restart и незавершённый экспорт

- Session provider перезапущен `53628 → 40564`; join/hasJoined PASS для трёх disposable identities, invalid server/profile отклонены.
- Completed persistence: report `0c97fb7b-8557-40be-a675-8692dc6796d8` и Flashback marker сохранены после game restart. MCPR дочерний process завершил после остановки wrapper; это **не** incomplete recovery proof.
- Реальный interrupt: report `ce315456-223a-4a80-88f5-c23c2d87d23c`, `recordTick=71`, `sourceTotal=180`. На `PROCESSING` sidecar имел `sha256=null`, final ZIP отсутствовал. Fast stop завершил child `1552` и wrapper `6740` за `0.333 s`.
- После game restart в течение 15 s и отдельного Velocity restart ещё 15 s archive остаётся **PROCESSING**, final ZIP не появился. Report, LM roles и source marker `71` сохранены. Manual retry не выполнялся.
- Вывод для закреплённой pre-fix сборки: durability подтверждена, **automatic recovery не наблюдается, exactly-once не доказан**. Первые два interrupt attempt inconclusive и в PASS не входят. Сами pre-fix файлы и proof сохранены; реализация и новые live-доказательства — в разделе 11.

Evidence: `recovery/export-interrupt.json`, `game-fast-stop.json`, `observe-game-restart.json`, `observe-velocity-restart.json`, `completed-restart.json`, `session-selftest.json`.

### 8.4 Причина чёрного `screenshot2`

Главные игровые screenshots валидны и различны; desktop `screenshot2` полностью чёрные и byte-identical. На edge clients Minecraft window сообщал `visible=true`, `focused=true`, `iconified=false`, поэтому простое «окно скрыто» не объясняет результат.

Безопасный probe создавал отдельный window station+desktop, но `CreateWindowStationW` вернул `WinError 5` во всех пяти конфигурациях. Robot capture не выполнялся, raw images не сохранялись, личный desktop не захватывался, LittleMice не изменялся. Synthetic PNG encode/decode control прошёл pixel-exact. **Причина не установлена**: non-interactive named desktop остаётся правдоподобным объяснением, но не подтверждённой причиной. Evidence: `capture-probe-astra/diagnostic.json` и window observations в `edge-logs/`.

### 8.5 Registry warnings и MCSP parse errors

- 36 MCSP ошибок относятся к четырём вариантам M1A2 и отсутствующим KubeJS overrides. Четыре replacement JSON сгенерированы и статически проверены только в `astra-mcsp/`; в running profiles они не устанавливались, A/B playback с ними **NOT TESTED**.
- Независимо зафиксированы 473 сообщения ItemStack/shop/Display/entity/attribute категорий. Это количество log messages, не число уникальных потерянных объектов.
- Скачанный common ZIP открывается, seek/natural crossing/natural end работают. Но неизвестные items, skipped entities и rejected vehicle descriptions означают degraded content/entity fidelity. Утверждать, что warnings безвредны или что полный матч воспроизведён полностью, нельзя.

Evidence: `astra-mcsp/impact.md`, `impact.json` и план A/B с сравнением UUID/types/positions/screenshots.

### 8.6 Локальные тесты

Astra early-unit runner: четыре proxy groups **PASS на Zulu 25**; первая JDK 21 попытка не загрузила Velocity PluginManager (`69 > 65`) и не считается product failure. Neoplay `FlashbackExporterTest` + `FlashbackExporterRealRecordingTest`: **18/18 PASS**, включая short clipping и exact-180 fake-clock в proxy suite. Это test doubles/временные каталоги, не замена live integrated proof. Команды и initial failed setup attempts сохранены в `astra-unit-tests/`.

## 9. Отдельный game archive driver на mock

Test-only файлы: `proxy/src/test/kotlin/dev/svocraft/test/Stage6ReportArchiveDriver.kt` и opt-in target `--stage6-archive` в `proxy/build.py`.

```text
python proxy/build.py --velocity4 --stage6-archive
python proxy/build.py --velocity4 --test
```

Mock result: **PASS**, `requests=3` — PROCESSING, ZIP content и идентичный повтор через реальный `OkHttpReportArchiveClient`; проверены ZIP bytes/SHA-256, headers, matchId, recordingId и recordTick. Mock credential фиктивный. Это transport-only доказательство, не замена live scoped flow из разделов 4–6. Regression suite: **PASS**.

Live mode драйвера принимает credential только через process environment/protected local file, требует `svca_…`, не принимает Velocity token и не печатает credential.

## 10. Изменённые файлы, proof и cleanup

Project changes ограничены:

- `proxy/build.py` — opt-in Stage 6 archive driver target;
- `proxy/src/test/kotlin/dev/svocraft/test/Stage6ReportArchiveDriver.kt` — test-only driver;
- `docs/stage-6-game-report.md` — этот отчёт;
- `build/stage-6/flashback-client-proof/` — standalone proof/repro;
- `build/stage-6/common-proof/` — common match, LM, storage, downloaded playback, ACL и sanitized logs proof.

В предыдущих итерациях production game/Velocity source и pinned `build/stage-4b-final/` JAR не изменялись. В recovery-итерации (раздел 11) изменены только runtime/game recovery source, targeted tests и новый build/proof-каталог `build/stage-6-recovery/`; pinned `build/stage-4b-final/`, Velocity, backend, frontend, LM, Neoplay, существующие клиентские профили и старые proof не редактировались. В finishing-итерации менялись docs/proof/temp verification scripts и ACL; targeted tests запускались отдельно, их outputs сохранены в `astra-unit-tests/`.

Proof catalogs:

- `F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\stage-6\flashback-client-proof`;
- `F:\projects\svocraft\mods&plugins&launcher&server\svo-game\neoforge-1.21.1\build\stage-6\common-proof` (основной flow — `common-summary.json`, оставшиеся проверки — `edge-summary.json`).

Common runtime и protected credentials сохранены, потому что общий стенд нужен для оставшейся интеграции A/C. Reporter/reported/playback и edge-reporter/edge-reported/edge-three clients остановлены; session provider, Redis, Velocity, game, lobby, supervisor, backend/PostgreSQL/RustFS оставлены запущенными. Secret-bearing files имеют current-user-only DACL с отключенным inheritance; role separation проверена (`secret-protection.json`). Logs/proof sanitized, temporary sanitize backups удалены после успешной verification.

Cleanup, deploy, commit/push и этап 7 не выполнялись. Чужие processes, containers, profiles и backups не удалялись.

## 11. Автоматическое восстановление прерванного экспорта

### 11.1 Реализация и границы гарантий

Исправлен `ReportArchiveWorker` и настройки `ReportArchiveSettings` (`recordingsDir = "recordings/chunks"`, `recoveryEnabled = true`, nonblank validation). Velocity, backend, LM и Neoplay не изменялись. `MatchReplayRecording` создаёт worker при старте server runtime, поэтому скан журналов идёт асинхронно из `init` без нового матча, без `MatchRecordingSession`/recorder и без блокировки игрового потока. `close()` прекращает новые операции, сохраняет журнал и ограниченно ждёт завершения executor.

Постоянный каталог, который должен сохраняться между запусками game целиком и с тем же абсолютным путём `reportArchive.workDir`:

- `<workDir>/recovery/<reportId>.json` — versioned (`schemaVersion=1`) атомарный журнал: `reportId`, `requestId`, `matchId`, `recordingId`, `recordTick`, `stage`, timestamps, `attempts`, проверяемая привязка к закрытому исходнику (`path`, `sizeBytes`, `sha256`, `totalTicks`, `closed`), `window`, `finalPath`, `sidecarPath`, `sha256`, `sizeBytes`, безопасный `message`. Токены и заголовки не записываются.
- `<workDir>/sources/<recordingId>-<sha256>.zip` — content-addressed snapshot закрытого исходника из разрешённого `reportArchive.recordingsDir` (hard-link или копия с проверкой размера/SHA-256). По имени/времени файла ничего не угадывается.
- `<workDir>/locks/<reportId>.lock` — per-report `FileChannel.tryLock()`; занятый lock оставляет журнал и задачу без параллельной обработки и без increment attempts.
- `<workDir>/<recordingId>/<reportId>.zip` + `.zip.json` — final fragment и расширенный sidecar (`matchId`, `sourcePath`, `sourceSha256`, `sourceSizeBytes`, `startTick/endTick/markerTick`, `sha256/sizeBytes`).
- `<workDir>/recovery/quarantine/` — повреждённые/чужие фрагменты и невалидные журналы; валидный журнал при временной/необратимой ошибке не удаляется.

Порядок обработки: `submit` атомарно пишет `WAITING_SOURCE` до любых сетевых вызовов; под lock создаётся/проверяется managed source snapshot, пишутся `PROCESSING` journal и sidecar, экспортируется/проверяется ZIP (CRC всех entries, metadata, duration, marker=reportId, source/window/hash) → `LOCAL_READY` → `PUT archive PROCESSING` → идентичный `PUT archive/content`. Только `200 READY` переводит журнал в `CONFIRMED`; `409` на `PROCESSING` не считается подтверждением READY и не разрешает перезапись — выполняется тот же content PUT. `409`/`UNDETERMINED` на upload сохраняют `UPLOAD_UNCONFIRMED`, не понижают `CONFIRMED` и не вызывают ложный `UNAVAILABLE`; transient ответы повторяются bounded с задержкой. Проверенный фрагмент переиспользуется без повторного экспорта даже при потерянном snapshot; при отсутствии фрагмента и валидном snapshot выполняется переэкспорт; при отсутствии обоих — `UNAVAILABLE` с безопасной причиной. Авария до закрытия записи (`WAITING_SOURCE`, нет закрытого исходника) не реконструируется по догадке: при старте фиксируется `UNAVAILABLE` «Recording was not closed before restart». Legacy sidecar без journal не сканируется и автоматически не восстанавливается. `CONFIRMED` монотонен: повторный worker/restart не может понизить его или повторно выгрузить подтверждённый архив.

### 11.2 Тесты

`ReportArchiveWorkerTest` расширен regression-тестом (до исправления падал `Accepted export left no durable recovery journal`, log `pre-fix-test.log`) и сценариями: journal до `PROCESSING`, автоматический restore без submit/нового матча, reuse verified fragment без исходника, quarantine/переэкспорт повреждённого ZIP и sidecar, отсутствие/изменение исходника, legacy sidecar без journal, невалидный/чужой журнал, `WAITING_SOURCE` fail-closed, `recoveryEnabled=false`, transient retry, exhausted retry + restart, `PROCESSING 409` + идентичный PUT, upload `409` reconciliation, rejected upload/status, lock двух worker, конфликт journal, stop после journal/во время export/после ZIP, два отчёта в одном тике с общим source snapshot и раздельными marker, повторный restart без downgrade. Обновлены test fixtures `ReportFollowupDefectsTest` и `ReportArchiveLinkageTest` (явный `recordingsDir`, чтобы не ослаблять path check).

```text
python proxy/build.py --velocity4 --test
PASS archive exporter boundaries, reuse, output failures, queue, session and automatic recovery
```

Полный proxy suite (включая linkage без LuckPerms/Neoplay) — **PASS на Zulu 25**. Logs компиляции/recovery попыток — `build/stage-6-recovery/compile-*.log`.

### 11.3 Сборка

Собраны только затронутые `runtime` и `game` (JDK/Zulu 25; эквивалентный build-скрипт использован из-за PowerShell 5 native-stderr warning; исходный build.ps1 не менялся). Pinned `build/stage-4b-final/` не перезаписывался. Старые build JAR сохранены в `build/stage-6-recovery/pre-build/` (SHA-256: game `f14b54da…`, runtime `1ae8254e…`). Новые JAR отдельно:

| Артефакт | Bytes | SHA-256 |
|---|---:|---|
| `build/stage-6-recovery/artifacts/svocraft-1.3.0-test.4-1.21.1-neoforge.jar` | 1 796 204 | `71a45ccd65226c69f4aa2643f91d33ddedd7ec7fdcfa1d3274355bdd05836cd0` |
| `build/stage-6-recovery/artifacts/svoruntime-1.3.0-test.4-1.21.1-neoforge.jar` | 7 326 807 | `f4c3173883debe4e99a01d9fcc1e3d5c6537b121f60ebf820adf4f810b681486` |

### 11.4 Реальный перезапуск game на новом отчёте

Изолированный стенд `stage6-b-common`: заменены только game/runtime JAR в `game/mods`; Velocity/Redis/lobby/session/supervisor/backend/PostgreSQL/RustFS не перезапускались. Новый матч `4da545d1-2af9-48f3-b6fc-490e594467a1`, report `b4241488-bd0e-497d-bcab-aa58a4b77866` (reason `stage6 edge recovery auto live`), recording `57026565-d252-4735-acef-ed77b92e7de1`, `recordTick=399`, `sourceTotalTicks=983`, window `0..983`, marker `399`.

- До finish: journal уже существовал в `WAITING_SOURCE` с `matchId/recordingId/recordTick=399`; backend archive `PENDING`; raw source ещё не закрыт. `journal-pre-finish.json`.
- Finish → worker создал managed snapshot `sources/5702…-16d138…zip` (`6 600 273` bytes, SHA-256 `16d1381c4a492c7e42ceb3cce242e7126b53883c115cdedb7876cb53ae704b91`), записал journal `PROCESSING` и sidecar `PROCESSING`; game PID `49736` остановлен на этой стадии (terminate owned wrapper+child). Final ZIP отсутствовал, backend остался `PENDING`: это остановка во время локального export, до отправки PROCESSING. `live-interrupt.json`.
- Перезапуск только game PID `60384`: game загрузил `Idle`, новую запись/матч не начинал; автоматически пройдена наблюдаемая последовательность `PROCESSING/PENDING(no final) → PROCESSING/PENDING(final+sidecar READY) → LOCAL_READY/PENDING → LOCAL_READY/PROCESSING → CONFIRMED/READY`. Итог: `6599477` bytes, SHA-256 `bbc66704229bfbbc39dfd4b1d90cd4d284166dd0395cb6a4b482b202d19a6f23`; CRC всех entries PASS; metadata `total_ticks=983`, marker `399` description=`b4241488-…`; sidecar READY с `matchId/recordingId/sourceSha256`; backend archive `READY` (`updatedAt=2027-01-01T17:18:09.518877Z`); admin download byte-equal local; RustFS bucket `stage6-private-full` содержит ровно 1 объект `reports/<reportId>/<recordingId>/<sha256>.zip`, его SHA-256/bytes совпадают; managed snapshot и raw Flashback source совпадают по SHA-256. `live-recovered.json`, `live-download-verification.json`, `live-stored-object-verification.json`, `live-downloaded.zip`.
- Второй реальный перезапуск только game PID `60384 → 35344`: journal остался `CONFIRMED`, archive `READY` и его `updatedAt` не изменились, local ZIP/sidecar hash не изменились, новый recording не создан. `live-second-restart.json`.
- Exactly-once не заявляется: подтверждены идемпотентность backend и отсутствие дублирования объектов (objectCount=1), но не математическое exactly-once.

### 11.5 Старый случай `ce315456-…` — отдельное ручное восстановление

Pre-fix evidence и старые файлы сохранены в `pre-runtime/legacy-case/` (Flashback ZIP SHA-256 `ac76207d…`, MCPR, legacy sidecar `a4ce2a67…`) и `pre-runtime/reports-exports-pre/`. Автоматический скан legacy sidecar без journal ничего не делает. После проверки цепочки доказательств: backend report `ce315456-223a-4a80-88f5-c23c2d87d23c` имеет `matchId=42cb23bd-875f-4844-8e97-20391c3432cc`, `recordTick=71`; единственный Flashback ZIP в `match-42cb…` имеет CRC PASS, `total_ticks=180`, marker `71` description=`ce315456-…`, SHA-256 `ac76207d5d67068e0aa9200abd1a7370e990a56e7d2e9cc5c134fe1bd9bd5d54`; legacy sidecar содержит `recordingId=bc728d20-7f55-4622-ba1a-9f6c2ba571d4`, tick 71, window `0..180`, marker 71. Только после этого вручную созданы managed snapshot `sources/bc728d20-…-ac76207d….zip` и отдельный journal `recovery/ce315456-….json` (описание в `legacy-manual/manual-migration-precheck.json` и `manual-migration-journal.json`), затем перезапущена только game (`35344 → 10660`). Автоматический worker восстановил отчёт: `PROCESSING → LOCAL_READY → CONFIRMED`, backend `PROCESSING → READY` (`updatedAt=2027-01-01T17:21:34.915126Z`), final ZIP `5 624 974` bytes SHA-256 `914976078b7790bbc748c799bbfbed81c3d810ebae9dc2fc0e6cb841ddede784`, CRC PASS, total_ticks `180`, marker `71`=`ce315456-…`; local/download/RustFS byte-equal, objectCount=1. Автоматический тестовый отчёт `b4241488-…` при этом остался `CONFIRMED/READY`. `legacy-manual/manual-recovery.json`, `legacy-downloaded.zip`.

### 11.6 Границы и ограничения recovery-итерации

- Реальная остановка процесса game выполнена на стадии `PROCESSING` локального экспорта (journal уже с проверяемым snapshot, final ZIP ещё отсутствовал, backend `PENDING`); остальные фазы (после ZIP, после принятия server до ответа, 409/lost-response, конфликты, повреждённые/чужие файлы, locks, retry, несколько отчётов в один тик) проверены unit/integration тестами с контролируемыми doubles, не отдельными live-restart прогонами.
- Clean shutdown старого game до замены JAR показал Neoplay `RecorderRecoverer` NPE на старом незавершённом `match-42cb…`; это pre-existing артефакт прерванной записи, не ошибка worker. Для рестартов recovery-теста использовалась остановка owned game tree; Neoplay также писал попытки recover старых incomplete recordings при старте, что не влияет на worker journal/snapshot.
- Ранее заявленные ограничения (frontend C, два активных матча, exact real 180.000, terminal LM timeout, `screenshot2`, full registry/content fidelity) не закрывались этой итерацией. Deploy/commit/push и Stage 7 не выполнялись.
- Временный каталог `build/stage-6-recovery/` (логи сборки/тестов, дубли JAR, pre-runtime копии, proof-файлы) удалён при финальном cleanup; результаты и SHA-256 сохранены в этом отчёте.
