package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexBatch;
import com.gtnewhorizons.angelica.glsm.streaming.SoftwareVertexTransforms;
import org.joml.Matrix4fc;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class TemplateBufferSoftwareSourceTest {
    @Test
    void fullSourcePoolRetriesOnlyAfterRetiredCapacityBecomesReusable() {
        final Sources transforms = new Sources();
        final TemplateBuffer full = new TemplateBuffer(new int[8 * 8], 8, GL11.GL_POINTS);
        final TemplateBuffer waiting = new TemplateBuffer(new int[2 * 8], 2, GL11.GL_POINTS);
        try {
            assertNotEquals(0, full.softwareSource(transforms));
            assertEquals(0, waiting.softwareSource(transforms));
            final int failedRegistrations = transforms.registrations;
            for (int call = 0; call < 20; call++) assertEquals(0, waiting.softwareSource(transforms));
            assertEquals(failedRegistrations, transforms.registrations);
            full.retireSoftwareSource();
            assertEquals(0, waiting.softwareSource(transforms));
            assertEquals(failedRegistrations, transforms.registrations);
            transforms.endFrame();
            final int handle = waiting.softwareSource(transforms);
            assertNotEquals(0, handle);
            assertEquals(failedRegistrations + 1, transforms.registrations);
            final int generationReads = transforms.generationReads;
            for (int call = 0; call < 20; call++) assertEquals(handle, waiting.softwareSource(transforms));
            assertEquals(generationReads, transforms.generationReads);
            assertEquals(failedRegistrations + 1, transforms.registrations);
        } finally {
            transforms.destroy();
        }
    }

    private static final class Sources implements SoftwareVertexTransforms {
        private final SoftwareVertexBatch batch = new SoftwareVertexBatch(8 * SoftwareVertexBatch.SOURCE_STRIDE);
        private int registrations, generationReads;
        @Override public int maxVertices() { return batch.maxVertices(); }
        @Override public int maxCommands() { return 2; }
        @Override public boolean prefersCompute(int vertices, int commands, int dynamicVertices, int tiles) { return false; }
        @Override public int register(Object key, int[] packed, int vertexCount) {
            registrations++;
            return batch.register(key, packed, vertexCount);
        }
        @Override public long sourceAllocationGeneration() {
            generationReads++;
            return batch.sourceAllocationGeneration();
        }
        @Override public void invalidate(Object key) { batch.invalidate(key); }
        @Override public void begin(int vertexCount, int commandCount) { batch.begin(vertexCount, commandCount); }
        @Override public int addStatic(int handle, Matrix4fc pose, int color, int light, Matrix4fc texture, boolean instance) {
            return batch.addStatic(handle, pose, color, light, texture, instance);
        }
        @Override public int addDynamic(int[] packed, int first, int count, Matrix4fc pose, int color, int light, Matrix4fc texture, boolean instance) {
            return batch.addDynamic(packed, first, count, pose, color, light, texture, instance);
        }
        @Override public void prepare() { batch.finish(); }
        @Override public int addEncoded(ByteBuffer records, int count, int[] packed, int first, int vertices) {
            return batch.addEncoded(records, count, packed, first, vertices);
        }
        @Override public int addEncoded(ByteBuffer records, int count, int[] handles, int[] packed, int first, int vertices) {
            return batch.addEncoded(records, count, handles, packed, first, vertices);
        }
        @Override public int bufferId() { return 0; }
        @Override public long outputOffset() { return 0; }
        @Override public int epoch() { return 0; }
        @Override public long allocatedBytes() { return batch.allocatedBytes(); }
        @Override public long transformedVertices() { return 0; }
        @Override public long preparedBatches() { return 0; }
        @Override public void endFrame() { batch.endFrame(); }
        @Override public void destroy() { batch.destroy(); }
    }
}
