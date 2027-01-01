package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.writers.IVertexAttributeWriter;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;

import java.util.Arrays;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memGetInt;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutFloat;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memPutInt;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.LIGHT_INDEX;

/** Interleaves pack attributes with texture coordinates so retained draws need no buffer readback. */
public final class ExtendedVertexFormats {

    // SDL GPU reads unnormalized shorts as integers.
    public static final VertexFormatElement LIGHT_FLOAT_ELEMENT = new VertexFormatElement(1, VertexFormatElement.Type.FLOAT, VertexFormatElement.Usage.SECONDARY_UV, 2, VertexFlags.BRIGHTNESS_BIT, new FloatLightWriter());
    public static final VertexFormatElement MID_TEX_ELEMENT = new ExtraElement(ImmediateExtendedAttribHandler.LOC_MID_TEX, VertexFormatElement.Type.FLOAT, 2, false);
    public static final VertexFormatElement TANGENT_ELEMENT = new ExtraElement(ImmediateExtendedAttribHandler.LOC_TANGENT, VertexFormatElement.Type.BYTE, 4, true);

    public static final VertexFormat BATCH = VertexFormat.unregistered(DefaultVertexFormat.POSITION_ELEMENT, DefaultVertexFormat.COLOR_ELEMENT, DefaultVertexFormat.TEXTURE_ELEMENT, LIGHT_FLOAT_ELEMENT, DefaultVertexFormat.NORMAL_ELEMENT);

    public static final int NEUTRAL_TANGENT = 0x7F00007F;

    private static final VertexFormat[] EXTENDED = new VertexFormat[VertexFlags.BITSET_SIZE];

    static {
        for (int flags = 0; flags < EXTENDED.length; flags++) {
            if ((flags & VertexFlags.TEXTURE_BIT) == 0) continue;
            final VertexFormatElement[] base = DefaultVertexFormat.ALL_FORMATS[flags].getElements().toArray(new VertexFormatElement[0]);
            final VertexFormatElement[] elements = Arrays.copyOf(base, base.length + 2);
            for (int i = 0; i < base.length; i++) {
                if (base[i] == DefaultVertexFormat.LIGHT_ELEMENT) elements[i] = LIGHT_FLOAT_ELEMENT;
            }
            elements[base.length] = MID_TEX_ELEMENT;
            elements[base.length + 1] = TANGENT_ELEMENT;
            EXTENDED[flags] = VertexFormat.unregistered(elements);
        }
    }

    private ExtendedVertexFormats() {}

    public static VertexFormat of(VertexFormat base) {
        final int flags = base.getVertexFlags();
        if (!base.hasTexture() || (base != BATCH && base != DefaultVertexFormat.ALL_FORMATS[flags])) {
            throw new IllegalArgumentException("No extended layout for " + base);
        }
        return EXTENDED[flags];
    }

    public static VertexFormat captured(VertexFormat base) {
        final ImmediateExtendedAttribHandler handler = GLSMHooks.immediateExtendedHandler;
        return handler != null && handler.wantsExtendedCapture() ? of(base) : base;
    }

    public static VertexFormat batch() {
        return captured(BATCH);
    }

    public static void widen(VertexFormat base, long src, long dst, int vertexCount) {
        widen(src, dst, vertexCount, base.getVertexSize(), of(base).getVertexSize(),
            LineQuads.offsetOf(base, DefaultVertexFormat.LIGHT_ELEMENT));
    }

    /** Copies a packed stream, reserving space for pack attributes and widening signed lightmap coordinates. */
    public static void widen(long src, long dst, int vertexCount, int srcStride, int dstStride, int lightOffset) {
        final int head = lightOffset < 0 ? srcStride : lightOffset;
        for (int i = 0; i < vertexCount; i++) {
            memCopy(src, dst, head);
            if (lightOffset >= 0) {
                InstancedAttribs.writeLightmap(dst + head, memGetInt(src + head));
                final int tail = srcStride - head - Integer.BYTES;
                if (tail > 0) memCopy(src + head + 4, dst + head + 8, tail);
            }
            src += srcStride;
            dst += dstStride;
        }
    }

    public static void writeExtras(VertexFormat extended, long vertices, int vertexCount, int drawMode, boolean reusable) {
        writeExtras(extended, vertices, vertexCount, drawMode, reusable, extended.getVertexSize());
    }

    static void writeExtras(VertexFormat extended, long vertices, int vertexCount, int drawMode, boolean reusable, int stride) {
        final long extras = vertices + extended.getVertexSize() - ImmediateExtendedAttribHandler.EXT_STRIDE;
        final ImmediateExtendedAttribHandler handler = GLSMHooks.immediateExtendedHandler;
        final int primVerts = handler == null ? 0 : ImmediateExtendedAttribHandler.extPrimVerts(drawMode, vertexCount);
        if (primVerts == 0) {
            writeNeutral(extras, stride, vertexCount);
            return;
        }
        handler.buildPacked(vertices, stride, 0,
            LineQuads.offsetOf(extended, DefaultVertexFormat.TEXTURE_ELEMENT),
            LineQuads.offsetOf(extended, DefaultVertexFormat.NORMAL_ELEMENT), vertexCount, primVerts, extras, stride, reusable);
    }

    public static void writeNeutral(long dst, int stride, int vertexCount) {
        for (int i = 0; i < vertexCount; i++) {
            memPutFloat(dst, 0.5f);
            memPutFloat(dst + 4, 0.5f);
            memPutInt(dst + 8, NEUTRAL_TANGENT);
            dst += stride;
        }
    }

    private static final class FloatLightWriter implements IVertexAttributeWriter {
        @Override
        public int writeAttribute(long pointer, int[] data, int index) {
            InstancedAttribs.writeLightmap(pointer, data[index | LIGHT_INDEX]);
            return 8;
        }

        @Override
        public int writeAttribute(long pointer, DirectTessellator tessellator) {
            InstancedAttribs.writeLightmap(pointer, tessellator.getPackedBrightness());
            return 8;
        }

        @Override
        public int readAttribute(long pointer, DirectTessellator tessellator) {
            tessellator.setPackedBrightnessRaw((((int) memGetFloat(pointer + 4)) << 16) | (((int) memGetFloat(pointer)) & 0xFFFF));
            return 8;
        }
    }

    private static final class ExtraElement extends VertexFormatElement {
        private final boolean normalized;

        ExtraElement(int location, Type type, int count, boolean normalized) {
            super(location, type, Usage.GENERIC, count, 0, new SkipWriter(type.getSize() * count));
            this.normalized = normalized;
        }

        @Override
        public void setupBufferState(long offset, int stride) {
            GLSMVertexInput.glEnableVertexAttribArray(index);
            GLSMVertexInput.glVertexAttribPointer(index, count, type.getGlType(), normalized, stride, offset);
        }

        @Override
        public void clearBufferState() {
            GLSMVertexInput.glDisableVertexAttribArray(index);
        }
    }

    private record SkipWriter(int bytes) implements IVertexAttributeWriter {
        @Override
        public int writeAttribute(long pointer, int[] data, int index) {
            return bytes;
        }

        @Override
        public int writeAttribute(long pointer, DirectTessellator tessellator) {
            return bytes;
        }

        @Override
        public int readAttribute(long pointer, DirectTessellator tessellator) {
            return bytes;
        }
    }
}
