package dev.itsrealperson.vision_goggles.api;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * Server-side callback invoked after a blueprint assembly completes and its minigame rank has been
 * validated by the Modification Station.
 *
 * @since 2.1.0
 */
@FunctionalInterface
public interface AssemblyRankHandler {
    /**
     * Applies custom rank-based post-processing (NBT, bonuses, achievements, etc.) to the assembled stack.
     *
     * @param player        player who finalized the assembly
     * @param result        assembled result stack (mutable in place)
     * @param validatedRank server-validated rank byte ({@link AssemblyRank#C}..{@link AssemblyRank#S})
     */
    void apply(ServerPlayer player, ItemStack result, byte validatedRank);
}
