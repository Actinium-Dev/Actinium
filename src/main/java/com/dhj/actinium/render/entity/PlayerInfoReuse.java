package com.dhj.actinium.render.entity;

import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.network.NetworkPlayerInfo;

import javax.annotation.Nullable;
import java.util.Objects;
import java.util.UUID;

/** Reuses one live player-info reference while preserving the skin field's UUID ownership. */
public final class PlayerInfoReuse {
    private NetHandlerPlayClient connection;
    private long revision;
    private UUID requestedId;
    private NetworkPlayerInfo info;

    /** Reuses the live object while its connection, revision and requested UUID still match. */
    @Nullable
    public NetworkPlayerInfo resolve(NetHandlerPlayClient currentConnection, long currentRevision, @Nullable UUID id) {
        if (connection == currentConnection && revision == currentRevision && Objects.equals(id, requestedId)) return info;
        final NetworkPlayerInfo resolved = currentConnection.getPlayerInfo(id);
        connection = currentConnection;
        revision = currentRevision;
        requestedId = id;
        info = resolved;
        return resolved;
    }

    /** Updates the existing skin field only when the resolved object belongs to that entity UUID. */
    @Nullable
    public NetworkPlayerInfo skinInfo(UUID entityId, @Nullable NetworkPlayerInfo existing) {
        if (info == existing) return existing;
        return entityId.equals(requestedId) && (info == null || entityId.equals(info.getGameProfile().getId())) ? info : existing;
    }
}
