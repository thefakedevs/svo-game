package dev.svocraft.test.session;

import com.atsuishio.superbwarfare.entity.projectile.CannonShellEntity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** Drive a real SBW entity at constant test speed. No code here removes a block or calls an explosion. */
@Mod("svoserverprobe")
public final class ServerProbe {
    private int seq;
    private int wait;
    private int driving;
    private VehicleEntity vehicle;
    private double speed;
    private Vec3 anchor;
    private Vec3 step = Vec3.ZERO;
    private int steps;
    private String trace;
    private final List<Entity> tests = new ArrayList<>();

    public ServerProbe() {
        if (!Boolean.getBoolean("svo.lab")) throw new AssertionError("Server probe is local only");
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener(this::sample);
        NeoForge.EVENT_BUS.addListener(this::death);
        NeoForge.EVENT_BUS.addListener(this::respawn);
    }

    private static Vec3 point(String[] op) {
        return new Vec3(Double.parseDouble(op[1]), Double.parseDouble(op[2]), Double.parseDouble(op[3]));
    }

    private void death(LivingDeathEvent event) {
        if (trace != null && event.getEntity() instanceof ServerPlayer p)
            System.out.println("LAB DEATH " + trace + " " + p.server.getTickCount() + " "
                    + p.getScoreboardName() + " " + event.getSource().getClass().getSimpleName()
                    + " mounted=" + p.isPassenger());
    }

    private void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (trace != null && event.getEntity() instanceof ServerPlayer p)
            System.out.println("LAB RESPAWN " + trace + " " + p.server.getTickCount()
                    + " " + p.getScoreboardName() + " " + p.position());
    }

    private void sample(ServerTickEvent.Post event) {
        if (trace == null) return;
        var server = event.getServer();
        var line = new StringBuilder("LAB POS ").append(trace).append(" ").append(server.getTickCount());
        if (vehicle != null) {
            line.append(" v=").append(vehicle.getVehicleType()).append(",").append(vehicle.getHealth())
                    .append(",").append(vehicle.isRemoved()).append(",").append(vehicle.getX())
                    .append(",").append(vehicle.getY()).append(",").append(vehicle.getZ());
        }
        for (var p : server.getPlayerList().getPlayers()) {
            int seat = vehicle != null && p.getRootVehicle() == vehicle ? vehicle.getSeatIndex(p) : -1;
            line.append(" ").append(p.getScoreboardName()).append("=").append(seat).append(",")
                    .append(p.getHealth()).append(",").append(p.isAlive()).append(",")
                    .append(p.getX()).append(",").append(p.getY()).append(",").append(p.getZ());
        }
        System.out.println(line);
        if (vehicle != null && server.getTickCount() % 20 == 0) {
            System.out.println("LAB ENGINE " + trace + " " + server.getTickCount()
                    + " forward=" + vehicle.forwardInputDown() + " power=" + vehicle.getPower()
                    + " energy=" + vehicle.getEnergy());
        }
    }

    private Entity create(ServerLevel level, String id, double x, double y, double z) {
        var type = BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.parse(id)).orElseThrow();
        var e = type.create(level);
        if (e == null) throw new IllegalStateException(id);
        e.moveTo(x, y, z, 0, 0);
        tests.add(e);
        return e;
    }

    private void run(ServerLevel level, String input) {
        var op = input.strip().split("\\s+");
        switch (op[0]) {
            case "reset" -> {
                tests.forEach(Entity::discard);
                tests.clear();
                vehicle = null;
                anchor = null;
                steps = 0;
                driving = 0;
            }
            case "trace" -> trace = op[1].equals("off") ? null : op[1];
            case "charge" -> vehicle.setEnergy(vehicle.getMaxEnergy());
            // Hold or move only the vehicle. SBW positions each occupant and handles seat/dismount hooks.
            case "hold" -> {
                anchor = point(op);
                steps = 0;
            }
            case "slide" -> {
                if (anchor == null) throw new IllegalStateException("Use hold first");
                step = point(op);
                steps = Integer.parseInt(op[4]);
            }
            case "release" -> {
                anchor = null;
                steps = 0;
            }
            case "mount", "unmount", "seat" -> {
                var p = level.getServer().getPlayerList().getPlayerByName(op[1]);
                if (p == null) throw new IllegalArgumentException(op[1]);
                if (op[0].equals("unmount")) p.stopRiding();
                else if (op[0].equals("mount")) {
                    if (!p.startRiding(vehicle)) throw new IllegalStateException("Could not board " + op[1]);
                } else if (!vehicle.changeSeat(p, Integer.parseInt(op[2]))) {
                    throw new IllegalStateException("Seat change failed");
                }
            }
            case "wait" -> wait = Integer.parseInt(op[1]);
            case "park" -> {
                vehicle = (VehicleEntity) create(level, op[1], Double.parseDouble(op[2]),
                        Double.parseDouble(op[3]), Double.parseDouble(op[4]));
                if (!level.addFreshEntity(vehicle)) throw new IllegalStateException(op[1]);
                System.out.println("LAB VEHICLE " + op[1] + " " + vehicle.position()
                        + " level=" + vehicle.computed().getCollisionLevel().getLevel());
            }
            case "drive" -> {
                driving = Integer.parseInt(op[1]);
                speed = Double.parseDouble(op[2]);
            }
            case "shell" -> {
                // T-90A HE ammunition from data/superbwarfare/sbw/vehicles/t_90a.json.
                var shell = (CannonShellEntity) create(level, "superbwarfare:cannon_shell",
                        Double.parseDouble(op[1]), Double.parseDouble(op[2]), Double.parseDouble(op[3]));
                shell.setType(CannonShellEntity.Type.HE);
                shell.setDamage(250);
                shell.setExplosionDamage(120);
                shell.setExplosionRadius(10);
                shell.setVelocity(17);
                shell.setLife(50);
                shell.setCustomGravity(.03f);
                shell.setExplosionDestroy(true);
                shell.shoot(0, 0, 1, 17, 0);
                if (!level.addFreshEntity(shell)) throw new IllegalStateException(input);
                System.out.println("LAB HE " + shell.position() + " " + shell.getDeltaMovement());
            }
            case "scan" -> {
                // Inspect an inclusive box in the actual level, including partial damage to a wall.
                var a = new BlockPos(Integer.parseInt(op[2]), Integer.parseInt(op[3]), Integer.parseInt(op[4]));
                var b = new BlockPos(Integer.parseInt(op[5]), Integer.parseInt(op[6]), Integer.parseInt(op[7]));
                var totals = new java.util.TreeMap<String, Integer>();
                for (var pos : BlockPos.betweenClosed(a, b)) {
                    var state = level.getBlockState(pos);
                    totals.merge(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), 1, Integer::sum);
                }
                System.out.println("LAB SCAN " + op[1] + " " + totals);
            }
            case "tags" -> {
                for (var block : List.of(Blocks.OAK_LEAVES, Blocks.GLASS, Blocks.GLASS_PANE,
                        Blocks.BLUE_STAINED_GLASS_PANE, Blocks.OAK_LOG, Blocks.OAK_PLANKS, Blocks.IRON_BARS,
                        Blocks.OAK_STAIRS, Blocks.OAK_SLAB, Blocks.STONE_BRICK_STAIRS, Blocks.STONE_SLAB,
                        Blocks.COBBLESTONE_WALL, Blocks.STONE_BRICKS, Blocks.STONE, Blocks.WHITE_CONCRETE)) {
                    var tags = block.defaultBlockState().getTags().map(t -> t.location().toString())
                            .filter(s -> s.endsWith("_collision")).sorted().toList();
                    System.out.println("LAB TAG " + BuiltInRegistries.BLOCK.getKey(block) + " " + tags);
                }
            }
            default -> throw new IllegalArgumentException(input);
        }
    }

    private void tick(ServerTickEvent.Pre event) {
        var server = event.getServer();
        if (!server.isDedicatedServer() || !"127.0.0.1".equals(server.getLocalIp()))
            throw new AssertionError("Localhost only");
        if (anchor != null && vehicle != null && !vehicle.isRemoved()) {
            if (steps > 0) {
                anchor = anchor.add(step);
                steps--;
            }
            vehicle.setPos(anchor.x, anchor.y, anchor.z);
            vehicle.setDeltaMovement(Vec3.ZERO);
        }
        if (driving > 0) {
            vehicle.setPower(.75f);
            vehicle.setDeltaMovement(new Vec3(0, vehicle.getDeltaMovement().y, speed));
            if (--driving == 0) System.out.println("LAB STOP " + vehicle.position());
            return;
        }
        if (--wait > 0 || server.getTickCount() % 2 != 0) return;
        var path = Path.of("ops", Integer.toString(seq));
        if (!Files.isRegularFile(path)) return;
        try {
            var op = Files.readString(path);
            run(server.overworld(), op);
            System.out.println("LAB OK " + seq + " " + op.strip());
        } catch (Exception ex) {
            System.out.println("LAB ERROR " + seq + " " + ex);
            ex.printStackTrace();
        }
        seq++;
    }
}
