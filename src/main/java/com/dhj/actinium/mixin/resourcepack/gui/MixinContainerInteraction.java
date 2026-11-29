package com.dhj.actinium.mixin.resourcepack.gui;

import com.dhj.actinium.resourcepack.gui.ResourcePackGuis;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerControllerMP.class)
public abstract class MixinContainerInteraction {
    @Inject(method = "processRightClickBlock", at = @At("HEAD"))
    private void actinium$block(EntityPlayerSP player, WorldClient world, BlockPos pos, EnumFacing face, Vec3d hit,
                               EnumHand hand, CallbackInfoReturnable<EnumActionResult> cir) {
        ResourcePackGuis.clicked(world, pos);
    }

    @Inject(method = "interactWithEntity(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/entity/Entity;Lnet/minecraft/util/EnumHand;)Lnet/minecraft/util/EnumActionResult;", at = @At("HEAD"))
    private void actinium$entity(EntityPlayer player, Entity entity, EnumHand hand, CallbackInfoReturnable<EnumActionResult> cir) {
        ResourcePackGuis.clicked(entity);
    }

    @Inject(method = "interactWithEntity(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/RayTraceResult;Lnet/minecraft/util/EnumHand;)Lnet/minecraft/util/EnumActionResult;", at = @At("HEAD"))
    private void actinium$entityAt(EntityPlayer player, Entity entity, RayTraceResult hit, EnumHand hand,
                                  CallbackInfoReturnable<EnumActionResult> cir) {
        ResourcePackGuis.clicked(entity);
    }
}
