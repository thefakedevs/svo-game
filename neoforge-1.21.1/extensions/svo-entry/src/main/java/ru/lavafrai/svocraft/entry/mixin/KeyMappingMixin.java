package ru.lavafrai.svocraft.entry.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.settings.KeyModifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import ru.lavafrai.svocraft.entry.DefaultControls;

/** The Controls screen and its Reset buttons read these two values directly. */
@Mixin(value = KeyMapping.class, remap = false)
abstract class KeyMappingMixin implements DefaultControls.PresetKey {
    @Shadow @Final @Mutable private InputConstants.Key defaultKey;
    @Shadow private KeyModifier keyModifierDefault;

    @Override public void svoentry$setDefault(InputConstants.Key key, KeyModifier modifier) {
        defaultKey = key;
        keyModifierDefault = modifier;
    }
}
