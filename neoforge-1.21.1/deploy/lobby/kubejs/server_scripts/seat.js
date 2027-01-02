// Server-only seats. This script can be present in a shared modpack safely.
const SeatArmorStand = Java.loadClass('net.minecraft.world.entity.decoration.ArmorStand');
const SeatCompoundTag = Java.loadClass('net.minecraft.nbt.CompoundTag');
const SeatDedicatedServer = Java.loadClass('net.minecraft.server.dedicated.DedicatedServer');
const seatTag = 'svocraft_lobby_seat_v1';
const seatOwnerTag = 'svocraft_lobby_seat_owner';
const seatDelay = 10;
let seatSessions = Object.create(null);
let seatLastUse = Object.create(null);
let seatSweepPending = true;
let seatTick = 0;

function seatIsLobby(server) {
    return server instanceof SeatDedicatedServer && String(server.properties.levelName) === 'svo_lobby';
}

function seatIsOverworld(level) {
    return String(level.dimension) === 'minecraft:overworld';
}

function seatOwner(entity) {
    if (!(entity instanceof SeatArmorStand) || !entity.getTags().contains(seatTag)) return '';
    return String(entity.persistentData.getString(seatOwnerTag));
}

function seatPlayerId(player) {
    return String(player.uuid);
}

function seatParkour(player) {
    return player.persistentData.getBoolean('parkour_active') ||
        player.persistentData.getBoolean('on_start_block') ||
        (Math.floor(player.x) === 9 && Math.floor(player.y) === -59 && Math.floor(player.z) === 17);
}

function seatRelease(owner, player) {
    let session = seatSessions[owner];
    delete seatSessions[owner];
    let vehicle = player == null ? null : player.getVehicle();
    if (seatOwner(vehicle) === owner) {
        player.stopRiding();
        vehicle.discard();
    }
    if (session != null && seatOwner(session.stand) === owner && !session.stand.isRemoved()) {
        session.stand.discard();
    }
}

function seatStart(player) {
    let server = player.getServer();
    let level = player.level;
    if (!seatIsLobby(server) || !seatIsOverworld(level)) return 0;
    let owner = seatPlayerId(player);
    let now = seatTick;
    if (seatOwner(player.getVehicle()) === owner || seatSessions[owner] != null) {
        seatRelease(owner, player);
        seatLastUse[owner] = now;
        return 1;
    }
    if (!player.isAlive() || player.isSpectator() || player.isPassenger() || player.isVehicle() ||
        !player.onGround() || player.isShiftKeyDown() || player.isInWater() || player.isInLava() ||
        player.isSleeping() || player.isFallFlying() || seatParkour(player)) return 0;
    if (seatLastUse[owner] != null && now - seatLastUse[owner] < seatDelay) return 0;
    seatLastUse[owner] = now;

    let x = player.getX(), y = player.getY(), z = player.getZ();
    let stand = new SeatArmorStand(level, x, y, z);
    let tag = stand.saveWithoutId(new SeatCompoundTag());
    tag.putBoolean('Marker', true);
    tag.putBoolean('Invisible', true);
    tag.putBoolean('Invulnerable', true);
    tag.putBoolean('NoGravity', true);
    tag.putBoolean('Silent', true);
    tag.putInt('DisabledSlots', 16777215);
    stand.load(tag);
    stand.addTag(seatTag);
    stand.persistentData.putString(seatOwnerTag, owner);
    // EntityEvents.spawned is synchronous, so register this seat before adding it.
    seatSessions[owner] = { player: player, stand: stand, x: x, y: y, z: z };
    try {
        if (!level.addFreshEntity(stand) || !player.startRiding(stand, true)) {
            seatRelease(owner, player);
            return 0;
        }
    } catch (error) {
        seatRelease(owner, player);
        throw error;
    }
    return 1;
}

ServerEvents.commandRegistry(event => {
    event.register(event.commands.literal('seat')
        .requires(source => seatIsLobby(source.getServer()) && source.getPlayer() != null &&
            seatIsOverworld(source.getPlayer().level))
        .executes(context => seatStart(context.getSource().getPlayerOrException())));
});

// KubeJS emits this for EntityJoinLevelEvent, including entities restored from disk.
EntityEvents.spawned('minecraft:armor_stand', event => {
    let stand = event.entity;
    if (!seatIsLobby(stand.getServer())) return;
    let owner = seatOwner(stand);
    if (owner !== '' && (seatSessions[owner] == null || !seatSessions[owner].stand.equals(stand))) event.cancel();
});

ServerEvents.tick(event => {
    let server = event.server;
    if (!seatIsLobby(server)) return;
    seatTick++;
    if (seatSweepPending) {
        seatSweepPending = false;
        // After /reload, existing entities do not receive another spawn event.
        let stale = [];
        let iterator = server.overworld().getAllEntities().iterator();
        while (iterator.hasNext()) {
            let entity = iterator.next();
            let owner = seatOwner(entity);
            if (owner !== '' && (seatSessions[owner] == null || !seatSessions[owner].stand.equals(entity))) stale.push(entity);
        }
        stale.forEach(entity => entity.discard());
    }
    Object.keys(seatSessions).forEach(owner => {
        let session = seatSessions[owner];
        let player = session.player, stand = session.stand;
        if (player.hasDisconnected() || !player.isAlive() || player.isRemoved() || player.isSpectator() ||
            !seatIsOverworld(player.level) || player.isShiftKeyDown() || seatParkour(player) ||
            stand.isRemoved() || player.getVehicle() == null || !stand.equals(player.getVehicle()) ||
            stand.distanceToSqr(session.x, session.y, session.z) > 0.0001 ||
            player.distanceToSqr(stand) > 4 || stand.getPassengers().size() !== 1) {
            seatRelease(owner, player);
        }
    });
});

function seatPlayerReset(event) {
    let player = event.player;
    if (!seatIsLobby(player.getServer())) return;
    let owner = seatPlayerId(player);
    seatRelease(owner, player);
    delete seatLastUse[owner];
}

PlayerEvents.loggedIn(seatPlayerReset);
PlayerEvents.loggedOut(seatPlayerReset);
PlayerEvents.respawned(seatPlayerReset);

ServerEvents.unloaded(event => {
    if (!seatIsLobby(event.server)) return;
    Object.keys(seatSessions).forEach(owner => seatRelease(owner, seatSessions[owner].player));
    seatLastUse = Object.create(null);
    seatSweepPending = true;
    seatTick = 0;
});
