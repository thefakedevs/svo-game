package ru.lavafrai.svogame.runtime

import net.minecraftforge.fml.common.Mod
import org.slf4j.LoggerFactory

@Mod("svoruntime")
class RuntimeLibsMod {
    private val log = LoggerFactory.getLogger("svoruntime")
    init {
        log.info("RuntimeLibsMod loaded — libraries should be available to dependent mods.")
    }
}