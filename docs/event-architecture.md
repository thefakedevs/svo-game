# Event Architecture and Current CTF Mode

Актуально на 2026-06-10. Документ описывает event-часть проекта SVO: как взаимодействуют proxy, Lobby и event server, как устроен запуск режима, что уже подготовлено для мультирежима, и какие правила сейчас реализует текущий режим CTF.

## Состав проекта

Проект разбит на несколько Gradle-модулей.

| Модуль | Назначение |
| --- | --- |
| `shared` | Общие serializable-модели, Redis paths, `MapId`, `PlayerId`, `SvoTeam`, game status, match models. Используется proxy, event mod, startup и другими модулями. |
| `velocityPlugin` | Плагин прокси. Держит глобальный статус ивента, команды `/svo ...`, командные составы, routing игроков, запросы на event server и возврат игроков в Lobby. |
| `gameMod` | Forge-мод event server. Содержит runtime ивентового режима, CTF-логику, обработчики Minecraft events, state machine игры, Redis/message connector. |
| `startup` | Отдельный загрузчик event server. Перед стартом Minecraft-сервера читает lock-file, подготавливает карту, пишет `mapinfo.json`, запускает серверный процесс. |
| `duelPitMod` / `runtime` | Вспомогательные модули для лобби/дуэлей/runtime libs. В архитектуре event режима участвуют косвенно. |

Серверные роли в терминологии проекта:

| Сервер | Роль |
| --- | --- |
| `proxy` | Velocity. Главная точка входа игроков и админских команд. Выбирает Lobby/event server, запускает и отменяет ивент, общается с event server через message channel. |
| `Lobby` | Основной сервер ожидания. Игроки находятся здесь до старта и возвращаются сюда после завершения или отмены. |
| `event` | Forge server с `gameMod`. На нем запускается выбранный ивентовый режим. Один event server может иметь в сборке несколько режимов, но активен только выбранный. |
| `minigame` | Отдельная категория миниигровых серверов. В этом документе не рассматривается, кроме отличия от event pipeline. |

## Главный принцип event pipeline

Ивент запускается не горячим переключением мира внутри Minecraft. Рестарт event server является штатной частью запуска режима.

Высокоуровневая последовательность:

```mermaid
sequenceDiagram
    participant Admin as Admin on proxy
    participant Proxy as proxy / velocityPlugin
    participant Redis as message channel / Redis now
    participant Event as event / gameMod
    participant Startup as startup
    participant Lobby as Lobby

    Admin->>Proxy: /svo start <mode> <map>
    Proxy->>Redis: PregameWipeRequest(modeId, map)
    Redis->>Event: wipe request
    Event->>Event: writes svo.json.lock, state=AwaitingWipe
    Event->>Event: requests server restart
    Startup->>Startup: reads lock, extracts selected map
    Startup->>Startup: writes mapinfo.json, deletes lock
    Startup->>Event: starts Minecraft server
    Event->>Redis: PregameWipeResponse(success=true)
    Proxy->>Redis: PrepareGameRequest(modeId, teams)
    Redis->>Event: prepare request
    Event->>Event: loads mapinfo.json, creates OngoingGame
    Event->>Redis: PrepareGameResponse(OngoingGame)
    Proxy->>Lobby: marks players for lobby spawn teleport
    Proxy->>Event: connects participants to event server
```

Важно: сейчас transport реализован через Redis, но в коде event server и proxy он уже частично спрятан за `MessageChannel` / connector interfaces. Его можно заменить на HTTP или другой транспорт без полной перепрошивки режима.

## Команда запуска на proxy

Текущая команда запуска:

```text
/svo start <mode> <map>
```

Legacy-варианта `/svo start <map>` больше нет.

Поведение:

1. Команда доступна администраторам через `Permission.ADMIN`.
2. Первый аргумент `mode` автодополняется из event server catalog.
3. Второй аргумент `map` автодополняется из event server catalog.
4. Если proxy не в `Idle`, запуск отклоняется.
5. Proxy запускает `SvoVelocityPlugin.startGame(modeId, mapId)`.

Сейчас внешний pipeline уже принимает произвольный `GameModeId`, но исторически внутри части proxy еще есть CTF-названия (`currentCtfMatchId`, `queueLobbySpawnTeleportBeforeCtf`). Это технический долг нейминга и обобщения, а не отдельный протокол.

## Message channel and Redis contracts

Все ключи и каналы живут в `shared/src/main/kotlin/.../RedisPaths.kt`.

Основные event-каналы:

| Path | Назначение |
| --- | --- |
| `svo:game:request:pregame_wipe` | Proxy просит event server подготовить карту через restart/startup. Payload: `PregameWipeRequest`. |
| `svo:game:response:pregame_wipe` | Event server отвечает, что wipe/map preparation завершены или провалены. Payload: `PregameWipeResponse`. |
| `svo:game:request:pregame_request` | Proxy просит event server создать игру после wipe. Payload: `PrepareGameRequest`. |
| `svo:game:response:pregame_request` | Event server отвечает `PrepareGameResponse` с `OngoingGame`. |
| `svo:game:request:add_player` | Proxy добавляет игрока в уже идущий event match. Payload: `AddPlayerRequest`. |
| `svo:game:response:add_player` | Event server отвечает на add player. |
| `svo:game:event:game_finished` | Event server публикует завершение игры. Payload: `GameFinishedResponse`. |
| `svo:game:state` | Сохраненное состояние event server: `Idle`, `AwaitingWipe`, `InGame`. |
| `svo:game:event_server:capabilities` | Каталог возможностей event server: режимы, карты, активный режим. Payload: `EventServerCapabilities`. |

Сейчас request-response устроен так:

1. Proxy подписывается на response channel.
2. Proxy публикует request.
3. Event server читает request channel и отвечает в response channel.
4. Для wipe timeout больше, потому что сервер должен успеть перезапуститься.

Текущие timeout на proxy:

| Операция | Timeout |
| --- | --- |
| Pregame wipe | 180 секунд |
| Prepare game | 10 секунд |
| Add player | 10 секунд |

## Event server capabilities catalog

Event server публикует `EventServerCapabilities`:

```kotlin
data class EventServerCapabilities(
    val runtimeEnabled: Boolean,
    val installedModes: List<GameModeDescriptor>,
    val availableMaps: List<MapId>,
    val activeMode: GameModeId?,
)
```

Источник режимов: `GameModeRegistry.descriptors()`.

Источник карт:

1. `ServerConfig.availableMaps`, если список явно задан.
2. Иначе `maps.json`, путь задается `ServerConfig.mapsConfigPath`.

Proxy читает этот catalog через `EventServerCatalog` и использует его для autocomplete. Каталог кэшируется примерно на 3 секунды. Если ключа еще нет, proxy fallback-ит режим `ctf`, но карты не придумывает.

## Startup and map preparation

`startup` читает два основных файла:

| Файл | Назначение |
| --- | --- |
| `svo.json.lock` | Lock-file с выбранной картой, флагом wipe, `modeId` и будущим `MatchBootSpec`. |
| `maps.json` | Каталог карт: id, archive path, extract path, respawns, safezones, attack respawn zone, JVM/server args. |

`LockFile` содержит:

```kotlin
data class LockFile(
    val mapToLoad: MapId?,
    val wipe: Boolean,
    val modeId: GameModeId?,
    val matchBootSpec: MatchBootSpec?,
)
```

Алгоритм startup:

1. Загружает `maps.json`.
2. Загружает или создает `svo.json.lock`.
3. Находит карту по `mapToLoad`.
4. Если `wipe=true`, удаляет `world`, распаковывает архив карты в `extractPath`, затем переписывает lock с `wipe=false`.
5. Пишет `mapinfo.json` как `MapInfoResult.Success`.
6. Удаляет lock-file.
7. Запускает Minecraft server.

Если ошибка случилась до запуска Minecraft, startup пишет `MapInfoResult.Error` в `mapinfo.json` и завершает процесс с ошибкой.

## Event server runtime enable/disable

`gameMod` может быть загружен в сборке, но runtime может быть отключен.

`ServerConfig`:

```kotlin
data class ServerConfig(
    val enabled: Boolean = true,
    val autoDisableInSingleplayer: Boolean = true,
    val redisUrl: String = "http://localhost:6379",
    val mapsConfigPath: String = "maps.json",
    val availableMaps: List<String> = emptyList(),
    val restartParam: String = "java -jar server.jar nogui",
    val testMode: Boolean = true,
    val disableTestModeLoginMessage: Boolean = false,
)
```

Поведение:

1. Если `enabled=false`, event runtime не создается.
2. Если `autoDisableInSingleplayer=true` и сервер не dedicated, runtime не создается.
3. При отключенном runtime команды и обработчики, завязанные на server runtime, должны молчать.
4. Client-side часть мода и registry items/entities могут существовать, но game controller не стартует.

Это нужно для одиночки, Lobby-сборок и случаев, когда event server стоит без активной игры.

## State machine event server

Состояния `GameServerState`:

| State | Значение |
| --- | --- |
| `Idle` | Игра не идет, активного режима нет. |
| `AwaitingWipe(map, modeId)` | Event server получил wipe request, записал lock-file и перезапускается/ждет завершения startup. |
| `InGame(game, phase, defenseFlagStand, overtimeStartTime, flagDroppedTime)` | Игра активна. `game.modeId` определяет активный режим. |

При старте `GameController`:

1. Загружает `svo:game:state`.
2. Устанавливает `ActiveModeGuard` из state.
3. Публикует capabilities.
4. Если состояние `AwaitingWipe`, отправляет `PregameWipeResponse(success=true)` и переводит себя в `Idle`.
5. Если состояние `InGame`, постит `GameResumedEvent` и пересоздает таймеры фаз.

При `turnState(...)`:

1. Обновляет `ActiveModeGuard`.
2. Постит Forge events (`GameStartedEvent`, `GamePhaseChangedEvent`).
3. Сохраняет или очищает state в message channel.
4. Публикует capabilities.
5. Перезапускает phase/end/overtime timers.
6. При входе в фазу `Game` пытается заспавнить флаг на defense stand.

## Active mode guard

`ActiveModeGuard` хранит `activeModeId`.

Правило:

1. Пока state не `InGame`, активного режима нет.
2. Когда state `InGame`, активный режим равен `OngoingGame.modeId`.
3. CTF-обработчики, команды, mixins и utils проверяют `ActiveModeGuard.isCtfActive()`.
4. Новый режим должен иметь аналогичный guard path: не обрабатывать события, если активен другой режим.

Это особенно важно потому, что event server может иметь в сборке все моды режимов одновременно. Код режима не должен реагировать на Minecraft events, mixins и commands вне своего active mode.

## Current mode registry

Сейчас зарегистрирован один режим:

| ID | Display name | Object |
| --- | --- | --- |
| `ctf` | `CTF` | `CtfMode` |

Регистрация происходит в `SvoGameMod.init()`:

```kotlin
GameModeRegistry.register(CtfMode)
```

Чтобы добавить новый режим, минимально нужно:

1. Добавить новый `GameModeId` или использовать `GameModeId("...")`.
2. Создать объект/класс `GameMode`.
3. Зарегистрировать его в `GameModeRegistry`.
4. Добавить runtime-логику режима на event server.
5. Добавить guard checks во все listeners/mixins/utils режима.
6. Обобщить или расширить prepare/start pipeline, если режиму нужны не attack/defense команды, а squads/sides.

## Shared match models for future modes

Для будущих squad-based режимов уже есть общие модели:

```kotlin
data class MatchSide(
    val id: String,
    val displayName: String = id,
    val players: List<PlayerId> = emptyList(),
    val squadId: String? = null,
)

data class MatchRoster(
    val sides: List<MatchSide> = emptyList(),
    val spectators: List<PlayerId> = emptyList(),
)

data class MatchBootSpec(
    val matchId: UUID,
    val modeId: GameModeId,
    val mapId: MapId,
    val roster: MatchRoster = MatchRoster(),
    val modePayload: JsonObject = JsonObject(emptyMap()),
)
```

Сейчас `MatchBootSpec` уже может попасть в `PregameWipeRequest` и lock-file, но текущий `PrepareGameRequest` все еще CTF-shaped:

```kotlin
data class PrepareGameRequest(
    val gameId: UUID,
    val modeId: GameModeId,
    val players: List<PlayerId>,
    val attackTeam: List<PlayerId>,
    val defenseTeam: List<PlayerId>,
    val spectatorTeam: List<PlayerId>,
)
```

Для нового squad-based режима, скорее всего, понадобится отдельный generic prepare request или расширение существующего prepare request через `MatchBootSpec`/`MatchRoster`.

## Proxy state and player routing

Proxy держит `SvoGameStatus`:

| Status | Значение |
| --- | --- |
| `Idle` | Игра не идет. |
| `PreparingGame` | Идет wipe/restart/prepare. |
| `InGame(ongoingGame)` | Игра идет, proxy знает участников. |

Запуск игры:

1. `/svo start <mode> <map>`.
2. `gameStatus = PreparingGame`.
3. `connector.pregameWipe(modeId, map.id)`.
4. `connector.prepareGame(modeId, attackPlayers, defensePlayers, spectatorPlayers)`.
5. Proxy регистрирует матч в `ReturnToLobbyService`.
6. Proxy выставляет Lobby spawn teleport flags для игроков перед отправкой.
7. `gameStatus = InGame(ongoingGame)`.
8. После короткой задержки proxy переводит участников на event server.

Возврат игроков:

1. Event server публикует `GameFinishedResponse`.
2. Proxy получает event через `GameServerConnector.eventChannel`.
3. Proxy вызывает `finishGame(...)`.
4. `ReturnToLobbyService.completeMatch(...)` ставит игроков в pending lobby return.
5. Сервис несколько раз пытается подключить игрока к Lobby.
6. Если игрок переподключается позже, `PlayerChooseInitialServerEvent` и `ServerConnectedEvent` учитывают pending return.

Отмена игры:

1. Если state `PreparingGame`, proxy отменяет `startGameJob`, ставит `Idle`, показывает cancel message.
2. Если state `InGame`, proxy завершает tracked match через `ReturnToLobbyService`, ставит `Idle`, показывает cancel message.
3. Текущий код cancellation в основном proxy-side; event server state cleanup зависит от конкретного состояния и требует аккуратности для новых режимов.

## Current CTF behavior

CTF является текущим рабочим event mode.

### Teams

Используются три scoreboard team:

| `SvoTeam` | Scoreboard team | Цвет | Назначение |
| --- | --- | --- | --- |
| `Attack` | `svo_attack` | red | Атакующие. Должны украсть флаг и доставить его на attack respawn. |
| `Defense` | `svo_defence` | blue | Защитники. Во время preparation ставят flag stand. Побеждают по таймеру или если атака теряет флаг в overtime. |
| `Spectators` | `svo_spectator` | gray | Наблюдатели. |

Proxy до старта формирует attack/defense/spectator lists в своем `TeamManager`. Event server получает эти списки в `PrepareGameRequest`, создает `OngoingGame` и назначает scoreboard teams.

### Phases and timers

Тайминги:

| Фаза | Длительность |
| --- | --- |
| Preparation | 15 минут |
| Game | 60 минут |
| Total expected duration | 75 минут |
| Overtime flag pickup timeout | 10 секунд |

Фазы:

| Фаза | Поведение |
| --- | --- |
| `Preparation` | Defense ставит `flag_stand`; игроки подготавливаются и телепортируются на свои спавны. |
| `Game` | На defense stand спавнится флаг. Attack пытается донести его до attack respawn. |
| `Overtime` | Включается, если основное время вышло, но атакующий держит флаг. Игра продолжается, пока флаг не доставлен или не потерян. |

Если preparation закончилась, но defense stand не установлен, атаке выдается техническая победа.

### Map info

CTF использует `mapinfo.json`, который пишет startup.

`MapInfoResult.Success` содержит:

| Поле | Использование |
| --- | --- |
| `mapId` | ID карты. |
| `archivePath` | Архив карты. |
| `extractPath` | Куда распакована карта. |
| `attackRespawn` | Spawn атакующих и точка доставки флага. |
| `defenseRespawn` | Spawn защитников. |
| `safezones` | Зоны защиты от урона, блоков и взрывов. |
| `attackRespawnZone` | Зона около attack spawn; атака не должна уходить далеко перед началом game phase. |

### Player preparation

При старте игры и при входе игрока:

1. Создаются/обновляются scoreboard teams.
2. Игрок получает team assignment.
3. Игрок телепортируется на spawn своей команды.
4. Spectator teleport сейчас уходит на shared spawn overworld.
5. После входа/смены команды `TeamListener` отправляет custom payload `velocitab:update_custom_name` для цветного отображения имени.

### Flag stand

Во время `Preparation`:

1. Только Defense может поставить `flag_stand` как актуальную позицию флага.
2. Если defense ломает текущий `flag_stand`, сохраненная позиция очищается.
3. При переходе в `Game` event server спавнит `FlagEntity` над stand.
4. Если рядом со stand уже есть флаг, повторный spawn пропускается.

### Flag carrying and capture

Флаг реализован как `FlagEntity`.

Правила:

1. При взаимодействии с `FlagEntity` игрок начинает нести флаг через `startRiding(player)`.
2. Нести можно только один флаг.
3. Shift сбрасывает флаг.
4. Если игрок с флагом входит в радиус `3.0` блока от `attackRespawn`, атака выигрывает.
5. В обычной фазе `Game` доставка флага сразу завершает игру победой Attack.
6. В `Overtime` доставка вызывает `onFlagDelivered()` и тоже завершает игру победой Attack.

Флаг invulnerable, не despawn-ится от расстояния, имеет собственный renderer/model/texture.

### Win conditions

Attack wins:

1. Defense не поставила flag stand к концу preparation.
2. Attack доставила флаг на attack respawn.

Defense wins:

1. Основное время закончилось, и атакующие не держат флаг.
2. В overtime флаг потерян и не поднят за 10 секунд.
3. В overtime флаг больше не у атаки и это не валидная доставка.

Draw/null winner возможен на уровне `finishGame(wonTeam: SvoTeam?)`, но CTF-правила обычно завершают с Attack или Defense.

### Overtime

Overtime начинается только если время `Game` вышло, но атакующий держит флаг.

Поведение:

1. Если флаг доставлен, Attack wins.
2. Если флаг сброшен или держатель умер, стартует 10-секундный pickup timeout.
3. Если флаг поднят обратно, timeout сбрасывается.
4. Если timeout истек, Defense wins.
5. BossBar overtime показывает состояние и прогресс timeout.

### Safezones

Safezones берутся из `mapInfo.safezones`.

Внутри safezone:

1. Отменяется урон entity.
2. Отменяется ломание блоков.
3. Отменяется установка блоков.
4. Отменяется или фильтруется эффект взрывов.

Дополнительно есть mixins и `SafezoneUtils`, которые защищают блоки/взрывы на более низком уровне. Все CTF safezone checks должны быть выключены, если CTF не active mode.

### Commands on event server

CTF/event server команды регистрируются только когда runtime enabled.

Текущие команды включают:

| Команда | Назначение |
| --- | --- |
| `WinCommand` | Админское завершение игры победой команды. |
| `SkipPrepCommand` | Пропуск preparation. |
| `StateCommand` | Диагностика текущего state, phase, flag stand и т.п. |
| `CtfTestCommands` | Локальные/test helpers для wipe/prepare/mapinfo emulation. |
| `ModerateCommand` | Moderation helpers, guarded by runtime. |

CTF-specific команды должны проверять active mode, чтобы не влиять на новый режим.

## What must be designed for a new event mode

Новый режим должен определить:

1. `modeId` и display name.
2. Тип состава: команды, squads, free-for-all или sides.
3. Как proxy собирает roster перед стартом.
4. Как roster сериализуется в shared models.
5. Что нужно startup до запуска мира: только map или еще mode payload.
6. Какие данные нужны event server при prepare.
7. Какие Minecraft events/listeners/mixins нужны режиму.
8. Какие win/lose conditions.
9. Как игроки join/respawn/late join обрабатываются.
10. Какие команды proxy и event server нужны администраторам.
11. Как режим завершает матч и возвращает игроков в Lobby.

Для squad-based режима лучше не встраиваться в `attackTeam`/`defenseTeam`. Рекомендуемый путь:

1. Использовать `MatchRoster` / `MatchSide`.
2. Передавать roster в `MatchBootSpec` или новом generic prepare request.
3. На event server иметь mode-specific controller, который читает generic match state.
4. Оставить CTF как adapter на старую модель или мигрировать его на generic sides позже.

## Current technical debts before a fully generic multimode system

1. `PrepareGameRequest` все еще CTF-shaped: `attackTeam`, `defenseTeam`, `spectatorTeam`.
2. Proxy start sequence принимает `modeId`, но часть нейминга и return registration все еще CTF-терминологией.
3. `GameController` сейчас содержит CTF-логику напрямую. Для нового режима лучше выделить mode controller interface, чтобы `GameController` стал диспетчером state/transport, а не владельцем всех правил.
4. `GameServerState.InGame` хранит CTF-specific поля: `defenseFlagStand`, `overtimeStartTime`, `flagDroppedTime`. Для нового режима нужен generic state + mode payload или отдельные state subclasses.
5. Event server cancellation/cleanup со стороны proxy требует явного общего протокола для остановки active mode.
6. Capabilities публикуются только когда runtime включен и `GameController` стартовал. Если event server выключен как runtime, proxy увидит fallback/старый cache.
7. `MatchBootSpec` уже есть, но пока используется только в wipe/lock-file path, не в полноценном prepare flow.

## Suggested architecture for the next mode

Цель: event server может иметь несколько модов режимов в сборке, но в runtime активен только выбранный.

Рекомендуемая схема:

```kotlin
interface EventGameMode {
    val id: GameModeId
    val displayName: String

    fun capabilities(): GameModeDescriptor
    fun canPrepare(spec: MatchBootSpec): Result<Unit>
    fun prepare(context: ModePrepareContext, spec: MatchBootSpec): Result<ModeRuntimeState>
    fun onActivate(context: ModeRuntimeContext, state: ModeRuntimeState)
    fun onDeactivate(reason: ModeStopReason)
}
```

Практически это значит:

1. `GameModeRegistry` должен хранить не только metadata, но и factory/controller режима.
2. `GameController` должен по `modeId` выбирать controller режима.
3. State должен хранить common match fields и mode-specific payload.
4. Все listeners режима должны быть scoped guard-ами:
   - `if (!ActiveModeGuard.isActive(MY_MODE)) return`
   - или регистрироваться/дерегистрироваться при activation/deactivation.
5. Proxy должен стартовать режим через generic `MatchBootSpec`.
6. Startup должен только подготовить карту и сохранить boot spec, не знать правила режима.

## Files to read before implementing a new mode

Основные:

| File | Why |
| --- | --- |
| `shared/src/main/kotlin/ru/lavafrai/svogame/shared/models/match/*` | Mode IDs, roster models, boot spec, capabilities. |
| `shared/src/main/kotlin/ru/lavafrai/svogame/shared/models/requests/*` | Current request contracts. |
| `shared/src/main/kotlin/ru/lavafrai/svogame/shared/redis/RedisPaths.kt` | Current channel/key names. |
| `velocityPlugin/src/main/kotlin/ru/lavafrai/svogame/velocity/SvoVelocityPlugin.kt` | Start/cancel/finish pipeline. |
| `velocityPlugin/src/main/kotlin/ru/lavafrai/svogame/velocity/connector/*` | Proxy-to-event message connector. |
| `velocityPlugin/src/main/kotlin/ru/lavafrai/svogame/velocity/catalog/EventServerCatalog.kt` | Autocomplete catalog reader. |
| `gameMod/src/main/kotlin/ru/lavafrai/svogame/gameMod/bootstrap/runtime/EventServerRuntime.kt` | Bootstrap lifecycle host and transport/state orchestration. |
| `gameMod/src/main/kotlin/ru/lavafrai/svogame/gameMod/shared/modes/*` | Mode registry, active mode guard, capabilities publisher. |
| `gameMod/src/main/kotlin/ru/lavafrai/svogame/gameMod/<mode>/listeners/*` | Mode-owned Forge listeners and guard style. |
| `gameMod/src/main/kotlin/ru/lavafrai/svogame/gameMod/ctf/entity/*` | CTF flag entity and interaction logic. |
| `startup/src/main/kotlin/Main.kt` | Map extraction and `mapinfo.json` generation. |

## Short mental model

Proxy is the event orchestrator. Event server is the authoritative runtime for the active mode. Startup is the world loader. Redis is currently the transport and shared catalog storage, but it should be treated as replaceable message infrastructure.

The selected mode must flow through every stage:

```text
/svo start <mode> <map>
  -> PregameWipeRequest(modeId, map)
  -> LockFile(modeId, map, bootSpec)
  -> startup prepares map
  -> PrepareGameRequest(modeId, roster)
  -> OngoingGame(modeId)
  -> ActiveModeGuard(modeId)
  -> only selected mode handles events
```

If any handler, mixin or command ignores the active mode guard, multimode breaks.
