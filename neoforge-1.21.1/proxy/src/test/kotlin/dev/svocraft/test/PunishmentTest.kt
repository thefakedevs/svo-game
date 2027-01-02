package dev.svocraft.test

import kotlinx.coroutines.runBlocking
import ru.lavafrai.svogame.velocity.report.PunishmentJob
import ru.lavafrai.svogame.velocity.report.PunishmentReceipt
import ru.lavafrai.svogame.velocity.report.issue
import space.arim.libertybans.api.*
import space.arim.libertybans.api.punish.*
import space.arim.omnibus.util.concurrent.impl.IndifferentFactoryOfTheFuture
import java.lang.reflect.Proxy
import java.time.Duration
import java.util.Optional
import java.util.UUID

private inline fun <reified T> stub(crossinline call: (String, Any?) -> Any): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        call(method.name, args?.firstOrNull())
    } as T

internal fun testPunishmentApi() = runBlocking {
    val player = UUID.randomUUID()
    val job = PunishmentJob(UUID.randomUUID().toString(), UUID.randomUUID().toString(),
        player.toString(), "ban", "1d", "Проверка")
    val fields = mutableMapOf<String, Any>()
    var accepted = true
    val punishment = stub<Punishment> { name, _ -> check(name == "getIdentifier"); 123L }
    val draft = stub<DraftPunishment> { name, _ ->
        check(name == "enactPunishment")
        IndifferentFactoryOfTheFuture().completedStage(if (accepted) Optional.of(punishment) else Optional.empty())
    }
    lateinit var builder: DraftPunishmentBuilder
    builder = stub { name, value ->
        if (name == "build") draft else {
            fields[name] = requireNotNull(value)
            builder
        }
    }
    val drafter = stub<PunishmentDrafter> { name, _ -> check(name == "draftBuilder"); builder }
    val api = stub<LibertyBans> { name, _ -> check(name == "getDrafter"); drafter }
    for (action in listOf("ban", "mute", "warn")) {
        check(issue(api, job.copy(action = action)) == PunishmentReceipt("APPLIED", "123"))
        check(fields["type"] == PunishmentType.valueOf(action.uppercase()))
        check(fields["operator"] == ConsoleOperator.INSTANCE)
        check(fields["victim"] == PlayerVictim.of(player))
        check(fields["duration"] == Duration.ofDays(1))
        check(fields["reason"].toString().endsWith(job.reason))
    }
    check(issue(api, job.copy(reportId = null)) == PunishmentReceipt("APPLIED", "123"))
    check(fields["reason"] == job.reason)
    accepted = false
    check(issue(api, job.copy(duration = "permanent")) == PunishmentReceipt("REJECTED"))
    check(fields["duration"] == Duration.ZERO)
    println("PASS LibertyBans draft, UUID, duration, confirmed ID and rejection")
}

fun main() {
    testReportHttpClient()
    testPunishmentApi()
}
