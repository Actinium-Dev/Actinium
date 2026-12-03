package com.dhj.actinium.mixin.features.tesr;

import com.dhj.actinium.render.tesr.EntityShadowRenderer;
import com.dhj.actinium.render.tesr.EntityShadowRendererImpl;
import com.gtnewhorizons.angelica.rendering.tesr.VanillaEntityEffects;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Render.class)
public abstract class MixinRenderEntityShadowBatch {
    @Shadow @Final protected RenderManager renderManager;
    @Shadow protected float shadowSize;
    @Shadow protected float shadowOpaque;

    @Unique
    private final EntityShadowRenderer actinium$shadowRenderer = new EntityShadowRendererImpl();

    @Inject(method = "doRenderShadowAndFire(Lnet/minecraft/entity/Entity;DDDFF)V", at = @At("HEAD"))
    private void actinium$preserveMainViewShadow(Entity entityIn, double x, double y, double z, float yaw,
                                                 float partialTicks, CallbackInfo ci) {
        VanillaEntityEffects.preserveMainViewShadow(renderManager, entityIn, shadowSize, shadowOpaque);
    }

    /**
     * @author Actinium
     * @reason Submit receiver rectangles without constructing and transforming four CPU vertices.
     */
    @Overwrite
    private void renderShadow(Entity entity, double x, double y, double z, float alpha, float partialTicks) {
        actinium$shadowRenderer.render(renderManager, shadowSize, entity, x, y, z, alpha, partialTicks);
    }
}
