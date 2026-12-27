package dev.svocraft.testflames;

import dev.krutlexik.skyfront.entity.ShahedEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

@Mod("svotestflames")
public class Flames {
    private int ticks;
    private ShahedEntity object;
    public Flames() {
        if (Boolean.getBoolean("svo.detectorTest")) new DetectorProbe();
        if (!Boolean.getBoolean("svo.flameTest")) return;
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener(this::focus);
    }
    private void focus(ClientTickEvent.Post event) {
        Minecraft client=Minecraft.getInstance();
        if (client.player!=null && client.hasSingleplayerServer() && client.isDemo() && client.screen!=null
                && client.screen.getClass().getSimpleName().equals("DemoIntroScreen")) client.setScreen(null);
    }
    private void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p.server.isDedicatedServer()
            || !p.getGameProfile().getName().equals("SvoPackDemo")) return;
        int n=++ticks;
        if (n==15) p.connection.teleport(0.5,-60.0,0.5,0f,0f);
        if (n==55 || n==125) {
            var type=BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse("skyfront:flamingo_missile"));
            object=(ShahedEntity)type.create(p.serverLevel());
            object.seatOnRail(new Vec3(0.5,-57.3,12.5), 90f,17.5f,4.493333333333333);
            System.out.println("SVO-FX spawn="+p.serverLevel().addFreshEntity(object));
        }
        if (n==65 || n==135) {
            object.launchFromGround(new int[]{180,12},100,"low");
            System.out.println("SVO-FX launch "+n);
        }
        if (n==107 || n==177) object.discard();
        if (n==190) System.out.println("SVO-FX finished");
    }
}
