package com.dhj.actinium.client.world;

import net.minecraft.util.math.ChunkPos;

import java.util.Collection;
import java.util.Set;

/** Stores only the inputs of the last completed client chunk-range rebuild. */
final class ClientVisibleChunksImpl implements ClientVisibleChunks {
    /** Identifies the last completed range while allowing an initial center and distance of zero. */
    private int chunkX, chunkZ, renderDistance;
    private boolean initialized;
    /** Selects whether this tick needs to intersect the previous active set with the new range. */
    private boolean rangeChanged;

    @Override
    public void refresh(Set<ChunkPos> visible, int chunkX, int chunkZ, int renderDistance) {
        if (initialized && this.chunkX == chunkX && this.chunkZ == chunkZ && this.renderDistance == renderDistance) {
            rangeChanged = false;
            return;
        }

        visible.clear();
        for (int x = -renderDistance; x <= renderDistance; x++) {
            for (int z = -renderDistance; z <= renderDistance; z++) {
                visible.add(new ChunkPos(chunkX + x, chunkZ + z));
            }
        }
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.renderDistance = renderDistance;
        initialized = true;
        rangeChanged = true;
    }

    @Override
    public boolean retainActiveChunks(Set<?> active, Collection<?> visible) {
        return rangeChanged && active.retainAll(visible);
    }
}
