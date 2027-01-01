package ru.lavafrai.svogame.shared.redis

object RedisPaths {
    const val LOBBY_REQUEST = "svo:lobby:v1:request"
    const val LOBBY_RESPONSE = "svo:lobby:v1:response"
    const val PROXY_SESSION = "svo:proxy:v1:session"
    const val MATCH_CONTROL = "svo:match:v1:control"
    const val EDIT_REQUEST = "svo:map:v1:edit"
    const val LAST_EDIT = "svo:map:v1:last_result"
    const val EDIT_RESPONSE = "svo:map:v1:result"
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
    const val CANCEL_TRIGGER_REQUEST = "svo:game:request:cancel_trigger"
    const val CANCEL_TRIGGER_RESPONSE = "svo:game:response:cancel_trigger"
    fun reply(topic: String, id: String?) = if (id == null) topic else "$topic:$id"

    const val ADD_PLAYER_REQUEST_CHANNEL = "svo:game:request:add_player"
    const val ADD_PLAYER_RESPONSE_CHANNEL = "svo:game:response:add_player"
    const val EDIT_STOP_REQUEST_CHANNEL = "svo:game:request:edit_stop"
    const val EDIT_STOP_RESPONSE_CHANNEL = "svo:game:response:edit_stop"
    const val REPORT_RECORDING_CAPTURE_REQUEST = "svo:game:request:report_recording_capture:v1"
    const val REPORT_RECORDING_CAPTURE_RESPONSE = "svo:game:response:report_recording_capture:v1"
    const val REPORT_RECORDING_MARK_REQUEST = "svo:game:request:report_recording_mark:v1"
    const val REPORT_RECORDING_MARK_RESPONSE = "svo:game:response:report_recording_mark:v1"
    const val REPORT_RECORDING_EXPORT_REQUEST = "svo:game:request:report_recording_export:v1"
    const val REPORT_RECORDING_EXPORT_RESPONSE = "svo:game:response:report_recording_export:v1"
    const val GAME_FINISHED_CHANNEL = "svo:game:event:game_finished"
    const val TRIGGER_ROSTER_CHANGED = "svo:game:event:trigger_roster_changed"
    const val VOICE_SQUADS = "svo:voice:v1:squads"
    const val LAST_TRIGGER_RESULT = "svo:game:trigger:last_result"
    const val SERVER_STATE_PATH = "svo:game:state"
    const val EVENT_SERVER_CAPABILITIES_KEY = "svo:game:event_server:capabilities"
}
