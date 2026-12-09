package com.dhj.actinium.mixin.vintage.core.terrain;

import com.dhj.actinium.render.terrain.HiddenFluidTops;
import com.dhj.actinium.runtime.ActiniumRuntime;
import net.minecraft.client.renderer.RenderGlobal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Includes the fluid visibility search radius when a block changes. */
@Mixin(RenderGlobal.class)
public abstract class MixinRenderGlobalFluidUpdates {
    @Shadow
    protected abstract void markBlocksForUpdate(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean important);

    @Redirect(method = {"notifyBlockUpdate", "markBlockRangeForRenderUpdate"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/RenderGlobal;markBlocksForUpdate(IIIIIIZ)V"))
    private void actinium$updateFluidNeighbours(RenderGlobal self, int minX, int minY, int minZ,
                                               int maxX, int maxY, int maxZ, boolean important) {
        int margin = ActiniumRuntime.options().performance.useHiddenFluidCulling ? HiddenFluidTops.SEARCH_RADIUS - 1 : 0;
        markBlocksForUpdate(minX - margin, minY, minZ - margin, maxX + margin, maxY, maxZ + margin, important);
    }
}
