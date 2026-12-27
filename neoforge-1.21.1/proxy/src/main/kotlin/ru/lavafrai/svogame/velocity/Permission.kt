package ru.lavafrai.svogame.velocity

import com.velocitypowered.api.command.CommandSource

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

    // Velocity delegates to its installed permission provider, including LuckPerms.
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
