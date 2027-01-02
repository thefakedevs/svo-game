package ru.lavafrai.svocraft.entryprobe.mixin;

import java.time.LocalTime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import ru.lavafrai.svocraft.entryprobe.PanoramaProbe;

@Mixin(targets = "ru.lavafrai.svocraft.entry.PanoramaCycle", remap = false)
abstract class PanoramaClockProbe {
    @Redirect(method = "select", at = @At(value = "INVOKE", target = "Ljava/time/LocalTime;now()Ljava/time/LocalTime;"))
    private static LocalTime entryprobe$clock() {
        return PanoramaProbe.enabled() ? PanoramaProbe.time() : LocalTime.now();
    }
}
