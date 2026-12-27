package dev.svocraft.test;
import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.data.gun.ShootParameters;
import com.atsuishio.superbwarfare.item.gun.GunItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import java.nio.file.*;
import java.util.*;

@Mod("svotestmcsp")
public final class Audit {
    private static volatile boolean started,ready,done;
    private static volatile int stage, index, ticks, acknowledged;
    private static final Map<Integer,Integer> frames=new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile List<Entity> targets=List.of();
    private static volatile ResourceLocation gun;
    private static List<ResourceLocation> ids,guns;
    private static int clock;
    private static boolean shot;
    private static volatile int extraCapture;
    private static final String[] ITEMS={"blu_43_mine","claymore_mine","tm_62","ptkm_1r","c4_bomb","mortar_deployer","hand_grenade","rgo_grenade","m18_smoke_grenade","flamingo_missile","shahed","jet_shahed"};
    private static Entity air;
    private static List<String> added=new ArrayList<>();
    private static final Set<String> sources=Set.of("mcsp","superbwarfare","skyfront");
    public Audit(){
        NeoForge.EVENT_BUS.addListener(this::client);
        NeoForge.EVENT_BUS.addListener(this::server);
        NeoForge.EVENT_BUS.addListener(this::joined);
    }
    public static void draw(Entity e){if(ready) frames.merge(e.getId(),1,Integer::sum);}
    private void joined(EntityJoinLevelEvent e) {
        if (shot && !e.getLevel().isClientSide()) added.add(String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(e.getEntity().getType())));
    }
    private void client(ClientTickEvent.Post event){
        Minecraft mc=Minecraft.getInstance();
        if (!mc.isDemo()) return;
        if(!started && mc.screen instanceof TitleScreen && mc.getOverlay()==null){
            started=true;
            mc.createWorldOpenFlows().createFreshLevel("Fleet-"+System.currentTimeMillis(),MinecraftServer.DEMO_SETTINGS,
               new WorldOptions(42L,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions(),mc.screen);
            return;
        }
        if(!started||!mc.hasSingleplayerServer()||mc.level==null||mc.player==null) return;
        if(mc.screen!=null && mc.screen.getClass().getSimpleName().equals("DemoIntroScreen"))mc.setScreen(null);
        if(mc.screen!=null||mc.getOverlay()!=null)return;
        mc.getToasts().clear();
        mc.options.hideGui=true;
        ready=true;
        if(done){System.out.println("MCSP DONE all");mc.stop();return;}
        if(extraCapture>0){capture(mc,ITEMS[extraCapture-1]);extraCapture=0;}
        if(acknowledged==stage||ticks<11)return;
        if(gun==null){
            for(var entity:targets)if(frames.getOrDefault(entity.getId(),0)<6&&ticks<35)return;
            var name="row-"+stage;
            for(var e:targets){
                int f=frames.getOrDefault(e.getId(),0);
                String id=BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
                System.out.println("MCSP MODEL "+id+" frames="+f+" ticks="+e.tickCount+" removed="+e.isRemoved()+" row="+stage);
            }
            capture(mc,name);
        } else {
            var held=BuiltInRegistries.ITEM.getKey(mc.player.getMainHandItem().getItem());
            if(!held.equals(gun)&&ticks<35)return;
            System.out.println("MCSP HELD "+held+" expected="+gun);
            capture(mc,"gun-"+gun.getPath());
        }
        acknowledged=stage;
    }
    private void capture(Minecraft mc,String name){
        try(var img=Screenshot.takeScreenshot(mc.getMainRenderTarget())){img.writeToFile(Path.of(name+".png"));}
        catch(Exception ex){throw new RuntimeException(ex);}
    }
    private void server(ServerTickEvent.Post event){
        if(!ready||event.getServer().isDedicatedServer())return;
        var p=event.getServer().getPlayerList().getPlayerByName("SvoPackDemo");
        if(p==null)return;
        var level=p.serverLevel();
        if(++clock==1){
            p.server.setDifficulty(Difficulty.PEACEFUL,true);p.setGameMode(GameType.CREATIVE);
            p.connection.teleport(.5,-57,.5,0,8);p.setNoGravity(true);
            p.getAbilities().flying=true;p.onUpdateAbilities();
            level.setDayTime(6000);
            var resources=level.getServer().getResourceManager();
            ids=BuiltInRegistries.ENTITY_TYPE.keySet().stream().filter(id->sources.contains(id.getNamespace()))
              .filter(id->id.getNamespace().equals("skyfront")?!id.getPath().contains("debris")&&!id.getPath().contains("shahed")&&!id.getPath().contains("missile"):resources.getResource(id.withPath("sbw/vehicles/"+id.getPath()+".json")).isPresent()).sorted().toList();
            guns=BuiltInRegistries.ITEM.keySet().stream().filter(id->sources.contains(id.getNamespace())&&BuiltInRegistries.ITEM.get(id) instanceof GunItem).sorted().toList();
            System.out.println("MCSP VEHICLES "+ids.size()+" "+ids);
            System.out.println("MCSP GUNS "+guns.size()+" "+guns);
            try {
                Files.write(Path.of("registry-items.txt"),BuiltInRegistries.ITEM.keySet().stream().sorted().map(Object::toString).toList());
                Files.write(Path.of("registry-entities.txt"),BuiltInRegistries.ENTITY_TYPE.keySet().stream().sorted().map(Object::toString).toList());
            }catch(Exception e){throw new RuntimeException(e);}
        }
        if(clock<25)return;
        if ("reload".equals(System.getProperty("svo.mcsp.test"))) {
            reload(p,clock-25);
            return;
        }
        if ("recheck".equals(System.getProperty("svo.mcsp.test"))) {
            if(clock==25)recheck(p);
            if(clock>50)done=true;
            return;
        }
        if("spawn".equals(System.getProperty("svo.mcsp.test"))){
            extra(p,clock-25);
            return;
        }
        if(stage!=acknowledged){
            if(++ticks>120)throw new AssertionError("Timeout "+stage);
            if(gun!=null && ticks==9){
                try{
                    var data=GunData.from(p.getMainHandItem());
                    data.ammo.set(1);data.save();
                    boolean can=data.canShoot(p);
                    added.clear();shot=true;
                    data.shoot(new ShootParameters(p,p,level,p.getEyePosition(),p.getLookAngle(),data,0,true,null,null));
                    System.out.println("MCSP SHOT "+gun+" can="+can+" after="+data.ammo.get()+" spawned="+added);
                }catch(Throwable ex){System.out.println("MCSP ERROR "+gun+" "+ex);ex.printStackTrace();}
                finally{shot=false;}
            }
            return;
        }
        ticks=0;
        targets.forEach(Entity::discard);
        var list=new ArrayList<Entity>();
        if(index<ids.size()){
            var first=ids.get(index);
            var sky=first.getNamespace().equals("skyfront");
            boolean large=first.getPath().matches("ac_130h|kirov|a_10a|j_16|ju_87|mi_28|bayraktar.*");
            int count=large?1:2;
            if(index+count>ids.size() || !ids.get(index+count-1).getNamespace().equals(first.getNamespace()))count=1;
            double distance=large?26:sky?8:14;
            p.connection.teleport(.5,sky?-59:-57,.5,0,sky?14:9);
            for(int i=0;i<count;i++){
                var id=ids.get(index++);
                System.out.println("MCSP SPAWN "+id);
                var entity=BuiltInRegistries.ENTITY_TYPE.get(id).create(level);
                if(entity==null)throw new AssertionError("Null "+id);
                entity.moveTo(.5+(i-(count-1)/2.0)*(sky?4:10),-60,distance,153,0);
                if(!level.addFreshEntity(entity))throw new AssertionError("Spawn failed "+id);
                list.add(entity);
            }
        } else if(index<ids.size()+guns.size()) {
            gun=guns.get(index++-ids.size());
            System.out.println("MCSP EQUIP "+gun);
            // A plain vehicle_gun in the player hand crashes SBW's checkCopyGuns.
            // Exercise that method in the isolated recheck without equipping it.
            if(gun.getPath().equals("vehicle_gun")){gun=null;return;}
            p.connection.teleport(.5,-57,.5,0,-6);
            p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(BuiltInRegistries.ITEM.get(gun)));
        } else {done=true;return;}
        targets=list;
        stage++;
    }
    private static final String[][] RELOADS={
        {"rpg","rpg_rocket_tbg","rpg_rocket_tbg"},
        {"rpg","rpg_rocket_standard","rpg_rocket_standard"},
        {"igla_9k38","medium_anti_air_missile","igla_9k38_missile"},
        {"javelin","javelin_missile","javelin_missile"},
        {"m_79","grenade_40mm","gun_grenade"},
        {"taser","taser_electrode","taser_bullet"}
    };
    private int startTime=-1;
    private int round=0;
    private void reload(ServerPlayer p,int tick){
        if(round>=RELOADS.length){done=true;return;}
        var inv=p.getInventory();
        var pair=RELOADS[round];
        var weapon=BuiltInRegistries.ITEM.get(ResourceLocation.parse("superbwarfare:"+pair[0]));
        var cartridge=BuiltInRegistries.ITEM.get(ResourceLocation.parse("superbwarfare:"+pair[1]));
        if(startTime<0){
            startTime=tick;
            p.setGameMode(GameType.SURVIVAL);
            p.setNoGravity(false);
            p.connection.teleport(.5,-60,.5,0,-18);
            inv.clearContent();inv.selected=0;
            inv.setItem(0,new ItemStack(weapon));
            System.out.println("MCSP RELOAD PREPARE "+pair[0]+" "+pair[1]);
            return;
        }
        int elapsed=tick-startTime;
        var gun=GunData.from(p.getMainHandItem());
        if(elapsed==4){
            gun.ammo.set(0);gun.save();
            inv.setItem(3,new ItemStack(cartridge,1));
            inv.setChanged();
        }
        if(elapsed==24){
            System.out.println("MCSP RELOAD BEFORE "+pair[0]+" "+pair[1]+" survival="+(!p.isCreative())+" ammo="+gun.ammo.get()+" selected="+gun.selectedAmmoType.get()+" reserve="+inv.countItem(cartridge)+" backup="+gun.hasBackupAmmo(p)+" reload="+gun.reloading());
            com.atsuishio.superbwarfare.event.GunEventHandler.INSTANCE.tryStartReload(p,gun,true);
        }
        if(elapsed==25)System.out.println("MCSP RELOAD TIMER "+pair[0]+" remaining="+gun.reload.time());
        if(elapsed>=28 && !gun.reloading() && gun.reload.time()==0 && gun.ammo.get()>0 && inv.countItem(cartridge)==0 || elapsed>=165){
            int loaded=gun.ammo.get(),reserve=inv.countItem(cartridge),energyBefore=-1,energyAfter=-1;
            var energy=gun.getEnergyProvider(p);
            boolean cold=gun.canShoot(p);
            if(pair[0].equals("taser") && energy!=null){
                energyBefore=energy.getEnergyStored();
                energy.receiveEnergy(24000,false);
                energyAfter=energy.getEnergyStored();
            }
            boolean can=gun.canShoot(p);
            added.clear();shot=true;
            if(can)gun.shoot(new ShootParameters(p,p,p.serverLevel(),p.getEyePosition(),p.getLookAngle(),gun,0,true,null,null));
            shot=false;
            boolean ok=loaded==1 && reserve==0 && can && added.contains("superbwarfare:"+pair[2]) && gun.ammo.get()==0;
            System.out.println("MCSP RELOAD RESULT "+pair[0]+" "+pair[1]+" loadTicks="+(elapsed-24)+" loaded="+loaded+" reserve="+reserve+" cold="+cold+" energyBefore="+energyBefore+" energyAfter="+energyAfter+" can="+can+" afterShot="+gun.ammo.get()+" projectile="+added+" passed="+ok);
            round++;startTime=-1;
        }
    }
    private void recheck(ServerPlayer p){
        try {
            var handler=Class.forName("com.atsuishio.superbwarfare.event.LivingEventHandler");
            var check=handler.getDeclaredMethod("checkCopyGuns",ItemStack.class,net.minecraft.world.entity.player.Player.class);
            check.setAccessible(true);
            var instance=handler.getField("INSTANCE").get(null);
            for(var id:guns){
                var stack=new ItemStack(BuiltInRegistries.ITEM.get(id));
                var data=GunData.from(stack);
                System.out.println("MCSP CHECK "+id+" uuid="+data.gunDataTag.hasUUID("UUID")+" init="+data.initialized());
                try {check.invoke(instance,stack,p);}
                catch(java.lang.reflect.InvocationTargetException e){System.out.println("MCSP ERROR "+id+" "+e.getCause());e.getCause().printStackTrace();}
            }
            var taser=ResourceLocation.parse("superbwarfare:taser");
            p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(BuiltInRegistries.ITEM.get(taser)));
            var gun=GunData.from(p.getMainHandItem());
            var energy=gun.getEnergyProvider(p);
            if(energy!=null)energy.receiveEnergy(100000,false);
            gun.ammo.set(1);gun.save();
            added.clear();shot=true;
            boolean can=gun.canShoot(p);
            gun.shoot(new ShootParameters(p,p,p.serverLevel(),p.getEyePosition(),p.getLookAngle(),gun,0,true,null,null));
            System.out.println("MCSP TASER can="+can+" after="+gun.ammo.get()+" spawned="+added);
            shot=false;
        }catch(Exception e){throw new RuntimeException(e);}
    }
    private void extra(ServerPlayer p,int tick){
        var level=p.serverLevel();
        int index=tick/32, sub=tick%32;
        if(index==ITEMS.length){done=true;return;}
        String item=ITEMS[index];
        if(sub==0){
            shot=false;
            if(air!=null)air.discard();
            added.clear();shot=true;
            if(index>=9){
                p.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
                p.connection.teleport(.5,-60,.5,0,-13);
                var id=ResourceLocation.parse("skyfront:"+item);
                air=BuiltInRegistries.ENTITY_TYPE.get(id).create(level);
                try {
                    air.getClass().getMethod("seatOnRail",net.minecraft.world.phys.Vec3.class,float.class,float.class,double.class)
                      .invoke(air,new net.minecraft.world.phys.Vec3(.5,-57.3,12.5),90f,17.5f,4.493333333333333);
                    if(!level.addFreshEntity(air))throw new AssertionError(id);
                }catch(Exception e){throw new RuntimeException(e);}
            } else {
                var id=ResourceLocation.parse("superbwarfare:"+item);
                p.connection.teleport(.5+index*6,-60,.5,0,index<6?38:-12);
                p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(BuiltInRegistries.ITEM.get(id)));
            }
        }
        if(sub==7&&index<9){
            var stack=p.getMainHandItem();
            var hit=p.pick(5,1,false);
            if(hit.getType()==net.minecraft.world.phys.HitResult.Type.BLOCK && hit instanceof net.minecraft.world.phys.BlockHitResult bh){
                var action=stack.useOn(new net.minecraft.world.item.context.UseOnContext(p,InteractionHand.MAIN_HAND,bh));
                System.out.println("MCSP USEON "+item+" "+action);
                if(action.consumesAction())return;
            }
            var result=stack.use(level,p,InteractionHand.MAIN_HAND);
            System.out.println("MCSP USE "+item+" "+result.getResult());
        }
        if(sub==14){
            if(index<9){
                if(index>=6){
                    // The demo client does not hold a physical use key. Invoke the server's
                    // item release callback with seven ticks of charge for all grenade types.
                    ItemStack stack = p.getMainHandItem();
                    p.stopUsingItem();
                    stack.releaseUsing(level,p,stack.getUseDuration(p)-7);
                }else if(p.isUsingItem())p.releaseUsingItem();
            }
            else {
                try{air.getClass().getMethod("launchFromGround",int[].class,int.class,String.class).invoke(air,new int[]{180,12},100,"low");}
                catch(Exception e){throw new RuntimeException(e);}
            }
        }
        if(sub==17)extraCapture=index+1;
        if(sub==30){
            System.out.println("MCSP EXTRA "+item+" spawned="+added+(index>=9?" frames="+frames.getOrDefault(air.getId(),0)+" tick="+air.tickCount:""));
            shot=false;
        }
    }
}
