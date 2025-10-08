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
    if (this.hasPermission("${Permission.TAG}.${permission.name}")) {
        return true
    }
    permission.parent?.forEach {
        if (this.hasAnyPermission(it)) {
            return true
        }
    }
    return false
}