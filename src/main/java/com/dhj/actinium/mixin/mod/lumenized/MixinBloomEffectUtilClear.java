package com.dhj.actinium.mixin.mod.lumenized;

import com.dhj.actinium.compat.lumenized.BloomDepthAttachment;
import com.dhj.actinium.compat.lumenized.BloomStateGuard;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import gregtech.client.utils.BloomEffectUtil;
import gregtech.client.utils.RenderUtil;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import net.minecraft.util.BlockRenderLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The shared pass is inline in Lumenized and inside renderBloomInternal in GTCEu. */
@Mixin(value = BloomEffectUtil.class, remap = false)
public abstract class MixinBloomEffectUtilClear {
    @WrapWithCondition(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = "Lgregtech/client/utils/RenderUtil;hookDepthBuffer(Lnet/minecraft/client/shader/Framebuffer;I)V", remap = false),
        remap = false, require = 0, allow = 1)
    private static boolean actinium$useBloomRenderbuffer(Framebuffer bloom, int depthBuffer, @Local Framebuffer main) {
        return !BloomDepthAttachment.attachTexture(main, bloom, depthBuffer, RenderUtil::hookDepthTexture);
    }

    @Redirect(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/shader/Framebuffer;framebufferClear()V", remap = true),
        remap = false, require = 2, allow = 2)
    private static void actinium$scheduleClear(Framebuffer target) {
        BloomStateGuard.current().scheduleClear(target);
    }

    @Redirect(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/shader/Framebuffer;bindFramebuffer(Z)V", remap = true),
        remap = false, require = 3, allow = 3)
    private static void actinium$bindTarget(Framebuffer target, boolean viewport, RenderGlobal renderer,
                                             BlockRenderLayer layer, double partialTicks, int pass, Entity entity) {
        BloomStateGuard.current().bind(target, viewport, renderer, BloomEffectUtil.getBloomLayer());
    }
}
