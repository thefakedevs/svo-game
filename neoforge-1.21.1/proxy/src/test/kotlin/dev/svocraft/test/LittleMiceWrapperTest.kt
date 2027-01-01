package dev.svocraft.test

import com.velocitypowered.api.plugin.PluginContainer
import com.velocitypowered.api.plugin.PluginManager
import com.velocitypowered.api.proxy.ProxyServer
import kotlinx.coroutines.runBlocking
import ru.lavafrai.svogame.velocity.report.LittleMiceReportCheckRequester
import ru.lavafrai.svogame.velocity.report.ReportCheckStatus
import java.lang.reflect.Proxy
import java.util.Optional
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicInteger

class FakeLittleMiceController {
    val calls = AtomicInteger()
    @Volatile var result: Map<String, String> = emptyMap()

    fun requestReportCheck(playerUuid: String): CompletableFuture<Map<String, String>> {
        calls.incrementAndGet()
        return CompletableFuture.completedFuture(result)
    }
}

private fun defaultValue(type: Class<*>): Any? = when (type) {
    java.lang.Boolean.TYPE -> false
    java.lang.Integer.TYPE -> 0
    java.lang.Long.TYPE -> 0L
    java.lang.Double.TYPE -> 0.0
    java.lang.Float.TYPE -> 0.0f
    java.lang.Short.TYPE -> 0.toShort()
    java.lang.Byte.TYPE -> 0.toByte()
    java.lang.Character.TYPE -> 0.toChar()
    else -> null
}

@Suppress("UNCHECKED_CAST")
private fun <T> interfaceProxy(type: Class<T>, handler: (String, Array<out Any?>) -> Any?): T =
    Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { instance, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(instance)
            "equals" -> instance === args?.firstOrNull()
            "toString" -> "synthetic/${type.simpleName}"
            else -> handler(method.name, args ?: emptyArray()) ?: defaultValue(method.returnType)
        }
    } as T

private fun proxyWithController(controller: Any?): ProxyServer {
    val container = controller?.let { instance ->
        interfaceProxy(PluginContainer::class.java) { method, _ ->
            if (method == "getInstance") Optional.of(instance) else null
        }
    }
    val manager = interfaceProxy(PluginManager::class.java) { method, args ->
        if (method == "getPlugin") {
            check(args.firstOrNull() == "littlemicecontroller")
            Optional.ofNullable(container)
        } else null
    }
    return interfaceProxy(ProxyServer::class.java) { method, _ ->
        if (method == "getPluginManager") manager else null
    }
}

internal fun testLittleMiceWrapper() {
    val absent = LittleMiceReportCheckRequester(proxyWithController(null))
    val absentResult = runBlocking { absent.request(syntheticReporterId) }
    check(absentResult.status == ReportCheckStatus.CONTROLLER_ABSENT) { absentResult }
    check(absentResult.checkId == null)

    val controller = FakeLittleMiceController()
    val present = LittleMiceReportCheckRequester(proxyWithController(controller))
    controller.result = mapOf(
        "apiVersion" to "1",
        "status" to "ACCEPTED",
        "playerUuid" to syntheticReporterId.toString(),
        "checkId" to syntheticReporterCheckId.toString(),
        "message" to "synthetic accepted",
    )
    val accepted = runBlocking { present.request(syntheticReporterId) }
    check(accepted.status == ReportCheckStatus.ACCEPTED) { accepted }
    check(accepted.checkId == syntheticReporterCheckId)

    controller.result = mapOf(
        "apiVersion" to "1",
        "status" to "SEND_FAILED",
        "playerUuid" to syntheticReporterId.toString(),
        "checkId" to syntheticReporterCheckId.toString(),
        "message" to "synthetic send failure",
    )
    val failed = runBlocking { present.request(syntheticReporterId) }
    check(failed.status == ReportCheckStatus.SEND_FAILED && failed.checkId == syntheticReporterCheckId)

    controller.result = mapOf(
        "apiVersion" to "1",
        "status" to "BUSY",
        "playerUuid" to syntheticReporterId.toString(),
        "message" to "synthetic busy",
    )
    val busy = runBlocking { present.request(syntheticReporterId) }
    check(busy.status == ReportCheckStatus.BUSY && busy.checkId == null)

    controller.result = mapOf(
        "apiVersion" to "1",
        "status" to "ACCEPTED",
        "playerUuid" to syntheticReportedId.toString(),
        "checkId" to syntheticReportedCheckId.toString(),
        "message" to "wrong player",
    )
    val mismatch = runBlocking { present.request(syntheticReporterId) }
    check(mismatch.status == ReportCheckStatus.PROTOCOL_ERROR && mismatch.checkId == null)
    check(controller.calls.get() == 4)
    println("PASS actual LittleMice API wrapper presence, absence, exact IDs, BUSY and mismatch")
}
