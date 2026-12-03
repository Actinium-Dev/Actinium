package com.gtnewhorizons.angelica.rendering.tesr;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TemplateMeshRegistryTest {
    private static final int[] NO_EXTENDED = new int[0];
    private final List<TestResource> created = new ArrayList<>();
    private final TemplateMeshRegistry<TestResource> registry = new TemplateMeshRegistry<>(geometry -> {
        final TestResource resource = new TestResource(geometry);
        created.add(resource);
        return resource;
    });

    @Test
    void equalTemplatesShareResourcesAndKeepIndependentSoftwareScratch() {
        final TemplateBuffer first = template();
        final TemplateBuffer second = template();
        final TestResource resource = registry.acquire(first, NO_EXTENDED, 0);

        assertSame(resource, registry.acquire(second, NO_EXTENDED, 1));
        assertEquals(1, created.size());
        assertNotSame(first.work(), second.work());
        first.work()[0] = Float.floatToRawIntBits(7.0F);
        assertArrayEquals(second.data, second.work());
        assertArrayEquals(second.data, resource.geometry.data);
        assertEquals(resource.allocatedBytes(), registry.allocatedBytes());
    }

    @Test
    void geometryAttributesAndPrimitiveSelectSeparateResources() {
        final TemplateBuffer source = template();
        final TestResource original = registry.acquire(source, NO_EXTENDED, 0);
        for (int attribute : new int[] {0, 3, 5, 6, 7}) {
            final int[] changed = source.data.clone();
            changed[attribute] ^= 1;
            assertNotSame(original, registry.acquire(new TemplateBuffer(changed, 4, GL11.GL_QUADS), NO_EXTENDED, 0));
        }
        assertNotSame(original, registry.acquire(new TemplateBuffer(source.data.clone(), 4, GL11.GL_LINES), NO_EXTENDED, 0));
        final int[] doubled = new int[source.data.length * 2];
        System.arraycopy(source.data, 0, doubled, 0, source.data.length);
        System.arraycopy(source.data, 0, doubled, source.data.length, source.data.length);
        final TestResource partial = registry.acquire(new TemplateBuffer(doubled, 4, GL11.GL_QUADS), NO_EXTENDED, 0);
        assertNotSame(partial, registry.acquire(new TemplateBuffer(doubled.clone(), 8, GL11.GL_QUADS), NO_EXTENDED, 0));
    }

    @Test
    void rebuiltAttributesParticipateInSharing() {
        final int[] extended = new int[4 * 3];
        extended[0] = Float.floatToRawIntBits(0.5F);
        extended[1] = Float.floatToRawIntBits(0.25F);
        extended[2] = 0x007F0000;
        final TestResource first = registry.acquire(template(), extended, 0);

        assertSame(first, registry.acquire(template(), extended.clone(), 0));
        final int[] changed = extended.clone();
        changed[2] = 0x0000007F;
        assertNotSame(first, registry.acquire(template(), changed, 0));
        assertNotSame(first, registry.acquire(template(), NO_EXTENDED, 0));
    }

    @Test
    void hashCollisionsKeepDistinctGeometry() {
        final TemplateBuffer first = template();
        final int[] colliding = first.data.clone();
        colliding[0]++;
        colliding[1] -= 31;
        final TestResource original = registry.acquire(first, NO_EXTENDED, 0);

        assertNotSame(original, registry.acquire(new TemplateBuffer(colliding, 4, GL11.GL_QUADS), NO_EXTENDED, 0));
    }

    @Test
    void retiringAnAliasKeepsTheOtherOwnerAndDeletesAfterTheLastRelease() {
        final TemplateBuffer first = template();
        final TemplateBuffer second = template();
        final TestResource resource = registry.acquire(first, NO_EXTENDED, 0);
        registry.acquire(second, NO_EXTENDED, 0);

        registry.release(first);

        assertNull(registry.get(first, 1));
        assertSame(resource, registry.get(second, 1));
        assertEquals(0, resource.deletions);
        registry.release(second);
        assertEquals(1, resource.deletions);
        assertEquals(0, registry.allocatedBytes());
        registry.clear();
        assertEquals(1, resource.deletions);
    }

    @Test
    void expiryTracksEachOwnerInsteadOfDiscardingAnActiveAlias() {
        final TemplateBuffer old = template();
        final TemplateBuffer active = template();
        final TestResource resource = registry.acquire(old, NO_EXTENDED, 0);
        registry.acquire(active, NO_EXTENDED, 5);
        registry.get(active, 15);

        registry.sweep(20, 10);

        assertNull(registry.get(old, 20));
        assertSame(resource, registry.get(active, 20));
        assertEquals(0, resource.deletions);
        registry.sweep(31, 10);
        assertNull(registry.get(active, 31));
        assertEquals(1, resource.deletions);
    }

    @Test
    void aRetiredOwnerCanRegisterChangedDataWithoutCorruptingTheSharedKey() {
        final TemplateBuffer changed = template();
        final TemplateBuffer alias = template();
        final TestResource original = registry.acquire(changed, NO_EXTENDED, 0);
        registry.acquire(alias, NO_EXTENDED, 0);
        changed.data[0] = Float.floatToRawIntBits(2.0F);

        assertSame(original, registry.get(changed, 1));
        assertSame(original, registry.acquire(template(), NO_EXTENDED, 1));
        registry.release(changed);
        final TestResource replacement = registry.acquire(changed, NO_EXTENDED, 2);

        assertNotSame(original, replacement);
        assertSame(original, registry.get(alias, 2));
        registry.clear();
        assertEquals(1, original.deletions);
        assertEquals(1, replacement.deletions);
    }

    @Test
    void aFailedBuildLeavesTheOwnerAvailableForRetry() {
        final int[] attempts = {0};
        final TemplateMeshRegistry<TestResource> retrying = new TemplateMeshRegistry<>(geometry -> {
            if (attempts[0]++ == 0) throw new IllegalStateException("build rejected");
            return new TestResource(geometry);
        });
        final TemplateBuffer source = template();

        assertThrows(IllegalStateException.class, () -> retrying.acquire(source, NO_EXTENDED, 0));
        assertNull(retrying.get(source, 0));
        final TestResource resource = retrying.acquire(source, NO_EXTENDED, 1);
        assertSame(resource, retrying.get(source, 1));
        retrying.clear();
        assertEquals(1, resource.deletions);
    }

    private static TemplateBuffer template() {
        final int[] data = new int[4 * 8];
        for (int vertex = 0; vertex < 4; vertex++) {
            final int offset = vertex * 8;
            data[offset] = Float.floatToRawIntBits(vertex < 2 ? -0.5F : 0.5F);
            data[offset + 1] = Float.floatToRawIntBits(vertex % 3 == 0 ? -0.5F : 0.5F);
            data[offset + 3] = Float.floatToRawIntBits(vertex < 2 ? 0 : 1);
            data[offset + 4] = Float.floatToRawIntBits(vertex % 3 == 0 ? 0 : 1);
            data[offset + 5] = -1;
            data[offset + 6] = 0x7F0000;
            data[offset + 7] = 0x00E000A0;
        }
        return new TemplateBuffer(data, 4, GL11.GL_QUADS);
    }

    private static final class TestResource implements TemplateMeshRegistry.Resource {
        final TemplateMeshRegistry.Geometry geometry;
        int deletions;

        TestResource(TemplateMeshRegistry.Geometry geometry) {
            this.geometry = geometry;
        }

        @Override
        public long allocatedBytes() {
            return ((long) geometry.data.length + geometry.extended.length) * Integer.BYTES;
        }

        @Override
        public void delete() {
            deletions++;
        }
    }
}
