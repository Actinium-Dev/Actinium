package com.dhj.actinium.render.entity;

import com.dhj.actinium.mixin.vintage.core.terrain.AccessorChunk;
import com.dhj.actinium.mixin.vintage.core.terrain.AccessorChunkProviderClient;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.world.chunk.Chunk;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class EntityGathererTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void preservesChunkAndSectionOrderAcrossPassesAndClearsBetweenFrames() {
        var world = mock(WorldClient.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var provider = mock(ChunkProviderClient.class, withSettings().mockMaker(MockMakers.SUBCLASS)
                .extraInterfaces(AccessorChunkProviderClient.class));
        var chunks = new Long2ObjectLinkedOpenHashMap<Chunk>();
        when(world.getChunkProvider()).thenReturn(provider);
        when(((AccessorChunkProviderClient) provider).celeritas$getLoadedChunks()).thenReturn(chunks);

        Entity first = entity(true, false);
        Entity both = entity(true, true);
        Entity last = entity(false, true);
        chunks.put(42L, chunk(first, null, both));
        chunks.put(7L, chunk(null, null));
        chunks.put(0L, chunk(last));

        var gatherer = new EntityGatherer();
        var passes = gatherer.getLoadedEntityList(world);
        assertEquals(List.of(first, both), passes[0]);
        assertEquals(List.of(both, last), passes[1]);

        gatherer.clear();
        chunks.remove(42L);
        passes = gatherer.getLoadedEntityList(world);
        assertTrue(passes[0].isEmpty());
        assertEquals(List.of(last), passes[1]);
    }

    @Test
    void suppressedViewsClearBothPassesWithoutReadingChunksOrReusingShadowEntities() {
        var world = mock(WorldClient.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        var provider = mock(ChunkProviderClient.class, withSettings().mockMaker(MockMakers.SUBCLASS)
                .extraInterfaces(AccessorChunkProviderClient.class));
        var chunks = new Long2ObjectLinkedOpenHashMap<Chunk>();
        when(world.getChunkProvider()).thenReturn(provider);
        when(((AccessorChunkProviderClient) provider).celeritas$getLoadedChunks()).thenReturn(chunks);
        Entity both = entity(true, true);
        chunks.put(0L, chunk(both));
        var gatherer = new EntityGatherer();
        assertEquals(List.of(both), gatherer.forPass(world, 0, false)[0]);
        assertEquals(List.of(both), gatherer.forPass(world, 1, false)[1]);
        for (int pass = 0; pass < 2; pass++) {
            var skipped = gatherer.forPass(world, pass, true);
            assertTrue(skipped[0].isEmpty());
            assertTrue(skipped[1].isEmpty());
        }
        verify(world, times(1)).getChunkProvider();

        Entity next = entity(false, true);
        chunks.put(0L, chunk(next));
        assertEquals(List.of(next), gatherer.forPass(world, 1, false)[1]);
        assertTrue(gatherer.forPass(world, 1, true)[1].isEmpty());
    }

    private static Entity entity(boolean opaque, boolean translucent) {
        Entity entity = mock(Entity.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(entity.shouldRenderInPass(0)).thenReturn(opaque);
        when(entity.shouldRenderInPass(1)).thenReturn(translucent);
        return entity;
    }

    @SuppressWarnings("unchecked")
    private static Chunk chunk(Entity... entities) {
        Chunk chunk = mock(Chunk.class, withSettings().mockMaker(MockMakers.SUBCLASS)
                .extraInterfaces(AccessorChunk.class));
        when(((AccessorChunk) chunk).celeritas$getHasEntities()).thenReturn(true);
        ClassInheritanceMultiMap<Entity>[] sections = new ClassInheritanceMultiMap[entities.length];
        for (int i = 0; i < entities.length; i++) {
            sections[i] = new ClassInheritanceMultiMap<>(Entity.class);
            if (entities[i] != null) sections[i].add(entities[i]);
        }
        when(chunk.getEntityLists()).thenReturn(sections);
        return chunk;
    }
}
