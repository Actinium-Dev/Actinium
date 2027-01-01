package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.stream.Stream;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExtendedVertexFormatsTest {
    private static Stream<VertexFormat> texturedFormats() {
        return Arrays.stream(DefaultVertexFormat.ALL_FORMATS).filter(VertexFormat::hasTexture);
    }

    @ParameterizedTest
    @MethodSource("texturedFormats")
    void wideningAndAllWritersAgreeAndReserveTheTail(VertexFormat base) {
        final VertexFormat extended = ExtendedVertexFormats.of(base);
        final int[] raw = {
            Float.floatToRawIntBits(1), 0, 0, Float.floatToRawIntBits(0.25F), 0, 0xFF8040C0, 0x007F0000, 0x00A000F0,
            0, Float.floatToRawIntBits(1), 0, 0, Float.floatToRawIntBits(0.75F), 0xFF0090F0, 0x00007F00, 0x8001FFFF
        };
        final int count = 2;
        final ByteBuffer packed = BufferUtils.createByteBuffer(count * base.getVertexSize());
        base.writeToBuffer0(memAddress0(packed), raw, raw.length);
        final ByteBuffer widened = buffer(extended, count);
        ExtendedVertexFormats.widen(base, memAddress0(packed), memAddress0(widened), count);

        final ByteBuffer written = buffer(extended, count);
        final long end = extended.writeToBuffer0(memAddress0(written), raw, raw.length);
        assertEquals(written.capacity(), end - memAddress0(written));
        assertEquals(widened, written);
        final ByteBuffer transformed = buffer(extended, count);
        extended.writeToBuffer0(memAddress0(transformed), raw, raw.length, new Matrix4f(), new Vector3f());
        assertEquals(widened, transformed);

        final DirectTessellator tess = new DirectTessellator(packed);
        final ByteBuffer emitted = buffer(extended, count);
        long dst = memAddress0(emitted);
        for (int i = 0; i < count; i++) {
            final int at = i * base.getVertexSize();
            base.readFromBuffer0(memAddress0(packed) + at + 12, tess);
            dst = extended.writeToBuffer0(dst, tess, packed.getFloat(at), packed.getFloat(at + 4), packed.getFloat(at + 8));
        }
        assertEquals(widened, emitted);
        final int stride = extended.getVertexSize();
        final int light = LineQuads.offsetOf(extended, ExtendedVertexFormats.LIGHT_FLOAT_ELEMENT);
        if (base.hasBrightness()) {
            assertEquals(-1F, widened.getFloat(stride + light));
            assertEquals(-32767F, widened.getFloat(stride + light + 4));
            ExtendedVertexFormats.LIGHT_FLOAT_ELEMENT.getWriter().readAttribute(memAddress0(widened) + stride + light, tess);
            assertEquals(raw[raw.length - 1], tess.getPackedBrightness());
        }

        ExtendedVertexFormats.writeExtras(extended, memAddress0(written), count, GL11.GL_TRIANGLE_STRIP, true);
        for (int i = 0; i < count; i++) {
            final int extras = (i + 1) * stride - ImmediateExtendedAttribHandler.EXT_STRIDE;
            for (int off = i * stride; off < extras; off++) assertEquals(widened.get(off), written.get(off));
            for (int off = extras; off < (i + 1) * stride; off++) assertEquals((byte) 0x5A, widened.get(off));
            assertEquals(0.5F, written.getFloat(extras));
            assertEquals(0.5F, written.getFloat(extras + 4));
            assertEquals(ExtendedVertexFormats.NEUTRAL_TANGENT, written.getInt(extras + 8));
        }
    }

    private static ByteBuffer buffer(VertexFormat format, int count) {
        final ByteBuffer bytes = BufferUtils.createByteBuffer(count * format.getVertexSize());
        for (int i = 0; i < bytes.capacity(); i++) bytes.put(i, (byte) 0x5A);
        return bytes;
    }

    @Test
    void vanillaLightBeforeColorAndExtraIdSpaceDoNotShiftAdjacentVertices() {
        final int stride = 12 + 8 + 4 + 4;
        final int outputStride = stride + 4 + ImmediateExtendedAttribHandler.EXT_STRIDE + ImmediateExtendedAttribHandler.ENTITY_IDS_STRIDE;
        final ByteBuffer source = BufferUtils.createByteBuffer(2 * stride);
        final ByteBuffer output = BufferUtils.createByteBuffer(2 * outputStride);
        for (int i = 0; i < 2; i++) {
            source.putFloat(i * stride, i + 0.25F);
            source.putInt(i * stride + 20, 0x00A000F0);
            source.putInt(i * stride + 24, 0xFFAABBCC + i);
            output.putLong((i + 1) * outputStride - 8, 1234L + i);
        }
        ExtendedVertexFormats.widen(memAddress0(source), memAddress0(output), 2, stride, outputStride, 20);
        for (int i = 0; i < 2; i++) {
            assertEquals(i + 0.25F, output.getFloat(i * outputStride));
            assertEquals(240F, output.getFloat(i * outputStride + 20));
            assertEquals(160F, output.getFloat(i * outputStride + 24));
            assertEquals(0xFFAABBCC + i, output.getInt(i * outputStride + 28));
            assertEquals(1234L + i, output.getLong((i + 1) * outputStride - 8));
        }
    }

    @Test
    void batchAndLineLayoutsLeaveOrdinaryDrawsUsingThePackedFormat() {
        final VertexFormat packed = DefaultVertexFormat.POSITION_COLOR_TEXTURE_LIGHT_NORMAL;
        final VertexFormat alternate = LineQuads.quadFormat(packed);
        assertSame(ExtendedVertexFormats.of(packed), ExtendedVertexFormats.of(ExtendedVertexFormats.BATCH));
        assertSame(packed, DefaultVertexFormat.ALL_FORMATS[packed.getVertexFlags()]);
        assertThrows(IllegalArgumentException.class, () -> ExtendedVertexFormats.of(alternate));
        assertThrows(IllegalArgumentException.class, () -> ExtendedVertexFormats.of(DefaultVertexFormat.POSITION_NORMAL));
    }
}
