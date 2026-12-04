package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import net.coderbot.batchedentityrendering.impl.BatchVertexFormats;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class VertexTransformTest {
    private static final VertexFormat BATCH = BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL;

    @Test
    void fusedInstancesMatchGenericEncodingForEveryAttribute() {
        final VertexFormat registered = DefaultVertexFormat.ALL_FORMATS[BATCH.getVertexFlags()];
        final VertexFormat generic = new VertexFormat(BATCH.getElements().toArray(VertexFormatElement[]::new));
        try {
            final Matrix4f transform = new Matrix4f().translation(2.75f, -4.5f, 0.3f)
                .rotateXYZ(0.31f, -0.72f, 1.13f).scale(1.5f, 0.65f, 2.25f);
            final Matrix4f texture = new Matrix4f().translation(0.17f, -0.41f, 0)
                .rotateZ(0.62f).scale(0.75f, 1.45f, 1);
            for (boolean sameNormals : new boolean[] {false, true}) {
                final TemplateBuffer template = new TemplateBuffer(vertices(sameNormals), 4, GL11.GL_QUADS);
                final int[] source = template.data.clone();
                for (Matrix4f uv : new Matrix4f[] {null, texture}) {
                    for (int tint : new int[] {-1, 0xA15F80C2}) {
                        for (int light : new int[] {0, 0xABCD1234}) {
                            final ByteBuffer expected = storage(4 * BATCH.getVertexSize());
                            final ByteBuffer actual = storage(expected.capacity());
                            final long expectedEnd = VertexTransform.writeInstance(memAddress0(expected), generic,
                                template, transform, new Vector3f(), tint, light, uv);
                            final long actualEnd = VertexTransform.writeInstance(memAddress0(actual), BATCH,
                                template, transform, new Vector3f(), tint, light, uv);
                            assertEquals(expected.capacity(), expectedEnd - memAddress0(expected));
                            assertEquals(expected.capacity(), actualEnd - memAddress0(actual));
                            assertArrayEquals(bytes(expected), bytes(actual),
                                "sameNormals=" + sameNormals + ", tint=" + tint + ", light=" + light + ", uv=" + uv);
                            assertArrayEquals(source, template.data);
                        }
                    }
                }
            }
        } finally {
            DefaultVertexFormat.ALL_FORMATS[BATCH.getVertexFlags()] = registered;
        }
    }

    @Test
    void fusedPackedVerticesMatchGenericEncodingAndRespectTheVertexCount() {
        final Matrix4f transform = new Matrix4f().translation(-3, 5, 7).rotateXYZ(-0.8f, 0.43f, 0.25f)
            .scale(0.4f, 1.6f, 2.3f);
        for (boolean sameNormals : new boolean[] {false, true}) {
            final int[] source = vertices(sameNormals);
            for (int count : new int[] {0, 1, 3, 4}) {
                final ByteBuffer expected = storage(4 * BATCH.getVertexSize());
                final ByteBuffer actual = storage(expected.capacity());
                final long expectedEnd = BATCH.writeToBuffer0(memAddress0(expected), source, count * 8,
                    transform, new Vector3f());
                final long actualEnd = VertexTransform.writePackedVertices(memAddress0(actual), BATCH, source,
                    count, transform, new Vector3f());
                assertEquals(count * BATCH.getVertexSize(), expectedEnd - memAddress0(expected));
                assertEquals(count * BATCH.getVertexSize(), actualEnd - memAddress0(actual));
                assertArrayEquals(bytes(expected), bytes(actual));
            }
        }
    }

    @Test
    void otherFormatsRetainTheirAttributeWriters() {
        final VertexFormat format = DefaultVertexFormat.POSITION_TEXTURE_LIGHT_NORMAL;
        final Matrix4f transform = new Matrix4f().rotateX(0.25f).translation(1, 2, 3);
        final int[] source = vertices(false);
        final ByteBuffer expected = storage(4 * format.getVertexSize());
        final ByteBuffer actual = storage(expected.capacity());
        final long expectedEnd = format.writeToBuffer0(memAddress0(expected), source, source.length,
            transform, new Vector3f());
        final long actualEnd = VertexTransform.writePackedVertices(memAddress0(actual), format, source, 4,
            transform, new Vector3f());
        assertEquals(expectedEnd - memAddress0(expected), actualEnd - memAddress0(actual));
        assertArrayEquals(bytes(expected), bytes(actual));
    }

    @Test
    void retainedSourceRangesRespectBothOffsetsAndLeaveAdjacentVerticesUntouched() {
        final int[] source = vertices(false);
        final Matrix4f pose = new Matrix4f().translation(3, -2, 5).rotateXYZ(0.2F, -0.3F, 0.4F);
        for (VertexFormat format : new VertexFormat[] {BATCH, DefaultVertexFormat.POSITION_TEXTURE_LIGHT_NORMAL}) {
            final int stride = format.getVertexSize();
            final ByteBuffer expected = storage(4 * stride);
            final ByteBuffer actual = storage(expected.capacity());
            for (int i = 0; i < expected.capacity(); i++) {
                expected.put(i, (byte) 0x5A);
                actual.put(i, (byte) 0x5A);
            }
            final int[] range = Arrays.copyOfRange(source, 8, 24);
            VertexTransform.writePackedVertices(expected, stride, format, range, 2, pose, new Vector3f());
            assertEquals(3 * stride, VertexTransform.writePackedVertices(actual, stride, format,
                source, 1, 2, pose, new Vector3f()));
            assertArrayEquals(bytes(expected), bytes(actual));
        }
    }

    private static int[] vertices(boolean sameNormals) {
        final int[] vertices = new int[32];
        for (int vertex = 0; vertex < 4; vertex++) {
            final int index = vertex * 8;
            vertices[index] = Float.floatToRawIntBits(vertex * 0.63f - 1.5f);
            vertices[index + 1] = Float.floatToRawIntBits(vertex * -1.7f + 0.23f);
            vertices[index + 2] = Float.floatToRawIntBits(vertex * 0.13f + 2.1f);
            vertices[index + 3] = Float.floatToRawIntBits(vertex * 0.21f - 0.32f);
            vertices[index + 4] = Float.floatToRawIntBits(vertex * -0.18f + 1.3f);
            vertices[index + 5] = vertex == 0 ? -1 : 0xA377C519 + vertex * 0x010204;
            vertices[index + 6] = (sameNormals || (vertex & 1) == 0 ? 0x002B7351 : 0x00D63FB1)
                | vertex << 24;
            vertices[index + 7] = 0x10F10037 + vertex * 0x10003;
        }
        return vertices;
    }

    private static ByteBuffer storage(int size) {
        return ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
    }

    private static byte[] bytes(ByteBuffer buffer) {
        final byte[] bytes = new byte[buffer.capacity()];
        buffer.get(0, bytes);
        return bytes;
    }
}
