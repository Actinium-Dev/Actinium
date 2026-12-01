package com.gtnewhorizons.angelica.glsm.numeric;

import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.VertexTransform;
import net.coderbot.batchedentityrendering.impl.BatchVertexFormats;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class NumericKernelsTest {
    @Test
    void pixelSwizzlePreservesPaddingOffsetsAndSourceStorage() {
        final PixelKernel pixels = NumericKernels.pixels();
        for (boolean direct : new boolean[] {false, true}) {
            for (int width : new int[] {0, 1, 3, 8, 17, 31, 33, 64, 65, 257}) {
                final int stride = width * 4 + 13;
                final ByteBuffer source = storage(7 + stride * 3, direct);
                final byte[] before = bytes(source);
                final ByteBuffer expected = storage(11 + width * 4 * 3 + 9, direct);
                final ByteBuffer actual = storage(expected.capacity(), direct);
                for (int row = 0; row < 3; row++) {
                    for (int x = 0; x < width; x++) {
                        final int src = 7 + row * stride + x * 4;
                        final int dst = 11 + (row * width + x) * 4;
                        expected.put(dst, source.get(src + 2));
                        expected.put(dst + 1, source.get(src + 1));
                        expected.put(dst + 2, source.get(src));
                        expected.put(dst + 3, source.get(src + 3));
                    }
                }
                pixels.swapRedBlue(view(source), 7, stride, view(actual), 11, width, 3);
                assertArrayEquals(bytes(expected), bytes(actual));
                assertArrayEquals(before, bytes(source));
                assertState(source, 3);
                assertState(actual, 3);
            }
        }
    }

    @Test
    void pixelSwizzleSupportsTheExistingInPlaceOperation() {
        for (int width : new int[] {1, 7, 8, 15, 16, 17, 63, 64, 65}) {
            final ByteBuffer actual = storage(7 + width * 4 * 2 + 9, true);
            final byte[] expected = bytes(actual);
            for (int pixel = 0; pixel < width * 2; pixel++) {
                final int offset = 7 + pixel * 4;
                final byte first = expected[offset];
                expected[offset] = expected[offset + 2];
                expected[offset + 2] = first;
            }
            final NumericBuffer inPlace = view(actual);
            NumericKernels.pixels().swapRedBlue(inPlace, 7, width * 4, inPlace, 7, width, 2);
            assertArrayEquals(expected, bytes(actual));
            assertState(actual, 3);
        }
    }

    @Test
    void pixelExpansionMatchesAlphaAndLuminanceRulesAcrossVectorTails() {
        for (boolean direct : new boolean[] {false, true}) {
            for (int width : new int[] {0, 1, 7, 17, 31, 32, 33, 64, 65, 257}) {
                for (int channels : new int[] {1, 2}) {
                    for (boolean alphaOnly : new boolean[] {false, true}) {
                        if (channels == 2 && alphaOnly) continue;
                        final int stride = width * channels + 11;
                        final ByteBuffer source = storage(7 + stride * 3, direct);
                        final ByteBuffer expected = storage(11 + width * 4 * 3 + 9, direct);
                        final ByteBuffer actual = storage(expected.capacity(), direct);
                        for (int row = 0; row < 3; row++) {
                            for (int x = 0; x < width; x++) {
                                final int src = 7 + row * stride + x * channels;
                                final int dst = 11 + (row * width + x) * 4;
                                final byte l = alphaOnly ? (byte) 255 : source.get(src);
                                expected.put(dst, l).put(dst + 1, l).put(dst + 2, l);
                                expected.put(dst + 3, channels == 2 ? source.get(src + 1)
                                    : alphaOnly ? source.get(src) : (byte) 255);
                            }
                        }
                        NumericKernels.pixels().expandRgba(view(source), 7, stride, view(actual), 11, width, 3, channels, alphaOnly);
                        assertArrayEquals(bytes(expected), bytes(actual));
                        assertState(source, 3);
                        assertState(actual, 3);
                    }
                }
            }
        }
    }

    @Test
    void pixelQuantizationMatchesEveryUnsignedByteAndDestinationByteOrder() {
        for (ByteOrder order : new ByteOrder[] {ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN}) {
            for (boolean bgra : new boolean[] {false, true}) {
                final int width = 257;
                final int stride = width * 4 + 13;
                final ByteBuffer source = storage(7 + stride * 3, true);
                final ByteBuffer expected = storage(11 + width * 4 * 3 + 9, true).order(order);
                final ByteBuffer actual = storage(expected.capacity(), true).order(order);
                for (int row = 0; row < 3; row++) {
                    for (int x = 0; x < width; x++) {
                        final int src = 7 + row * stride + x * 4;
                        source.put(src, (byte) x).put(src + 1, (byte) (255 - x))
                            .put(src + 2, (byte) (x * 17)).put(src + 3, (byte) (x * 41));
                        final int r = source.get(src + (bgra ? 2 : 0)) & 255;
                        final int g = source.get(src + 1) & 255;
                        final int b = source.get(src + (bgra ? 0 : 2)) & 255;
                        final int a = source.get(src + 3) & 255;
                        expected.putInt(11 + (row * width + x) * 4,
                            ((r * 1023 + 127) / 255) | ((g * 1023 + 127) / 255) << 10
                                | ((b * 1023 + 127) / 255) << 20 | ((a * 3 + 127) / 255) << 30);
                    }
                }
                NumericKernels.pixels().packRgb10A2(view(source), 7, stride, view(actual), 11, width, 3, bgra);
                assertArrayEquals(bytes(expected), bytes(actual));
                assertEquals(order, actual.order());
                assertState(source, 3);
                assertState(actual, 3);
            }
        }
    }

    @Test
    void pixelRowCopiesRemoveOnlyTheSourcePadding() {
        for (boolean direct : new boolean[] {false, true}) {
            for (int rowBytes : new int[] {0, 1, 7, 31, 32, 33, 127, 256, 257}) {
                final int stride = rowBytes + 11;
                final ByteBuffer source = storage(7 + stride * 3, direct);
                final ByteBuffer expected = storage(11 + rowBytes * 3 + 9, direct);
                final ByteBuffer actual = storage(expected.capacity(), direct);
                for (int row = 0; row < 3; row++) {
                    for (int x = 0; x < rowBytes; x++) expected.put(11 + row * rowBytes + x, source.get(7 + row * stride + x));
                }
                NumericKernels.pixels().copyRows(view(source), 7, stride, view(actual), 11, rowBytes, 3);
                assertArrayEquals(bytes(expected), bytes(actual));
                assertState(source, 3);
                assertState(actual, 3);
            }
        }
    }

    @Test
    void bufferVertexEntryMatchesTheOriginalFusedWriterForEveryAttribute() {
        final Matrix4f pose = new Matrix4f().translation(0.31f, -2.6f, 3.1f)
            .rotateXYZ(0.31f, 0.82f, -1.2f).scale(1.3f, 0.4f, 2.7f);
        final Matrix4f texture = new Matrix4f().translation(0.23f, -0.15f, 0).rotateZ(0.43f).scale(0.7f, 1.8f, 1);
        for (int count : new int[] {0, 1, 3, 4, 24, 97}) {
            final int[] packed = vertices(count);
            final int[] unchanged = packed.clone();
            final TemplateBuffer template = new TemplateBuffer(packed, count, GL11.GL_QUADS);
            for (Matrix4f uv : new Matrix4f[] {null, texture}) {
                for (int tint : new int[] {-1, 0xA1378FD3}) {
                    final ByteBuffer expected = storage(11 + count * 36 + 9, true);
                    final ByteBuffer actual = storage(expected.capacity(), true);
                    VertexTransform.writeInstance(memAddress0(expected) + 11,
                        BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL, template, pose,
                        new Vector3f(), tint, 0xABCD1234, uv);
                    assertEquals(11 + count * 36, VertexTransform.writeInstance(view(actual), 11,
                        BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL, template, pose,
                        new Vector3f(), tint, 0xABCD1234, uv));
                    assertArrayEquals(bytes(expected), bytes(actual));
                    assertArrayEquals(unchanged, packed);
                    assertState(actual, 3);
                    assertEquals(ByteOrder.BIG_ENDIAN, actual.order());
                }
            }
            final ByteBuffer expected = storage(11 + count * 36 + 9, true);
            final ByteBuffer actual = storage(expected.capacity(), true);
            VertexTransform.writePackedVertices(memAddress0(expected) + 11,
                BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL, packed, count, pose, new Vector3f());
            VertexTransform.writePackedVertices(view(actual), 11, BatchVertexFormats.POSITION_COLOR_TEXTURE_LIGHTF_NORMAL,
                packed, count, pose, new Vector3f());
            assertArrayEquals(bytes(expected), bytes(actual));
        }
    }

    private static int[] vertices(int count) {
        final int[] packed = new int[count * 8];
        for (int v = 0; v < count; v++) {
            final int offset = v * 8;
            packed[offset] = Float.floatToRawIntBits(v * 0.13f - 1.3f);
            packed[offset + 1] = Float.floatToRawIntBits(v * -0.23f + 0.71f);
            packed[offset + 2] = Float.floatToRawIntBits(v * 0.37f - 2.7f);
            packed[offset + 3] = Float.floatToRawIntBits(v * 0.17f - 0.11f);
            packed[offset + 4] = Float.floatToRawIntBits(v * 0.19f - 0.31f);
            packed[offset + 5] = v % 3 == 0 ? -1 : 0xA377C519 + v * 0x010204;
            packed[offset + 6] = v % 4 == 0 ? 0x00D63FB1 : 0x002B7351;
            packed[offset + 7] = 0x10F10037 + v * 0x10003;
        }
        return packed;
    }

    @Test
    void numericViewTracksStorageReplacementAndLivePositionChanges() {
        final NumericBuffer source = NumericKernels.buffer();
        final NumericBuffer destination = NumericKernels.buffer();
        final ByteBuffer actual = storage(160, true);
        destination.bind(actual.position(23).limit(31));
        actual.clear().position(3);
        for (int replacement = 0; replacement < 2; replacement++) {
            final ByteBuffer input = storage(160, true);
            for (int i = 0; i < input.capacity(); i++) input.put(i, (byte) (i * 31 + replacement * 73));
            source.bind(input.position(19).limit(27));
            input.clear().position(3);
            final ByteBuffer expected = storage(160, true);
            for (int pass = 0; pass < 2; pass++) {
                input.put(7, (byte) (replacement + pass));
                new ScalarPixelKernelImpl().swapRedBlue(input, 7, 68, expected, 11, 17, 1);
                source.bind(input);
                destination.bind(actual);
                NumericKernels.pixels().swapRedBlue(source, 7, 68, destination, 11, 17, 1);
                assertArrayEquals(bytes(expected), bytes(actual));
            }
        }
        source.clear();
        destination.clear();
        assertNull(source.buffer());
        assertNull(destination.buffer());
    }

    @Test
    void viewCreationAndConversionPreserveMarksForFullAndPartialBufferRanges() {
        for (boolean full : new boolean[] {false, true}) {
            final ByteBuffer input = storage(128, true);
            if (full) input.clear().mark();
            else input.position(5).mark().position(11).limit(120);
            final ByteBuffer output = storage(128, true).position(7).mark().position(11);
            final NumericBuffer source = view(input);
            final NumericBuffer destination = view(output);
            final int inputLimit = input.limit();
            input.position(13);
            NumericKernels.pixels().swapRedBlue(source, 16, 64, destination, 16, 16, 1);
            for (int pixel = 0; pixel < 16; pixel++) {
                final int offset = 16 + pixel * 4;
                assertEquals(input.get(offset + 2), output.get(offset));
                assertEquals(input.get(offset), output.get(offset + 2));
            }
            assertEquals(inputLimit, input.limit());
            assertEquals(13, input.position());
            assertEquals(11, output.position());
            assertEquals(ByteOrder.BIG_ENDIAN, input.order());
            assertEquals(ByteOrder.BIG_ENDIAN, output.order());
            input.reset();
            output.reset();
            assertEquals(full ? 0 : 5, input.position());
            assertEquals(7, output.position());
        }
    }

    @Test
    void vertexHeapOutputRetainsScalarEncodingAndBufferState() {
        final int count = 24;
        final int[] source = vertices(count);
        for (int vertex = 0; vertex < count; vertex++) {
            source[vertex * 8 + 6] = vertex % 2 == 0 ? 0x007F00 : 0x000081;
        }
        final TemplateBuffer template = new TemplateBuffer(source, count, GL11.GL_QUADS);
        final Matrix4f pose = new Matrix4f().translation(2.7f, -0.4f, 1.3f)
            .rotateXYZ(0.37f, -0.29f, 0.83f).scale(0.4f, 1.9f, 1.3f);
        final Matrix4f texture = new Matrix4f().translation(0.17f, -0.39f, 0).scale(0.7f, 1.3f, 1);
        final ByteBuffer expected = storage(11 + count * 36 + 9, false);
        final ByteBuffer actual = storage(expected.capacity(), false);
        new ScalarVertexKernelImpl().writeBatchVertices(expected, 11, source, count, pose, new Vector3f(),
            0x9371A4CF, 0x00E000A0, texture, true);
        NumericKernels.vertices().writeBatchVertices(view(actual), 11, source, count, pose, new Vector3f(),
            0x9371A4CF, 0x00E000A0, texture, true, template.reuseCardinalNormals);
        assertArrayEquals(bytes(expected), bytes(actual));
        assertState(actual, 3);
        assertEquals(ByteOrder.BIG_ENDIAN, actual.order());
    }

    @Test
    void repeatedNormalsKeepIndependentAttributesAndExactWritesAcrossOddTails() {
        final Matrix4f[] poses = {
            new Matrix4f(),
            new Matrix4f().translation(-1.75f, 0.3125f, 4.5f)
                .rotateXYZ(-0.37f, 0.91f, -1.23f).scale(-0.375f, 2.75f, 0.625f),
            new Matrix4f().translation(0.75f, -1.25f, 2.5f).scale(0, -0.5f, 1.75f)
        };
        final Matrix4f texture = new Matrix4f().translation(-0.17f, 0.39f, 0)
            .rotateZ(-0.71f).scale(-0.375f, 1.875f, 1);
        final int[] normals = {
            0, 0x00007F, 0x000081, 0x007F00, 0x008100, 0x7F0000, 0x810000,
            0x800000, 0x7F7F7F, 0x818181, 0x5A27D3, 0xF38140
        };
        final VertexKernel expectedWriter = new ScalarVertexKernelImpl();
        for (int count : new int[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 31, 32, 33, 216, 1025}) {
            final int[] source = vertices(count);
            for (int vertex = 0; vertex < count; vertex++) {
                source[vertex * 8 + 6] = normals[(vertex / 3 + (vertex % 2 == 0 ? 1 : 0)) % normals.length];
            }
            final int[] unchanged = source.clone();
            final TemplateBuffer template = new TemplateBuffer(source, count, GL11.GL_POINTS);
            for (Matrix4f pose : poses) {
                for (Matrix4f uv : new Matrix4f[] {null, texture}) {
                    for (boolean instance : new boolean[] {false, true}) {
                        final ByteBuffer expected = storage(13 + count * 36 + 17, true);
                        final ByteBuffer actual = storage(expected.capacity(), true);
                        expectedWriter.writeBatchVertices(expected, 13, source, count, pose, new Vector3f(),
                            0xB37CA1D9, 0xF123ABCD, uv, instance);
                        NumericKernels.vertices().writeBatchVertices(view(actual), 13, source, count, pose,
                            new Vector3f(), 0xB37CA1D9, 0xF123ABCD, uv, instance, template.reuseCardinalNormals);
                        assertArrayEquals(bytes(expected), bytes(actual),
                            "vertices=" + count + " instance=" + instance + " transformedUv=" + (uv != null));
                        assertArrayEquals(unchanged, source);
                        assertState(actual, 3);
                        assertEquals(ByteOrder.BIG_ENDIAN, actual.order());
                    }
                }
            }
        }
    }

    private static NumericBuffer view(ByteBuffer buffer) {
        final NumericBuffer view = NumericKernels.buffer();
        view.bind(buffer);
        return view;
    }

    private static ByteBuffer storage(int size, boolean direct) {
        final ByteBuffer buffer = direct ? ByteBuffer.allocateDirect(size) : ByteBuffer.allocate(size);
        for (int i = 0; i < size; i++) buffer.put(i, (byte) (i * 73 + 29));
        return buffer.position(3);
    }

    private static byte[] bytes(ByteBuffer buffer) {
        final byte[] bytes = new byte[buffer.capacity()];
        buffer.get(0, bytes);
        return bytes;
    }

    private static void assertState(ByteBuffer buffer, int position) {
        assertEquals(position, buffer.position());
        assertEquals(buffer.capacity(), buffer.limit());
    }
}
