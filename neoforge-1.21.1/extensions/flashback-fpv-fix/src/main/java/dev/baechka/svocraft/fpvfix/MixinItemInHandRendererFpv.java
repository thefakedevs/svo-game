package dev.baechka.svocraft.fpvfix;

import com.mojang.blaze3d.vertex.PoseStack;
import com.moulberry.flashback.Flashback;
import com.tacz.guns.api.client.animation.statemachine.LuaAnimationStateMachine;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.client.renderer.item.GunItemRendererWrapper;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.client.ClientHooks;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Restores first-person item rendering while spectating a Flashback replay. */
@Mixin(ItemInHandRenderer.class)
public class MixinItemInHandRendererFpv {
    @Unique
    private LuaAnimationStateMachine<?> svocraft$lastMachine;
    @Unique
    private UUID svocraft$lastPlayerId;

    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void svocraft$renderSpectatedHand(
            AbstractClientPlayer player,
            float partialTicks,
            float pitch,
            InteractionHand hand,
            float swingProgress,
            ItemStack stack,
            float equippedProgress,
            PoseStack poseStack,
            MultiBufferSource buffer,
            int combinedLight,
            CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!Flashback.isInReplay()
                || !(minecraft.getCameraEntity() instanceof AbstractClientPlayer)
                || minecraft.getCameraEntity() == minecraft.player) {
            this.svocraft$reset();
            return;
        }
        if (hand == InteractionHand.MAIN_HAND && !(stack.getItem() instanceof IGun)) {
            this.svocraft$reset();
        }
        if (stack.getItem() instanceof IGun) {
            BlockEntityWithoutLevelRenderer customRenderer = IClientItemExtensions.of(stack.getItem()).getCustomRenderer();
            if (customRenderer instanceof GunItemRendererWrapper renderer) {
                LuaAnimationStateMachine<?> machine = renderer.getStateMachine(stack);
                UUID playerId = player.getUUID();
                if (machine != this.svocraft$lastMachine
                        || !playerId.equals(this.svocraft$lastPlayerId)
                        || renderer.needReInit(stack)) {
                    renderer.tryInit(stack, player, partialTicks);
                    this.svocraft$lastMachine = machine;
                    this.svocraft$lastPlayerId = playerId;
                }
                renderer.renderFirstPerson(
                        minecraft.player,
                        stack,
                        hand == InteractionHand.MAIN_HAND
                                ? ItemDisplayContext.FIRST_PERSON_RIGHT_HAND
                                : ItemDisplayContext.FIRST_PERSON_LEFT_HAND,
                        poseStack, buffer, combinedLight, partialTicks);
                ci.cancel();
                return;
            }
        }
        if (ClientHooks.renderSpecificFirstPersonHand(
                hand, poseStack, buffer, combinedLight, partialTicks, pitch, swingProgress, equippedProgress, stack)) {
            ci.cancel();
        }
    }

    @Unique
    private void svocraft$reset() {
        this.svocraft$lastMachine = null;
        this.svocraft$lastPlayerId = null;
    }
}
