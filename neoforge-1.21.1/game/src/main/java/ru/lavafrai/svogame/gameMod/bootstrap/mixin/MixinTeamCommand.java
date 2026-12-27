package ru.lavafrai.svogame.gameMod.bootstrap.mixin;

import java.util.Collection;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.commands.TeamCommand;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.ScoreHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import ru.lavafrai.svogame.gameMod.shared.runtime.MatchRuntimeAccess;

/** Vanilla has already authorized the source and resolved selectors, including the implicit self. */
@Mixin(TeamCommand.class)
abstract class MixinTeamCommand {
    @Inject(method = "joinTeam", at = @At("RETURN"))
    private static void svocraft$joined(CommandSourceStack source, PlayerTeam team, Collection<ScoreHolder> targets,
                                        CallbackInfoReturnable<Integer> result) {
        var runtime = MatchRuntimeAccess.INSTANCE.currentOrNull();
        if (runtime != null && runtime.isStateInitialized() && result.getReturnValueI() > 0) {
            runtime.onTeamJoin(source.getServer(), team.getName(), targets);
        }
    }
}
