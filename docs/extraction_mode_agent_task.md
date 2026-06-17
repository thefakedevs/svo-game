# ТЗ для агента-разработчика: режим `extraction`, gameplay presentation и authoring/edit mode

Дата: 2026-06-10
Mode ID: `extraction`
Proxy commands: `/svo ...`
Event-server/game-mode commands: `/svoex ...`
Целевой стек: Minecraft Forge 1.20.1, Kotlin/KotlinForForge, существующая proxy/event-server архитектура проекта.

Ключевое ограничение: **в проекте существует один event server**. Он уже связан с proxy через Redis/message channel. Не проектировать пул event-серверов, новый control-plane или альтернативный transport. Новый режим и edit mode должны встроиться в существующий pipeline запуска, wipe/restart/startup и возврата игроков в Lobby.

---

## 0. Главная цель режима

Режим `extraction` — squad-based Confirmed Extraction с военным raid-вйбом: смесь Tarkov/ArmA по ощущению, с отдельными более читаемыми элементами из ARK/Fortnite, но **не спортивная аркада** и не The Finals-like шоу.

Игроки играют сквадами. После смерти игрока остаётся жетон. Союзники могут вернуть игрока через `Revive Beacon`, враги могут подтвердить убийство через `Bounty Terminal` и получить очки. В конце матча открываются несколько укреплённых точек эвакуации, которые надо удержать до конца операции ради выживания и финального множителя очков.

Основная дизайнерская философия:

1. Смерть должна ощущаться серьёзно: игрок временно выбывает, жетон становится ценным физическим объектом, за который команда принимает рискованные решения.
2. Информации у игроков мало: GPS нет, позиция игрока на карте не показывается, нужно ориентироваться по местности и procedural operation map.
3. Основной UI не должен превращать режим в аркадную таблицу: важная информация — в `tab`, локальные подсказки — в `actionbar`, длительные действия — в `bossbar`, крупные события — в `title`.
4. Лучше показать игроку или админу понятную ошибку и залогировать проблему, чем выбросить exception наверх и дропнуть сервер.
5. Тяжёлые операции нельзя выполнять в Minecraft server thread. Всё тяжёлое выносить в Kotlin coroutines/отдельные executors, возвращаясь на server thread только для работы с world/entity/block/player API.

---

## 1. Обязательный контекст текущей архитектуры

Агент обязан сначала прочитать текущий код и `event-architecture.md`.

Минимальные файлы/директории для чтения:

- `event-architecture.md`
- `shared/src/main/kotlin/**/models/match/*`
- `shared/src/main/kotlin/**/models/requests/*`
- `shared/src/main/kotlin/**/redis/RedisPaths.kt`
- `velocityPlugin/src/main/kotlin/**/SvoVelocityPlugin.kt`
- `velocityPlugin/src/main/kotlin/**/connector/*`
- `velocityPlugin/src/main/kotlin/**/catalog/EventServerCatalog.kt`
- `gameMod/src/main/kotlin/**/server/GameController.kt`
- `gameMod/src/main/kotlin/**/mode/*`
- `gameMod/src/main/kotlin/**/listeners/*`
- `startup/src/main/kotlin/Main.kt`
- существующий `ctfgamemode`/CTF-код, особенно debug/test/dev-подходы
- `svoshop` — для формата S3 kits, S3 adapter и опыта работы с kit export

Текущий event pipeline нельзя обходить:

```text
/svo start <mode> <map>
  -> proxy publishes PregameWipeRequest(modeId, map) через Redis
  -> event server получает request, пишет svo.json.lock, state=AwaitingWipe, запрашивает restart
  -> startup читает lock, распаковывает карту, пишет mapinfo.json, удаляет lock
  -> Minecraft event server стартует
  -> GameController видит AwaitingWipe, отвечает PregameWipeResponse(success=true), переходит в Idle
  -> proxy publishes PrepareGameRequest / generic PrepareMatchRequest
  -> event server создает OngoingGame
  -> proxy переводит игроков с Lobby на event
```

Новый режим должен использовать этот механизм. Режим редактирования карты тоже должен использовать штатный restart/startup path, а не горячую замену мира.

---

## 2. Общие технические принципы реализации

### 2.1. Fail-safe gameplay

Gameplay edge cases не должны приводить к крашу сервера. Любая ошибка игрока, битый NBT, неизвестный POI, logout во время channel, restart во время channel, stale item, duplicate POI или невалидный конфиг должны обрабатываться как controlled failure:

- понятное сообщение игроку/админу через locale;
- `WARN`/`ERROR` log с контекстом;
- безопасный cancel/reject;
- восстановление состояния или выброс предмета, если предмет был временно забран устройством;
- без unchecked exception на верхний уровень tick/listener/command handler.

### 2.2. Server thread policy

Нельзя делать тяжёлые операции в Minecraft server thread:

- export/validate с большим сканированием мира;
- S3 publish/package/upload;
- генерация/перегенерация operation map render data;
- симуляции loot tables;
- сериализация больших runtime dumps;
- долгие channel/animation loops;
- статистические отчёты.

Использовать Kotlin coroutines/отдельные dispatchers/executors. Любую работу с Minecraft world/entity/block/player API выполнять на server thread через безопасный scheduler/bridge.

### 2.3. Config-first

Все балансные значения вынести в config:

- score values;
- phase timings;
- revive/bounty channel time;
- activation radius;
- sound/particle radius;
- cooldowns;
- evacuation multiplier formula values;
- map rendering settings;
- loot presets/tables;
- kit IDs;
- protected block behavior;
- dev/test toggles.

### 2.4. Locale-first

Все player-facing/admin-facing строки вынести в locale files:

```text
assets/svoex/lang/ru_ru.json
assets/svoex/lang/en_us.json
```

Черновой стиль — утилитарно-атмосферный. Примеры ключей:

```json
{
  "svoex.error.card.invalid": "Жетон повреждён или относится к другой операции.",
  "svoex.error.revive.offline": "Боец не в сети. Возрождение будет доступно после возвращения.",
  "svoex.error.bounty.ally_card": "Нельзя подтвердить жетон союзника.",
  "svoex.action.intel.used": "Разведданные получены. Проверьте карту операции.",
  "svoex.title.evacuation.started": "Эвакуация открыта"
}
```

Тексты потом будут вычитаны отдельно, но ключи и архитектуру локализации заложить сразу.

---

## 3. Gameplay scope режима

Правила MVP:

1. Игроки играют сквадами от 1 до 4 человек. Размер и состав сквадов задаётся backend/proxy-логикой.
2. Сквады появляются на расставленных админами spawn markers.
3. Игроки получают start kit только при первом входе в матч.
4. Если игрок подключился с опозданием и его squad уже существует, он появляется рядом со своим squad.
5. Если подключается новый squad, сервер выбирает spawn marker, наиболее удалённый от живых игроков.
6. Неуязвимости на spawn нет.
7. После смерти игрок оставляет один персональный жетон.
8. Союзник может принести жетон на `Revive Beacon` и вернуть игрока.
9. Враг может принести жетон на `Bounty Terminal` и получить очки.
10. Союзник не может продать жетон союзника.
11. Враг не может revive-ить врага.
12. После сдачи жетона revive этой смерти невозможен.
13. После revive сдача этого жетона невозможна.
14. Жетон последнего живого игрока сквада получает golden/squad-wipe статус и даёт бонус при сдаче.
15. В loot containers могут выпадать редкие `unknown soldier dog tags`: их можно сдать как обычный жетон, но нельзя использовать для revive.
16. Основной лут добывается через одноразово генерируемые loot-контейнеры.
17. Контейнер после генерации работает как обычный persistent inventory: туда можно положить предметы, и следующий игрок их увидит.
18. При смерти выпадает всё содержимое инвентаря как в обычном Minecraft.
19. При revive игрок получает revive kit, слабее start kit.
20. В режиме нет GPS. Есть operation map item, intel items и known POI для squad.
21. В конце матча есть evacuation-фаза с удержанием укреплённых точек до конца операции.
22. Техника редкая, optional, не является центром режима.
23. Friendly fire полный. Потеря бойца — проблема сквада. Штрафы не делать в MVP, но оставить задел на статистику/штрафы.

Карта: постсоветский промышленный город, гражданский ракетостроительный завод, панельки, бомбоубежища, тоннели, ЖД пополам, сельская половина с частными домами, размер около 1×1 км.

Баланс лута в MVP: **без обязательных географических зон**. Админы расставляют `military`, `medical`, `technical`, `common`, `intel`, `rare` контейнеры руками в мире. Tags допускаются для preview/statistics/intel selection, но не как обязательная географическая логика.

---

## 4. Player-facing UX и userflows

### 4.1. UI hierarchy

Scoreboard справа не использовать.

Основные каналы UI:

1. `Tab` — главный статус матча:
   - squads;
   - цвета squads;
   - игроки;
   - статусы игроков;
   - очки squads.
2. `Actionbar` — локальные краткие подсказки:
   - поднял жетон;
   - использовал intel;
   - нельзя сдать союзника;
   - проверь карту;
   - invalid item.
3. `Bossbar` — длительные действия:
   - revive channel;
   - bounty channel;
   - evacuation timer.
4. `Title/subtitle` — крупные события:
   - evacuation started;
   - operation finished;
   - личный итог: выжил/не выжил, место squad.

Статусы игроков в `tab`:

```text
alive      жив, отображается нормально
down       умер, но еще не confirmed; revive может быть возможен
offline    игрок вышел, выпал offline-жетон
confirmed  жетон сдан, игрок eliminated
```

Не показывать в tab детальные состояния вида `carried_by_enemy`, `carried_by_ally`, `reviving`. Союзники и так видят цвет/тип жетона в инвентаре и получают actionbar/bossbar.

### 4.2. Start / late join flow

1. Матч запускается через `/svo start extraction <map>`.
2. Event server проходит штатный wipe/restart/startup.
3. Proxy переводит игроков на event server.
4. `WARMUP` используется как короткий internal/init state, а не полноценная отдельная фаза ожидания.
5. Игрок появляется сразу на карте рядом со своим squad.
6. Игрок получает start kit и `svoex:operation_map`.
7. Spawn point не отмечается на карте.
8. Игрок осматривается, сверяется с картой и начинает рейд.
9. Late join существующего squad — spawn рядом со своим squad.
10. Late join нового squad — выбор spawn marker, максимально удалённого от живых игроков.
11. Новые squads могут подключаться до конца матча вручную через существующую proxy/admin-модерацию, аналогично CTF. Дополнительный лимит по времени не вводить.
12. Start kit выдаётся только при первом заходе игрока в матч; повторные reconnect не должны дублировать kit.

### 4.3. Operation map flow

Игрок получает custom item `svoex:operation_map`, который должен ощущаться как vanilla map item в руке.

Требования:

1. Использовать vanilla map rendering path настолько, насколько возможно.
2. Карта должна рендерить весь bounding из `mapinfo`.
3. Если bounding не квадратный, вписать его в карту с пустыми областями по краям.
4. На подложке — стандартно/ванильно срендеренная карта местности или заранее подготовленная readable map-подложка.
5. Поверх подложки сервер рисует overlay markers.
6. Карта не показывает позицию игрока.
7. Карта не показывает teammates/enemies.
8. Spawn point не отмечается.
9. Бомбоубежища не отображаются глобально; в них самих можно разложить отдельные карты/разведданные бомбоубежища.
10. Lore карты содержит легенду: что означают цвета/иконки/крестики/кружочки.
11. Карта всегда отображает knowledge текущего squad игрока, а не данные конкретного предмета.
12. Если игрок подобрал карту чужого squad, он всё равно видит карту и knowledge своего squad.
13. Если игрок не в матче, карта показывает дефолтную/пустую схему или понятный fallback.
14. Если игрок spectator/down/confirmed, он может смотреть карту своего squad, но не должен получать gameplay-действия вроде новых меток.
15. Данные карты обновляются при открытии карты.
16. Пока карта открыта, сервер может пушнуть обновление, если сменилась фаза или появились новые squad knowledge.

На старте можно случайно открывать часть ближайших/случайных `revive`/`bounty` points. Основной объём POI открывается через intel.

В `ESCALATION` всем показываются ожидаемые 5 точек эвакуации.

В `EVACUATION` из них выбираются 3 реальные активные точки, и они отображаются всем.

Неблокирующая цель: исследовать возможность 512×512 или более readable map item renderer. Это не должно блокировать core gameplay.

### 4.4. Intel flow

Intel — consumable item. Игрок “съедает”/использует его как предмет:

1. Игрок зажимает ПКМ.
2. Идёт стандартная анимация использования/потребления item.
3. Item исчезает.
4. В actionbar показывается сообщение вроде: `Разведданные получены. Проверьте карту операции.`
5. Knowledge добавляется всему squad до конца матча.
6. На operation map появляются новые markers.

Knowledge принадлежит `squadId`, а не игроку и не item-карте. Если игрок умер или reconnect’нулся, знания squad сохраняются. Если игрок технически оказался в другом squad, ему показываются знания текущего squad.

Формат NBT/config для intel item должен поддерживать несколько reveal rules:

```json
{
  "reveals": [
    {"type": "revive", "count": 1, "selection": "nearest_to_player"},
    {"type": "bounty", "count": 1, "selection": "random"},
    {"type": "extraction_candidate", "count": 2, "selection": "random"}
  ]
}
```

Для MVP поддержать только:

- `random`;
- `nearest_to_player`.

Контейнеры с лутом по умолчанию не открываются на карте через intel, если отдельно не добавлен специальный тип reveal в будущем.

### 4.5. Death / dog tag flow

После смерти игрока:

1. Игрок переходит в `down`.
2. Весь инвентарь выпадает как в обычном Minecraft.
3. Дополнительно выпадает non-stackable item жетона.
4. Жетон лежит физическим item entity на земле.
5. От жетона идут белые частицы вверх, чтобы он не терялся.
6. Glow допустим только если он не виден сквозь стены. Если Minecraft glow подсвечивает сквозь стены — не использовать его для MVP.
7. Жетон живёт до revive/confirm/конца матча.
8. Жетон нельзя подделать: runtime state является source of truth, NBT только ссылка/описание.

Типы жетонов различаются поведением и рендером по NBT одного item:

```text
player       обычный жетон игрока
offline      голубой жетон игрока, вышедшего из игры
squad_wipe   золотой жетон последнего живого игрока squad
unknown      жетон неизвестного бойца из лута
```

Цвет/визуал в инвентаре:

- enemy/player tag — серый армейский;
- ally tag — зелёный;
- squad-wipe tag — золотой;
- offline tag — голубой;
- unknown soldier tag — серый/потёртый/безымянный.

Lore обычного жетона:

```text
Жетон бойца
Игрок: PlayerName
Сквад: Alpha
Статус: Можно воскресить / Можно подтвердить / Offline / Уничтожение сквада
Операция: rocket_factory
```

Lore unknown жетона:

```text
Жетон неизвестного бойца
Владелец: неизвестен
Можно сдать за очки
Нельзя использовать для возрождения
```

Squad игрока в lore не скрывать.

Unknown soldier dog tag:

- редкий лут в контейнерах;
- `ownerPlayerUuid = null`;
- `ownerSquadId = null`;
- можно сдать в bounty terminal;
- нельзя использовать для revive;
- даёт очки как обычный жетон игрока;
- при смерти/выходе выпадает как обычный item.

### 4.6. Offline flow

Если игрок выходит из матча живым:

1. На месте выхода выпадает голубой offline-жетон.
2. Игрок получает статус `offline`.
3. Если жетон никто не трогал, при reconnect игрок появляется на месте выхода, offline-жетон удаляется.
4. Если жетон кто-либо поднял, это теперь обычный жетон по flow: его надо или сдать, или использовать для revive.
5. Если жетон у союзника, revive возможен только когда игрок вернулся online.
6. Если игрок offline и союзник пытается revive, beacon показывает читаемую ошибку, жетон остаётся/выбрасывается по правилам cancel.
7. Если offline-жетон сдан врагом, игрок становится `confirmed`/eliminated.
8. Если игрок вышел во время revive/bounty channel, channel сбрасывается, жетон выбрасывается у устройства.

### 4.7. Revive flow

Условия revive:

- игрок держит/использует жетон союзника;
- owner мёртв/down/offline-state, но не `confirmed` и не `revived`;
- owner не offline в момент завершения revive;
- beacon не на cooldown;
- active mode = extraction;
- phase позволяет revive;
- в `EVACUATION` revive отключён;
- игрок или кто-то из его squad должен находиться в activation radius у beacon.

Player flow:

1. Игрок подходит к `Revive Beacon`.
2. Нажимает жетоном по beacon.
3. Жетон забирается из инвентаря и считается вставленным в устройство.
4. Начинается channel.
5. Слышен звук на 20–30 блоков.
6. Видны частицы вокруг beacon.
7. Команда видит bossbar с таймером revive.
8. Если все члены squad отошли дальше радиуса, умерли или вышли — channel сразу сбрасывается.
9. Cancel вручную: `Shift + RMB` по beacon.
10. При cancel/fail жетон выбрасывается у beacon.
11. При success owner respawn’ится у beacon spawn point/fallback и получает revive kit.
12. Death state становится `REVIVED`, жетон удаляется.
13. Beacon уходит на cooldown.

MVP timing defaults:

- channel time: примерно 20–30 секунд;
- activation radius: 7 блоков;
- all timings/radius/cooldowns в config.

Визуально вставленный жетон на модели показывать не обязательно. Достаточно particles/bossbar. Оставить задел под отдельную occupied texture/model позже.

При server restart во время channel жетон обязательно должен быть восстановлен и выброшен у beacon после загрузки. Для этого временное состояние channel/inserted tag хранить в persistent state/NBT достаточно надёжно.

### 4.8. Bounty flow

Условия bounty:

- игрок использует жетон врага или unknown soldier tag;
- death state не `confirmed` и не `revived`;
- terminal active;
- active mode = extraction;
- союзный жетон сдать нельзя;
- все terminals одинаковые и принимают все допустимые bounty tag types.

Player flow:

1. Игрок подходит к `Bounty Terminal`.
2. Нажимает жетоном по terminal.
3. Жетон забирается из инвентаря и считается вставленным в устройство.
4. Начинается channel.
5. Слышен звук на 20–30 блоков.
6. Видны частицы вокруг terminal.
7. Команда сдающего видит bossbar.
8. Cancel вручную: `Shift + RMB` по terminal.
9. Если игрок отошёл дальше радиуса, умер или вышел — channel сразу сбрасывается.
10. При cancel/fail жетон выбрасывается у terminal.
11. При success жетон удаляется, death state становится `CONFIRMED`, squad получает score.
12. Команда игрока, чей жетон сдали, получает сообщение/title, что revive невозможен.

MVP timing defaults:

- channel time: около 20 секунд;
- activation radius: 7 блоков;
- all timings/radius в config.

### 4.9. Loot container flow

Контейнеры должны работать как сундуки:

1. В edit mode админ ставит `svoex:loot_container` и назначает preset.
2. В match при первом открытии, если `generated=false`, сервер генерирует loot и кладёт его в block inventory.
3. После генерации `generated=true` сохраняется в block entity NBT/world data.
4. Следующие открывшие видят текущее содержимое inventory.
5. Игроки могут докладывать туда свои предметы.
6. Контейнер должен переживать restart event server во время матча, потому что inventory и `generated` лежат в world/block entity data.
7. Новый матч начинается после wipe world template, значит контейнеры снова пустые/generated=false.
8. Контейнер можно ломать в match как обычный сундук.
9. Если контейнер ломают до генерации, сначала сгенерировать loot, потом дропнуть содержимое.
10. Сам block item контейнера не выпадает.
11. После разрушения контейнер считается destroyed/opened и не восстанавливается до следующего матча.

### 4.10. Phases

Фазы runtime:

```kotlin
enum class ExtractionPhase { WARMUP, ACTIVE, ESCALATION, EVACUATION, FINISHED }
```

`WARMUP`:

- короткое internal/init состояние;
- не полноценная фаза ожидания;
- игроки сразу появляются на карте;
- можно почти сразу переходить в `ACTIVE`.

`ACTIVE`:

- основная часть матча;
- loot, revive, bounty, intel, combat активны;
- operation map обновляется при получении разведданных;
- рекомендованная длительность при 1 часе матча: 40–45 минут, но всё в config.

`ESCALATION`:

- последние 10–15 минут перед эвакуацией;
- создаёт давление и движение без battle-royale зоны;
- revive/bounty ещё работают;
- всем игрокам на карте показываются 5 ожидаемых/candidate evacuation zones;
- можно дать title/radio-style сообщение;
- можно кратко включить siren/radio sound;
- длительность в config.

`EVACUATION`:

- из 5 expected zones выбираются 3 реальные active zones;
- они отображаются всем на operation map;
- рядом с active zones появляется дым/частицы/визуальный маркер;
- ненадолго играет сирена;
- показывается title `Эвакуация открыта`;
- revive отключается;
- у игроков отображается общий красный bossbar timer до конца операции;
- если игрок находится в зоне эвакуации, timer становится зелёным и пишет, что игрок будет эвакуирован, если удержится;
- игрок эвакуируется только если находится рядом с extraction zone в момент конца игры;
- зона contestable до последней секунды;
- длительность в config, MVP default около 5 минут.

`FINISHED`:

- матч завершён;
- показывается title;
- игрок видит, выжил/эвакуировался ли он;
- видит место squad по очкам;
- видит финальные очки с множителем;
- показывается статистика;
- existing proxy return pipeline возвращает игроков в Lobby.

### 4.11. Evacuation scoring

Формула финального множителя:

```text
finalScore = baseScore * (1 + 0.5 * evacuatedCount)
```

Пример:

- 0 эвакуированных: `x1.0`;
- 1 эвакуированный: `x1.5`;
- 2 эвакуированных: `x2.0`;
- 3 эвакуированных: `x2.5`;
- 4 эвакуированных: `x3.0`.

Всё вынести в config:

- base multiplier;
- per evacuated player addend;
- округление;
- что считается evacuated.

### 4.12. Finish report

Личный отчёт игрока:

```text
Операция завершена
Вы: эвакуировался / не эвакуировался / eliminated
Место сквада: #2
Очки сквада: 18 × 1.5 = 27
Ваш вклад:
- жетонов сдано: 2
- revive начато/завершено: 1
- контейнеров открыто: 4
- найдено intel: 1
```

Дополнительно squad summary:

- место squad;
- base score;
- evacuation multiplier;
- final score;
- confirmed tags;
- squad-wipe bonuses;
- unknown tags;
- evacuated players;
- confirmed/eliminated players.

### 4.13. Spectator flow

После смерти игрок spectate’ит по правилам режима:

1. Пока squad жив — spectator ограничен своим squad.
2. После смерти/выбывания всего squad игроки становятся наблюдателями.
3. Голосом не заниматься: voice/radio уже делает другой мод.
4. Spectator не может подбирать предметы, открывать контейнеры, активировать POI или влиять на match state.

---

## 5. Authoring/edit mode

### 5.1. Edit mode entry

Команда proxy:

```text
/svo edit extraction <map>
/svo edit-stop
```

Edit mode должен использовать тот же wipe/restart/startup pipeline, что и match start.

Добавить purpose:

```kotlin
enum class EventServerPurpose { MATCH, MAP_EDIT }
```

Добавить state:

```kotlin
GameServerState.EditingMap(
    modeId: GameModeId,
    mapId: MapId,
    editSessionId: UUID,
)
```

В `EditingMap`:

- `ActiveModeGuard` не считает матч активным;
- CTF listeners не работают;
- extraction gameplay listeners не работают;
- extraction editor commands работают;
- обычные игроки не должны автоматически попадать на event server;
- админы могут подключаться и расставлять POI.

### 5.2. Authoring blocks

Добавить blocks:

```text
svoex:loot_container
svoex:revive_beacon
svoex:bounty_terminal
svoex:squad_spawn_marker
svoex:extraction_zone_marker
svoex:reinforced_concrete
svoex:reinforced_metal
svoex:reinforced_glass
```

Опционально добавить:

```text
svoex:extraction_device
```

`extraction_device` не обязателен для логики. Карта будет оформляться руками, но block можно использовать как ориентир. Он появляется только при начале `EVACUATION` рядом/на месте active extraction zone.

### 5.3. POI authoring data

Базовая модель:

```kotlin
data class ExtractionPoiAuthoringData(
    val poiId: String,
    val internalUuid: UUID,
    val type: ExtractionPoiType,
    val preset: String? = null,
    val facing: Direction,
    val tags: Set<String> = emptySet(),
)
```

Auto-id при placement:

```text
container_0001
revive_0001
bounty_0001
spawn_0001
extraction_0001
```

### 5.4. Spawn marker settings

`spawn marker` хранит:

- `spawnId`;
- `facing`;
- `tags`;
- `enabled`;
- optional `spawnGroup`.

`weight` можно заложить в data model, но не выводить в admin interface MVP.

`minDistanceFromPlayers` не добавлять в authoring interface. Выбор удалённой точки делать логикой spawn selection.

Запрещённые/парные спавны не реализовывать в MVP. Только правило максимального удаления от живых игроков.

### 5.5. Revive beacon settings

У beacon:

- `poiId`;
- `facing`;
- `channelTimeTicks`;
- `activationRadius`;
- `cooldownTicks`;
- `soundRadius`;
- `particleRadius`;
- optional `spawnPoints`.

`spawnPoints` optional. Если не заданы, fallback — рядом с beacon. Validate должен давать warning, но не block export.

### 5.6. Bounty terminal settings

Все bounty terminals одинаковые и принимают все допустимые bounty card types.

У terminal:

- `poiId`;
- `facing`;
- `channelTimeTicks`;
- `activationRadius`;
- `soundRadius`;
- `particleRadius`;
- `enabled`.

Не делать разные black market/обычные terminals в MVP.

### 5.7. Loot container settings

Для MVP только:

- `poiId`;
- `preset`;
- `facing`;
- `tags`.

Не делать per-container overrides в MVP:

- no custom channel time;
- no lock settings;
- no custom name overrides;
- no score overrides.

### 5.8. Reinforced blocks

Protected blocks:

```text
svoex:reinforced_concrete
svoex:reinforced_metal
svoex:reinforced_glass
```

Свойства:

- как bedrock по разрушаемости;
- нельзя сломать в match;
- можно ставить/удалять в edit mode;
- должны быть устойчивы к TNT/взрывам/оружию SuperbWarfare, насколько это можно перехватить;
- используются картоделами для укрепления центральных POI и evacuation zones.

### 5.9. POI destruction rules

В match:

- `revive_beacon` нельзя сломать;
- `bounty_terminal` нельзя сломать;
- `squad_spawn_marker` нельзя сломать;
- `extraction_zone_marker` нельзя сломать;
- `extraction_device` нельзя сломать, если добавлен;
- reinforced blocks нельзя сломать;
- `loot_container` можно сломать как обычный сундук.

Если POI всё же пропал из-за edge case:

- не крашить сервер;
- пометить POI disabled/missing;
- написать WARN;
- показать админу debug info.

### 5.10. Wand/preview commands

Команды MVP:

```text
/svoex wand
/svoex wand preset container common_t1
/svoex wand preset container military_t2
/svoex wand preset revive
/svoex wand preset bounty
/svoex wand preset spawn
/svoex wand preset extraction
/svoex preview on|off
/svoex validate
/svoex fix-ids
/svoex export
```

Preview admin-only:

- подписи `poiId`, type, preset;
- particles;
- actionbar warnings;
- duplicate ID/missing preset indicators.

---

## 6. Generated map definition

Команда:

```text
/svoex export
```

Генерирует:

```text
config/svoex/extraction/maps/<mapId>/map_definition.generated.json
```

Пример структуры:

```json
{
  "schemaVersion": 1,
  "modeId": "extraction",
  "mapId": "rocket_factory",
  "bounds": {
    "minX": -512,
    "minZ": -512,
    "maxX": 512,
    "maxZ": 512
  },
  "pois": [
    {
      "id": "container_0001",
      "type": "loot_container",
      "pos": {"x": 120, "y": 68, "z": -44},
      "facing": "north",
      "preset": "military_t2",
      "tags": ["factory"]
    },
    {
      "id": "revive_0001",
      "type": "revive_beacon",
      "pos": {"x": 84, "y": 42, "z": -132},
      "facing": "east",
      "channelTimeTicks": 500,
      "activationRadius": 7,
      "cooldownTicks": 2400,
      "spawnPoints": [{"x": 86, "y": 42, "z": -132}]
    },
    {
      "id": "spawn_0001",
      "type": "squad_spawn",
      "pos": {"x": -430, "y": 70, "z": 120},
      "facing": "south",
      "tags": ["north"]
    },
    {
      "id": "extraction_0001",
      "type": "extraction_zone",
      "pos": {"x": 0, "y": 65, "z": 0},
      "radius": 12,
      "activationPhase": "EVACUATION"
    }
  ]
}
```

Validate checks:

- duplicate ids;
- unknown container preset;
- unknown loot table;
- revive без spawn points — warning;
- no revive points — error;
- no bounty terminals — error;
- no spawn markers — error;
- too few extraction zones — warning/error depending config;
- bounty/revive too close — warning;
- floating container — warning;
- invalid BlockEntity data;
- missing required authoring data;
- map bounds missing/invalid;
- POI outside map bounds.

---

## 7. Runtime state models

Базовое состояние:

```kotlin
data class ExtractionMatchState(
    val matchId: UUID,
    val mapId: MapId,
    val seed: Long,
    val phase: ExtractionPhase,
    val squads: Map<SquadId, ExtractionSquadState>,
    val score: Map<SquadId, Int>,
    val containers: Map<PoiId, ContainerRuntimeState>,
    val deaths: Map<DeathId, DeathCardState>,
    val poiState: Map<PoiId, PoiRuntimeState>,
    val knowledge: Map<SquadId, SquadKnowledgeState>,
    val evacuation: EvacuationRuntimeState,
)
```

Player status for tab:

```kotlin
enum class ExtractionPlayerStatus {
    ALIVE,
    DOWN,
    OFFLINE,
    CONFIRMED,
}
```

Death card status:

```kotlin
data class DeathCardState(
    val deathId: UUID,
    val owner: PlayerId?,
    val ownerSquad: SquadId?,
    val killer: PlayerId?,
    val killerSquad: SquadId?,
    val status: DeathCardStatus,
    val cardEntityUuid: UUID?,
    val carriedBy: PlayerId?,
    val droppedAtTick: Long,
    val kind: DogTagKind,
    val isSquadWipeCard: Boolean,
)

enum class DogTagKind {
    PLAYER,
    OFFLINE,
    SQUAD_WIPE,
    UNKNOWN,
}

enum class DeathCardStatus {
    DROPPED,
    CARRIED,
    INSERTED_IN_DEVICE,
    CONFIRMED,
    REVIVED,
    EXPIRED,
}
```

Container state:

```kotlin
data class ContainerRuntimeState(
    val poiId: PoiId,
    val generated: Boolean,
    val destroyed: Boolean,
    val openedBy: PlayerId?,
    val openedAtTick: Long?,
    val lootTableId: String?,
)
```

Содержимое контейнера хранить в BlockEntity inventory/world data, а runtime state — для debug/statistics.

Squad knowledge:

```kotlin
data class SquadKnowledgeState(
    val knownPois: Set<PoiId>,
    val knownRevealGroups: Set<String>,
    val knownExtractionCandidates: Set<PoiId>,
)
```

---

## 8. Config structure

Предпочтительная структура:

```text
config/svoex/extraction/
  gameplay.json
  scoring.json
  phases.json
  revive.json
  bounty.json
  evacuation.json
  map_rendering.json
  container_presets.json
  loot_tables/
  kits/
  intel_tables.json
  protected_blocks.json
  maps/<mapId>/map_definition.generated.json
```

Kits:

- start kit и revive kit не хардкодить;
- в config хранить kit IDs;
- изучить `svoshop`;
- переиспользовать формат S3 kit;
- переиспользовать S3 adapter из `svoshop`, если есть;
- если adapter отсутствует, реализовать по аналогии с `svoshop`;
- в MVP разрешён local config fallback;
- админы сами смогут создавать и менять S3 kits.

Revive kit слабее start kit, но карта и рация должны оставаться, чтобы revive не ломал командную игру.

Scoring defaults:

```json
{
  "normalCardScore": 1,
  "unknownDogTagScore": 1,
  "squadWipeBonus": 5,
  "reviveScore": 0,
  "evacuationBaseMultiplier": 1.0,
  "evacuationPerPlayerMultiplierAdd": 0.5
}
```

---

## 9. Logging requirements

Все логи режима маркировать `[SVOEX]`.

Proxy-интеграцию маркировать `[SVO][extraction]` или существующим project prefix + `mode=extraction`.

Важные logs должны содержать, если применимо:

- `requestId`;
- `matchId`;
- `editSessionId`;
- `modeId`;
- `mapId`;
- `phase`;
- `playerUuid`;
- `squadId`;
- `poiId`;
- `deathId`;
- `channelId`.

На `INFO`:

- state transitions;
- admin commands;
- Redis request/response;
- start/end фаз;
- export/publish summary;
- match start/finish;
- important gameplay events.

На `WARN`:

- unknown preset;
- invalid POI;
- duplicate id;
- action outside active mode;
- missing block;
- invalid/stale card;
- rejected gameplay action;
- channel restored/cancelled after restart.

На `ERROR`:

- exception + контекст;
- failed export/publish/package;
- unrecoverable state inconsistency.

Не логировать каждый tick. Для channel/progress писать только start/cancel/complete, плюс редкие debug messages только под dev/debug flag.

Обязательные log events:

```text
[SVOEX] Registering extraction mode
[SVOEX] Extraction mode descriptor published
[SVOEX] Extraction controller loaded
[SVOEX] Entering extraction map edit mode
[SVOEX] Leaving extraction map edit mode
[SVOEX] Export started
[SVOEX] Export scanned blockEntities=...
[SVOEX] Validation finished errors=X warnings=Y
[SVOEX] Export finished containers=X revive=Y bounty=Z spawn=S intel=A vehicles=B extractionZones=C
[SVOEX] Match prepare started
[SVOEX] Match started
[SVOEX] Squad roster built squadCount=... players=...
[SVOEX] Phase changed old=... new=...
[SVOEX] Operation map generated mapId=... bounds=...
[SVOEX] Intel used player=... squad=... reveals=...
[SVOEX] Squad knowledge updated squad=... knownPois=...
[SVOEX] Container opened poiId=...
[SVOEX] Container destroyed poiId=... generatedBeforeDrop=...
[SVOEX] Death card dropped deathId=...
[SVOEX] Death card picked up deathId=...
[SVOEX] Offline card dropped player=...
[SVOEX] Revive started/cancelled/completed deathId=...
[SVOEX] Bounty started/cancelled/completed deathId=...
[SVOEX] Channel restored after restart action=drop_tag poiId=... deathId=...
[SVOEX] Squad wipe card marked deathId=...
[SVOEX] Evacuation candidates revealed count=...
[SVOEX] Evacuation phase started selectedZones=...
[SVOEX] Player evacuation status changed player=... inZone=...
[SVOEX] Match finished winner=... scores=...
```

---

## 10. Этапы разработки

Каждый этап должен быть достаточно крупным, потому что пользователь разворачивает моды на реальный сервер и это долго. Не дробить задачу на микрошаги.

После каждого этапа агент обязан вернуть:

```markdown
## Что сделано
- ...

## Какие файлы изменены
- ...

## Как собрать
- ...

## Что искать в latest.log
- `[SVOEX] ...`
- `[SVO][extraction] ...`

## Что протестировать на сервере
1. ...

## Условия принятия
- ...

## Если что-то пошло не так
- какие команды выполнить;
- какие файлы прислать;
- какие строки latest.log важны.
```

Перед следующим этапом агент обязан учитывать отзыв пользователя и `latest.log`, если пользователь их прислал.

---

# Этап 1. Мультирежимный фундамент без поломки CTF

## Видимая цель

CTF работает как раньше через:

```text
/svo start ctf <map>
```

В event server catalog появляется новый descriptor `extraction`. Сам режим пока может быть stub/empty.

## Реализация

1. Добавить `ExtractionMode` с `GameModeId("extraction")` и display name `Extraction`.
2. Зарегистрировать его рядом с `CtfMode`.
3. В `ActiveModeGuard` добавить generic method:

```kotlin
fun isActive(modeId: GameModeId): Boolean
fun isExtractionActive(): Boolean = isActive(GameModeId("extraction"))
```

4. Не ломать `isCtfActive()`.
5. Начать отделять mode lifecycle от CTF-specific логики. Минимально добавить интерфейс/слой mode controller, но не переписывать весь CTF за раз.
6. Все новые extraction listeners/commands должны быть gated active mode/edit state checks.
7. Добавить базовый prefix/logging `[SVOEX]`.

## Logging

```text
[SVOEX] Registering extraction mode
[SVOEX] Extraction mode descriptor published
[SVOEX] Extraction controller loaded
```

## Условия принятия

- Проект собирается.
- `/svo start ctf <map>` работает как до изменений.
- Catalog/autocomplete видит `ctf` и `extraction`.
- `/svo start extraction <map>` не крашит сервер. Допустим понятный отказ `mode not implemented yet` или controlled stub.
- CTF listeners не срабатывают при `modeId=extraction`.

## Что тестировать

1. Запустить proxy и event server.
2. Проверить autocomplete `/svo start ...`.
3. Запустить CTF матч.
4. Завершить CTF матч.
5. Попробовать `/svo start extraction <map>`.
6. Прислать `latest.log`.

---

# Этап 2. Generic prepare для squad-based режима

## Видимая цель

`/svo start extraction <map>` проходит штатный wipe/restart/startup, event server получает roster, создает `OngoingGame(modeId=extraction)` и входит в extraction runtime с минимальным state.

## Реализация

1. Использовать существующие `MatchSide`, `MatchRoster`, `MatchBootSpec`.
2. Не встраивать extraction в `attackTeam`/`defenseTeam`.
3. Добавить generic prepare request или расширить текущий `PrepareGameRequest` optional-полем `matchBootSpec`.
4. На proxy добавить MVP squad builder:
   - players делятся на squads до 4 человек;
   - `side.id = squad_1`, `side.squadId = squad_1`;
   - spectators идут в `MatchRoster.spectators`.
5. Event server prepare для extraction читает `MatchBootSpec.roster`.
6. Создать `ExtractionMatchState` с phase `WARMUP`/init.
7. Назначить scoreboard teams для squads, но scoreboard/sidebar не выводить.
8. Подготовить tab UI model.
9. Телепортировать игроков на временные/существующие spawn points.
10. Выдать placeholder start kit.
11. Выдать placeholder operation map.
12. Добавить `/svoex state`, `/svoex match state`, `/svoex match force-finish`.

## Logging

```text
[SVOEX] Match prepare started matchId=... mapId=... squads=...
[SVOEX] Squad roster built squadCount=... players=...
[SVOEX] Match state created phase=...
[SVOEX] Player assigned to extraction squad playerUuid=... squadId=...
```

## Условия принятия

- `/svo start extraction <map>` проходит wipe/restart/startup.
- Proxy переводит участников на event server.
- `/svoex state` показывает `mode=extraction` и phase.
- `/svoex match state` показывает squads/players.
- `/svoex match force-finish` публикует finish event, proxy возвращает игроков в Lobby.
- CTF после этого работает.

## Что тестировать

1. Запустить `/svo start extraction <map>`.
2. Проверить restart и загрузку нужной карты.
3. Проверить `/svoex state`.
4. Проверить squads.
5. Выполнить `/svoex match force-finish`.
6. Проверить возврат в Lobby.
7. Прислать `latest.log`.

---

# Этап 3. Режим редактирования карты `/svo edit extraction <map>`

## Видимая цель

Админ может выполнить:

```text
/svo edit extraction <map>
```

Event server через штатный restart/startup загружает карту и входит в `EditingMap`, а не в матч. Команды `/svoex` доступны админам. Обычные игроки туда не попадают автоматически.

## Реализация

1. Добавить proxy command:

```text
/svo edit <mode> <map>
/svo edit-stop
```

MVP разрешает только `mode=extraction`.

2. Добавить purpose для wipe/startup path:

```kotlin
enum class EventServerPurpose { MATCH, MAP_EDIT }
```

3. Расширить `PregameWipeRequest`, `LockFile` и/или `GameServerState.AwaitingWipe` так, чтобы после restart event server понимал, что должен войти в edit mode.
4. Добавить `GameServerState.EditingMap`.
5. В `EditingMap`:
   - `ActiveModeGuard` не должен считать матч активным;
   - CTF listeners не работают;
   - extraction gameplay не работает;
   - extraction editor commands работают.
6. Proxy не должен направлять обычных игроков на event server в edit mode.
7. `/svoex state` показывает `EditingMap`, `modeId`, `mapId`, `editSessionId`.

## Logging

```text
[SVO][extraction] Edit command accepted modeId=extraction mapId=...
[SVO][extraction] Sending wipe request purpose=MAP_EDIT
[SVOEX] Received wipe request purpose=MAP_EDIT
[SVOEX] Entering extraction map edit mode editSessionId=...
[SVOEX] Leaving extraction map edit mode editSessionId=...
```

## Условия принятия

- `/svo edit extraction <map>` перезапускает event server и грузит карту.
- `/svoex state` показывает `EditingMap`.
- Обычный игрок не может попасть на event server в edit mode через штатный flow.
- `/svo edit-stop` или `/svo cancel` возвращает систему в Idle.
- После edit-stop можно стартовать CTF.

## Что тестировать

1. Выполнить `/svo edit extraction <map>`.
2. Дождаться restart/startup.
3. Зайти админом на event server.
4. Выполнить `/svoex state`.
5. Попробовать зайти обычным игроком.
6. Выполнить `/svo edit-stop` или `/svo cancel`.
7. Запустить CTF.
8. Прислать `latest.log`.

---

# Этап 4. Authoring-блоки, wand и preview

## Видимая цель

В edit mode админ расставляет в мире основные POI и spawn/extraction markers. JSON руками не пишется.

## Реализация

1. Добавить blocks:

```text
svoex:loot_container
svoex:revive_beacon
svoex:bounty_terminal
svoex:squad_spawn_marker
svoex:extraction_zone_marker
svoex:reinforced_concrete
svoex:reinforced_metal
svoex:reinforced_glass
```

2. Добавить BlockEntity authoring data.
3. Auto-id при placement.
4. `/svoex wand`:
   - выбрать тип POI;
   - выбрать container preset;
   - поставить POI;
   - открыть настройки;
   - удалить POI;
   - copy/paste settings.
5. `/svoex preview on|off` показывает admin-only подписи/particles/actionbar.
6. `/svoex validate` находит duplicate IDs и неизвестные presets.
7. `/svoex fix-ids` перегенерирует дубликаты.
8. Защитить POI от разрушения в match, кроме loot containers.

## Logging

```text
[SVOEX] POI placed type=loot_container poiId=... preset=... pos=...
[SVOEX] POI updated poiId=... changes=...
[SVOEX] POI removed poiId=...
[SVOEX] Duplicate POI id detected poiId=... count=...
```

## Условия принятия

- Админ может поставить все основные POI.
- BlockEntity data сохраняется после restart.
- Auto-id создается автоматически.
- Preview показывает точки.
- Validate находит duplicates/missing preset.
- Reinforced blocks не ломаются как обычные блоки.

## Что тестировать

1. Войти в edit mode.
2. Получить `/svoex wand`.
3. Поставить 3 контейнера разных presets.
4. Поставить revive beacon.
5. Поставить bounty terminal.
6. Поставить spawn marker.
7. Поставить extraction marker.
8. Поставить reinforced blocks.
9. Перезапустить event server в edit mode.
10. Проверить, что блоки сохранились.
11. Выполнить `/svoex validate`.
12. Прислать `latest.log`.

---

# Этап 5. Export/validate generated map definition

## Видимая цель

Админ выполняет:

```text
/svoex export
```

Мод сканирует authoring-блоки и генерирует runtime definition. `/svoex validate` дает понятный отчет.

## Реализация

1. Сканировать authoring BlockEntities в loaded world.
2. Использовать map bounds из `mapinfo`.
3. Создать `map_definition.generated.json`.
4. Validate checks из раздела 6.
5. Runtime extraction должен уметь загрузить generated definition.
6. Сканирование/экспорт не выполнять тяжело в server thread.

## Logging

```text
[SVOEX] Export started mapId=...
[SVOEX] Export scanned blockEntities=...
[SVOEX] Validation issue severity=WARN code=...
[SVOEX] Export finished containers=... revive=... bounty=... spawn=... extractionZones=...
```

## Условия принятия

- `/svoex export` создает readable JSON.
- JSON содержит все поставленные POI.
- `/svoex validate` выводит errors/warnings.
- Runtime может загрузить definition.
- Duplicate IDs не проходят silent.

## Что тестировать

1. Расставить 10–20 объектов.
2. Выполнить `/svoex validate`.
3. Выполнить `/svoex export`.
4. Проверить generated JSON на сервере.
5. Перезапустить event server.
6. Проверить `/svoex state`.
7. Прислать `latest.log` и generated JSON.

---

# Этап 6. Container presets и loot tables

## Видимая цель

Контейнеры в extraction match открываются как сундуки. При первом открытии генерируют лут по preset/loot table, сохраняют результат в block inventory и дальше ведут себя как persistent inventory.

## Реализация

1. `container_presets.json`:

```json
{
  "presets": [
    {"id": "common_t1", "displayName": "Common T1", "lootTable": "common_t1"},
    {"id": "medical_t1", "displayName": "Medical T1", "lootTable": "medical_t1"},
    {"id": "military_t1", "displayName": "Military T1", "lootTable": "military_t1"},
    {"id": "military_t2", "displayName": "Military T2", "lootTable": "military_t2"},
    {"id": "technical_t1", "displayName": "Technical T1", "lootTable": "technical_t1"},
    {"id": "intel_t1", "displayName": "Intel T1", "lootTable": "intel_t1"},
    {"id": "rare_cache", "displayName": "Rare Cache", "lootTable": "rare_cache"}
  ]
}
```

2. Loot tables в:

```text
config/svoex/extraction/loot_tables/*.json
```

3. Deterministic seed:

```text
lootSeed = hash(matchSeed + poiId + lootTableId)
```

4. При первом open:
   - проверить `generated` в block entity;
   - если false, сгенерировать loot;
   - положить item stacks в inventory;
   - `generated=true`;
   - открыть GUI сундука.
5. При повторном open не reroll’ить.
6. При разрушении контейнера:
   - если не generated, сгенерировать;
   - дропнуть содержимое;
   - block item не дропать;
   - пометить destroyed.
7. Команды:

```text
/svoex loot list
/svoex loot simulate <tableId> <runs>
/svoex test open-container <poiId>
/svoex test reset-runtime
```

## Logging

```text
[SVOEX] Loot tables loaded count=...
[SVOEX] Container presets loaded count=...
[SVOEX] Container opened poiId=... preset=... lootTable=... generatedStacks=...
[SVOEX] Container open rejected reason=already_destroyed poiId=...
[SVOEX] Container destroyed poiId=... generatedBeforeDrop=...
```

## Условия принятия

- Контейнер генерирует лут только один раз.
- Повторный open показывает тот же inventory.
- Игрок может докладывать предметы в контейнер.
- Другой игрок видит добавленные предметы.
- Контейнер переживает restart event server во время матча.
- Разрушение контейнера дропает содержимое, но не сам блок.

## Что тестировать

1. В edit mode расставить контейнеры разных presets.
2. Export.
3. Запустить `/svo start extraction <map>`.
4. Открыть контейнеры.
5. Положить туда предмет.
6. Открыть другим игроком.
7. Разрушить контейнер до и после генерации.
8. Выполнить `/svoex loot simulate military_t2 1000`.
9. Прислать latest.log.

---

# Этап 7. Базовый extraction runtime: squads, spawn, kits, tab, phases, spectators

## Видимая цель

Матч уже является самостоятельным режимом: squads, start kit, operation map, spawn rules, death/spectator handling, tab UI, phases, finish по таймеру или force.

## Реализация

1. Реализовать `ExtractionMatchState`.
2. Реализовать phase machine.
3. Реализовать spawn selection:
   - initial squads по spawn markers;
   - late join existing squad рядом со squad;
   - late join new squad — spawn marker максимально далеко от living players.
4. Реализовать выдачу start kit по kit ID из config/S3/local fallback.
5. Start kit выдавать только при первом входе игрока в матч.
6. Реализовать выдачу operation map.
7. Реализовать tab UI без sidebar scoreboard.
8. Реализовать player statuses: `alive`, `down`, `offline`, `confirmed`.
9. Реализовать spectator flow.
10. Commands:

```text
/svoex match state
/svoex match squads
/svoex match score
/svoex match force-finish
```

## Logging

```text
[SVOEX] Phase changed old=... new=...
[SVOEX] Start kit given player=... kitId=...
[SVOEX] Operation map given player=...
[SVOEX] Player entered spectator state player=... reason=...
[SVOEX] Match force-finish requested by=...
```

## Условия принятия

- Extraction запускается без CTF logic.
- Squads отображаются в tab.
- Start kit выдается только один раз.
- Operation map выдается.
- После смерти нет обычного полного respawn.
- Force-finish возвращает игроков в Lobby.

## Что тестировать

1. Запустить extraction с 2+ игроками.
2. Проверить squads в tab.
3. Проверить kit.
4. Проверить operation map item.
5. Убить игрока.
6. Проверить spectator/death state.
7. Выполнить force-finish.
8. Прислать latest.log.

---

# Этап 8. Operation map и intel

## Видимая цель

Игроки получают operation map без GPS. На ней отображается map bounding, terrain/background и overlay markers, зависящие от squad knowledge и фазы матча.

## Реализация

1. Добавить item `svoex:operation_map`.
2. Использовать vanilla map rendering path настолько, насколько возможно.
3. Рендерить весь bounding из `mapinfo`.
4. Для неквадратной карты оставлять пустые области при вписывании.
5. Поверх подложки рисовать icons/markers.
6. Добавить icon atlas/набор marker types:
   - revive;
   - bounty;
   - extraction candidate;
   - active extraction;
   - landmark;
   - bunker/tunnel;
   - medical;
   - military;
   - technical;
   - rare/unknown;
   - крестики/кружочки/галочки разных цветов.
7. Пользовательские метки не реализовывать в MVP.
8. Добавить item `svoex:intel` или `svoex:intel_map_fragment` с NBT reveals.
9. Intel consumption через hold RMB.
10. Knowledge хранить на squad.
11. Карта отображает knowledge текущего squad.
12. При `ESCALATION` показать 5 expected extraction zones всем.
13. При `EVACUATION` выбрать 3 active zones и показать всем.
14. Добавить dev/debug command для dump map render data.

## Logging

```text
[SVOEX] Operation map render started mapId=... bounds=...
[SVOEX] Operation map render finished markers=...
[SVOEX] Intel used player=... squad=... reveals=...
[SVOEX] Squad knowledge updated squad=... knownPois=...
[SVOEX] Intel rejected reason=unknown_reveal_rule
```

## Условия принятия

- Карта выдается игроку.
- Карта не показывает позицию игрока.
- Карта показывает базовые/открытые POI.
- Intel открывает новые метки всему squad.
- Чужая карта отображает knowledge текущего squad игрока.
- Escalation/Evacuation обновляют markers.

## Что тестировать

1. Запустить матч.
2. Открыть operation map.
3. Проверить отсутствие player marker.
4. Выдать intel через dev command.
5. Использовать intel.
6. Проверить обновление карты у всех членов squad.
7. Подобрать карту другим игроком/другим squad.
8. Переключить phase dev command’ой.
9. Прислать latest.log и screenshots карты.

---

# Этап 9. Death/offline/unknown dog tags

## Видимая цель

После смерти/выхода игрока выпадает жетон. Жетоны видны в мире, имеют particles, readable name/lore, корректные NBT и проверяются через runtime state. Unknown dog tags выпадают как редкий лут и сдаются за очки.

## Реализация

1. Item:

```text
svoex:dog_tag
```

2. NBT разделяет поведение/рендер:

```json
{
  "kind": "player|offline|squad_wipe|unknown",
  "matchId": "...",
  "deathId": "...",
  "ownerPlayerUuid": "...",
  "ownerSquadId": "...",
  "scoreValue": 1,
  "reviveable": true
}
```

3. Runtime state — source of truth.
4. Item non-stackable.
5. Lore как в разделе 4.5.
6. White upward particles у dropped tag.
7. Glow только если не виден через стены; иначе не использовать.
8. Carrier death/logout обрабатывается: жетон не исчезает silently.
9. Offline flow из раздела 4.6.
10. Squad wipe detection: если после смерти в squad нет живых игроков, жетон `kind=squad_wipe`/golden.
11. Invalid/stale/another match tags rejected with locale message.

## Logging

```text
[SVOEX] Death card dropped deathId=... owner=... ownerSquad=... killer=...
[SVOEX] Death card marked as squad wipe deathId=...
[SVOEX] Offline card dropped player=... deathId=...
[SVOEX] Death card picked up deathId=... carrier=...
[SVOEX] Death card dropped by carrier deathId=... carrier=...
[SVOEX] Invalid death card rejected reason=...
```

## Условия принятия

- После смерти появляется жетон.
- При logout живого игрока появляется offline-жетон.
- Жетон имеет readable name/lore.
- Жетон можно переносить.
- Поддельная/старая карточка не принимается runtime.
- Carrier death/logout не уничтожает жетон.
- Golden/squad-wipe status работает.
- Unknown dog tag из лута можно сдать, но нельзя revive.

## Что тестировать

1. Убить игрока.
2. Подобрать жетон союзником.
3. Подобрать жетон врагом.
4. Убить носителя жетона.
5. Проверить, что жетон не исчез.
6. Убить последнего игрока squad.
7. Выйти живым игроком и проверить offline-жетон.
8. Вернуться до подбора жетона.
9. Вернуться после подбора жетона.
10. Выдать unknown dog tag.
11. Прислать latest.log.

---

# Этап 10. Revive Beacon и Bounty Terminal

## Видимая цель

Работает основной loop режима:

```text
убил -> забрал жетон врага -> донес до bounty -> получил очки
союзник умер -> забрал его жетон -> донес до revive -> вернул союзника
нашёл unknown dog tag -> донёс до bounty -> получил очки
```

## Реализация

1. Реализовать common channel system для revive/bounty:
   - configurable channel time;
   - activation radius;
   - sound radius;
   - particles;
   - bossbar для squad;
   - cancel `Shift + RMB`;
   - immediate reset при выходе из радиуса;
   - persistent inserted-tag state;
   - drop tag after restart/cancel/fail.
2. Revive rules из раздела 4.7.
3. Bounty rules из раздела 4.8.
4. Score config.
5. Команде сданного игрока показывать сообщение/title, что revive невозможен.
6. Squad wipe событие показывать только заинтересованным squads; остальные увидят итог в tab.

## Logging

```text
[SVOEX] Revive started poiId=... player=... deathId=...
[SVOEX] Revive cancelled reason=...
[SVOEX] Revive completed deathId=... owner=...
[SVOEX] Bounty started poiId=... player=... deathId=...
[SVOEX] Bounty cancelled reason=...
[SVOEX] Bounty completed deathId=... squad=... scoreAdded=...
[SVOEX] Bounty rejected reason=ally_card
[SVOEX] Revive rejected reason=confirmed
[SVOEX] Channel restored after restart action=drop_tag poiId=... deathId=...
```

## Условия принятия

- Союзник revive-ит союзника.
- Враг сдает жетон врага.
- Unknown dog tag сдаётся.
- Союзник не может сдать союзника.
- Враг не может revive врага.
- Offline игрока нельзя revive до reconnect.
- После bounty revive невозможен.
- После revive bounty невозможен.
- Score обновляется.
- Cooldown/channel работают.
- Cancel/restart/logout не съедают жетон.

## Что тестировать

1. Игрок A умирает.
2. Союзник A revive-ит A.
3. Проверить revive kit.
4. Игрок B умирает.
5. Враг B сдает жетон.
6. Проверить score.
7. Попробовать revive после сдачи.
8. Попробовать сдать союзника.
9. Выйти во время revive.
10. Перезапустить сервер во время channel.
11. Прислать latest.log.

---

# Этап 11. Extraction finale

## Видимая цель

Матч имеет `ESCALATION`, `EVACUATION`, финальный score, evacuation multiplier и корректное завершение через existing proxy return pipeline.

## Реализация

1. Добавить extraction zones из generated definition.
2. Phase timings config:

```json
{
  "activeSeconds": 2700,
  "escalationSeconds": 600,
  "evacuationSeconds": 300
}
```

3. На `ESCALATION` показать 5 expected extraction zones на operation map.
4. На `EVACUATION` выбрать 3 active zones из expected/list.
5. Включить дым/частицы/visual marker у active zones.
6. Опционально поставить/показать `svoex:extraction_device` только на время evacuation.
7. Включить siren на короткое время.
8. Показать title.
9. Общий bossbar timer красный.
10. Когда игрок в зоне — bossbar зелёный и текст: будет эвакуирован, если удержится.
11. На конец матча определить evacuated players.
12. Посчитать final score:

```text
finalScore = baseScore * (1 + 0.5 * evacuatedCount)
```

13. Показать finish report.
14. Опубликовать finish response в existing pipeline.

## Logging

```text
[SVOEX] Evacuation candidates revealed count=...
[SVOEX] Evacuation phase started selectedZones=...
[SVOEX] Player evacuation status changed player=... inZone=...
[SVOEX] Evacuation multiplier applied squad=... evacuated=... multiplier=...
[SVOEX] Match finished winner=... scores=...
```

## Условия принятия

- Фазы переключаются.
- В escalation появляются 5 candidate zones.
- В evacuation выбираются 3 active zones.
- Карта обновляется.
- Bossbar меняет цвет/текст при входе в зону.
- Игрок эвакуируется только если находится в зоне в момент конца.
- Score summary считается.
- Игроки возвращаются в Lobby.

## Что тестировать

1. Поставить extraction zones.
2. Export.
3. Запустить extraction с короткими таймингами.
4. Дождаться escalation.
5. Проверить 5 expected zones на карте.
6. Дождаться evacuation.
7. Проверить 3 active zones.
8. Встать в зону и выйти перед концом.
9. Встать в зону и остаться до конца.
10. Проверить final multiplier.
11. Проверить Lobby return.
12. Прислать latest.log.

---

# Этап 12. Dev/test режим без proxy

## Видимая цель

Большинство gameplay edge cases можно проверить локально на event server без полноценного proxy flow. Использовать отдельный namespace `/svoex dev ...` и смотреть аналогии в CTF/dev коде.

## Реализация

Добавить dev/admin-only commands:

```text
/svoex dev start-local <mapId>
/svoex dev stop-local
/svoex dev phase <phase>
/svoex dev give-map [player]
/svoex dev give-intel <preset|json>
/svoex dev give-tag <kind>
/svoex dev spawn-card <player>
/svoex dev reveal <random|nearest_to_player> <type> <count>
/svoex dev open-container <poiId>
/svoex dev reset-container <poiId>
/svoex dev start-channel revive <deathId> <poiId>
/svoex dev start-channel bounty <deathId> <poiId>
/svoex dev evacuate-status
/svoex dev dump-map-render
/svoex dev dump-state
/svoex dev validate-runtime
```

Все команды:

- только admin/dev;
- явно логируют `[SVOEX] DEV`;
- не должны быть доступны обычным игрокам;
- не должны ломать normal proxy pipeline.

## Logging

```text
[SVOEX] DEV local match started mapId=... by=...
[SVOEX] DEV phase forced old=... new=... by=...
[SVOEX] DEV tag given kind=... player=...
[SVOEX] DEV runtime validation finished errors=... warnings=...
```

## Условия принятия

- Можно стартовать локальный матч без proxy.
- Можно выдать карту/intel/tag.
- Можно переключать фазы.
- Можно тестировать revive/bounty/container без полного матча.
- Команды недоступны не-админам.

## Что тестировать

1. Запустить локальный dev match.
2. Выдать карту.
3. Выдать intel.
4. Выдать dog tag.
5. Переключить phase.
6. Проверить logs.
7. Попробовать команду без прав.

---

# Этап 13. S3 publish/backup и kits integration

## Видимая цель

Админ публикует карту и generated definition в S3. Киты берутся по ID из config/S3 kit system, совместимого с `svoshop`.

## Реализация

1. Изучить `svoshop`:
   - формат S3 kit;
   - kit export/import;
   - S3 adapter;
   - credentials/config pattern.
2. Если adapter есть — переиспользовать.
3. Если adapter нет — реализовать по аналогии.
4. Структура publish package:

```text
s3://<bucket>/svo/extraction/maps/<mapId>/<version>/
  world-template.tar.zst
  map_definition.generated.json
  container_presets.json
  loot_tables/
  scoring.json
  phases.json
  revive.json
  bounty.json
  evacuation.json
  map_rendering.json
  intel_tables.json
  validation_report.json
```

5. Command:

```text
/svoex publish <version>
```

Делает validate -> export -> package -> upload -> report.

6. Command:

```text
/svoex repair-from-definition
```

Восстанавливает missing POI blocks из generated definition.

7. `/svoex publish` может обновлять active map manifest, но действие должно быть явно залогировано. Если требуется подтверждение — использовать existing admin-confirm pattern, если он есть.

## Logging

```text
[SVOEX] Publish started mapId=... version=...
[SVOEX] Publish upload file=... size=...
[SVOEX] Publish manifest updated mapId=... version=...
[SVOEX] Publish finished
[SVOEX] Repair started from definition
[SVOEX] Repair placed missing poi poiId=...
```

## Условия принятия

- Publish создает пакет в S3.
- Пакет содержит world + definition + configs.
- Kit IDs читаются из config.
- Start/revive kits можно получать через S3 kit system или local fallback.
- После wipe/restart POI сохраняются через world-template.
- Repair восстанавливает missing block.
- Ошибка S3 не оставляет mode в неопределённом состоянии.

## Что тестировать

1. Validate/export.
2. `/svoex publish v001-test`.
3. Проверить S3 объект.
4. Перезапустить с опубликованной картой.
5. Удалить один POI block вручную.
6. Выполнить repair.
7. Проверить выдачу kit по ID.
8. Прислать latest.log.

---

# Этап 14. Vehicle spawn markers

## Видимая цель

На карте можно размечать редкие spawn points техники. Runtime либо спавнит технику через существующий backend/SuperbWarfare integration, либо аккуратно пропускает с WARN, если backend пока недоступен.

## Реализация

1. Block:

```text
svoex:vehicle_spawn_marker
```

2. Definition:

```json
{
  "id": "vehicle_spawn_0001",
  "type": "vehicle_spawn",
  "pos": {"x": 180, "y": 65, "z": -90},
  "facing": "north",
  "spawnTable": "heavy_vehicle_rare"
}
```

3. Spawn table:

```json
{
  "id": "heavy_vehicle_rare",
  "chance": 0.35,
  "entries": [
    {"vehicle": "svo:btr", "weight": 70, "fuel": {"min": 20, "max": 50}, "ammoMultiplier": 0.4}
  ]
}
```

4. Runtime deterministic by match seed.
5. Limits configurable.
6. Без backend не крашиться, писать WARN.

## Logging

```text
[SVOEX] Vehicle spawn tables loaded count=...
[SVOEX] Vehicle spawn rolled poiId=... spawned=true vehicle=...
[SVOEX] Vehicle spawn skipped reason=backend_not_available poiId=...
```

## Условия принятия

- Marker ставится и export'ится.
- Runtime не крашится без vehicle backend.
- Если backend есть, техника появляется не всегда, а по шансам.

## Что тестировать

1. Поставить 3 markers.
2. Export.
3. Запустить несколько матчей.
4. Проверить spawn summary в latest.log.

---

# Этап 15. Hardening и финальная приемка

## Видимая цель

Режим готов к реальной игре: не ломается от logout, cancel, restart, invalid items, смешения CTF/extraction, повторных команд, S3 ошибок и битых конфигов.

## Реализация

1. Restart/resume behavior:
   - edit mode после restart возвращается в EditingMap или безопасно Idle с понятным log;
   - match restart должен восстановить достаточно state, чтобы не потерять контейнеры/жетоны/channel inserts;
   - channel после restart безопасно cancel и выброс жетона у устройства;
   - если матч восстановить нельзя, clean finish/cancel, не оставлять proxy в вечном InGame.
2. Guard audit:
   - CTF только при CTF active;
   - extraction gameplay только при extraction active;
   - editor commands только в EditingMap/test/admin;
   - dev commands только admin/dev.
3. Card abuse checks:
   - другой matchId rejected;
   - unknown deathId rejected;
   - duplicate bounty/revive rejected;
   - logout carrier handled;
   - item despawn controlled.
4. Container abuse checks:
   - double generation lock;
   - no silent reroll;
   - invalid loot table handled;
   - destruction rules respected.
5. Map/intel checks:
   - invalid reveal rule rejected;
   - stale map item safe fallback;
   - render failures do not crash gameplay.
6. Debug commands:

```text
/svoex debug dump-state
/svoex debug poi <poiId>
/svoex debug card <deathId>
/svoex debug player <player>
/svoex debug validate-runtime
```

7. Exception policy:
   - no unhandled exceptions in listeners/commands/tick tasks;
   - catch/log/user-facing error;
   - ERROR only for actionable failures.

## Logging

```text
[SVOEX] Runtime validation finished errors=... warnings=...
[SVOEX] Debug dump-state written path=...
[SVOEX] Guard rejected event reason=inactive_mode listener=...
[SVOEX] Controlled failure action=... reason=... player=...
```

## Условия принятия

- CTF -> extraction -> edit -> CTF последовательность работает.
- `/svo cancel` работает в PreparingGame, InGame, EditingMap.
- Несколько матчей подряд проходят без ручной чистки Redis/world.
- latest.log достаточен для диагностики.
- Нет silent exceptions.
- Нет gameplay edge case, который дропает сервер.
- Игроки получают понятные locale-сообщения при invalid actions.

## Что тестировать

1. Запустить CTF, завершить.
2. Запустить extraction, завершить.
3. Запустить edit mode, выйти.
4. Запустить extraction снова.
5. Во время extraction выполнить `/svo cancel`.
6. Устроить logout во время revive/bounty.
7. Перезапустить сервер во время channel.
8. Использовать stale/invalid dog tag.
9. Сломать контейнер до генерации.
10. Проверить Redis/capabilities, если есть инструменты.
11. Прислать latest.log.

---

## 11. Финальное состояние команд

### Proxy `/svo`

```text
/svo start extraction <map>
/svo edit extraction <map>
/svo edit-stop
/svo cancel
/svo status
```

### Event server `/svoex`

```text
/svoex state
/svoex wand
/svoex preview on|off
/svoex validate
/svoex fix-ids
/svoex export
/svoex publish <version>
/svoex repair-from-definition

/svoex loot list
/svoex loot simulate <tableId> <runs>

/svoex match state
/svoex match squads
/svoex match score
/svoex match force-finish

/svoex debug dump-state
/svoex debug poi <poiId>
/svoex debug card <deathId>
/svoex debug player <player>
/svoex debug validate-runtime

/svoex dev start-local <mapId>
/svoex dev stop-local
/svoex dev phase <phase>
/svoex dev give-map [player]
/svoex dev give-intel <preset|json>
/svoex dev give-tag <kind>
/svoex dev spawn-card <player>
/svoex dev reveal <random|nearest_to_player> <type> <count>
/svoex dev open-container <poiId>
/svoex dev reset-container <poiId>
/svoex dev start-channel revive <deathId> <poiId>
/svoex dev start-channel bounty <deathId> <poiId>
/svoex dev evacuate-status
/svoex dev dump-map-render
/svoex dev dump-state
/svoex dev validate-runtime
```

---

## 12. Финальный gameplay checklist

Готовый режим должен иметь:

- squads;
- spawn markers;
- late join existing squad;
- late join new squad по максимальному удалению;
- start kits через config/S3 kit IDs;
- revive kits через config/S3 kit IDs;
- operation map без GPS;
- map bounds из `mapinfo`;
- squad knowledge;
- consumable intel;
- one-time procedural containers как persistent block inventory;
- death/offline/squad-wipe/unknown dog tags;
- white particles у dropped dog tags;
- revive beacons;
- bounty terminals;
- channel with bossbar/sound/particles;
- cancel через `Shift + RMB`;
- persistent handling of inserted tags on restart;
- score;
- tab UI without sidebar scoreboard;
- statuses `alive/down/offline/confirmed`;
- spectators after death/squad death;
- full friendly fire;
- escalation with 5 expected extraction zones;
- evacuation with 3 active zones;
- red/green bossbar evacuation timer;
- evacuation multiplier `score * (1 + 0.5 * evacuatedCount)`;
- finish report;
- world-first authoring workflow;
- S3 publish/backup;
- dev/test commands for local testing without proxy;
- ru/en locale files;
- no heavy work in server thread;
- no unhandled gameplay exceptions.

---

## 13. Неблокирующие QoL / future technical spikes

Не блокируют MVP, но оставить в конце backlog:

1. 512×512 или более high-res operation map.
2. Multi-map composition, если vanilla map item resolution не хватит.
3. Client-side custom item renderer для operation map.
4. Более красивые map icons/icon atlas.
5. Пользовательские squad markers на карте.
6. Визуальный inserted dog tag на revive/bounty models.
7. Occupied/active texture для beacon/terminal.
8. Разные типы bounty terminals/black market terminals.
9. Per-container overrides.
10. Teamkill penalties/statistics UI.
11. Более сложные intel selection rules: `by_tag`, `by_group`, `nearest_to_squad_spawn`, `high_value`.
12. Advanced vehicle spawn balancing.
13. Better after action report UI.
14. Более богатые protected block variants.
15. Улучшенный spectator restriction после полного выбывания squad, если потребуется против внешней коммуникации.

---

## 14. Неблокирующие вопросы для будущей балансировки

Эти вопросы не блокируют разработку, потому что соответствующие значения должны быть в config:

1. Точные длительности `ACTIVE`, `ESCALATION`, `EVACUATION`.
2. Точные revive/bounty channel times.
3. Точные cooldowns beacon.
4. Точные sound/particle radii.
5. Финальная формула округления score multiplier.
6. Точный набор start/revive kit IDs.
7. Точные loot tables.
8. Точные marker icons/colors.
9. Точный список текстур/моделей, если понадобится отдельное ТЗ для художника.
10. S3 credentials/config — запросить у пользователя перед publish-интеграцией, если их нет в проекте.
