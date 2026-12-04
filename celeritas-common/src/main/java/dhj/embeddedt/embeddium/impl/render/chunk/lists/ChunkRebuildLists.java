package dhj.embeddedt.embeddium.impl.render.chunk.lists;

import dhj.embeddedt.embeddium.impl.render.chunk.ChunkUpdateType;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import it.unimi.dsi.fastutil.objects.Object2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue;

import java.util.EnumMap;
import java.util.Map;

/**
 * The list of render sections that need to be rebuilt.
 * @param byUpdateType a map from update type to the appropriate list of sections
 * @param hasAdditionalUpdates whether there were additional updates not queued for efficiency reasons
 */
public record ChunkRebuildLists(Map<ChunkUpdateType, ObjectArrayFIFOQueue<RenderSection>> byUpdateType,
                                boolean hasAdditionalUpdates, Object2IntMap<ChunkUpdateType> queueOverflowCounts) {
    public static ChunkRebuildLists empty() {
        Map<ChunkUpdateType, ObjectArrayFIFOQueue<RenderSection>> rebuildLists = new EnumMap<>(ChunkUpdateType.class);

        for (var type : ChunkUpdateType.VALUES) {
            rebuildLists.put(type, new ObjectArrayFIFOQueue<>());
        }

        return new ChunkRebuildLists(rebuildLists, false, new Object2IntLinkedOpenHashMap<>());
    }

    public boolean isEmpty() {
        if (hasAdditionalUpdates) {
            return false;
        }
        for (var queue : byUpdateType.values()) {
            if (!queue.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    public int getUpdateCount(ChunkUpdateType type) {
        return byUpdateType.get(type).size() + queueOverflowCounts.getInt(type);
    }
}
