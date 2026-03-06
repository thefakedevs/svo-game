package ru.lavafrai.svogame.shared.redis

object RedisPaths {
    const val PREGAME_WIPE_REQUEST_CHANNEL = "svo:game:request:pregame_wipe"
    const val PREGAME_WIPE_RESPONSE_CHANNEL = "svo:game:response:pregame_wipe"
    const val PREPARE_GAME_REQUEST_CHANNEL = "svo:game:request:pregame_request"
    const val PREPARE_GAME_RESPONSE_CHANNEL = "svo:game:response:pregame_request"
    const val ADD_PLAYER_REQUEST_CHANNEL = "svo:game:request:add_player"
    const val ADD_PLAYER_RESPONSE_CHANNEL = "svo:game:response:add_player"
    const val GAME_FINISHED_CHANNEL = "svo:game:event:game_finished"
    const val SERVER_STATE_PATH = "svo:game:state"
}