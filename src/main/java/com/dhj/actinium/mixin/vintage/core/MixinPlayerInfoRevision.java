package com.dhj.actinium.mixin.vintage.core;

import com.dhj.actinium.mixinterface.vintage.core.PlayerInfoRevision;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.network.NetworkPlayerInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.UUID;

@Mixin(NetHandlerPlayClient.class)
public abstract class MixinPlayerInfoRevision implements PlayerInfoRevision {
    @Unique
    private long actinium$playerInfoRevision;

    @Override
    public long actinium$getPlayerInfoRevision() {
        return actinium$playerInfoRevision;
    }

    @Redirect(method = "handlePlayerListItem", at = @At(value = "INVOKE",
        target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", remap = false))
    private Object actinium$trackPlayerInfoReplacement(Map<UUID, NetworkPlayerInfo> entries, Object id, Object info) {
        final NetworkPlayerInfo previous = entries.put((UUID) id, (NetworkPlayerInfo) info);
        actinium$playerInfoRevision++;
        return previous;
    }

    @Redirect(method = "handlePlayerListItem", at = @At(value = "INVOKE",
        target = "Ljava/util/Map;remove(Ljava/lang/Object;)Ljava/lang/Object;", remap = false))
    private Object actinium$trackPlayerInfoRemoval(Map<UUID, NetworkPlayerInfo> entries, Object id) {
        final NetworkPlayerInfo previous = entries.remove(id);
        actinium$playerInfoRevision++;
        return previous;
    }

    @Inject(method = "cleanup", at = @At("RETURN"))
    private void actinium$invalidatePlayerInfo(CallbackInfo ci) {
        actinium$playerInfoRevision++;
    }
}
