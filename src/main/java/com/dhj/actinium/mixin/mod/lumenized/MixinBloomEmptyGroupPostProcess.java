package com.dhj.actinium.mixin.mod.lumenized;

import codechicken.lib.render.shader.ShaderObject;
import codechicken.lib.render.shader.ShaderProgram;
import com.dhj.actinium.compat.lumenized.BloomAlpha;
import com.dhj.actinium.compat.lumenized.BloomStateGuard;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import gregtech.client.shader.Shaders;
import gregtech.client.utils.BloomEffectUtil;
import gregtech.client.utils.EffectRenderContext;
import gregtech.client.utils.IBloomEffect;
import net.minecraft.client.shader.Framebuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.function.Consumer;

/** Both implementations keep the two ticket draws and configuration updates in their original order. */
@Mixin(value = BloomEffectUtil.class, remap = false)
public abstract class MixinBloomEmptyGroupPostProcess {
    @Unique
    private static final String ACTINIUM_FULL_IMAGE = "Lgregtech/client/shader/Shaders;renderFullImageInFBO("
        + "Lnet/minecraft/client/shader/Framebuffer;Lcodechicken/lib/render/shader/ShaderObject;"
        + "Ljava/util/function/Consumer;)Lnet/minecraft/client/shader/Framebuffer;";

    @Redirect(method = "draw",
        at = @At(value = "INVOKE", target = "Lgregtech/client/utils/IBloomEffect;shouldRenderBloomEffect(Lgregtech/client/utils/EffectRenderContext;)Z"),
        remap = false, require = 1, allow = 1)
    private static boolean actinium$selectEffect(IBloomEffect effect, EffectRenderContext context) {
        return BloomStateGuard.current().acceptTicket(effect.shouldRenderBloomEffect(context));
    }

    @WrapWithCondition(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = "Lgregtech/client/shader/postprocessing/BloomEffect;renderLOG(Lnet/minecraft/client/shader/Framebuffer;Lnet/minecraft/client/shader/Framebuffer;)V"),
        remap = false, require = 2, allow = 2)
    private static boolean actinium$filterLOG(Framebuffer source, Framebuffer destination) {
        return BloomStateGuard.current().runFilter(Shaders.BLUR != null && Shaders.BLOOM_COMBINE != null);
    }

    @WrapWithCondition(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = "Lgregtech/client/shader/postprocessing/BloomEffect;renderUnity(Lnet/minecraft/client/shader/Framebuffer;Lnet/minecraft/client/shader/Framebuffer;)V"),
        remap = false, require = 2, allow = 2)
    private static boolean actinium$filterUnity(Framebuffer source, Framebuffer destination) {
        return BloomStateGuard.current().runFilter(Shaders.DOWN_SAMPLING != null
            && Shaders.UP_SAMPLING != null && Shaders.BLOOM_COMBINE != null);
    }

    @WrapWithCondition(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = "Lgregtech/client/shader/postprocessing/BloomEffect;renderUnreal(Lnet/minecraft/client/shader/Framebuffer;Lnet/minecraft/client/shader/Framebuffer;)V"),
        remap = false, require = 2, allow = 2)
    private static boolean actinium$filterUnreal(Framebuffer source, Framebuffer destination) {
        return BloomStateGuard.current().runFilter(false);
    }

    @Redirect(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = ACTINIUM_FULL_IMAGE, ordinal = 0),
        remap = false, require = 1, allow = 1)
    private static Framebuffer actinium$compositeTerrain(Framebuffer target, ShaderObject shader,
            Consumer<ShaderProgram.UniformCache> setup) {
        var pass = BloomStateGuard.current();
        var result = pass.skipTerrainCopy(target,
            shader != null && shader == Shaders.IMAGE_F && Shaders.IMAGE_V != null && Shaders.allowedShader()) ? target
            : Shaders.renderFullImageInFBO(target, shader, setup);
        pass.watchTranslucentLayer();
        return result;
    }

    @Redirect(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = ACTINIUM_FULL_IMAGE, ordinal = 1),
        remap = false, require = 1, allow = 1)
    private static Framebuffer actinium$maskTerrain(Framebuffer target, ShaderObject shader,
            Consumer<ShaderProgram.UniformCache> setup) {
        return BloomStateGuard.current().skipInput(target) ? target
            : Shaders.renderFullImageInFBO(target, shader, setup);
    }

    @Redirect(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = ACTINIUM_FULL_IMAGE, ordinal = 2),
        remap = false, require = 1, allow = 1)
    private static Framebuffer actinium$writeTerrain(Framebuffer target, ShaderObject shader,
            Consumer<ShaderProgram.UniformCache> setup) {
        return BloomStateGuard.current().skipOutput() ? BloomAlpha.write(target)
            : Shaders.renderFullImageInFBO(target, shader, setup);
    }

    @Redirect(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = ACTINIUM_FULL_IMAGE, ordinal = 3),
        remap = false, require = 1, allow = 1)
    private static Framebuffer actinium$maskTickets(Framebuffer target, ShaderObject shader,
            Consumer<ShaderProgram.UniformCache> setup) {
        return BloomStateGuard.current().skipInput(target) ? target
            : Shaders.renderFullImageInFBO(target, shader, setup);
    }

    @Redirect(method = {"renderBloomBlockLayer", "renderBloomInternal"},
        at = @At(value = "INVOKE", target = ACTINIUM_FULL_IMAGE, ordinal = 4),
        remap = false, require = 1, allow = 1)
    private static Framebuffer actinium$writeTickets(Framebuffer target, ShaderObject shader,
            Consumer<ShaderProgram.UniformCache> setup) {
        return BloomStateGuard.current().skipOutput() ? target
            : Shaders.renderFullImageInFBO(target, shader, setup);
    }
}
