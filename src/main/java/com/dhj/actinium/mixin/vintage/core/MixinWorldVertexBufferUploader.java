package com.dhj.actinium.mixin.vintage.core;

import com.dhj.actinium.compat.batch.pulsar.PulsarBatchCompatibility;
import com.dhj.actinium.render.VanillaBufferBuilderRenderer;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizons.angelica.client.rendering.DeferredDrawBatcher;
import com.gtnewhorizons.angelica.rendering.particles.ParticleDrawBoundary;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldVertexBufferUploader.class)
public class MixinWorldVertexBufferUploader {
    @Inject(method = "draw", at = @At("HEAD"), cancellable = true)
    private void celeritas$coreProfileDraw(BufferBuilder bufferBuilder, CallbackInfo ci) {
        ParticleDrawBoundary.beforeDraw(bufferBuilder);
        PulsarBatchCompatibility.prepareVertices(bufferBuilder);
        if (VanillaBufferBuilderRenderer.shouldUseVanillaPositionDraw(bufferBuilder)) {
            return;
        }

        if (DeferredDrawBatcher.capture(bufferBuilder)) {
            ci.cancel();
            return;
        }

        if (TessellatorManager.shouldInterceptBufferBuilderDraw()) {
            TessellatorManager.interceptBufferBuilderDraw(bufferBuilder);
            ci.cancel();
            return;
        }

        VanillaBufferBuilderRenderer.drawPrepared(bufferBuilder, "WorldVertexBufferUploader");
        ci.cancel();
    }
}
