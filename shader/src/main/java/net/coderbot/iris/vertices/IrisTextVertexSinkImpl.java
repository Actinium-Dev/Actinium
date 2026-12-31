package net.coderbot.iris.vertices;

import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.api.v0.IrisTextVertexSink;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType;
import org.joml.Vector3f;

import java.nio.BufferOverflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.IntFunction;

public final class IrisTextVertexSinkImpl implements IrisTextVertexSink {
    // Vanilla rewrites nonzero element indices to UV usage, including Forge's generic attributes.
    public static final class GlyphAttribute extends VertexFormatElement {
        public final int location;
        public final boolean normalized;

        private GlyphAttribute(int location, EnumType type, int count, boolean normalized) {
            super(0, type, EnumUsage.GENERIC, count);
            this.location = location;
            this.normalized = normalized;
        }
    }

    private static final VertexFormat GLYPH = new VertexFormat()
        .addElement(DefaultVertexFormats.POSITION_3F)
        .addElement(DefaultVertexFormats.TEX_2F)
        .addElement(DefaultVertexFormats.TEX_2S)
        .addElement(DefaultVertexFormats.COLOR_4UB)
        .addElement(DefaultVertexFormats.NORMAL_3B)
        .addElement(DefaultVertexFormats.PADDING_1B)
        .addElement(new GlyphAttribute(ImmediateExtendedAttribHandler.LOC_ENTITY_IDS, EnumType.USHORT, 4, true))
        .addElement(new GlyphAttribute(ImmediateExtendedAttribHandler.LOC_MID_TEX, EnumType.FLOAT, 2, false))
        .addElement(new GlyphAttribute(ImmediateExtendedAttribHandler.LOC_TANGENT, EnumType.BYTE, 4, true));
    private static final int STRIDE = GLYPH.getSize();
    private static final int QUAD_BYTES = STRIDE * 4;
    private final BufferBuilderPolygonView view = new BufferBuilderPolygonView(GLYPH.getUvOffsetById(0));
    private final Vector3f normal = new Vector3f();
    private final ByteBuffer buffer;
    private int remaining;

    public IrisTextVertexSinkImpl(int maxQuadCount, IntFunction<ByteBuffer> provider) {
        if (maxQuadCount < 0) throw new IllegalArgumentException("Negative glyph count");
        int size = Math.multiplyExact(QUAD_BYTES, maxQuadCount);
        buffer = provider.apply(size);
        if (buffer.isReadOnly() || buffer.remaining() < size) {
            throw new IllegalArgumentException("Text buffer requires " + size + " writable bytes");
        }
        buffer.order(ByteOrder.nativeOrder());
        remaining = maxQuadCount;
    }

    @Override
    public VertexFormat getUnderlyingVertexFormat() {
        return GLYPH;
    }

    @Override
    public ByteBuffer getUnderlyingByteBuffer() {
        return buffer;
    }

    @Override
    public void quad(float x1, float y1, float x2, float y2, float z, int color,
                     float u1, float v1, float u2, float v2, int light) {
        if (remaining == 0 || buffer.remaining() < QUAD_BYTES) throw new BufferOverflowException();
        int start = buffer.position();
        var state = CapturedRenderingState.INSTANCE;
        long ids = state.entityInfo(state.getCurrentRenderedItem());
        float midU = (u1 + u2) * 0.5f;
        float midV = (v1 + v2) * 0.5f;
        for (int i = 0; i < 4; i++) {
            boolean top = i == 0 || i == 3;
            buffer.putFloat(i < 2 ? x1 : x2).putFloat(top ? y1 : y2).putFloat(z);
            buffer.putFloat(i < 2 ? u1 : u2).putFloat(top ? v1 : v2);
            buffer.putInt(light).putInt(color).putInt(0).putLong(ids).putFloat(midU).putFloat(midV).putInt(0);
        }
        view.setup(buffer, buffer.position(), STRIDE, 4);
        NormalHelper.computeFaceNormal(normal, view);
        int packed = NormI8.pack(normal);
        int tangent = NormalHelper.computeTangent(normal.x, normal.y, normal.z, view);
        for (int base = start; base < buffer.position(); base += STRIDE) {
            buffer.putInt(base + GLYPH.getNormalOffset(), packed);
            buffer.putInt(base + GLYPH.getOffset(8), tangent);
        }
        remaining--;
    }
}
