package ru.lavafrai.svogame.velocity.report

import com.velocitypowered.api.proxy.ProxyServer
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeoutOrNull
import net.luckperms.api.LuckPermsProvider
import java.util.UUID

internal class VelocityReportPlayerDirectory(private val server: ProxyServer) : ReportPlayerDirectory {
    override fun findByUsername(username: String): ReportPlayer? = server.allPlayers
        .filter { it.username.equals(username, ignoreCase = true) }
        .singleOrNull()
        ?.let { ReportPlayer(it.uniqueId, it.username) }

    override fun findByUuid(uuid: UUID): ReportPlayer? = server.getPlayer(uuid).orElse(null)
        ?.let { ReportPlayer(it.uniqueId, it.username) }
}

/**
 * Delays linking LuckPerms classes until the first check, so the report command remains loadable
 * without the optional plugin. Any absence, timeout or loading failure reaches ReportService as an
 * error and therefore fails closed instead of being treated as a confirmed non-admin.
 */
internal fun createLuckPermsRoleChecker(): ReportRoleChecker = object : ReportRoleChecker {
    private val delegate = lazy(LazyThreadSafetyMode.SYNCHRONIZED) { LuckPermsReportRoleChecker() }

    override suspend fun hasGroup(uuid: UUID, group: String): Boolean =
        delegate.value.hasGroup(uuid, group)
}

private class LuckPermsReportRoleChecker : ReportRoleChecker {
    override suspend fun hasGroup(uuid: UUID, group: String): Boolean {
        val api = LuckPermsProvider.get()
        val user = withTimeoutOrNull(ROLE_LOAD_TIMEOUT_MILLIS) {
            api.userManager.loadUser(uuid).await()
        } ?: throw IllegalStateException("LuckPerms user loading timed out")
        if (user.primaryGroup.equals(group, ignoreCase = true)) return true
        return user.getInheritedGroups(user.queryOptions).any { it.name.equals(group, ignoreCase = true) }
    }

    private companion object {
        const val ROLE_LOAD_TIMEOUT_MILLIS = 10_000L
    }
}
