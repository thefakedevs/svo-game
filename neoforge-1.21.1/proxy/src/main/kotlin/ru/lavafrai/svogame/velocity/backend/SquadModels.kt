package ru.lavafrai.svogame.velocity.backend

import kotlinx.serialization.Serializable

@Serializable
data class SquadByUsersRequest(
    val userIds: List<String>,
)

@Serializable
data class SquadByUsersResponse(
    val squad: SquadDto,
    val matchedUsers: List<SquadUserDto> = emptyList(),
)

@Serializable
data class SquadDto(
    val id: String,
    val name: String,
    val leaderUserId: String,
    val memberCount: Int,
    val maxMembers: Int,
    val imageUrl: String? = null,
    val isRestricted: Boolean = false,
    val restrictionReason: String? = null,
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

@Serializable
data class SquadUserDto(
    val id: String,
    val username: String,
    val avatarUrl: String? = null,
)
