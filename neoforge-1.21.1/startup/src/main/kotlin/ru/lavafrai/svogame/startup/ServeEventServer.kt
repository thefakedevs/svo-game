package ru.lavafrai.svogame.startup

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/** Java-only panels pass "nogui" after the jar arguments. The game inherits the panel console. */
internal fun serveEventServer(root: Path, prepare: () -> Unit) {
    val executable = if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java"
    val java = Path.of(System.getProperty("java.home"), "bin", executable)
    val options = root.resolve("neoforge_args.txt")
    require(Files.isRegularFile(options)) { "Missing neoforge_args.txt" }
    val monitor = Any()
    var child: Process? = null
    var stopping = false
    Runtime.getRuntime().addShutdownHook(Thread({
        val running = synchronized(monitor) {
            stopping = true
            child
        }
        if (running?.isAlive == true) {
            running.destroy()
            running.waitFor(archiveSettings().stopTimeoutSeconds.toLong(), TimeUnit.SECONDS)
        }
    }, "svo-server-stop"))
    do {
        prepare()
        val process = synchronized(monitor) {
            if (stopping) return
            ProcessBuilder(java.toString(), "@neoforge_args.txt", "nogui")
                .directory(root.toFile()).inheritIO().start().also { child = it }
        }
        val result = process.waitFor()
        synchronized(monitor) {
            child = null
            if (stopping) return
        }
        // A crash must remain visible to the hosting panel. A manual stop must stay stopped.
        if (result != 0) exitProcess(result)
    } while (pendingWipe() != null || pendingEdit())
}
