package com.dhj.actinium.mixin.features.tesr;

import com.gtnewhorizons.angelica.rendering.tesr.EntityRenderCalls;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBrackets;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.coderbot.iris.gl.MatrixStack;
import net.coderbot.iris.pipeline.ShadowRenderer;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ShadowRenderer.class)
public abstract class MixinShadowRendererEntities {

    @WrapOperation(method = "renderEntities", at = @At(value = "INVOKE", remap = false,
        target = "Lnet/coderbot/iris/pipeline/ShadowRenderer;setupEntityShadowState(Lnet/coderbot/iris/gl/MatrixStack;DDD)V"))
    private void actinium$beginShadowEntities(ShadowRenderer renderer, MatrixStack modelView,
                                               double cameraX, double cameraY, double cameraZ, Operation<Void> original) {
        original.call(renderer, modelView, cameraX, cameraY, cameraZ);
        TesrBrackets.beginShadowEntities();
    }

    @WrapOperation(method = "renderEntities", at = @At(value = "INVOKE", remap = false,
        target = "Lnet/coderbot/iris/pipeline/ShadowRenderer;finishEntityShadowPass(Ljava/lang/Throwable;)V"))
    private void actinium$endShadowEntities(ShadowRenderer renderer, Throwable failure, Operation<Void> original) {
        TesrBrackets.endShadowEntities(failure, () -> original.call(renderer, failure));
    }

    @Redirect(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RenderManager;renderEntityStatic(Lnet/minecraft/entity/Entity;FZ)V"
        )
    )
    private void actinium$recordEntity(RenderManager manager, Entity entityIn, float partialTicks, boolean p_188388_3_) {
        TesrBrackets.shadowEntity(manager, entityIn, partialTicks, p_188388_3_);
    }

    @Redirect(method = "renderPlayerEntity", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/entity/RenderManager;renderEntityStatic(Lnet/minecraft/entity/Entity;FZ)V"))
    private void actinium$samplePlayerEntityLight(RenderManager manager, Entity entity,
                                                 float partialTicks, boolean fancy) {
        EntityRenderCalls.renderStatic(manager, entity, partialTicks, fancy);
    }
}
