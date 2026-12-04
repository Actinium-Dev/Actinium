package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.render.GuiGlStateBoundary;
import com.dhj.actinium.render.ArmorGlintBatching;
import net.coderbot.iris.gbuffer_overrides.matching.SpecialCondition;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.uniforms.ItemIdManager;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.layers.LayerArmorBase;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.inventory.EntityEquipmentSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LayerArmorBase.class)
public class LayerArmorBaseIrisMixin {
    @Inject(
        method = "renderArmorLayer(Lnet/minecraft/entity/EntityLivingBase;FFFFFFFLnet/minecraft/inventory/EntityEquipmentSlot;)V",
        at = @At("HEAD")
    )
    private void actinium$setArmorItemId(
        EntityLivingBase entityLivingBaseIn,
        float limbSwing,
        float limbSwingAmount,
        float partialTicks,
        float ageInTicks,
        float netHeadYaw,
        float headPitch,
        float scale,
        EntityEquipmentSlot slotIn,
        CallbackInfo ci
    ) {
        if (GuiGlStateBoundary.isEntityGuiSurface()) return;
        ItemIdManager.setItemId(entityLivingBaseIn.getItemStackFromSlot(slotIn));
    }

    @Inject(
        method = "renderArmorLayer(Lnet/minecraft/entity/EntityLivingBase;FFFFFFFLnet/minecraft/inventory/EntityEquipmentSlot;)V",
        at = @At("RETURN")
    )
    private void actinium$resetArmorItemId(
        EntityLivingBase entityLivingBaseIn,
        float limbSwing,
        float limbSwingAmount,
        float partialTicks,
        float ageInTicks,
        float netHeadYaw,
        float headPitch,
        float scale,
        EntityEquipmentSlot slotIn,
        CallbackInfo ci
    ) {
        if (GuiGlStateBoundary.isEntityGuiSurface()) return;
        ItemIdManager.resetItemId();
    }

    @Inject(
        method = "renderEnchantedGlint(Lnet/minecraft/client/renderer/entity/RenderLivingBase;Lnet/minecraft/entity/EntityLivingBase;Lnet/minecraft/client/model/ModelBase;FFFFFFF)V",
        at = @At("HEAD")
    )
    private static void actinium$beginArmorGlint(
        RenderLivingBase<?> p_188364_0_,
        EntityLivingBase p_188364_1_,
        ModelBase model,
        float p_188364_3_,
        float p_188364_4_,
        float p_188364_5_,
        float p_188364_6_,
        float p_188364_7_,
        float p_188364_8_,
        float p_188364_9_,
        CallbackInfo ci
    ) {
        if (GuiGlStateBoundary.isEntityGuiSurface() || !ArmorGlintBatching.shouldRenderGlint()) return;
        GbufferPrograms.setupSpecialRenderCondition(SpecialCondition.GLINT);
    }

    @Inject(
        method = "renderEnchantedGlint(Lnet/minecraft/client/renderer/entity/RenderLivingBase;Lnet/minecraft/entity/EntityLivingBase;Lnet/minecraft/client/model/ModelBase;FFFFFFF)V",
        at = @At("RETURN")
    )
    private static void actinium$endArmorGlint(
        RenderLivingBase<?> p_188364_0_,
        EntityLivingBase p_188364_1_,
        ModelBase model,
        float p_188364_3_,
        float p_188364_4_,
        float p_188364_5_,
        float p_188364_6_,
        float p_188364_7_,
        float p_188364_8_,
        float p_188364_9_,
        CallbackInfo ci
    ) {
        if (GuiGlStateBoundary.isEntityGuiSurface() || !ArmorGlintBatching.shouldRenderGlint()) return;
        GbufferPrograms.teardownSpecialRenderCondition();
    }
}
