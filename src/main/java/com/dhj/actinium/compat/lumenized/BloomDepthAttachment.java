package com.dhj.actinium.compat.lumenized;

import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.shader.Framebuffer;

import java.util.function.ObjIntConsumer;

/** Shares the current main depth texture when Iris has replaced the vanilla renderbuffer. */
public final class BloomDepthAttachment {
    private BloomDepthAttachment() {}

    /** The bloom implementation chooses a depth-only or combined depth/stencil attachment. */
    public static boolean attachTexture(Framebuffer main, Framebuffer bloom, int depthBuffer,
                                        ObjIntConsumer<Framebuffer> hookDepthTexture) {
        if (depthBuffer > 0 || !(main instanceof IRenderTargetExt target)) return false;
        int texture = target.iris$getDepthTextureId();
        if (texture <= 0) return false;
        hookDepthTexture.accept(bloom, texture);
        return true;
    }
}
