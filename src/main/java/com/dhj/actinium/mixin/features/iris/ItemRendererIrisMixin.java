package com.dhj.actinium.mixin.features.iris;

import com.dhj.actinium.render.world.WorldFrameHistory;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.gtnewhorizons.angelica.compat.mojang.InteractionHand;
import net.coderbot.iris.debug.ShaderRegressionDebug;
import net.coderbot.iris.pipeline.HandRenderer;
import net.coderbot.iris.uniforms.ItemIdManager;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemRenderer;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumHandSide;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemRenderer.class)
public class ItemRendererIrisMixin {
    @WrapOperation(method = "renderItemInFirstPerson(F)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/renderer/ItemRenderer;renderItemInFirstPerson(Lnet/minecraft/client/entity/AbstractClientPlayer;FFLnet/minecraft/util/EnumHand;FLnet/minecraft/item/ItemStack;F)V"),
        require = 2)
    private void actinium$renderTrackedHand(ItemRenderer renderer, AbstractClientPlayer player, float partialTicks,
                                            float pitch, EnumHand hand, float swingProgress, ItemStack stack,
                                            float equipProgress, Operation<Void> original) {
        WorldFrameHistory.renderHand(hand, () ->
            original.call(renderer, player, partialTicks, pitch, hand, swingProgress, stack, equipProgress));
    }

    @Inject(method = "renderItemInFirstPerson(Lnet/minecraft/client/entity/AbstractClientPlayer;FFLnet/minecraft/util/EnumHand;FLnet/minecraft/item/ItemStack;F)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ItemRenderer;renderItemSide(Lnet/minecraft/entity/EntityLivingBase;Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/renderer/block/model/ItemCameraTransforms$TransformType;Z)V"))
    private void actinium$captureHeldItem(CallbackInfo ci) {
        WorldFrameHistory.captureHandItem();
    }

    @Inject(method = "renderMapFirstPerson(Lnet/minecraft/item/ItemStack;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/Tessellator;draw()V"))
    private void actinium$captureMap(CallbackInfo ci) {
        WorldFrameHistory.captureHandItem();
    }

    @Inject(method = {"renderArm(Lnet/minecraft/util/EnumHandSide;)V", "renderArmFirstPerson(FFLnet/minecraft/util/EnumHandSide;)V"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/RenderPlayer;renderRightArm(Lnet/minecraft/client/entity/AbstractClientPlayer;)V"),
        require = 2)
    private void actinium$captureRightArm(CallbackInfo ci) {
        WorldFrameHistory.captureArm(EnumHandSide.RIGHT);
    }

    @Inject(method = {"renderArm(Lnet/minecraft/util/EnumHandSide;)V", "renderArmFirstPerson(FFLnet/minecraft/util/EnumHandSide;)V"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/RenderPlayer;renderLeftArm(Lnet/minecraft/client/entity/AbstractClientPlayer;)V"),
        require = 2)
    private void actinium$captureLeftArm(CallbackInfo ci) {
        WorldFrameHistory.captureArm(EnumHandSide.LEFT);
    }

    @Inject(method = "renderItemInFirstPerson(F)V", at = @At("HEAD"), cancellable = true)
    private void actinium$skipWrongHandPass(float partialTicks, CallbackInfo ci) {
        if (!IrisApi.getInstance().isShaderPackInUse()) {
            return;
        }

        boolean mainHandTranslucent = HandRenderer.INSTANCE.isHandTranslucent(InteractionHand.MAIN_HAND);
        boolean cancel = HandRenderer.INSTANCE.isRenderingSolid() == mainHandTranslucent;
        if (cancel) {
            ci.cancel();
        }
    }

    @Inject(
        method = "renderItemInFirstPerson(Lnet/minecraft/client/entity/AbstractClientPlayer;FFLnet/minecraft/util/EnumHand;FLnet/minecraft/item/ItemStack;F)V",
        at = @At("HEAD")
    )
    private void actinium$setFirstPersonItemId(
        AbstractClientPlayer player,
        float partialTicks,
        float pitch,
        EnumHand hand,
        float swingProgress,
        ItemStack stack,
        float equipProgress,
        CallbackInfo ci
    ) {
        ItemIdManager.setItemId(stack);
        ShaderRegressionDebug.logItemState("first-person-head", stack);
    }

    @Inject(
        method = "renderItemInFirstPerson(Lnet/minecraft/client/entity/AbstractClientPlayer;FFLnet/minecraft/util/EnumHand;FLnet/minecraft/item/ItemStack;F)V",
        at = @At("RETURN")
    )
    private void actinium$resetFirstPersonItemId(
        AbstractClientPlayer player,
        float partialTicks,
        float pitch,
        EnumHand hand,
        float swingProgress,
        ItemStack stack,
        float equipProgress,
        CallbackInfo ci
    ) {
        ShaderRegressionDebug.logItemState("first-person-return", stack);
        ItemIdManager.resetItemId();
    }

    @Inject(
        method = "renderItemSide(Lnet/minecraft/entity/EntityLivingBase;Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/renderer/block/model/ItemCameraTransforms$TransformType;Z)V",
        at = @At("HEAD")
    )
    private void actinium$setHeldItemId(
        EntityLivingBase entity,
        ItemStack stack,
        ItemCameraTransforms.TransformType transform,
        boolean leftHanded,
        CallbackInfo ci
    ) {
        ItemIdManager.setItemId(stack);
        ShaderRegressionDebug.logItemState("held-item-head", stack);
    }

    @Inject(
        method = "renderItemSide(Lnet/minecraft/entity/EntityLivingBase;Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/renderer/block/model/ItemCameraTransforms$TransformType;Z)V",
        at = @At("RETURN")
    )
    private void actinium$resetHeldItemId(
        EntityLivingBase entity,
        ItemStack stack,
        ItemCameraTransforms.TransformType transform,
        boolean leftHanded,
        CallbackInfo ci
    ) {
        ShaderRegressionDebug.logItemState("held-item-return", stack);
        ItemIdManager.resetItemId();
    }
}
