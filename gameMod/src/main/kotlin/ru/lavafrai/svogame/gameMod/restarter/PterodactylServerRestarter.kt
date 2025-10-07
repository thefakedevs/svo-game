package ru.lavafrai.svogame.gameMod.restarter

import com.mojang.logging.LogUtils
import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.runBlocking
import net.minecraft.server.MinecraftServer
import net.minecraftforge.common.MinecraftForge
import net.minecraftforge.event.server.ServerStoppedEvent
import net.minecraftforge.eventbus.api.SubscribeEvent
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
    val cookies: MutableMap<String, String> = mutableMapOf()

    private val httpClient = HttpClient(CIO) {
        expectSuccess = true
        install(DefaultRequest) {

        }
    }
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
        val authBody = """{"user":"$user","password":"$password","g-recaptcha-response":""}"""
        val url = "$protocol://$host:$port/auth/login"

        runBlocking {
            get_csrf_cookie()
            try {
                val response = httpClient.post(url) {
                    contentType(ContentType.Application.Json)
                    setBody(authBody)
                    cookies.putAll(cookies)
                }
                val responseBody = response.bodyAsText()
                logger.info("Authentication response: $responseBody")
            } catch (e: ResponseException) {
                throw Exception("Unexpected status ${e.response.status}: ${e.message}", e)
            }
        }
    }

    suspend fun get_csrf_cookie() {
        val url = "$protocol://$host:$port/sanctum/csrf-cookie"
        try {
            val response = httpClient.get(url) {
                headers {
                    append("Referer", "$protocol://$host/auth/login")
                }
            }
            val cookies = response.headers.getAll("Set-Cookie") ?: emptyList()
            val csrfCookie = cookies.find { it.startsWith("XSRF-TOKEN=") }
                ?: throw Exception("CSRF cookie not found in response")
            val csrfToken = csrfCookie.substringAfter("XSRF-TOKEN=").substringBefore(";")
            this.cookies["XSRF-TOKEN"] = csrfToken
        } catch (e: ResponseException) {
            throw Exception("Unexpected status ${e.response.status}: ${e.message}", e)
        }
    }

    @SubscribeEvent
    fun onServerStopped(event: ServerStoppedEvent) {
        try {
            httpClient.close()
        } catch (_: Exception) {
            // ignore
        }
    }
}