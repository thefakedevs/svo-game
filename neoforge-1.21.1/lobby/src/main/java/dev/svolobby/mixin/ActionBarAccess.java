package dev.svolobby.mixin;

import net.minecraft.client.gui.Gui;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// The client exposes setOverlayMessage but no public way to tell who owns the slot.
@Mixin(value=Gui.class,remap=false)
public interface ActionBarAccess {
 @Accessor(value="overlayMessageString",remap=false) Component svolobby$current();
 @Accessor(value="overlayMessageTime",remap=false) int svolobby$remaining();
 @Accessor(value="overlayMessageTime",remap=false) void svolobby$remaining(int ticks);
}
