package com.dhj.actinium.render.entity;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import net.minecraft.entity.Entity;
import net.minecraft.init.Bootstrap;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityLightingScopeTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void registeredClientUsesStableScopesWhileOtherThreadsKeepTheirOwnScopes() throws Exception {
        final Thread previousOwner = ClientRenderThread.get();
        try (var worker = Executors.newSingleThreadExecutor()) {
            ClientRenderThread.bind(null);
            final EntityLighting beforeStartup = EntityLighting.current();
            final EntityLighting workerLighting = worker.submit(EntityLighting::current).get(10, TimeUnit.SECONDS);
            assertNotSame(beforeStartup, workerLighting);

            ClientRenderThread.bind(Thread.currentThread());
            final EntityLighting client = EntityLighting.current();
            assertNotSame(beforeStartup, client);
            assertNotSame(workerLighting, client);
            final Probe parent = new Probe(new LightWorld());
            final Probe child = new Probe(new LightWorld());
            final int outer = client.begin(parent);
            try {
                worker.submit(() -> {
                    final EntityLighting other = EntityLighting.current();
                    assertSame(workerLighting, other);
                    final int nested = other.begin(child);
                    try {
                        assertEquals(outer, nested);
                        assertEquals(-1, other.beginRenderer(child));
                        assertFalse(ClientRenderThread.isCurrent());
                    } finally {
                        other.end(nested);
                    }
                }).get(10, TimeUnit.SECONDS);
                assertSame(client, EntityLighting.current());
                assertEquals(-1, client.beginRenderer(parent));
            } finally {
                client.end(outer);
            }

            ClientRenderThread.bind(null);
            assertSame(beforeStartup, EntityLighting.current());
            ClientRenderThread.bind(Thread.currentThread());
            assertSame(client, EntityLighting.current());
        } finally {
            ClientRenderThread.bind(previousOwner);
        }
    }

    @Test
    void retainsRawWorldLightAndAppliesCurrentDynamicLightOncePerPackedRequest() {
        final Factory factory = new Factory();
        final EntityLighting lighting = new EntityLightingImpl(factory);
        final Probe entity = new Probe(new LightWorld());
        final int scope = lighting.begin(entity);
        try {
            assertEquals(entity.lightWorld.rawPacked + 3, lighting.packedLight(entity));
            entity.lightWorld.dynamic = 9;
            assertEquals(entity.lightWorld.rawPacked + 9, lighting.packedLight(entity));
            assertEquals(entity.lightWorld.locatedBrightness, lighting.brightness(entity));
            assertEquals(entity.lightWorld.locatedBrightness, lighting.brightness(entity));
            assertEquals(1, entity.lightWorld.columnQueries);
            assertEquals(1, entity.lightWorld.packedQueries);
            assertEquals(1, entity.lightWorld.locatedQueries);
            assertEquals(0, entity.lightWorld.floatQueries);
            assertEquals(2, entity.lightWorld.merges);
            assertEquals(4, entity.eyeQueries);
        } finally {
            lighting.end(scope);
        }
        assertNull(factory.sources.get(1).world);
    }

    @Test
    void floatOnlyRenderingDoesNotFetchPackedLightAndUnscopedCallsDoNotRetainValues() {
        final Factory factory = new Factory();
        final EntityLighting lighting = new EntityLightingImpl(factory);
        final Probe entity = new Probe(new LightWorld());
        int scope = lighting.beginRenderer(entity);
        try {
            assertEquals(entity.lightWorld.originalBrightness, lighting.brightness(entity));
            assertEquals(entity.lightWorld.originalBrightness, lighting.brightness(entity));
            assertEquals(1, entity.lightWorld.floatQueries);
            assertEquals(0, entity.lightWorld.packedQueries);
        } finally {
            lighting.end(scope);
        }
        lighting.brightness(entity);
        lighting.brightness(entity);
        assertEquals(3, entity.lightWorld.floatQueries);
        assertNull(factory.sources.getFirst().world);
        lighting.packedLight(entity);
        assertFalse(entity.lightWorld.retained);
        assertNull(factory.sources.getFirst().world);
    }

    @Test
    void resamplesWorldAndEyePositionChangesAndUpdatesSkyWithoutRelocatingChunks() {
        final EntityLighting lighting = new EntityLightingImpl(Source::new);
        final Probe entity = new Probe(new LightWorld());
        entity.posX = -0.25D;
        entity.posY = 12.25D;
        entity.posZ = -16.5D;
        final int scope = lighting.begin(entity);
        try {
            lighting.packedLight(entity);
            assertEquals(-1, entity.lightWorld.x);
            assertEquals(13, entity.lightWorld.y);
            assertEquals(-17, entity.lightWorld.z);
            entity.eyeHeight = 2.0F;
            lighting.packedLight(entity);
            assertEquals(2, entity.lightWorld.packedQueries);
            assertEquals(14, entity.lightWorld.y);
            entity.posX = -1.25D;
            lighting.packedLight(entity);
            assertEquals(3, entity.lightWorld.packedQueries);
            assertEquals(2, entity.lightWorld.columnQueries);
            lighting.brightness(entity);
            entity.lightWorld.sky++;
            lighting.brightness(entity);
            assertEquals(2, entity.lightWorld.locatedQueries);
            assertEquals(3, entity.lightWorld.packedQueries);

            final LightWorld previous = entity.lightWorld;
            entity.lightWorld = new LightWorld();
            entity.lightWorld.rawPacked += 16;
            lighting.packedLight(entity);
            assertEquals(1, entity.lightWorld.packedQueries);
            assertEquals(3, previous.packedQueries);
        } finally {
            lighting.end(scope);
        }
        final int next = lighting.begin(entity);
        try {
            lighting.packedLight(entity);
            assertEquals(2, entity.lightWorld.packedQueries);
        } finally {
            lighting.end(next);
        }
    }

    @Test
    void nestedFailureRestoresTheParentAndInnerRendererReusesItsScope() {
        final Factory factory = new Factory();
        final EntityLighting lighting = new EntityLightingImpl(factory);
        final Probe parent = new Probe(new LightWorld());
        final Probe child = new Probe(new LightWorld());
        final int outer = lighting.begin(parent);
        try {
            lighting.packedLight(parent);
            final int renderer = lighting.beginRenderer(parent);
            try {
                lighting.brightness(parent);
                assertEquals(-1, renderer);
            } finally {
                lighting.end(renderer);
            }
            assertThrows(IllegalArgumentException.class, () -> {
                final int inner = lighting.begin(child);
                try {
                    lighting.packedLight(child);
                    throw new IllegalArgumentException("renderer failed");
                } finally {
                    lighting.end(inner);
                }
            });
            lighting.packedLight(parent);
            assertEquals(1, parent.lightWorld.packedQueries);
            assertEquals(1, child.lightWorld.packedQueries);
            assertNull(factory.sources.get(2).world);
            assertEquals(parent.lightWorld, factory.sources.get(1).world);
        } finally {
            lighting.end(outer);
        }
        assertNull(factory.sources.get(1).world);
    }

    @Test
    void unloadedColumnsSkipEyeHeightAndBoundarySamplesKeepTheWorldFloatQuery() {
        final EntityLighting lighting = new EntityLightingImpl(Source::new);
        final Probe entity = new Probe(new LightWorld());
        entity.lightWorld.loaded = false;
        int scope = lighting.begin(entity);
        try {
            assertEquals(entity.lightWorld.dynamic, lighting.packedLight(entity));
            assertEquals(0.0F, lighting.brightness(entity));
            assertEquals(0, entity.eyeQueries);
            assertEquals(0, entity.lightWorld.packedQueries);
            assertEquals(0, entity.lightWorld.floatQueries);
        } finally {
            lighting.end(scope);
        }
        entity.lightWorld.loaded = true;
        entity.lightWorld.canLocate = false;
        scope = lighting.begin(entity);
        try {
            lighting.packedLight(entity);
            assertEquals(entity.lightWorld.originalBrightness, lighting.brightness(entity));
            lighting.brightness(entity);
            assertEquals(0, entity.lightWorld.locatedQueries);
            assertEquals(1, entity.lightWorld.floatQueries);
        } finally {
            lighting.end(scope);
        }
    }

    @Test
    void repeatedInvocationsReuseTheirAllocatedSources() {
        final Factory factory = new Factory();
        final EntityLighting lighting = new EntityLightingImpl(factory);
        final int initialSources = factory.sources.size();
        final Probe entity = new Probe(new LightWorld());
        for (int i = 0; i < 200; i++) {
            final int scope = lighting.begin(entity);
            try {
                lighting.packedLight(entity);
                lighting.brightness(entity);
            } finally {
                lighting.end(scope);
            }
        }
        assertEquals(initialSources, factory.sources.size());
        assertTrue(factory.sources.stream().allMatch(source -> source.world == null));
    }

    @Test
    void deepFailureUnwindsGrownStorageAndReusesItForTheNextInvocation() {
        final Factory factory = new Factory();
        final EntityLighting lighting = new EntityLightingImpl(factory);
        final Probe[] entities = new Probe[9];
        for (int i = 0; i < entities.length; i++) {
            entities[i] = new Probe(new LightWorld());
            entities[i].lightWorld.rawPacked += i * 16;
            entities[i].posX = i * 2.5D;
        }
        final int[] scopes = new int[entities.length];
        int allocatedSources = 0;
        for (int invocation = 0; invocation < 2; invocation++) {
            assertThrows(IllegalArgumentException.class, () -> {
                int opened = 0;
                try {
                    for (int i = 0; i < entities.length; i++) {
                        scopes[i] = lighting.begin(entities[i]);
                        opened++;
                        assertEquals(entities[i].lightWorld.rawPacked + entities[i].lightWorld.dynamic,
                            lighting.packedLight(entities[i]));
                        assertEquals(entities[i].lightWorld.locatedBrightness, lighting.brightness(entities[i]));
                    }
                    throw new IllegalArgumentException("nested renderer failed");
                } finally {
                    for (int i = opened - 1; i >= 0; i--) {
                        try {
                            assertEquals(entities[i].lightWorld.rawPacked + entities[i].lightWorld.dynamic,
                                lighting.packedLight(entities[i]));
                            assertEquals(entities[i].lightWorld.locatedBrightness, lighting.brightness(entities[i]));
                        } finally {
                            lighting.end(scopes[i]);
                        }
                    }
                }
            });
            for (Probe entity : entities) {
                assertEquals(invocation + 1, entity.lightWorld.packedQueries);
                assertEquals(invocation + 1, entity.lightWorld.locatedQueries);
            }
            assertTrue(factory.sources.stream().allMatch(source -> source.world == null));
            if (invocation == 0) allocatedSources = factory.sources.size();
            else assertEquals(allocatedSources, factory.sources.size());
        }
    }

    private static final class LightWorld {
        int rawPacked = 0xA00040;
        int dynamic = 3;
        int sky;
        float originalBrightness = 0.25F;
        float locatedBrightness = 0.625F;
        boolean loaded = true;
        boolean canLocate = true;
        boolean retained;
        int columnQueries, packedQueries, locatedQueries, floatQueries, merges;
        int x, y, z;
    }

    private static final class Source implements EntityLightSource {
        LightWorld world;

        @Override
        public boolean bind(Entity entity) {
            final LightWorld selected = ((Probe) entity).lightWorld;
            final boolean changed = selected != world;
            world = selected;
            return changed;
        }

        @Override
        public void clear() { world = null; }

        @Override
        public boolean isColumnLoaded(int x, int z) {
            world.columnQueries++;
            return world.loaded;
        }

        @Override
        public int packedLight(int x, int y, int z, boolean retainLocation) {
            world.packedQueries++;
            world.x = x;
            world.y = y;
            world.z = z;
            world.retained = retainLocation;
            return world.rawPacked;
        }

        @Override
        public boolean hasPackedLocation() { return world.retained && world.canLocate; }

        @Override
        public float brightnessFromPackedLocation(int x, int y, int z, int skySubtracted) {
            world.locatedQueries++;
            return world.locatedBrightness;
        }

        @Override
        public float brightness(int x, int y, int z) {
            world.floatQueries++;
            return world.originalBrightness;
        }

        @Override
        public int skySubtracted() { return world.sky; }

        @Override
        public int mergeEntityLight(Entity entity, int packedLight) {
            world.merges++;
            return packedLight + world.dynamic;
        }
    }

    private static final class Factory implements Supplier<EntityLightSource> {
        final List<Source> sources = new ArrayList<>();

        @Override
        public EntityLightSource get() {
            final Source source = new Source();
            sources.add(source);
            return source;
        }
    }

    private static final class Probe extends Entity {
        LightWorld lightWorld;
        float eyeHeight = 1.5F;
        int eyeQueries;

        Probe(LightWorld world) {
            super(null);
            this.lightWorld = world;
            this.eyeQueries = 0;
        }

        @Override
        public float getEyeHeight() {
            eyeQueries++;
            return eyeHeight;
        }

        @Override
        protected void entityInit() { }

        @Override
        protected void readEntityFromNBT(NBTTagCompound tag) { }

        @Override
        protected void writeEntityToNBT(NBTTagCompound tag) { }
    }
}
