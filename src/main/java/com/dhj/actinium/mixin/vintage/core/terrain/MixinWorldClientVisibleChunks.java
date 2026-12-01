package com.dhj.actinium.mixin.vintage.core.terrain;

import com.dhj.actinium.client.world.ClientVisibleChunks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Collection;
import java.util.Set;

@Mixin(WorldClient.class)
public abstract class MixinWorldClientVisibleChunks {
    @Shadow
    @Final
    private Minecraft mc;
    @Shadow
    protected Set<ChunkPos> visibleChunks;
    @Unique
    private final ClientVisibleChunks actinium$visibleRange = ClientVisibleChunks.create();

    /**
     * @author Actinium contributors
     * @reason Reuse client chunk coordinates while the visible range is unchanged.
     */
    @Overwrite
    protected void refreshVisibleChunks() {
        final WorldClient world = (WorldClient) (Object) this;
        world.profiler.startSection("buildList");
        try {
            actinium$visibleRange.refresh(visibleChunks, MathHelper.floor(mc.player.posX / 16.0D),
                MathHelper.floor(mc.player.posZ / 16.0D), mc.gameSettings.renderDistanceChunks);
        } finally {
            world.profiler.endSection();
        }
    }

    @Redirect(method = "updateBlocks", at = @At(value = "INVOKE",
        target = "Ljava/util/Set;retainAll(Ljava/util/Collection;)Z"))
    private boolean actinium$retainActiveChunks(Set<ChunkPos> active, Collection<?> visible) {
        return actinium$visibleRange.retainActiveChunks(active, visible);
    }
}
