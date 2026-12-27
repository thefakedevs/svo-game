let START_POS = { x: 9, y: -59, z: 17 };
let END_POS   = { x: -4, y: -28, z: -59 };
let FAIL_Y_LEVEL = -60;

let HOLO_POS = { x: 10.5, y: -58, z: 18.5 };

let LEADERBOARD_FILE = 'kubejs/parkour_leaderboard.json';
let MAX_TOP = 5;

// Scope maintenance to this script's own board at its fixed overworld position.
let hologramUpdateVersion = 0;
let hologramOwnsForceTicket = false;
let ParkourBlockPos = Java.loadClass('net.minecraft.core.BlockPos');
let ParkourChunkPos = Java.loadClass('net.minecraft.world.level.ChunkPos');
function updateHologram(server, records) {
    let version = ++hologramUpdateVersion;
    let prefix = 'execute in minecraft:overworld run ';
    let area = `${Math.floor(HOLO_POS.x)} ${Math.floor(HOLO_POS.z)}`;
    let blockPos = new ParkourBlockPos(Math.floor(HOLO_POS.x), Math.floor(HOLO_POS.y), Math.floor(HOLO_POS.z));
    let own = `@e[type=minecraft:text_display,tag=parkour_leaderboard,x=${HOLO_POS.x},y=${HOLO_POS.y},z=${HOLO_POS.z},distance=..0.1`;
    function releaseTicket() {
        if (hologramOwnsForceTicket) {
            server.runCommandSilent(prefix + 'forceload remove ' + area);
            hologramOwnsForceTicket = false;
        }
    }
    // At ServerEvents.loaded the entity chunk may still be unloaded.
    // Release only a force-load ticket acquired by this script.
    if (server.runCommandSilent(prefix + 'forceload query ' + area) === 0) {
        hologramOwnsForceTicket = server.runCommandSilent(prefix + 'forceload add ' + area) > 0;
        if (!hologramOwnsForceTicket) {
            console.error('[Parkour] Не удалось загрузить чанк голограммы; обновление отменено.');
            return;
        }
    }
    function attempt(remaining) {
        if (version !== hologramUpdateVersion) return;
        let retryScheduled = false;
        try {
            // Block readiness alone does not guarantee entity NBT has finished loading.
            let level = server.overworld();
            let blocksReady = level.hasChunkAt(blockPos);
            if (!blocksReady || !level.areEntitiesLoaded(ParkourChunkPos.asLong(blockPos))) {
                if (remaining > 0) {
                    server.scheduleInTicks(20, () => attempt(remaining - 1));
                    retryScheduled = true;
                    return;
                }
                console.error('[Parkour] Чанк голограммы не готов после 10 проверок; обновление отменено.');
                return;
            }
            if (!records || records.length === 0) {
                server.runCommandSilent(prefix + 'kill ' + own + ']');
                return;
            }
            let extra = [];
            extra.push({ text: "🏆 Топ паркуристов 🏆", color: "gold", bold: true });
            records.forEach((entry, index) => {
                let color = index === 0 ? "yellow"
                          : index === 1 ? "gray"
                          : index === 2 ? "gold"
                          : index === 3 ? "green" : "aqua";
                extra.push({ text: "\n" + (index + 1) + ". " + entry.name + " - " + entry.time + " с", color: color });
            });
            let component = { text: "", extra: extra };
            let json = JSON.stringify(component).replace(/\\/g, '\\\\').replace(/'/g, "\\'");
            let nbt = `{billboard:"center",alignment:"center",background:0,text:'${json}'}`;
            // Preserve one existing entity (including UUID/transform), remove only its copies.
            server.runCommandSilent(prefix + 'tag ' + own + '] remove svocraft_parkour_keep');
            server.runCommandSilent(prefix + 'tag ' + own + ',limit=1,sort=arbitrary] add svocraft_parkour_keep');
            server.runCommandSilent(prefix + 'kill ' + own + ',tag=!svocraft_parkour_keep]');
            server.runCommandSilent(prefix + `execute unless entity ${own}] run summon minecraft:text_display ${HOLO_POS.x} ${HOLO_POS.y} ${HOLO_POS.z} {Tags:["parkour_leaderboard"],billboard:"center",alignment:"center",background:0,text:'${json}'}`);
            server.runCommandSilent(prefix + 'execute as ' + own + '] run data merge entity @s ' + nbt);
            server.runCommandSilent(prefix + 'tag ' + own + '] remove svocraft_parkour_keep');
        } catch(e) {
            console.error("[Parkour] Ошибка обновления голограммы: " + e);
        } finally {
            // A scheduled retry still needs the ticket; release only on completion.
            if (!retryScheduled) releaseTicket();
        }
    }
    server.scheduleInTicks(20, () => attempt(9));
}

function checkAndSaveRecord(server, playerName, timeSec) {
    let records = readLeaderboard();
    let isNewEntry = false;
    let existing = records.find(r => r.name === playerName);
    if (existing) {
        if (timeSec < existing.time) {
            existing.time = timeSec;
            isNewEntry = true;
        }
    } else {
        records.push({ name: playerName, time: timeSec });
        isNewEntry = true;
    }
    if (isNewEntry) {
        records.sort((a, b) => a.time - b.time);
        records = records.slice(0, MAX_TOP);
        JsonIO.write(LEADERBOARD_FILE, records);
        updateHologram(server, records);
        if (records[0] && records[0].name === playerName && records[0].time === timeSec) {
            server.tell(Text.aqua(`🔥 ${playerName} установил новый рекорд паркура: ${timeSec} с!`));
        }
    }
}

function readLeaderboard() {
    let raw = JsonIO.readString(LEADERBOARD_FILE);
    if (!raw || String(raw).trim()==='null') { return []; }
    try {
        let data = Array.isArray(raw) ? raw : JSON.parse(raw);
        return data.map(e => ({ name: String(e.name), time: Number(e.time) }));
    } catch (e) {
        throw e;
    }
}

ServerEvents.basicCommand('parkour_create_holo', event => {
    let records = readLeaderboard();
    updateHologram(event.server, records);
});

ServerEvents.loaded(event => {
    let records = readLeaderboard();
    updateHologram(event.server, records);
});

function lobbyParkour(event) {
    let player = event.player;
    if (!player || !player.isAlive() || String(player.level.dimension)!=='minecraft:overworld') return;
    let data = player.persistentData;

    let px = Math.floor(player.x);
    let py = Math.floor(player.y);
    let pz = Math.floor(player.z);

    if (px === START_POS.x && py === START_POS.y && pz === START_POS.z) {
        if (!data.getBoolean('on_start_block')) {
            data.putBoolean('parkour_active', true);
            data.putDouble('parkour_start_time', Date.now());
            data.putBoolean('on_start_block', true);
            player.tell(Text.green("🏃 Паркур начался! Время пошло."));
        }
    } else {
        data.putBoolean('on_start_block', false);
    }

    if (data.getBoolean('parkour_active')) {
        let elapsedMs = Date.now() - data.getDouble('parkour_start_time');
        let elapsedSec = Math.round(elapsedMs / 10) / 100;
        let displaySec = elapsedSec.toFixed(2);
        player.displayClientMessage(Text.yellow(`⏱ Время паркура: ${displaySec} с`), true);
        if (Math.abs(player.x - END_POS.x) <= 1.5 && Math.abs(player.y - END_POS.y) <= 1.5 && Math.abs(player.z - END_POS.z) <= 1.5) {
            data.putBoolean('parkour_active', false);
            player.displayClientMessage(Text.green("✅ Финиш!"), true);
            player.tell(Text.gold(`🎉 Поздравляем! Вы прошли паркур за ${displaySec} секунд!`));
            checkAndSaveRecord(player.server, player.username, Number(elapsedSec));
            return;
        }

        if (player.y <= FAIL_Y_LEVEL && player.onGround()) {
            data.putBoolean('parkour_active', false);
            player.displayClientMessage(Text.red("❌ Паркур провален!"), true);
            player.tell(Text.red("Вы упали на землю! Таймер остановлен. Вернитесь на старт."));
            return;
        }

        if (elapsedSec > 600) {
            data.putBoolean('parkour_active', false);
            player.displayClientMessage(Text.red("❌ Паркур провален!"), true);
            player.tell(Text.red("Вы слишком долго проходите паркур, увы вам уже ничего не поможет :("));
            return;
        }
    }
}
PlayerEvents.tick(lobbyParkour)
