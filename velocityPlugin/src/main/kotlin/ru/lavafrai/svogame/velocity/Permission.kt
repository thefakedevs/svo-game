package ru.lavafrai.svogame.velocity

import com.velocitypowered.api.command.CommandSource
import com.velocitypowered.api.proxy.Player
import net.luckperms.api.LuckPerms
import net.luckperms.api.LuckPermsProvider

object Permission {
    const val TAG = "svogame"
    private const val TEAM = "team"

    val ADMIN = PermissionNode("admin", null)
    val TRUSTED_PLAYER = PermissionNode("trusted", null)
    val TEAM_MANAGE = PermissionNode("$TEAM.manage", listOf(ADMIN))
    val TEAM_MANAGE_SELF = PermissionNode("$TEAM.self", listOf(TEAM_MANAGE, TRUSTED_PLAYER))
}

class PermissionNode(
        val name: String,
        val parent: List<PermissionNode>?,
)

fun CommandSource.hasAnyPermission(permission: PermissionNode): Boolean {
    val fullPermission = "${Permission.TAG}.${permission.name}"

    if (this is Player) {
        try {
            val luckPerms: LuckPerms = LuckPermsProvider.get()
            val user = luckPerms.userManager.getUser(this.uniqueId)
            if (user != null) {
                val permissionData = user.cachedData.permissionData
                if (permissionData.checkPermission(fullPermission).asBoolean()) {
                    return true
                }
                // Проверяем родительские права
                permission.parent?.forEach { parentPerm ->
                    if (this.hasAnyPermission(parentPerm)) {
                        return true
                    }
                }
                return false
            }
        } catch (e: IllegalStateException) {
            // LuckPerms не загружен, используем стандартную проверку Velocity
        }
    }

    // Fallback на стандартную проверку Velocity
    if (this.hasPermission(fullPermission)) {
        return true
    }
    permission.parent?.forEach {
        if (this.hasAnyPermission(it)) {
            return true
        }
    }
    return false
}
