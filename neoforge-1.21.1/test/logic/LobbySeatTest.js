// Run with node --test test/logic/LobbySeatTest.js from neoforge-1.21.1.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const script = fs.readFileSync(path.join(__dirname, '../../deploy/lobby/kubejs/server_scripts/seat.js'), 'utf8');

class Tag {
    constructor() { this.values = new Map(); }
    putString(key, value) { this.values.set(key, value); }
    getString(key) { return this.values.get(key) || ''; }
    putBoolean(key, value) { this.values.set(key, value); }
    getBoolean(key) { return this.values.get(key) || false; }
    putInt(key, value) { this.values.set(key, value); }
}

class ArmorStand {
    constructor(level, x = 0, y = 0, z = 0) {
        Object.assign(this, { level, x, y, z, tags: new Set(), data: new Tag(), riders: [], removed: false });
    }
    equals(other) { return this === other; }
    saveWithoutId(tag) { return tag; }
    load(tag) { this.nbt = tag; }
    setYRot() {}
    addTag(tag) { this.tags.add(tag); }
    getTags() { return { contains: value => this.tags.has(value) }; }
    getPersistentData() { return this.data; }
    get persistentData() { return this.data; }
    getServer() { return this.level.server; }
    isRemoved() { return this.removed; }
    discard() {
        this.riders.slice().forEach(player => player.stopRiding());
        this.removed = true;
    }
    getPassengers() { return { size: () => this.riders.length }; }
    distanceToSqr(x, y, z) { return (this.x - x) ** 2 + (this.y - y) ** 2 + (this.z - z) ** 2; }
}

class DedicatedServer {}

function fixture() {
    const callbacks = {};
    const register = name => handler => { callbacks[name] = handler; };
    const server = {
        name: 'svo_lobby',
        get properties() { return { levelName: this.name }; }, overworld() { return level; }
    };
    Object.setPrototypeOf(server, DedicatedServer.prototype);
    const level = {
        server, dimensionName: 'minecraft:overworld', now: 100, entities: [], rejectSpawn: false,
        get dimension() { return this.dimensionName; }, getGameTime() { return this.now; },
        addFreshEntity(stand) {
            let cancelled = false;
            callbacks.spawned({ entity: stand, cancel: () => { cancelled = true; } });
            if (cancelled || this.rejectSpawn) return false;
            this.entities.push(stand);
            return true;
        },
        getAllEntities() {
            let i = 0;
            return { iterator: () => ({ hasNext: () => i < this.entities.length, next: () => this.entities[i++] }) };
        }
    };
    const player = {
        x: 1.5, y: -59, z: 1.5, persistentData: new Tag(), vehicle: null, grounded: true,
        alive: true, spectator: false, shift: false, sleeping: false, flying: false, wet: false, lava: false,
        disconnected: false, removed: false, ridingFailed: false,
        uuid: 'player-a', getServer: () => server, level,
        getX() { return this.x; }, getY() { return this.y; }, getZ() { return this.z; }, getYRot: () => 0,
        isAlive() { return this.alive; }, isSpectator() { return this.spectator; },
        isPassenger() { return this.vehicle != null; }, isVehicle: () => false, onGround() { return this.grounded; },
        isShiftKeyDown() { return this.shift; }, isInWater() { return this.wet; }, isInLava() { return this.lava; },
        isSleeping() { return this.sleeping; }, isFallFlying() { return this.flying; },
        hasDisconnected() { return this.disconnected; }, isRemoved() { return this.removed; },
        getVehicle() { return this.vehicle; },
        startRiding(stand) {
            if (this.ridingFailed) return false;
            this.vehicle = stand;
            stand.riders.push(this);
            return true;
        },
        stopRiding() {
            if (this.vehicle != null) this.vehicle.riders = this.vehicle.riders.filter(rider => rider !== this);
            this.vehicle = null;
        },
        distanceToSqr(stand) { return stand.distanceToSqr(this.x, this.y, this.z); }
    };
    vm.runInNewContext(script, {
        Java: { loadClass: name => name.endsWith('ArmorStand') ? ArmorStand : name.endsWith('DedicatedServer') ? DedicatedServer : Tag },
        ServerEvents: { commandRegistry: register('command'), tick: register('tick'), unloaded: register('unloaded') },
        EntityEvents: { spawned: (type, handler) => { assert.equal(type, 'minecraft:armor_stand'); callbacks.spawned = handler; } },
        PlayerEvents: { loggedIn: register('login'), loggedOut: register('logout'), respawned: register('respawn') }
    });
    let requirement, execute;
    const builder = {
        requires(predicate) { requirement = predicate; return this; },
        executes(handler) { execute = handler; return this; }
    };
    callbacks.command({ commands: { literal: name => { assert.equal(name, 'seat'); return builder; } }, register() {} });
    const source = { getServer: () => server, getPlayer: () => player, getPlayerOrException: () => player };
    const command = () => execute({ getSource: () => source });
    const tick = () => { level.now++; callbacks.tick({ server }); };
    const event = name => callbacks[name]({ player });
    const owned = () => level.entities.filter(entity => entity.tags.has('svocraft_lobby_seat_v1') && !entity.removed);
    return { server, level, player, callbacks, source, tick, event, command, requirement, owned };
}

test('requires exactly dedicated svo_lobby overworld and a player, including execution guard', () => {
    const f = fixture();
    assert.equal(f.requirement(f.source), true);
    f.server.name = 'svo_game';
    assert.equal(f.requirement(f.source), false);
    assert.equal(f.command(), 0);
    f.server.name = 'svo_lobby';
    Object.setPrototypeOf(f.server, Object.prototype);
    assert.equal(f.command(), 0);
    Object.setPrototypeOf(f.server, DedicatedServer.prototype);
    f.level.dimensionName = 'minecraft:the_nether';
    assert.equal(f.requirement(f.source), false);
    assert.equal(f.command(), 0);
    assert.equal(f.requirement({ getServer: () => f.server, getPlayer: () => null }), false);
    assert.equal(f.owned().length, 0);
});

test('creates one invisible marker, toggles it, throttles recreation and leaves other stands alone', () => {
    const f = fixture();
    const unrelated = new ArmorStand(f.level);
    f.level.addFreshEntity(unrelated);
    assert.equal(f.command(), 1);
    const stand = f.player.vehicle;
    assert.equal(f.owned().length, 1);
    for (const key of ['Marker', 'Invisible', 'Invulnerable', 'NoGravity', 'Silent']) {
        assert.equal(stand.nbt.getBoolean(key), true);
    }
    assert.equal(stand.nbt.values.get('DisabledSlots'), 16777215);
    f.tick();
    assert.equal(f.player.vehicle, stand);
    assert.equal(f.command(), 1);
    assert.equal(stand.removed, true);
    assert.equal(f.command(), 0);
    for (let i = 0; i < 10; i++) f.tick();
    assert.equal(f.command(), 1);
    assert.equal(f.owned().length, 1);
    assert.equal(unrelated.removed, false);
});

test('rejects airborne players, spectators, parkour, liquids and existing vehicles', () => {
    const f = fixture();
    for (const [key, value] of [['grounded', false], ['spectator', true], ['wet', true], ['lava', true],
        ['shift', true], ['sleeping', true], ['flying', true], ['alive', false]]) {
        const old = f.player[key];
        f.player[key] = value;
        assert.equal(f.command(), 0, key);
        f.player[key] = old;
    }
    f.player.persistentData.putBoolean('parkour_active', true);
    assert.equal(f.command(), 0);
    f.player.persistentData.putBoolean('parkour_active', false);
    f.player.x = 9.5;
    f.player.z = 17.5;
    assert.equal(f.command(), 0);
    f.player.x = 1.5;
    f.player.z = 1.5;
    const tank = new ArmorStand(f.level);
    f.player.startRiding(tank);
    assert.equal(f.command(), 0);
    assert.equal(f.player.vehicle, tank);
    assert.equal(tank.removed, false);
    assert.equal(f.owned().length, 0);
});

test('cleans up on Shift, dismount, teleport, death, parkour start and lifecycle events', () => {
    const cases = [
        f => { f.player.shift = true; f.tick(); },
        f => { f.player.stopRiding(); f.tick(); },
        f => { f.player.x += 20; f.tick(); },
        f => { f.player.vehicle.x += 1; f.tick(); },
        f => { f.level.dimensionName = 'minecraft:the_end'; f.tick(); },
        f => { f.player.alive = false; f.tick(); },
        f => { f.player.persistentData.putBoolean('parkour_active', true); f.tick(); },
        f => f.event('logout'), f => f.event('login'), f => f.event('respawn'),
        f => f.callbacks.unloaded({ server: f.server })
    ];
    for (const action of cases) {
        const f = fixture();
        assert.equal(f.command(), 1);
        const stand = f.player.vehicle;
        action(f);
        assert.equal(stand.removed, true);
        assert.equal(f.player.vehicle, null);
        assert.equal(f.owned().length, 0);
    }
});

test('handles guard cancellation and riding failure, cleans persisted seats only', () => {
    const f = fixture();
    f.level.rejectSpawn = true;
    assert.equal(f.command(), 0);
    assert.equal(f.owned().length, 0);
    f.level.rejectSpawn = false;
    f.player.ridingFailed = true;
    for (let i = 0; i < 10; i++) f.tick();
    assert.equal(f.command(), 0);
    assert.equal(f.owned().length, 0);
    const stale = new ArmorStand(f.level);
    stale.addTag('svocraft_lobby_seat_v1');
    stale.data.putString('svocraft_lobby_seat_owner', 'previous-player');
    assert.equal(f.level.addFreshEntity(stale), false);
    const foreign = new ArmorStand(f.level);
    foreign.addTag('svocraft_lobby_seat_v1');
    assert.equal(f.level.addFreshEntity(foreign), true);
    f.callbacks.unloaded({ server: f.server });
    f.level.entities.push(stale);
    f.tick();
    assert.equal(stale.removed, true);
    assert.equal(foreign.removed, false);
});
