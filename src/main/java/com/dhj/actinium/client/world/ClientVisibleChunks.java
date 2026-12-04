package com.dhj.actinium.client.world;

import net.minecraft.util.math.ChunkPos;

import java.util.Collection;
import java.util.Set;

/** Reuses a client world's visible chunk range until its center or distance changes. */
public interface ClientVisibleChunks {
    /** Creates range state owned by one client world. */
    static ClientVisibleChunks create() {
        return new ClientVisibleChunksImpl();
    }

    /** Rebuilds the supplied set only when the visible range changes. */
    void refresh(Set<ChunkPos> visible, int chunkX, int chunkZ, int renderDistance);

    /** Retains active chunks after refresh; an unchanged range already contains every active chunk. */
    boolean retainActiveChunks(Set<?> active, Collection<?> visible);
}
