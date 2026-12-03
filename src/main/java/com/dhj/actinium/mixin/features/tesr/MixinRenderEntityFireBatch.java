package com.dhj.actinium.mixin.features.tesr;

import com.gtnewhorizons.angelica.glsm.ITessellatorData;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Render.class)
public abstract class MixinRenderEntityFireBatch {
    @Redirect(
        method = "renderEntityOnFire(Lnet/minecraft/entity/Entity;DDDF)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/Tessellator;draw()V")
    )
    private void actinium$batchFire(Tessellator tessellator, Entity entity, double x, double y, double z,
                                    float partialTicks) {
        if (!ModelPartBatcher.INSTANCE.queueEntityEffect((ITessellatorData) tessellator.getBuffer(),
            TextureMap.LOCATION_BLOCKS_TEXTURE, true, entity)) {
            tessellator.draw();
        }
    }
}
