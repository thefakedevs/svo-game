package ru.lavafrai.svogame.shared.redis

object RedisPaths {
    /** JSON [ru.lavafrai.svogame.shared.models.duel.DuelPitRegionConfig], пишет прокси, читает лобби-мод. */
    const val DUEL_PIT_REGION_KEY = "svo:duel:pit:region"
    /** JSON [ru.lavafrai.svogame.shared.models.duel.DuelLeaderboardWorldConfig] — позиция и вкл/выкл голограммы. */
    const val DUEL_LEADERBOARD_CONFIG_KEY = "svo:duel:leaderboard:config"
    /** JSON [ru.lavafrai.svogame.shared.models.duel.DuelLeaderboardSnapshot] — топ по винрейту с прокси. */
    const val DUEL_LEADERBOARD_SNAPSHOT_KEY = "svo:duel:leaderboard:snapshot"
    /** Периодический снимок UUID в ямке (JSON [ru.lavafrai.svogame.shared.models.duel.DuelPitSnapshot]). */
    const val DUEL_PIT_SNAPSHOT_CHANNEL = "svo:duel:pit:snapshot"
    /** Результат матча для лидерборда на прокси. */
    const val DUEL_MATCH_RESULT_CHANNEL = "svo:duel:match:result"
    /**
     * Прокси ставит `SETEX key 120 1` перед отправкой игрока на лобби; лобби-мод удаляет ключ и телепортирует на спавн overworld.
     * Ключ: префикс + строка UUID без скобок.
     */
    const val DUEL_LOBBY_SPAWN_TELEPORT_PREFIX = "svo:duel:lobby_spawn_teleport:"

    const val PREGAME_WIPE_REQUEST_CHANNEL = "svo:game:request:pregame_wipe"
    const val PREGAME_WIPE_RESPONSE_CHANNEL = "svo:game:response:pregame_wipe"
    const val PREPARE_GAME_REQUEST_CHANNEL = "svo:game:request:pregame_request"
    const val PREPARE_GAME_RESPONSE_CHANNEL = "svo:game:response:pregame_request"
    const val ADD_PLAYER_REQUEST_CHANNEL = "svo:game:request:add_player"
    const val ADD_PLAYER_RESPONSE_CHANNEL = "svo:game:response:add_player"
    const val EDIT_STOP_REQUEST_CHANNEL = "svo:game:request:edit_stop"
    const val EDIT_STOP_RESPONSE_CHANNEL = "svo:game:response:edit_stop"
    const val GAME_FINISHED_CHANNEL = "svo:game:event:game_finished"
    const val SERVER_STATE_PATH = "svo:game:state"
    const val EVENT_SERVER_CAPABILITIES_KEY = "svo:game:event_server:capabilities"
}
