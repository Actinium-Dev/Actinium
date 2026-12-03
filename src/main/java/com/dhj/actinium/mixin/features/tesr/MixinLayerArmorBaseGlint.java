package com.dhj.actinium.mixin.features.tesr;

import com.dhj.actinium.resourcepack.item.ItemPackRendering;

import com.dhj.actinium.render.ArmorGlintBatching;
import com.gtnewhorizons.angelica.rendering.GlintClock;
import com.gtnewhorizons.angelica.rendering.tesr.GlintCapture;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.layers.LayerArmorBase;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LayerArmorBase.class)
public abstract class MixinLayerArmorBaseGlint {
    @Shadow @Final protected static ResourceLocation ENCHANTED_ITEM_GLINT_RES;
    @Shadow private boolean skipRenderGlint;

    @Redirect(method = "renderArmorLayer", at = @At(value = "INVOKE", ordinal = 1,
        target = "Lnet/minecraft/client/model/ModelBase;render(Lnet/minecraft/entity/Entity;FFFFFF)V"))
    private void actinium$captureArmorBase(ModelBase model, Entity entityIn, float limbSwing, float limbSwingAmount, float ageInTicks,
                                           float netHeadYaw, float headPitch, float scale,
                                           @Local(name = "itemstack") ItemStack stack, @Share("armorBase") LocalRef<ArmorGlintBatching> base) {
        base.set(ArmorGlintBatching.captureBase(model, entityIn, stack, skipRenderGlint || ItemPackRendering.overridesEquipmentGlint(stack),
            limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scale));
    }

    @Redirect(method = "renderArmorLayer", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/entity/layers/LayerArmorBase;renderEnchantedGlint(Lnet/minecraft/client/renderer/entity/RenderLivingBase;Lnet/minecraft/entity/EntityLivingBase;Lnet/minecraft/client/model/ModelBase;FFFFFFF)V"))
    private void actinium$queueArmorGlint(RenderLivingBase<?> p_188364_0_, EntityLivingBase p_188364_1_, ModelBase model,
                                          float p_188364_3_, float p_188364_4_, float p_188364_5_, float p_188364_6_, float p_188364_7_, float p_188364_8_,
                                          float p_188364_9_, @Share("armorBase") LocalRef<ArmorGlintBatching> base,
                                          @Local(name = "itemstack") ItemStack stack) {
        ArmorGlintBatching.renderGlint(stack, base.get(), p_188364_0_, p_188364_1_, model, ENCHANTED_ITEM_GLINT_RES,
            p_188364_3_, p_188364_4_, p_188364_5_, p_188364_6_, p_188364_7_, p_188364_8_, p_188364_9_);
    }

    @Inject(method = "renderEnchantedGlint", at = @At("HEAD"), cancellable = true)
    private static void actinium$applyWorldGlintOption(RenderLivingBase<?> p_188364_0_, EntityLivingBase p_188364_1_, ModelBase model,
                                                       float p_188364_3_, float p_188364_4_, float p_188364_5_, float p_188364_6_, float p_188364_7_,
                                                       float p_188364_8_, float p_188364_9_, CallbackInfo ci) {
        if (!ArmorGlintBatching.shouldRenderGlint()) ci.cancel();
    }

    @Redirect(method = "renderEnchantedGlint", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/GlStateManager;translate(FFF)V"))
    private static void actinium$useFrameGlintPhase(float x, float y, float z) {
        if (ArmorGlintBatching.isWorldArmor()) {
            GlintClock.translateArmorGlint();
        } else {
            GlStateManager.translate(x, y, z);
        }
    }

    @Redirect(method = "renderEnchantedGlint", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/model/ModelBase;render(Lnet/minecraft/entity/Entity;FFFFFF)V"))
    private static void actinium$drawArmorGlintLayer(ModelBase model, Entity entityIn, float limbSwing, float limbSwingAmount, float ageInTicks,
                                                     float netHeadYaw, float headPitch, float scale,
                                                     @Local(name = "i") int layer, @Share("firstLayer") LocalRef<GlintCapture> firstLayer) {
        firstLayer.set(ArmorGlintBatching.drawGlintLayer(model, entityIn, limbSwing, limbSwingAmount, ageInTicks,
            netHeadYaw, headPitch, scale, layer, firstLayer.get()));
    }
}
