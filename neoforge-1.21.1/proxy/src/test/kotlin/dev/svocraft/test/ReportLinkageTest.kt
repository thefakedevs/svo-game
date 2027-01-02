package dev.svocraft.test

import kotlinx.coroutines.runBlocking
import ru.lavafrai.svogame.velocity.report.createLuckPermsRoleChecker
import java.util.UUID

/** Run by proxy/build.py with the LuckPerms API jar deliberately removed from the classpath. */
fun main() {
    // Factory creation itself must be safe when the optional plugin/API is absent.
    val roles = createLuckPermsRoleChecker()
    val failure = try {
        runBlocking { roles.hasGroup(UUID(0L, 1L), "admin") }
        null
    } catch (e: Exception) {
        e
    } catch (e: LinkageError) {
        e
    }
    check(failure != null) { "LuckPerms was unexpectedly available in the isolated linkage test" }
    println("PASS report role check fails closed without LuckPerms API/provider")
}
