package com.dhj.actinium.render.entity;

import com.dhj.actinium.mixin.vintage.core.terrain.AccessorChunk;
import com.dhj.actinium.mixin.vintage.core.terrain.AccessorChunkProviderClient;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.world.chunk.Chunk;

import java.util.List;
import java.util.function.Consumer;

public class EntityGatherer {
    public static final int NUM_PASSES = 2;

    private final List<Entity>[] entityLists;
    private final Consumer<Entity> addEntity;
    private boolean collected;

    @SuppressWarnings("unchecked")
    public EntityGatherer() {
        this.entityLists = new List[NUM_PASSES];
        for (int i = 0; i < NUM_PASSES; i++) {
            this.entityLists[i] = new ObjectArrayList<>();
        }
        var entityLists = this.entityLists;
        this.addEntity = entity -> {
            for (int i = 0; i < NUM_PASSES; i++) {
                if (entity.shouldRenderInPass(i)) {
                    entityLists[i].add(entity);
                }
            }
        };
    }

    private void collectChunk(Chunk chunk) {
        if (!((AccessorChunk)chunk).celeritas$getHasEntities()) return;
        // A saved chunk can retain hasEntities after its last entity has left.
        // Keep the chunk's own ordering and multipart entities, including those outside the loaded list.
        for (ClassInheritanceMultiMap<Entity> map : chunk.getEntityLists()) {
            if (!map.isEmpty()) map.forEach(addEntity);
        }
    }

    /** Reuse the first Forge pass unless the pack suppresses the visible list for this view. */
    public List<Entity>[] forPass(WorldClient world, int pass, boolean skipVisibleEntities) {
        if (skipVisibleEntities) {
            clear();
        } else if (pass == 0 || !collected) {
            clear();
            getLoadedEntityList(world);
        }
        return entityLists;
    }

    public void clear() {
        collected = false;
        for (int i = 0; i < NUM_PASSES; i++) {
            entityLists[i].clear();
        }
    }

    public List<Entity>[] getLoadedEntityList(WorldClient world) {
        if (world.getChunkProvider() instanceof AccessorChunkProviderClient provider) {
            // Some fastutil versions traverse linked maps in hash order in values().forEach().
            for (Chunk chunk : provider.celeritas$getLoadedChunks().values()) {
                collectChunk(chunk);
            }
        } else {
            world.loadedEntityList.forEach(addEntity);
        }
        collected = true;
        return entityLists;
    }
}

