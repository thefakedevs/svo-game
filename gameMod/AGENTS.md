# AGENTS.md - gameMod architecture notes

## Local instructions

- Do not edit or create files with PowerShell. Use `apply_patch` or other Codex editing tools for file changes.
- Prefer `rg`/`rg --files` for code search.
- This module is a Forge/Kotlin game server mod. Treat mode isolation as a runtime safety requirement: every listener, command, tick job, mixin bridge, and item/block behavior that is mode-specific must be gated by the active mode or by an explicit non-match state such as `EditingMap`.

## Short mental model

`gameMod` is the event-server runtime. It contains all installed event modes in one Forge mod jar. CTF and Extraction content are registered together at mod load time, but only one event-server lifecycle state is authoritative at runtime.

The selected mode flows through the system like this:

```text
Velocity /svo start <mode> <map>
  -> Redis PregameWipeRequest(modeId, map, MatchBootSpec?)
  -> gameMod EventServerRuntime.onWipeRequest
  -> StartupConnector writes svo.json.lock
  -> server restarts
  -> startup reads lock, wipes/extracts world, writes mapinfo.json
  -> gameMod restores AwaitingWipe, responds wipe completed, returns to Idle
  -> Velocity sends PrepareGameRequest(modeId, roster/teams, MatchBootSpec?)
  -> gameMod prepares selected mode and transitions to InGame
  -> MatchLifecycleUseCase sets ActiveModeGuard from InGame.game.modeId
  -> only the selected mode should handle events/ticks/mixins/commands
```

If a handler ignores the active mode guard, multimode isolation is broken.

## Composition root

`bootstrap/SvoGameMod.kt` is the Forge composition root.

- Registers both mode content sets immediately:
  - `ctf/content/CtfContent`
  - `svoex/content/SvoexContent`
- `SvoexContent` owns SVOEX block/item/block-entity registration and the `svoex:blocks` creative tab. The tab is content-only; it must not imply that Extraction runtime is active.
- Registers shared client/network pieces:
  - `common/network/SvoGameNetwork`
  - `ctf/network/CtfBoundaryNetwork`
- Registers mode descriptors:
  - `GameModeRegistry.register(CtfMode)`
  - `GameModeRegistry.register(ExtractionMode)`
- Creates `MatchController` only on `ServerAboutToStartEvent`, after config says the runtime is enabled.
- Calls `ModListeners.register()` during mod construction; global Forge listeners that must work outside match runtime belong there and must be explicitly registered on `MinecraftForge.EVENT_BUS`.
- Clears runtime access, `ActiveModeGuard`, Koin, and server-scoped listeners on `ServerStoppedEvent`.

This means modes are not isolated by class loading or mod loading. Their blocks, items, packets, commands, listeners, and mixins may all exist in the same process. Runtime guard checks are the isolation boundary.

## Mode registry

The shared mode registry lives in `shared/modes/GameModeRegistry.kt`.

Current shape:

```kotlin
interface GameMode {
    val id: GameModeId
    val displayName: String
    fun validateStart(map: MapId, bootSpec: MatchBootSpec?): Result<Unit> = Result.success(Unit)
}
```

Installed modes:

- `ctf/mode/CtfMode.kt`: `GameModeIds.CTF`, display `CTF`.
- `svoex/mode/ExtractionMode.kt`: `GameModeIds.EXTRACTION`, display `Extraction`.

The registry currently stores descriptors and optional start validation only. It does not own controller factories, listeners, tick hooks, world protection policy, command handlers, or lifecycle callbacks. Those are still hardwired in `EventServerRuntime`.

## Shared lifecycle state

The authoritative event-server state is `shared/data/GameServerState.kt`:

- `Idle`: server is ready to accept a new wipe/prepare flow.
- `AwaitingWipe(map, modeId, purpose)`: event server accepted a wipe request, wrote the lock file, and is restarting or waiting for startup completion.
- `EditingMap(map, modeId, editSessionId)`: map authoring session. This is not an active match and intentionally does not activate `ActiveModeGuard`.
- `InGame(match)`: active match. `match.game.modeId` is the source for the active mode.

`shared/data/MatchState.kt` is the generic active-match envelope:

- `game`: common `OngoingGame`.
- `modeId`: selected mode id.
- `payload`: opaque `JsonObject` owned by the selected mode.

Mode payload codecs:

- `ctf/model/CtfMatchState.kt` encodes CTF phase, flag stand, overtime and flag-drop timestamps into `MatchState.payload`.
- `svoex/model/ExtractionMatchState.kt` encodes Extraction phase, roster, map definition, player status, score, squad knowledge, death cards, evacuation zones, and evacuated players into `MatchState.payload`.

Shared lifecycle code should depend on `GameServerState`, `MatchState`, `game`, and `modeId`, not on concrete payload fields.

## Runtime host

`bootstrap/runtime/EventServerRuntime.kt` is the stateful runtime host.

It owns:

- `MatchStateStore`: in-memory current state.
- Network command router startup and shutdown.
- Redis/test connector state persistence through `NetworkConnector`.
- Capabilities publication through `EventServerCapabilitiesPublisher`.
- Server restart requests through `ServerRestarter`.
- Map info and lock-file access through `StartupConnector`.
- CTF runtime graph through `CtfMatchRuntimeCoordinator`.
- Extraction runtime graph through `SvoexRuntimeComponents`.
- Registration/unregistration of runtime Forge listeners.
- Timer scheduling and cancellation for both modes.
- Server tick dispatch to CTF boundary warnings or Extraction ticking.

`MatchController.kt` is intentionally a thin adapter for commands, listeners, mixins, and public game access interfaces. It delegates almost all behavior to `EventServerRuntime`.

## Launch path in detail

### Match start from proxy

1. Velocity command `StartSubcommand` accepts `/svo start <mode> <map>`.
2. It checks `plugin.isIdle()`. If proxy is already preparing, in game, or editing, start is rejected.
3. `SvoVelocityPlugin.startGame(modeId, map)` launches `startGameJob` and sets proxy status to `PreparingGame`.
4. For Extraction, Velocity builds a generic `MatchBootSpec`:
   - random `matchId`;
   - `modeId = extraction`;
   - `mapId`;
   - `MatchRoster` built from online players, squad backend, solo fallbacks, and spectators.
5. Velocity sends `PregameWipeRequest(modeId, map, matchBootSpec, purpose=MATCH)` through Redis.
6. `gameMod` receives the request in `EventServerCommandRouter` and calls `EventServerRuntime.onWipeRequest`.
7. `onWipeRequest`:
   - resolves the mode in `GameModeRegistry`;
   - calls `mode.validateStart(map, bootSpec)`;
   - writes `svo.json.lock` via `StartupConnector.requestWipe`;
   - transitions to `AwaitingWipe`;
   - asks `ServerRestarter` to restart the server.
8. `startup/src/main/kotlin/Main.kt` starts before Minecraft:
   - reads `maps.json`;
   - reads `svo.json.lock`;
   - if `wipe=true`, deletes `world` and extracts the selected map archive;
   - writes `mapinfo.json`;
   - deletes the lock file;
   - starts the Forge server process.
9. On `ServerStartedEvent`, `EventServerRuntime.onServerStarting`:
   - loads persisted state from Redis/test connector;
   - hydrates Extraction state if needed;
   - sets `ActiveModeGuard` from loaded state;
   - publishes capabilities;
   - if state was `AwaitingWipe`, responds wipe completed and transitions to `Idle` for normal matches.
10. Velocity then sends `PrepareGameRequest`.
11. `EventServerRuntime.onPrepareGame` only proceeds if current state is `Idle`.
12. `onPrepareGame` loads `mapinfo.json` and branches by `request.modeId`:
   - `extraction`: `svoex.matchStart.prepare(...)`, `prepareExtractionWorld(...)`, transition to `InGame`.
   - everything else currently goes through CTF: `ctfRuntime.prepare(...)`, `prepareCtfWorld()`, transition to `InGame`.
13. `MatchLifecycleUseCase.transition` sets `ActiveModeGuard` from the new `InGame` state, persists state, publishes capabilities, and posts start/phase events.
14. Velocity moves players to the game server and marks proxy status as `InGame`.

### Map edit start

1. Velocity `startEdit(modeId, map)` sets proxy status to `PreparingGame`.
2. It sends `PregameWipeRequest(..., purpose=MAP_EDIT)`.
3. `gameMod` follows the same wipe/restart/startup path.
4. After startup, `EventServerRuntime.onServerStarting` sees persisted `AwaitingWipe` with `MAP_EDIT`.
5. It responds wipe completed and transitions to `EditingMap(map, modeId, editSessionId)`.
6. `ActiveModeGuard` remains idle because `EditingMap` is not `InGame`.
7. Extraction authoring code must explicitly allow `GameServerState.EditingMap`; it must not rely on `isExtractionActive()`.

## Collision prevention rules

Current collision prevention is based on four layers:

1. Proxy status:
   - `SvoVelocityPlugin.gameStatus` gates `/svo start`.
   - `startGameJob` represents the one active preparation flow.
   - `PreparingGame`, `InGame`, and `EditingMap` prevent normal start commands through `isIdle()`.

2. Event-server state:
   - `onPrepareGame` rejects prepare unless state is `Idle`.
   - `onAddPlayer` rejects unless state is `InGame` and mode is CTF.
   - `onEditStop` rejects unless state is `EditingMap`.
   - `MatchLifecycleUseCase` persists all non-idle states and clears persisted state only on `Idle`.

3. Active mode guard:
   - `ActiveModeGuard` is set only from `GameServerState.InGame`.
   - CTF checks `isCtfActive()`.
   - Extraction checks `isExtractionActive()`.
   - `EditingMap`, `AwaitingWipe`, and `Idle` make both checks false.

4. Mode-specific adapters:
   - CTF listeners return immediately unless CTF is active.
   - Extraction listeners return immediately unless Extraction is active.
   - `WorldProtectionBridge` dispatches to CTF or Extraction world-protection policy based on `ActiveModeGuard`.
   - CTF flag mixin bridge checks runtime and CTF activity before cancelling block destruction.
   - Extraction spectator packet mixin goes through `SvoexSpectatorPacketAccess` and runtime checks.
   - Server tick dispatch in `EventServerRuntime` runs CTF boundary work only for CTF and Extraction tick only for Extraction.

Do not add a new mode-specific event handler without an early guard.
Do not add a new global event handler without explicit registration. Prefer `bootstrap/ModListeners.kt` for listeners that must always work, including singleplayer/integrated-server worlds.

## Player gamemode management

Mode runtime may normalize `GameType` for every player, including operators, during explicit lifecycle actions such as prepare, reconnect, death, observer assignment, and respawn. The exception is continuous/every-tick spectator enforcement: ops and permission-level-2+ players should be able to change their own Minecraft gamemode at runtime for debugging/admin work without the tick guard immediately forcing it back.

Current implementation points:

- CTF puts spectators, including ops, into `GameType.SPECTATOR` during `CtfPlayerRosterUseCase.prepareOnlinePlayer`.
- SVOEX lifecycle prepare/death/reconnect paths set gamemode for ops like regular players. `SvoexSpectatorUseCase` still skips every-tick spectator gamemode and camera lock for ops/permission-level-2+ players.
- If new mode code calls `ServerPlayer.setGameMode(...)`, first decide whether it is an explicit lifecycle transition or continuous enforcement. Lifecycle transitions may apply to ops; every-tick/admin-hostile enforcement must guard ops and permission-level-2+ players.

## Current strengths

- The start pipeline already carries `GameModeId` through proxy, Redis requests, lock file, startup, prepare request, `OngoingGame`, persisted state, capabilities, and active-mode guard.
- `MatchState.payload` is a good generic envelope. CTF and Extraction no longer need shared lifecycle state classes to know their internal fields.
- `MatchLifecycleUseCase` centralizes active-mode guard updates, persistence, capabilities publication, and generic start/end events.
- `SvoexRuntimeComponents` and `CtfMatchRuntimeCoordinator` are useful mode-owned object graphs. They keep most gameplay logic inside mode packages.
- Runtime listener unregistration on server stopping is explicit, which reduces stale listener leaks across restarts.
- World-protection mixins call a shared bridge instead of embedding mode logic directly in Java mixins.
- Capabilities are published from the event server and consumed by proxy suggestions, so `/svo start <mode> <map>` is not hardcoded only in the command tree.

## Current complaints and technical debt

- `GameModeRegistry` is metadata-only. Real mode behavior is still selected by hardcoded `if (request.modeId == GameModeIds.EXTRACTION) ... else CTF` branches in `EventServerRuntime`.
- `ActiveModeGuard` has explicit `isCtfActive()` and `isExtractionActive()` helpers. A third mode would need code changes in the guard, runtime dispatch, world protection bridge, and likely commands.
- `EventServerRuntime` imports and wires concrete CTF and Extraction packages. It is a multimode coordinator, but not yet a generic mode host.
- Runtime Forge listeners are registered manually in `EventServerRuntime`. There is no mode-owned listener bundle/factory contract.
- `PrepareGameRequest` still carries CTF-shaped `attackTeam`, `defenseTeam`, and `spectatorTeam` fields. Extraction uses `MatchBootSpec.roster`, but the transport model has not fully moved to generic roster semantics.
- Velocity naming still leaks CTF into generic flows: `currentCtfMatchId`, `queueLobbySpawnTeleportBeforeCtf`, and some comments/log messages are used for all modes.
- `onAddPlayer` is explicitly CTF-only. That is fine as behavior, but it should be represented as a mode capability or mode command contract instead of a hardcoded runtime branch.
- `MatchLifecycleUseCase.phaseName` currently reads only `ctfState?.phase?.name`, so generic `GamePhaseChangedEvent` does not fire for Extraction phase transitions.
- `EventServerCapabilities.activeMode` is populated only for `InGame`. During `EditingMap`, proxy has its own local edit status, but event-server capabilities do not expose the edit mode as active or busy.
- Edit mode creates an `editSessionId` on event server after restart, while Velocity also creates its own UUID after `pregameWipe` returns. These ids are not the same source of truth.
- `startup` deletes `svo.json.lock` after writing `mapinfo.json`. Normal Extraction prepare is safe because Velocity sends `matchBootSpec` again in `PrepareGameRequest`, but `startup.loadBootSpec()` fallback in `gameMod` is fragile after lock deletion.
- Redis request/response channels are shared per operation and do not include correlation ids. The proxy normally prevents concurrent starts, but accidental concurrent requesters could consume each other's responses.
- `StartSubcommand` checks `isIdle()` before launching, but `startGame(modeId, map)` itself does not atomically reject a second simultaneous call while another `startGameJob` is being installed.
- CTF safezone/block protection exists in both Forge listeners and world-protection mixin policy. Keep them in sync or consolidate, otherwise they may diverge.
- `GameMode.validateStart` is currently default-only for installed modes. Mode-specific validation is a good hook but not yet used to catch missing boot specs, unsupported map definitions, or roster shape errors early.

## Adding a new mode safely

Minimum checklist:

- Add or reuse a `GameModeId` in shared models.
- Add a `GameMode` object with a unique id, display name, and real `validateStart`.
- Register it in `SvoGameMod`.
- Define a mode-owned payload data class and codec around `MatchState.payload`.
- Add prepare/start logic that consumes `PrepareGameRequest.matchBootSpec` or another generic request payload.
- Add listeners, commands, tick work, and mixin bridges with an early active-mode guard.
- Add world-protection policy only through a bridge that first checks the active mode.
- Add capabilities or explicit runtime branches for mode-specific commands instead of reusing CTF-only operations silently.
- Make cancellation, finish, player return, timer restoration, and state hydration explicit.
- Update proxy roster construction if the mode does not use CTF attack/defense teams.

Preferred future shape:

```kotlin
interface EventGameModeRuntime {
    val id: GameModeId
    val descriptor: GameModeDescriptor
    fun validateStart(map: MapId, bootSpec: MatchBootSpec?): Result<Unit>
    fun registerListeners(context: ModeListenerContext): List<Any>
    fun prepare(context: ModePrepareContext, request: PrepareGameRequest, mapInfo: MapInfoResult.Success): Result<PreparedMatch>
    fun schedule(state: GameServerState.InGame)
    fun cancelTimers()
    fun tick(state: GameServerState.InGame)
    fun protectWorld(context: WorldProtectionContext): Boolean
    fun cleanupFinishedMatch(game: OngoingGame)
}
```

Then `EventServerRuntime` can become a real generic host:

- lookup mode runtime by `modeId`;
- delegate prepare/schedule/tick/protection/cleanup;
- keep only lifecycle, persistence, transport, capabilities, and server-scoped wiring.

## SVOEX Squads

SVOEX runtime treats Minecraft scoreboard teams as the live source of truth for online squad membership.

- Squad teams are named `svoex_<squadId>`; the squad id and team id are the same value. Do not add a second runtime `squadId` alias for SVOEX.
- Observers use the separate scoreboard team `svoex_observers`; it is not a squad and should not receive squad score, revive, bounty, intel, or spawn behavior.
- `svoex/usecases/SvoexSquads.kt` is the central resolver. Use it instead of scanning `ExtractionMatchState.roster.sides` directly.
- For online players, `SvoexSquads` reads the current scoreboard team first so admins can move players between squads or observers at runtime.
- `ExtractionMatchState.playerTeamCache` stores the last known team id for players who left. It is only an offline fallback; it must not override an online player's scoreboard team.
- `MatchRoster` remains the start seed and offline fallback. Runtime rules should use `side.id` as the team/squad id; `MatchSide.squadId` is legacy transport shape and should not be used by SVOEX runtime logic.

## Indexed Blocks

Indexed blocks are global world infrastructure, not an Extraction-bound runtime feature. They register and update whenever the mod is loaded, regardless of active mode, edit state, or whether any match is running.

- `indexed/IndexedBlockProvider.kt` is the neutral marker interface. Any block implementing it is indexed by world events.
- `indexed/IndexedBlocksData.kt` is the persistent world index, stored under `indexed_blocks`. It stores indexed block type, dimension, coordinates, and registry block id.
- `indexed/IndexedBlockEvents.kt` is a global Forge listener registered explicitly in `bootstrap/ModListeners.kt` with `MinecraftForge.EVENT_BUS.register(IndexedBlockEvents)`. It updates the index on placement, break, and explosion removal, logs `[INDEXED] ...`, sends operator/player chat notices, and does not check active mode. Do not rely on `@Mod.EventBusSubscriber` autoloading for this path; in integrated singleplayer it previously made indexed block notices disappear.
- `indexed/IndexedBlocks.kt` is the neutral helper API for `recordPresent`, `recordRemoved`, `entries`, `dimensionId`, and stable coordinate-derived indexed ids.
- `svoex/indexed/SvoexIndexedBlock.kt` is just one provider implementation for SVOEX revive beacons, bounty terminals, squad spawn markers, and extraction zone markers.
- `svoex/loot/LootContainerBlock.kt` plus `LootContainerBlockEntity.kt` is the only indexed block with a block entity. The BE stores `lootTableId`, `lootGenerated`, `containerDestroyed`, and inventory. It does not store POI ids, POI type, settings JSON, or preset state.
- `svoex/content/SvoexContent.kt` registers `svoex:blocks` as a Forge creative tab via `Registries.CREATIVE_MODE_TAB`. The tab title key is `itemGroup.svoex.blocks`, the icon is `loot_container`, and the contents are SVOEX block items only: loot container, revive beacon, bounty terminal, squad spawn marker, extraction zone marker, and reinforced blocks.
- `/indexedblocks` is the global admin inspection command for the current world index. Ops also receive chat notices when indexed blocks are placed, broken, or removed by explosions.
- `/svoex wand loot_container <lootTableId>` writes `svoexLootTableId` to the item stack; placement copies that value into the loot container BE NBT. Loot generation reads the table id directly from NBT.
- Export/build still uses the existing `ExtractionMapDefinition.pois` JSON field for compatibility with match logic, but its source of truth is `SvoexIndexedBlockDefinitions.snapshots(server)`, which reads the global `IndexedBlocks` index, not a live POI registry.
- There is no `ExtractionAuthoringRuntime`, `ExtractionPoiBlock`, `ExtractionPoiBlockEntity`, or `ExtractionPoiType` layer. Do not reintroduce a global loaded-POI registry for authoring.

Current complaint: the serialized map model still uses names like `pois`, `poiId`, and `preset` for backward compatibility. New runtime code should treat them as legacy field names only; new loot behavior belongs in `settings.lootTableId` and block NBT.

## SVOEX Dog Tags

Dog tags are item carriers for `deathId` only; `ExtractionMatchState.deathCards` is the authoritative operation state. Do not make gameplay decisions from dog-tag NBT alone except for identifying the current match and resolving the `deathId`.

- `SvoexDogTagItemUseCase` writes item NBT: match id, death id, owner uuid/squad, kind, score, and reviveable marker. NBT is a transport label, not a replacement for state.
- `SvoexDeathCardUseCase.dropDogTag` creates the world item entity with unlimited lifetime so operation-critical tags do not despawn like normal item drops.
- Revive and bounty both require a registered `UNRESOLVED` card in current `deathCards`. NBT-only/fallback bounty cards are intentionally rejected to avoid fake or stale dog tags becoming score. Resolved, unknown, malformed, or wrong-match dog-tag item copies should be physically discarded on pickup/use.
- Revive may complete while the owner is offline: the card becomes `REVIVED`, the owner status becomes `ALIVE`, all loaded/inventory copies of that `deathId` are discarded, and if the owner is online they are immediately prepared and teleported to the beacon. If offline, normal join/prepare/spawn logic returns them later; no loaded player chunk is required for the state transition.
- Active revive/bounty channels are in-memory runtime actions keyed by `deathId` with `putIfAbsent`, so only one channel can process a dog tag at a time regardless of revive/bounty action. Completion rechecks that the card is still `UNRESOLVED`. Channels store only action metadata such as `deathId`, actor, block id, position, radius, and timers. They do not store `ItemStack`; on cancellation, an unresolved card recreates its standard dog-tag item at the indexed block.

## Files to read before changing mode launch or isolation

- `bootstrap/SvoGameMod.kt`
- `bootstrap/runtime/EventServerRuntime.kt`
- `bootstrap/controllers/MatchController.kt`
- `bootstrap/WorldProtectionBridge.kt`
- `shared/modes/GameModeRegistry.kt`
- `shared/modes/ActiveModeGuard.kt`
- `shared/modes/EventServerCapabilitiesPublisher.kt`
- `shared/data/GameServerState.kt`
- `shared/data/MatchState.kt`
- `shared/lifecycle/MatchLifecycleUseCase.kt`
- `common/startup/StartupConnector.kt`
- `common/network/EventServerCommandRouter.kt`
- `common/network/redis/RedisConnector.kt`
- `ctf/mode/CtfMode.kt`
- `ctf/usecases/CtfMatchRuntimeCoordinator.kt`
- `ctf/model/CtfMatchState.kt`
- `ctf/listeners/*`
- `svoex/mode/ExtractionMode.kt`
- `svoex/content/SvoexContent.kt`
- `svoex/runtime/SvoexRuntimeComponents.kt`
- `svoex/model/ExtractionMatchState.kt`
- `svoex/listeners/*`
- `shared/src/main/kotlin/ru/lavafrai/svogame/shared/models/match/*`
- `shared/src/main/kotlin/ru/lavafrai/svogame/shared/models/requests/*`
- `velocityPlugin/src/main/kotlin/ru/lavafrai/svogame/velocity/SvoVelocityPlugin.kt`
- `velocityPlugin/src/main/kotlin/ru/lavafrai/svogame/velocity/command/sub/StartCommand.kt`
- `velocityPlugin/src/main/kotlin/ru/lavafrai/svogame/velocity/connector/impl/RedisGameServerConnectorImpl.kt`
- `startup/src/main/kotlin/Main.kt`

## Practical rule of thumb

Treat `ActiveModeGuard` as a circuit breaker, not as architecture. It prevents most immediate collisions today, but the safer long-term design is to move every mode-owned behavior behind a mode runtime interface and have `EventServerRuntime` delegate by `modeId`.
