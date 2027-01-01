package dev.svocraft.test

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ru.lavafrai.svogame.gameMod.common.client.lobby.HoverTrack
import ru.lavafrai.svogame.gameMod.common.client.lobby.PictureCache
import ru.lavafrai.svogame.shared.models.PlayerId
import ru.lavafrai.svogame.shared.models.configs.*
import ru.lavafrai.svogame.shared.models.match.VoteOption
import ru.lavafrai.svogame.shared.pictures.*
import ru.lavafrai.svogame.velocity.match.*
import java.nio.file.*
import java.util.UUID
import kotlin.math.abs

/** Render data takes the exact plugin-message byte path. This test needs neither Minecraft nor Redis. */
internal fun testPresetPictures() {
    val root = Path.of(System.getProperty("svo.match.examples"))
    val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    val config = json.decodeFromString<SvoVelocityConfig>(Files.readString(root.resolve("svo-velocity-config.json")))
    val source = PresetStore(root.resolve("presets"))
    val entries = source.read(config)
    source.install(entries)
    val ids = config.voting.presets
    val pool = PictureOffer.from(PublicFlow(config), entries)
    val slots = PictureWire.readCatalog(pool.manifest)
    check(slots.keys.toList() == ids && ids.size == 4)
    check(!String(pool.manifest).contains(".jpg"))
    check(pool.requested(byteArrayOf(2, 0)) == null)
    check(pool.requested(PictureWire.fetch(setOf("0".repeat(64)))) == null)
    check(pool.requested(PictureWire.fetch(setOf(slots.values.first().image(), "0".repeat(64)))) == null)
    check(slots.getValue(ids[0]).motion() == slots.getValue(ids[1]).motion())
    check(!slots.getValue(ids[0]).reverse() && slots.getValue(ids[1]).reverse())
    check(entries.getValue(ids[0]).clip === entries.getValue(ids[1]).clip)

    val disk = Files.createTempDirectory(Path.of("."), "pictures-")
    val cache = PictureCache(disk)
    val request = checkNotNull(cache.manifest(pool.manifest))
    val files = checkNotNull(pool.requested(request))
    check(files.size == ids.size + 2) // two shared camera paths in the current Trigger vote
    check(files.take(ids.size).map { it.hash() } == slots.values.map { it.image() })
    fun deliver(to: PictureCache, file: PresetPicture, damaged: Boolean = false) {
        for (offset in 0 until file.length() step PictureWire.CHUNK) {
            val packet = file.chunk(offset)
            check(packet.size <= PictureWire.MAX_PACKET)
            if (damaged && offset == 0) packet[packet.lastIndex] = (packet.last().toInt() xor 1).toByte()
            val done = to.accept(packet)
            check(done == (offset + PictureWire.CHUNK >= file.length()))
        }
    }
    fun fails(action: () -> Unit) = check(runCatching(action).isFailure)
    check(!cache.accept(files.first().chunk(PictureWire.CHUNK)))
    fails { deliver(cache, files.first(), true) }
    check(cache.images().isEmpty())
    fails { cache.accept(files.first().chunk(0).copyOf(50)) }
    files.forEach { deliver(cache, it) }
    check(cache.complete() && cache.images().keys == ids.toSet())
    check(cache.manifest(pool.manifest) == null)
    check(!cache.accept(files.first().chunk(0)))
    val one = cache.images().getValue(ids[0])
    val two = cache.images().getValue(ids[1])
    check(one.clip() === two.clip() && one.frame(0.0) === one.still())
    check(one.frame(.75) === two.frame(.25) && one.frame(1.0) === one.clip().at(1.0))
    val timing = HoverTrack()
    val duration = one.slot().durationMs()
    check(timing.sample(true, 0, duration) == 0.0)
    check(timing.sample(true, duration.toLong(), duration) == 1.0)
    check(timing.sample(true, 100000L, duration) == 1.0) // no looping or unsolicited return
    check(timing.sample(false, 100000L, duration) == 1.0)
    check(timing.sample(false, 100000L + duration, duration) == 0.0)
    val start = 200000L
    timing.sample(true, start, duration)
    val middle = start + duration / 2
    check(abs(timing.sample(false, middle, duration) - .5) < 1e-6)
    check(timing.position(middle+1) >= .5 && timing.position(middle + 100) < .5)
    check(timing.position(middle + duration) == 0.0)
    for (i in 0..500) check(timing.sample(i % 3 == 0, 300000L + 17 * i, duration) in 0.0..1.0)
    val id = ids[0]
    val first = files.first()
    val single = PictureWire.catalog(mapOf(id to PictureWire.Slot(first.hash())))
    check(cache.manifest(single) == null && cache.images().size == 1 && cache.images().getValue(id).clip() == null)
    val reconnect = PictureCache(disk)
    check(reconnect.manifest(pool.manifest) == null && reconnect.complete())
    val changed = PictureWire.catalog(mapOf(id to PictureWire.Slot(files[1].hash())))
    check(cache.manifest(changed) == null && cache.images().getValue(id).slot().image() == files[1].hash())
    Files.write(disk.resolve(first.hash()+".picture"), byteArrayOf(1,2))
    check(PictureWire.readFetch(cache.manifest(single)) == setOf(first.hash()))
    check(cache.images().isEmpty() && !cache.accept(files[1].chunk(0)))
    deliver(cache, first)
    check(cache.manifest(PictureWire.catalog(emptyMap())) == null && cache.images().isEmpty())
    println("PASS ${ids.size} server posters, ${files.size - ids.size} shared tracks (${one.clip().count()} frames), ${files.sumOf { it.length() }} bytes, " +
        "cache, reconnect, corruption, stale/partial/unauthorized chunks, hold, reverse and early reversal")

    val path = Files.createTempDirectory(Path.of("."), "presets-")
    val images = Files.createDirectories(path.resolve("images"))
    val photo = images.resolve("shared.jpg")
    fun replace(index: Int) = Files.copy(root.resolve("presets/images/${ids[index]}.jpg"), photo,
        StandardCopyOption.REPLACE_EXISTING)
    replace(0)
    val store = PresetStore(path)
    val cfg = config.copy(voting = config.voting.copy(presets = listOf("a", "b")))
    store.save("a", testPresets.getValue("a").copy(image = "shared.jpg"), false)
    store.save("b", testPresets.getValue("b").copy(image = "shared.jpg"), false)
    store.save("c", testPresets.getValue("c"), false)
    store.install(store.read(cfg))
    val frozen = store.entries
    check(store.read(cfg).getValue("a").picture === frozen.getValue("a").picture)
    check(frozen.getValue("a").picture === frozen.getValue("b").picture)
    val noImage = frozen.getValue("c").option("c")
    check(noImage.image == null && !json.encodeToString(noImage).contains("image"))
    check(json.decodeFromString<VoteOption>("""{"id":"c","name":"ctf","map":"flag","mode":"ctf","teams":2}""").image == null)
    val flow = PublicFlow(cfg)
    val player = PlayerId(UUID(0, 1))
    flow.manualOpen = true
    flow.ready.add(player)
    flow.openVote(0, frozen, testCatalog, true)
    val before = flow.state(player,1).options.first()
    check(before.image == first.hash() && !json.encodeToString(before).contains("shared.jpg"))
    replace(1)
    store.install(store.read(cfg))
    check(store.entries.getValue("a").picture?.hash() != before.image)
    check(PictureOffer.from(flow, store.entries).slots.getValue("a").image() == before.image)
    flow.closeVote(2, testCatalog, "a")
    flow.draft = flow.draft!!.copy(public = true)
    check(PictureOffer.from(flow, store.entries).slots.getValue("a").image() == before.image)
    val raw = json.encodeToString(flow.draft!!)
    check(!raw.contains(before.image) && raw.length < 5000)
    check(store.restore(json.decodeFromString<Draft>(raw))?.preset?.picture == store.entries.getValue("a").picture)
    flow.draft = flow.draft!!.copy(source = "manual", public = false)
    check("manual" !in PictureOffer.from(flow, store.entries).slots)
    flow.clear()
    check(PictureOffer.from(flow, store.entries).slots.getValue("a").image() == files[1].hash())

    for (bad in listOf("../test.jpg", "https://example.org/a.jpg", "C:\\bad.jpg", "sub/file.png", "missing.jpg")) {
        fails { store.save("bad", testPresets.getValue("a").copy(image = bad), false) }
        check(!Files.exists(path.resolve("bad.json")))
    }
    val stable = store.entries
    Files.write(photo, byteArrayOf(1,2,3))
    fails { store.install(store.read(cfg)) }
    check(store.entries === stable)
    val warnings = mutableListOf<String>()
    val boot = store.read(cfg) { warnings.add(it) }
    check(boot.keys == stable.keys && boot.getValue("a").picture == null && warnings.isNotEmpty())
    replace(1)
    store.save("copy", store.entries.getValue("a"), false)
    store.delete("copy", cfg)
    check(Files.isRegularFile(photo) && store.read(cfg).size == 3)
    println("PASS preset references, no filename on wire, private matches, atomic reload, frozen ballot, recovery, shared file survives delete")
}
