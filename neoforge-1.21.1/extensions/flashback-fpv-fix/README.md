# SvoCraft Flashback FPV Fix 1.0.0

Клиентский compatibility-mod для Minecraft 1.21.1 / NeoForge 21.1.268, Flashback 0.39.10, TaCZ 1.2.0-hotfix2 и TaCZ Additions 1.3.7-hotfix2. Предназначен для spectate записанных игроков во Flashback; серверная установка не требуется.

## Что исправлено

- `MixinItemInHandRendererFpv` восстанавливает first-person render для записанного stack: Flashback вызывает `renderArmWithItem` напрямую и обходит NeoForge `ClientHooks.renderSpecificFirstPersonHand`. TaCZ получает свой `GunItemRendererWrapper`, остальные предметы — штатный NeoForge hook. Animation machine инициализируется только при смене machine/игрока или по `needReInit`, поэтому смена ammo не перезапускает draw.
- `MixinGunTuckHandlerFpv` не даёт wall collision локального Replay Viewer поднимать оружие записанного игрока. Именно TaCZ Additions GunTuck с `maxAngle=60` создавал вертикальный AK; live-поведение и recoil kick не отключаются.
- `MixinPlayerRendererFpv` скрывает только тело camera entity в first-person replay, не скрывая других игроков.
- `MixinReplayPlayerInventoryFpv` и `MixinReplayServerInventoryFpv` расширяют hotbar-only cache/циклы до полных 36 major slots (cache — 41 элемент), сохраняя initial state и delta.
- `MixinReplaySpawnSyncFpv` и `MixinReplayServerSyncFpv` сохраняют spectate UUID после respawn и повторяют full state в коротком пятитиковом reconnect-окне. Это убирает air/XP=0 на direct seek, dimension change и возврате назад.
- `MixinSoundEngineFpv` паузит только owned looping channels, замораживает tickable instances на replay pause и не recapture старую timeline после seek. Глобальные `SoundEngine.pause()/resume()` не используются.
- `FpvMixinPlugin` проверяет наличие Flashback через resource lookup без преждевременной загрузки класса. В профиле без Flashback replay-mixin’ы отключены, поэтому обычный live-клиент запускается без обязательной установки Flashback.

## Сборка

Нужен JDK 21. PowerShell не требуется:

```text
python build.py --libraries "<путь к libraries>" --mods "<путь к mods>"
```

`--intermediary` при необходимости указывает mapped Minecraft jar для compile-time Flashback API. `--output` меняет путь итога. По умолчанию artifact создаётся как `build/svocraft-fpvfix-1.0.0-1.21.1-neoforge.jar`; timestamp записей фиксирован, поэтому повторная сборка из тех же исходников и зависимостей даёт одинаковый SHA-256.

## Проверка

Проверено в изолированном bench `clients/neoplay-test` на отдельном Windows desktop:

- AK first-person в spectate на tick 40; slot switch AK → diamond sword на tick 100 → AK на tick 170.
- Seek `40→100→48→170→40→66`, shoot series с tick 47, pause/unpause `40→60` и `66→71`.
- Probe: camera `RemotePlayer` id 10, main AK, offhand shield, selected 0, health 20, XP level 5.
- A/B: при `enableGunTuck=false` вертикаль исчезала; replay-only reset работает и при исходном `enableGunTuck=true`.
- Обычный live-клиент без Flashback запускается с тем же JAR, AK и руки отображаются.

Дополнительно на финальном JAR подтверждены полный inventory и direct seek на `BoundaryStateSvo11.zip` (13231 тик, 3 chunk’а): initial/delta slots, dimension boundary 4007/4008, >6000 тики 10008/13000 и обратный seek 40 сохраняют предметы и XP. Controlled looping audio и actual `VehicleSoundInstance.EngineSound` (`superbwarfare:bradley_engine`) проходят pause → resume → repause → seek. Live без Flashback запускается с `AK=true, PSO=true`.

Финальный SHA-256: `2BBC8B879ACB2D52DDCD076905F41A7F59F25992100A6BE9F3654D1CD57834FA`; повторная сборка даёт тот же hash. Для новых записей нужен Neoplay `svo.11` (SHA-256 `A87BEF9B22583C9EE16D8DE9781EC58A59D0E467702994F311812AB8087BF91C`): он пишет `CreateLocalPlayer` после snapshot login и `forcePlaySnapshot=true`. Старые ZIP могут не содержать эти данные, и client JAR не восстанавливает их задним числом.

Ограничение: конкретный `VehicleFireSound` fire-loop не воспроизведён — в проверенном replay `getShootSoundInstance()` возвращает `minecraft:intentionally_empty`, а принудительный `shootTimer=100` не создаёт реальный channel. Engine-loop и одиночные `sound_client` это ограничение не отменяют. Подробные доказательства — в `F:\projects\svocraft\clients\neoplay-test\TEST-REPORT.md`.
