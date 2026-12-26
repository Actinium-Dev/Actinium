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

    public void clear() {
        for (int i = 0; i < NUM_PASSES; i++) {
            entityLists[i].clear();
        }
    }

    public List<Entity>[] getLoadedEntityList(WorldClient world) {
        // Iterate directly over chunk entity lists where possible - mods may create multipart entities that are not
        // added to the main loadedEntityList.
        if (world.getChunkProvider() instanceof AccessorChunkProviderClient provider) {
            // Some fastutil versions traverse linked maps in hash order in values().forEach().
            for (Chunk chunk : provider.celeritas$getLoadedChunks().values()) {
                collectChunk(chunk);
            }
        } else {
            // Best we can do is the loaded entity list - this will miss some multipart entities
            world.loadedEntityList.forEach(addEntity);
        }
        return this.entityLists;
    }
}

