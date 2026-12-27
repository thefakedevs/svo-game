package ru.lavafrai.svocraft.entry;

import net.irisshaders.iris.api.v0.IrisApi;
import net.neoforged.fml.ModList;

/** Query Iris for the Superb Warfare particle workaround. */
public final class ShaderPack {
    private ShaderPack() {}

    public static boolean active() {
        return ModList.get().isLoaded("iris") && IrisApi.getInstance().isShaderPackInUse();
    }
}
