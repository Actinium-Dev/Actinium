package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.render.model.ModelPoseBatch;
import com.gtnewhorizons.angelica.api.tesr.ModelGeometry;
import com.gtnewhorizons.angelica.api.tesr.ModelGeometryProvider;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelGeometryProviderTest {
    private static final TesrMaterial MATERIAL = TesrMaterial.CURRENT_STATE;
    private static final ResourceLocation TEXTURE = new ResourceLocation("actinium", "test/model");
    private final RecordingSubmission submission = new RecordingSubmission();
    private final ModelGeometryProvider provider = new ModelGeometryProviderImpl(submission);

    @Test
    void registrationOwnsOnlyTheUsedSourceRange() {
        final int[] source = vertices(8);
        final int[] expected = Arrays.copyOf(source, 4 * 8);
        final ModelGeometry geometry = provider.register(source, 4, ModelGeometryProvider.QUADS);
        Arrays.fill(source, 0);

        assertTrue(provider.trySubmit(geometry, identity(), 0, -1, 0x00F000C0, 0, 19, TEXTURE, MATERIAL));
        assertArrayEquals(expected, submission.template.data);
        assertEquals(4, submission.template.vertexCount);
        assertEquals(ModelGeometryProvider.QUADS, submission.template.drawMode);
        assertSame(TEXTURE, submission.texture);
        assertSame(MATERIAL, submission.material);
    }

    @Test
    void replacementPreservesPreviouslyQueuedSourceAndRetiresItsOwner() {
        final ModelGeometry geometry = quad();
        provider.trySubmit(geometry, identity(), 0, -1, 0, 0, 0, TEXTURE, MATERIAL);
        final TemplateBuffer first = submission.template;
        final int[] previous = first.data.clone();
        final int[] replacement = vertices(3);
        final int[] expected = replacement.clone();

        provider.replace(geometry, replacement, 3, ModelGeometryProvider.TRIANGLES);
        Arrays.fill(replacement, 0);
        provider.trySubmit(geometry, identity(), 0, -1, 0, 0, 0, TEXTURE, MATERIAL);

        assertEquals(List.of(first), submission.retired);
        assertNotSame(first, submission.template);
        assertArrayEquals(previous, first.data);
        assertArrayEquals(expected, submission.template.data);
        assertEquals(3, submission.template.vertexCount);
    }

    @Test
    void invalidReplacementLeavesThePreviousGeometryUsable() {
        final ModelGeometry geometry = quad();
        provider.trySubmit(geometry, identity(), 0, -1, 0, 0, 0, TEXTURE, MATERIAL);
        final TemplateBuffer first = submission.template;

        assertThrows(IllegalArgumentException.class,
            () -> provider.replace(geometry, vertices(4), 4, ModelGeometryProvider.TRIANGLES));
        assertTrue(submission.retired.isEmpty());
        assertTrue(provider.trySubmit(geometry, identity(), 0, -1, 0, 0, 0, TEXTURE, MATERIAL));
        assertSame(first, submission.template);
    }

    @Test
    void invalidationRetainsTheSourceAndReleaseClosesTheHandle() {
        final ModelGeometry geometry = quad();
        provider.trySubmit(geometry, identity(), 0, -1, 0, 0, 0, null, MATERIAL);
        final TemplateBuffer original = submission.template;
        provider.invalidate(geometry);
        assertTrue(provider.trySubmit(geometry, identity(), 0, -1, 0, 0, 0, null, MATERIAL));
        final TemplateBuffer renewed = submission.template;
        assertNotSame(original, renewed);
        assertArrayEquals(original.data, renewed.data);

        provider.release(geometry);
        assertEquals(List.of(original, renewed), submission.retired);
        assertThrows(IllegalStateException.class,
            () -> provider.trySubmit(geometry, identity(), 0, -1, 0, 0, 0, null, MATERIAL));
        assertThrows(IllegalStateException.class, () -> provider.invalidate(geometry));
        assertThrows(IllegalStateException.class, () -> provider.release(geometry));
        assertThrows(IllegalStateException.class,
            () -> provider.replace(geometry, vertices(4), 4, ModelGeometryProvider.QUADS));
    }

    @Test
    void foreignHandlesAreRejectedBeforeReachingTheQueue() {
        final ModelGeometry foreign = new ModelGeometryProviderImpl(new RecordingSubmission())
            .register(vertices(4), 4, ModelGeometryProvider.QUADS);
        assertThrows(IllegalArgumentException.class,
            () -> provider.trySubmit(foreign, identity(), 0, -1, 0, 0, 0, null, MATERIAL));
        assertThrows(IllegalArgumentException.class, () -> provider.release(foreign));
        assertEquals(0, submission.singleCalls);
        assertTrue(submission.retired.isEmpty());
    }

    @Test
    void registrationRequiresCompleteIndependentPrimitivesAndEnoughSourceWords() {
        assertThrows(IllegalArgumentException.class, () -> provider.register(vertices(4), 4, 5));
        assertThrows(IllegalArgumentException.class,
            () -> provider.register(vertices(4), 3, ModelGeometryProvider.QUADS));
        assertThrows(IllegalArgumentException.class,
            () -> provider.register(vertices(0), 0, ModelGeometryProvider.POINTS));
        assertThrows(IndexOutOfBoundsException.class,
            () -> provider.register(vertices(3), 4, ModelGeometryProvider.QUADS));
        assertThrows(IndexOutOfBoundsException.class,
            () -> provider.register(vertices(1), Integer.MAX_VALUE, ModelGeometryProvider.POINTS));
    }

    @Test
    void batchDelegatesOneAtomicSubmissionAndBorrowsTheProvidedRanges() {
        final ModelGeometry geometry = quad();
        final float[] matrices = new float[40];
        final int[] colors = {-1, 0xFF112233, 0xFF445566};
        final int[] lights = {0, 0x00F000A0, 0x00A000F0};
        final int[] overlays = {0, 0x80332211, 0x80445566};
        final long[] infos = {0, 17, 23};

        assertTrue(provider.submitBatch(geometry, matrices, 3, 20, colors, lights, overlays, infos,
            1, 2, TEXTURE, MATERIAL));
        assertEquals(1, submission.batchCalls);
        assertEquals(0, submission.singleCalls);
        assertSame(matrices, submission.matrices);
        assertSame(colors, submission.colors);
        assertSame(lights, submission.lights);
        assertSame(overlays, submission.overlays);
        assertSame(infos, submission.infos);
        assertEquals(3, submission.matrixOffset);
        assertEquals(20, submission.matrixStride);
        assertEquals(1, submission.instanceOffset);
        assertEquals(2, submission.instanceCount);

        submission.accepted = false;
        assertFalse(provider.submitBatch(geometry, matrices, 3, 20, colors, lights, overlays, infos,
            1, 2, TEXTURE, MATERIAL));
        assertEquals(1, submission.acceptedBatches);
        assertEquals(0, submission.singleCalls);
    }

    @Test
    void everyBatchRangeIsValidatedBeforeAnyQueueCall() {
        final ModelGeometry geometry = quad();
        final float[] matrices = new float[32];
        final int[] attributes = new int[2];
        final long[] infos = new long[2];
        assertThrows(IndexOutOfBoundsException.class, () -> provider.submitBatch(geometry, matrices, 0, 16,
            attributes, attributes, attributes, new long[1], 0, 2, null, MATERIAL));
        assertThrows(IndexOutOfBoundsException.class, () -> provider.submitBatch(geometry, matrices, 0,
            Integer.MAX_VALUE, attributes, attributes, attributes, infos, 0, 2, null, MATERIAL));
        assertThrows(IndexOutOfBoundsException.class, () -> provider.submitBatch(geometry, matrices, -1, 16,
            attributes, attributes, attributes, infos, 0, 2, null, MATERIAL));
        assertThrows(IndexOutOfBoundsException.class, () -> provider.submitBatch(geometry, matrices, 0, 16,
            attributes, attributes, attributes, infos, 1, 2, null, MATERIAL));
        assertThrows(IllegalArgumentException.class, () -> provider.submitBatch(geometry, matrices, 0, 15,
            attributes, attributes, attributes, infos, 0, 2, null, MATERIAL));
        assertThrows(IndexOutOfBoundsException.class,
            () -> provider.trySubmit(geometry, matrices, 17, -1, 0, 0, 0, null, MATERIAL));
        assertEquals(0, submission.batchCalls);
        assertEquals(0, submission.singleCalls);
    }

    @Test
    void emptyBatchSucceedsWithoutOpeningASubmission() {
        submission.accepted = false;
        assertTrue(provider.submitBatch(quad(), new float[0], 0, 16, new int[0], new int[0],
            new int[0], new long[0], 0, 0, null, MATERIAL));
        assertEquals(0, submission.batchCalls);
    }

    private ModelGeometry quad() {
        return provider.register(vertices(4), 4, ModelGeometryProvider.QUADS);
    }

    private static int[] vertices(int count) {
        final int[] data = new int[count * 8];
        for (int i = 0; i < data.length; i++) data[i] = i + 1;
        return data;
    }

    private static float[] identity() {
        return new float[] {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    }

    private static final class RecordingSubmission implements ModelGeometrySubmission {
        @Override
        public boolean submitLocal(TemplateBuffer template, ModelPoseBatch poses, int node, int light, int color,
                                   int overlay, long info, ResourceLocation texture, TesrMaterial material) {
            if (!accepted) return false;
            return submit(template, poses.pose(node, new Matrix4f()).get(new float[16]), 0,
                light, color, overlay, info, texture, material);
        }

        @Override
        public boolean isAvailable() { return true; }

        private final List<TemplateBuffer> retired = new ArrayList<>();
        private boolean accepted = true;
        private int singleCalls;
        private int batchCalls;
        private int acceptedBatches;
        private TemplateBuffer template;
        private float[] matrices;
        private int matrixOffset;
        private int matrixStride;
        private int[] colors;
        private int[] lights;
        private int[] overlays;
        private long[] infos;
        private int instanceOffset;
        private int instanceCount;
        private ResourceLocation texture;
        private TesrMaterial material;

        @Override
        public boolean submit(TemplateBuffer template, float[] matrix, int offset, int light, int color,
                              int overlay, long info, ResourceLocation texture, TesrMaterial material) {
            singleCalls++;
            if (!accepted) return false;
            this.template = template;
            this.texture = texture;
            this.material = material;
            return true;
        }

        @Override
        public boolean submitBatch(TemplateBuffer template, float[] matrices, int matrixOffset, int matrixStride,
                                   int[] colors, int[] lights, int[] overlays, long[] infos, int instanceOffset,
                                   int instanceCount, ResourceLocation texture, TesrMaterial material) {
            batchCalls++;
            if (!accepted) return false;
            acceptedBatches++;
            this.template = template;
            this.matrices = matrices;
            this.matrixOffset = matrixOffset;
            this.matrixStride = matrixStride;
            this.colors = colors;
            this.lights = lights;
            this.overlays = overlays;
            this.infos = infos;
            this.instanceOffset = instanceOffset;
            this.instanceCount = instanceCount;
            this.texture = texture;
            this.material = material;
            return true;
        }

        @Override
        public void retire(TemplateBuffer template) {
            retired.add(template);
        }
    }
}
