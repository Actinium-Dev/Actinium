package com.dhj.actinium.mixin.resourcepack.gui;

import com.dhj.actinium.resourcepack.gui.ResourcePackLoadingScreens;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.play.server.SPacketJoinGame;
import net.minecraft.network.play.server.SPacketRespawn;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NetHandlerPlayClient.class)
abstract class MixinLoadingDestination {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void actinium$initialDimension(CallbackInfo ci) {
        ResourcePackLoadingScreens.setDimension(0);
    }

    @Inject(method = "handleJoinGame", at = @At(value = "INVOKE", shift = At.Shift.AFTER, target =
            "Lnet/minecraft/network/PacketThreadUtil;checkThreadAndEnqueue(Lnet/minecraft/network/Packet;Lnet/minecraft/network/INetHandler;Lnet/minecraft/util/IThreadListener;)V"))
    private void actinium$joinDestination(SPacketJoinGame packet, CallbackInfo ci) {
        ResourcePackLoadingScreens.setDimension(packet.getDimension());
    }

    @Inject(method = "handleRespawn", at = @At(value = "INVOKE", shift = At.Shift.AFTER, target =
            "Lnet/minecraft/network/PacketThreadUtil;checkThreadAndEnqueue(Lnet/minecraft/network/Packet;Lnet/minecraft/network/INetHandler;Lnet/minecraft/util/IThreadListener;)V"))
    private void actinium$respawnDestination(SPacketRespawn packet, CallbackInfo ci) {
        ResourcePackLoadingScreens.setDimension(packet.getDimensionID());
    }
}
