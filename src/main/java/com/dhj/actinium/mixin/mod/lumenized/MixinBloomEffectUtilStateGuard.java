package com.dhj.actinium.mixin.mod.lumenized;

import com.dhj.actinium.compat.lumenized.BloomStateGuard;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import gregtech.client.utils.BloomEffectUtil;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import net.minecraft.util.BlockRenderLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** The public entry also encloses GTCEu's locked renderBloomInternal call. */
@Mixin(value = BloomEffectUtil.class, remap = false)
public abstract class MixinBloomEffectUtilStateGuard {
    @Shadow(remap = false) private static Framebuffer bloomFBO;

    @WrapMethod(method = "renderBloomBlockLayer", remap = false)
    private static int actinium$guardBloom(RenderGlobal renderer, BlockRenderLayer layer, double partialTicks,
                                            int pass, Entity entity, Operation<Integer> original) {
        final boolean nested = BloomStateGuard.push();
        final Framebuffer enclosing = bloomFBO;
        if (nested) bloomFBO = null;
        try {
            return original.call(renderer, layer, partialTicks, pass, entity);
        } finally {
            final Framebuffer temporary = nested ? bloomFBO : null;
            if (nested) bloomFBO = enclosing;
            BloomStateGuard.pop(temporary);
        }
    }
}
