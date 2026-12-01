package com.dhj.actinium.mixin.features.iris;

import com.gtnewhorizons.angelica.rendering.tesr.EntityRenderCalls;
import com.dhj.actinium.mixinterface.features.iris.LivingEntityLayerAccess;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.entity.EntityLivingBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(RenderLivingBase.class)
public abstract class RenderLivingBaseDeferredOverlayMixin {

    @Redirect(
        method = "renderLayers",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/layers/LayerRenderer;doRenderLayer(Lnet/minecraft/entity/EntityLivingBase;FFFFFFF)V",
            ordinal = 0
        )
    )
    private void actinium$runLayer(
        LayerRenderer<?> layer,
        EntityLivingBase entity,
        float limbSwing,
        float limbSwingAmount,
        float partialTicks,
        float ageInTicks,
        float netHeadYaw,
        float headPitch,
        float scale
    ) {
        EntityRenderCalls.renderLayer((LivingEntityLayerAccess) this,
            layer, entity, limbSwing, limbSwingAmount, partialTicks, ageInTicks, netHeadYaw, headPitch, scale);
    }
}
