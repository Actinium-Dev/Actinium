package com.dhj.actinium.mixin.vintage.core;

import com.dhj.actinium.mixinterface.vintage.core.PlayerInfoRevision;
import com.dhj.actinium.render.entity.PlayerInfoReuse;
import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.network.NetworkPlayerInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.UUID;

@Mixin(AbstractClientPlayer.class)
public abstract class MixinClientPlayerInfo {
    @Shadow
    private NetworkPlayerInfo playerInfo;

    @Unique
    private final PlayerInfoReuse actinium$playerInfoReuse = new PlayerInfoReuse();

    @Redirect(method = {"isSpectator", "isCreative"}, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/network/NetHandlerPlayClient;getPlayerInfo(Ljava/util/UUID;)Lnet/minecraft/client/network/NetworkPlayerInfo;"))
    private NetworkPlayerInfo actinium$reuseGameModePlayerInfo(NetHandlerPlayClient connection, UUID id) {
        if (!ClientRenderThread.isCurrent()) return connection.getPlayerInfo(id);
        final NetworkPlayerInfo info = actinium$playerInfoReuse.resolve(connection,
            ((PlayerInfoRevision) connection).actinium$getPlayerInfoRevision(), id);
        playerInfo = actinium$playerInfoReuse.skinInfo(((AbstractClientPlayer) (Object) this).getUniqueID(), playerInfo);
        return info;
    }
}
