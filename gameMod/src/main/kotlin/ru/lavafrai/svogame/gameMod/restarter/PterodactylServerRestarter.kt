package ru.lavafrai.svogame.gameMod.restarter

import com.mojang.logging.LogUtils
import net.minecraft.server.MinecraftServer
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.server.ServerStoppedEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import ru.lavafrai.svogame.gameMod.config.ServerConfig
import java.net.MalformedURLException
import java.net.URL

class PterodactylServerRestarter(
    val config: ServerConfig,
    val server: MinecraftServer,
): ServerRestarter {
    val protocol: String
    val host: String
    val port: Int
    val user: String
    val password: String

    val httpClient = OkHttpClient()
    val logger = LogUtils.getLogger()

    init {
        val url = try {
            URL(config.restartParam)
        } catch (e: MalformedURLException) {
            throw IllegalArgumentException("Invalid URL in restart param: ${config.restartParam}", e)
        }
        if (url.protocol != "http" && url.protocol != "https") {
            throw IllegalArgumentException("Restart param must be a valid HTTP or HTTPS URL")
        }
        protocol = url.protocol
        host = url.host
        port = if (url.port == -1) {
            url.defaultPort.also { if (it == -1) throw IllegalArgumentException("URL must specify a port or use a standard HTTP/HTTPS port") }
        } else {
            url.port
        }
        val userInfo = url.userInfo ?: throw IllegalArgumentException("URL must contain user info in the format user:password")
        val userParts = userInfo.split(":", limit = 2)
        if (userParts.size != 2 || userParts[0].isEmpty() || userParts[1].isEmpty()) {
            throw IllegalArgumentException("User info must be in the format user:password")
        }
        user = userParts[0].replace("<at>", "@")
        password = userParts[1].replace("<at>", "@")

        MinecraftForge.EVENT_BUS.register(this)
    }

    override fun requestRestart() {
        val authBody = "{\"user\":\"$user\",\"password\":\"$password\",\"g-recaptcha-response\":\"\"}"
        val requestBody = authBody.toRequestBody("application/json".toMediaTypeOrNull())
        val request = Request.Builder()
            .url("$protocol://$host:$port/auth/login")
            .post(requestBody)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("Unexpected code $response")
            }
            val responseBody = response.body.string()
            logger.info("Authentication response: $responseBody")
        }
    }

    @SubscribeEvent
    fun onServerStopped(event: ServerStoppedEvent) {

    }

     companion object {
        val JSON: MediaType = "application/json".toMediaTypeOrNull()!!
     }
}