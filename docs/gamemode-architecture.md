# Game mode architecture

`gameMod` is organised by the ownership of a feature, not by the Minecraft API type
that happened to implement it. This keeps a change to one game mode from being spread
through unrelated top-level packages.

```text
gameMod/
  bootstrap/  Forge entry point, DI composition root, lifecycle host and adapter wiring
              (including cross-mode command registration and mixin bridges)
  common/     configuration, transport, restart and moderation that work without a mode
  shared/     mode contracts, lifecycle envelope, state store and common utilities
  ctf/        CTF commands, listeners, mixin bridge, content, models and use cases
  svoex/      SVOEX commands, listeners, authoring, content, models and use cases
```

Each mode follows the same directional rule:

```text
Forge event / command -> listener or controller -> use case -> Minecraft / transport adapter
```

Listeners only translate Forge events. Controllers are stable entry points for commands,
the public API and cross-cutting adapters; they delegate work to use cases. Domain work,
state transitions and side effects belong in `usecases` or in a mode-owned service.

`shared/lifecycle/MatchLifecycleUseCase` owns generic state publication, persistence, capability publication and lifecycle events. `MatchCompletionUseCase` owns the generic asynchronous completion flow: validate active state, publish the end event, transition to idle and delay the transport response. Bootstrap supplies Forge/transport adapters and mode-specific cleanup callbacks. `common/network/EventServerCommandRouter` owns transport command dispatch so lifecycle hosts do not manually consume and branch on the command channel.

`shared/data/MatchState` is the serializable, mode-neutral active-match envelope. It
contains the common `OngoingGame`, a mode id and an opaque JSON payload. A mode owns the
payload's model and codec: `ctf/model/CtfMatchState` contains phases, the flag stand and
overtime data, while `svoex/model/ExtractionMatchState` contains all extraction session,
POI, intel, death-card and evacuation data. Shared code never decodes either payload.

`bootstrap/controllers/MatchController` is a thin boundary adapter: it accepts external
requests and forwards them to mode use cases. Bootstrap owns it as a server-scoped object: on server stop it unregisters runtime-owned Forge adapters, cancels runtime jobs, clears static mixin bridge contracts and tears down the server Koin scope before a later server can be created. There is deliberately no shared
`MatchRuntimeUseCases`; CTF and SVOEX runtime behaviour belongs below their respective
`ctf/usecases` and `svoex/usecases` packages. Transport/state publication and mode
selection are lifecycle concerns, not gameplay concerns.

Minecraft command implementations live in `<mode>/commands` for mode-specific commands,
or in `common/commands` only when they are genuinely mode-neutral (for example
moderation). Cross-mode command registration is bootstrap wiring, not common logic.
Forge adapters are wired at bootstrap with their concrete controller/use-case
dependency. They only validate event context and dispatch; mutations, timers, boss bars,
world setup, teleports and other Minecraft side effects are owned by use cases.
Mixin-facing bridge objects live in `bootstrap/mixin` or `<mode>/mixin`; generic world-protection mixins live in `bootstrap/mixin`, while SVOEX spectator packet mixins live in `svoex/mixin`. They are deliberately not use cases. Static Minecraft bridge entry points do not resolve
`MatchController` from a singleton/DI context: bootstrap installs narrow runtime access
contracts such as `shared/runtime/MatchRuntimeAccess`, and SVOEX installs
mode-specific contracts such as `svoex/runtime/SvoexSpectatorPacketAccess`. Match coroutines run through
`shared/platform/MinecraftServerDispatcher`, so timers and boss-bar updates resume on the authoritative Minecraft server executor. Boss bars are
owned by shared platform helpers (`ServerBossBarTask` for coroutine-driven flows and
`ServerBossBarRegistry` for keyed tick-driven bars). `ServerNotificationGateway` only sends generic title/chat packets; mode wording and UI decisions stay in mode use cases such as `CtfNotificationUseCase`. None are owned by controllers or runtime hosts. A CTF
listener must not branch on SVOEX state and vice versa.

CTF runtime is split by gameplay responsibility. `ctf/content/CtfContent` owns CTF Forge registrations (flag stand, item and flag entity), and `ctf/network/CtfBoundaryNetwork` owns the CTF boundary packet contract; bootstrap only attaches registries and packet modules to generic Forge infrastructure. Transport boot data is converted into
`OngoingGame` plus `CtfMatchState` by `CtfMatchPreparationUseCase`. Player roster
mutation, team assignment and online-player preparation belong to
`CtfPlayerRosterUseCase`; CTF spawn placement, flag-spawn fallback and attack-side
map-boundary teleport rules belong to `CtfSpawnUseCase`. Phase changes, timers and
boss-bar presentation remain mode-owned under CTF use cases; `CtfNotificationUseCase` owns CTF flag, countdown and outcome wording on top of the generic packet gateway. Flag-stand updates,
flag pickup/drop/delivery and overtime rules exposed through `CtfRuntimeUseCases`. The
bootstrap runtime may route events to these use cases, but it must not own CTF state
mutation, phase rules, flag rules or CTF Minecraft side effects.

SVOEX runtime is split by use-case responsibility rather than by old monolithic match
flow. `svoex/content/SvoexContent` owns SVOEX Forge registrations (POI blocks, block entity, items and reinforced blocks); bootstrap only attaches that registry to the Forge event bus. Phase transitions and evacuation scoring belong to `SvoexPhaseUseCase`,
evacuation boss bars, actionbar hints and zone particles to `SvoexEvacuationUiUseCase`, spectator camera locking to
`SvoexSpectatorUseCase`, per-tick channel/evacuation/spectator orchestration to `SvoexTickUseCase`, one-pending-deadline scheduling to `ExtractionPhaseScheduler` and restored-state deadline decisions to `SvoexPhaseSchedulingUseCase`, and operation
map/intel state to `SvoexOperationMapUseCase`. Start/revive kit application,
fallback kits and mandatory item insertion belong to `SvoexKitUseCase`. World
preparation, local runtime POI registration and map-definition repair belong to
`SvoexWorldUseCase`. Singleplayer edit/match session orchestration belongs to
`SvoexLocalSessionUseCase`, while transport boot data is converted into
`OngoingGame` plus `ExtractionMatchState` by `SvoexMatchPreparationUseCase`. Player preparation, reconnect, death and logout transitions belong to
`SvoexPlayerLifecycleUseCase`. Dog-tag POI interaction validation and revive/bounty
terminal entry flow belong to `SvoexPoiUseCase`. Squad notifications and title packets belong
to `SvoexSquadNotifierUseCase`; revive/bounty channel lifecycle, state transitions,
completion/cancel rules, teleports and scoring belong to `SvoexChannelUseCase`, while
channel boss bars and particles/sounds belong to `SvoexChannelPresentationUseCase`. Terminal revive/bounty state mutations belong to `SvoexChannelOutcomeUseCase`, while squad/radius/boss-bar participant projection and revive teleport belong to `SvoexChannelParticipants`; `SvoexChannelUseCase` only coordinates active channels. Dog-tag ItemStack/NBT encoding, match ownership checks and fallback decoding belong to `SvoexDogTagItemUseCase`; death-card state transitions, carrier cleanup and pickup validation belong to `SvoexDeathCardUseCase`. Squad spawn
selection, spawn offsets, living-squadmate spawn and SVOEX spawn teleports belong to
`SvoexSpawnUseCase`. The bootstrap runtime may call these use cases, but it must not
reimplement their mode rules or own their Minecraft presentation state.

When adding a mode, place its Forge event adapters in `<mode>/listeners`, command
implementations in `<mode>/commands`, optional API boundary adapters in
`<mode>/controllers`, and gameplay operations in `<mode>/usecases`.
Only code that genuinely serves every installed mode belongs in `shared`; code that must
also work with no active match belongs in `common`.

## Current adapter boundaries

Mode adapters depend on narrow contracts, not on the bootstrap controller implementation: `ctf/api/CtfGameAccess` and `svoex/api/SvoexGameAccess`. `MatchController` implements those contracts as a thin server-scoped adapter.

`CtfMatchRuntimeCoordinator` composes CTF preparation, roster/spawn and runtime flows. Forge event dispatch is injected at that composition boundary; CTF use cases do not post directly to the Forge event bus. `SvoexPlayerRuntimeUseCase` owns guarded player-facing actions, `SvoexDevelopmentUseCase` owns development-only operation-map/live-authoring actions, and `SvoexStateHydrationUseCase` restores derived persisted state.

`WorldProtectionBridge` is a platform router only. CTF safezone protection lives in `ctf/mixin/CtfWorldProtection`; SVOEX POI and reinforced-block protection lives in `svoex/mixin/SvoexWorldProtection`.

SVOEX server composition is mode-owned by `svoex/runtime/SvoexRuntimeComponents`; bootstrap provides only lifecycle callbacks. The `/svoex` command root is split into dedicated Brigadier adapters for sessions/spectator controls, kits, and loot/test diagnostics, so command registration does not contain those action flows.
