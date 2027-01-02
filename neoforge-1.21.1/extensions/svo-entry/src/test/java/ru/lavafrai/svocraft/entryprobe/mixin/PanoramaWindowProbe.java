package ru.lavafrai.svocraft.entryprobe.mixin;

import com.mojang.blaze3d.platform.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.lavafrai.svocraft.entryprobe.PanoramaProbe;

/** The panorama test uses an inactive desktop and creates its window without local focus. */
@Mixin(value = Window.class, remap = false)
abstract class PanoramaWindowProbe {
    @Inject(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/fml/loading/ImmediateWindowHandler;setupMinecraftWindow(Ljava/util/function/IntSupplier;Ljava/util/function/IntSupplier;Ljava/util/function/Supplier;Ljava/util/function/LongSupplier;)J"))
    private void entryprobe$noFocus(CallbackInfo ci) throws ReflectiveOperationException {
        if (!PanoramaProbe.enabled()) return;
        var glfw = Class.forName("org.lwjgl.glfw.GLFW");
        var hint = glfw.getMethod("glfwWindowHint", int.class, int.class);
        hint.invoke(null, glfw.getField("GLFW_FOCUSED").getInt(null), 0);
        hint.invoke(null, glfw.getField("GLFW_FOCUS_ON_SHOW").getInt(null), 0);
    }
}
