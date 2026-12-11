package com.dhj.actinium.mixin.mod.libvulpes;

import com.dhj.actinium.mixinterface.features.iris.IndependentParticleDraw;
import com.gtnewhorizons.angelica.rendering.ParticleRunSplitter;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Isolates the error marker's texture, depth state, and buffer from the surrounding particle run. */
@Mixin(targets = "zmaster587.libVulpes.entity.fx.FxErrorBlock", remap = false)
public abstract class MixinFxErrorBlock implements IndependentParticleDraw {
    @Override
    public int actinium$independentDrawStateMask() {
        return GL11.GL_TEXTURE_BIT | GL11.GL_DEPTH_BUFFER_BIT;
    }

    @WrapWithCondition(
        method = {"renderParticle", "func_180434_a"},
        at = {
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/BufferBuilder;finishDrawing()V", remap = false),
            @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/BufferBuilder;func_178977_d()V", remap = false)
        },
        require = 1,
        allow = 1,
        remap = false
    )
    private boolean actinium$finishOuterRun(BufferBuilder buffer) {
        return !ParticleRunSplitter.ownsIndependentBoundary(this);
    }

    @WrapWithCondition(
        method = {"renderParticle", "func_180434_a"},
        at = {
            @At(value = "INVOKE", ordinal = 1, target = "Lnet/minecraft/client/renderer/BufferBuilder;begin(ILnet/minecraft/client/renderer/vertex/VertexFormat;)V", remap = false),
            @At(value = "INVOKE", ordinal = 1, target = "Lnet/minecraft/client/renderer/BufferBuilder;func_181668_a(ILnet/minecraft/client/renderer/vertex/VertexFormat;)V", remap = false)
        },
        require = 1,
        allow = 1,
        remap = false
    )
    private boolean actinium$restartOuterRun(BufferBuilder buffer, int mode, VertexFormat format) {
        return !ParticleRunSplitter.ownsIndependentBoundary(this);
    }
}
