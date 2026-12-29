// SPDX-License-Identifier: GPL-3.0-only
package dev.svocraft.skyfix.mixin;

import dev.krutlexik.skyfront.client.ExplosionGlow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

@Mixin(value = ExplosionGlow.class, remap = false)
public interface ExplosionGlowAccess {
    @Accessor("GLOWS")
    static List<?> skyfix$glows() { throw new AssertionError(); }

    @Accessor("keptDepth")
    static int skyfix$keptDepth() { throw new AssertionError(); }

    @Accessor("keptDepth")
    static void skyfix$keptDepth(int texture) { throw new AssertionError(); }

    @Invoker("keepDepth")
    static void skyfix$keepDepth() { throw new AssertionError(); }

    @Invoker("shows")
    static boolean skyfix$shows(float tickDelta) { throw new AssertionError(); }
}
