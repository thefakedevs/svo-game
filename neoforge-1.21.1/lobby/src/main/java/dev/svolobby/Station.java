package dev.svolobby;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Two independent, optional anchors in the lobby overworld. The radio is one block wide.
 * A screen is attached by its bottom centre, with its back flush against the selected face. */
record Station(Anchor radio, Anchor screen, Integer screenWidth) {
    static final Station EMPTY = new Station(null, null, null);
    Station {
        if (screenWidth != null && !ScreenShape.WIDTHS.contains(screenWidth))
            throw new IllegalArgumentException("Invalid lobby screen width");
        if (screen == null || Integer.valueOf(ScreenShape.DEFAULT_WIDTH).equals(screenWidth)) screenWidth = null;
    }
    // Original positions.json files and layouts omit the width.
    int width() { return screenWidth == null ? ScreenShape.DEFAULT_WIDTH : screenWidth; }
    record Anchor(int x, int y, int z, String facing) {
        Anchor {
            Direction d = Direction.byName(facing);
            if (d == null || !d.getAxis().isHorizontal() || Math.abs((long)x) > 30_000_000 ||
                Math.abs((long)z) > 30_000_000 || y < -2048 || y > 2048) throw new IllegalArgumentException("Bad lobby anchor");
        }
        Direction direction() { return Direction.byName(facing); }
        Vec3 center() { return new Vec3(x + .5, y, z + .5); }
        AABB volume() { return new AABB(x - .13, y, z - .13, x + 1.13, y + 1.48, z + 1.13); }
        boolean near(Player player, double reach) {
            return volume().distanceToSqr(player.getEyePosition()) <= reach * reach;
        }
        boolean looking(Player player, double reach) {
            if (!near(player, reach)) return false;
            Vec3 eye = player.getEyePosition();
            var box = volume();
            if (box.contains(eye)) return true;
            var hit = box.clip(eye, eye.add(player.getLookAngle().scale(reach)));
            if (hit.isEmpty()) return false;
            var obstruction = player.level().clip(new ClipContext(eye, hit.get(), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, player));
            return obstruction.getType() == HitResult.Type.MISS ||
                obstruction.getLocation().distanceToSqr(eye) + .02 >= hit.get().distanceToSqr(eye);
        }
        String info() { return x + " " + y + " " + z + " " + facing; }
    }
    Station change(boolean desk, Anchor next) {
        return desk ? new Station(next, screen, screenWidth) : new Station(radio, next, screenWidth);
    }
    Station resize(int width) {
        if (screen == null) throw new IllegalStateException("Screen not placed");
        return new Station(radio, screen, width);
    }
    boolean empty() { return radio == null && screen == null; }
    static String show(Anchor at) { return at == null ? "не установлено" : at.info(); }
    String info() { return "Рация — " + show(radio) + "   Экран — " + show(screen) +
        (screen == null ? "" : " (" + ScreenShape.dimensions(width()) + ")"); }
    static Anchor at(BlockPos pos, Direction d) { return new Anchor(pos.getX(), pos.getY(), pos.getZ(), d.getName()); }
}
