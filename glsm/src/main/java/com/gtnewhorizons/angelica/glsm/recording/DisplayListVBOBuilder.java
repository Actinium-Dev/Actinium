package com.gtnewhorizons.angelica.glsm.recording;

import com.gtnewhorizon.gtnhlib.client.renderer.vao.IVertexArrayObject;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.IndexBuffer;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.IndexedVAO;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.VAOManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vbo.IVertexBuffer;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.streaming.ExtendedVertexFormats;
import com.gtnewhorizons.angelica.glsm.streaming.LineQuads;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.lwjgl.opengl.GL11;

import java.nio.ByteBuffer;
import java.util.List;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memCopy;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.nmemFree;

/**
 * Compiles multiple ByteBuffers of the same Vertex format into a VBO. Any buffer added to the builder will be freed afterward.
 */
public final class DisplayListVBOBuilder {
    private final ObjectArrayList<FormatData>[] formats = new ObjectArrayList[VertexFlags.BITSET_SIZE];
    private int count;

    // The line width is only known at playback, so lines keep their own draw and also get quads to widen
    private static void attachLineQuads(DisplayListVBO.SubVBO[] vbos, VertexFormat format, ByteBuffer vertices, IntArrayList lineDraws,
                                        boolean fixedFunction, boolean shaderPack) {
        final VertexFormat quadFormat = LineQuads.quadFormat(format);
        final int quadSize = quadFormat.getVertexSize();
        int quadVertices = 0;
        final var lineDrawCount = lineDraws.size();
        final var lineDrawArray = lineDraws.elements();
        for (int i = 0; i < lineDrawCount; i += 4) {
            quadVertices += LineQuads.segmentCount(lineDrawArray[i + 3], lineDrawArray[i + 2]) * LineQuads.VERTICES_PER_SEGMENT;
        }

        final int directionOffset = fixedFunction ? quadVertices : 0;
        final int totalVertices = directionOffset + (shaderPack ? quadVertices : 0);
        final ByteBuffer quads = memAlloc(totalVertices * quadSize);
        final long src = memAddress0(vertices);
        final long dst = memAddress0(quads);
        final int stride = format.getVertexSize();
        final IVertexArrayObject quadVao = VAOManager.createStorageVAO(quadFormat, -1, 0);
        try {
            int quadStart = 0;
            for (int i = 0; i < lineDrawCount; i += 4) {
                final long start = src + (long) lineDrawArray[i + 1] * stride;
                final int count = lineDrawArray[i + 2];
                final int mode = lineDrawArray[i + 3];
                final int corners = LineQuads.segmentCount(mode, count) * LineQuads.VERTICES_PER_SEGMENT;
                if (fixedFunction) {
                    LineQuads.expandWithOtherEnd(start, format, mode, count, dst + (long) quadStart * quadSize);
                }
                final int directionStart = shaderPack ? directionOffset + quadStart : -1;
                if (shaderPack) {
                    LineQuads.expandWithDirection(start, format, mode, count, dst + (long) directionStart * quadSize);
                }
                vbos[lineDrawArray[i]].setLineQuads(quadVao, fixedFunction ? quadStart : -1, corners,
                    quadFormat.getVertexFlags(), directionStart);
                quadStart += corners;
            }
            quadVao.getVBO().allocate(quads, totalVertices);
        } finally {
            memFree(quads);
        }
    }

    private static MergedBuffer mergeAndDelete(List<ByteBuffer> buffers) {
        if (buffers.size() == 1) {
            final ByteBuffer buffer = buffers.get(0);
            return new MergedBuffer(buffer, memAddress0(buffer));
        }
        int needed = 0;
        final var buffers1Size = buffers.size();
        final Object[] buffers1Array = buffers instanceof ObjectArrayList<ByteBuffer> list
            ? list.elements() : null;
        for (int bufferIndex = 0; bufferIndex < buffers1Size; bufferIndex++) {
            ByteBuffer buffer = buffers1Array == null ? buffers.get(bufferIndex) : (ByteBuffer) buffers1Array[bufferIndex];
            needed += buffer.remaining();
        }

        ByteBuffer out = memAlloc(needed);
        final long outAddress = memAddress0(out);
        long dst = outAddress;

        final var buffers2Size = buffers.size();
        final Object[] buffers2Array = buffers instanceof ObjectArrayList<ByteBuffer> list
            ? list.elements() : null;
        for (int bufferIndex = 0; bufferIndex < buffers2Size; bufferIndex++) {
            ByteBuffer buffer = buffers2Array == null ? buffers.get(bufferIndex) : (ByteBuffer) buffers2Array[bufferIndex];
            final int len = buffer.remaining();
            final long address = memAddress0(buffer);
            memCopy(address, dst, len);
            dst += len;

            nmemFree(address);
        }

        out.limit(needed);
        return new MergedBuffer(out, outAddress);
    }

    public DisplayListVBOBuilder addDraw(VertexFormat format, int drawMode, List<ByteBuffer> buffers) {
        ObjectArrayList<FormatData> data = formats[format.getVertexFlags()];
        if (data == null) {
            data = new ObjectArrayList<>();
            formats[format.getVertexFlags()] = data;
        }
        data.add(new FormatData(buffers, drawMode, count));
        count++;
        return this;
    }

    public DisplayListVBOBuilder addDraws(List<AccumulatedDraw> draws) {
        final var draws1Size = draws.size();
        final Object[] draws1Array = draws instanceof ObjectArrayList<AccumulatedDraw> list
            ? list.elements() : null;
        for (int drawIndex = 0; drawIndex < draws1Size; drawIndex++) {
            AccumulatedDraw draw = draws1Array == null ? draws.get(drawIndex) : (AccumulatedDraw) draws1Array[drawIndex];
            addDraw(draw.format, draw.drawMode, draw.drawBuffers);
        }
        return this;
    }

    public DisplayListVBO build() {
        final DisplayListVBO.SubVBO[] vbos = new DisplayListVBO.SubVBO[count];
        final ObjectArrayList<ByteBuffer> allBuffers = new ObjectArrayList<>();
        for (int i = 0; i < VertexFlags.BITSET_SIZE; i++) {
            ObjectArrayList<FormatData> formatData = formats[i];
            if (formatData == null) continue;
            final VertexFormat format = DefaultVertexFormat.ALL_FORMATS[i];
            // Lists may outlive the pack that was active when they were recorded.
            final VertexFormat stored = format.hasTexture() && GLSMHooks.immediateExtendedHandler != null
                ? ExtendedVertexFormats.of(format) : format;
            int start = 0;
            final IVertexArrayObject vao = VAOManager.createStorageVAO(stored, -1, 0);
            final IVertexBuffer vbo = vao.getVBO();
            // drawIndex, start, vertexCount, drawMode for each line draw
            final boolean fixedFunctionLines = GLStateManager.wideLineEmulationEnabled;
            final boolean shaderPackLines = GLSMHooks.lineDrawHandler != null;
            final IntArrayList lineDraws = fixedFunctionLines || shaderPackLines ? new IntArrayList() : null;
            final var formatData1Size = formatData.size();
            final Object[] formatData1Array = formatData.elements();
            for (int dataIndex = 0; dataIndex < formatData1Size; dataIndex++) {
                FormatData data = (FormatData) formatData1Array[dataIndex];
                int vertexCount;
                final List<ByteBuffer> drawBuffers = data.buffers;
                if (drawBuffers.size() == 1) {
                    final ByteBuffer buffer = drawBuffers.get(0);
                    allBuffers.add(buffer);
                    vertexCount = format.getVertexCount(buffer);
                } else {
                    allBuffers.addAll(drawBuffers);
                    int size = 0;
                    final var drawBuffers1Size = drawBuffers.size();
                    final Object[] drawBuffers1Array = drawBuffers instanceof ObjectArrayList<ByteBuffer> list
                        ? list.elements() : null;
                    for (int bufferIndex = 0; bufferIndex < drawBuffers1Size; bufferIndex++) {
                        ByteBuffer buffer = drawBuffers1Array == null ? drawBuffers.get(bufferIndex) : (ByteBuffer) drawBuffers1Array[bufferIndex];
                        size += buffer.remaining();
                    }
                    vertexCount = format.getVertexCount(size);
                }
                data.vertexCount = vertexCount;
                if (data.drawMode == GL11.GL_QUADS) {
                    final IVertexArrayObject indexedVAO = new IndexedVAO(vbo, IndexBuffer.convertQuadsToTrigs(start, start + vertexCount));
                    vbos[data.drawIndex] = new DisplayListVBO.SubVBO(indexedVAO, GL11.GL_TRIANGLES, 0, vertexCount / 4 * 6);
                } else if (data.drawMode == GL11.GL_QUAD_STRIP) {
                    // GL_QUAD_STRIP is removed in core profile; an even-length GL_TRIANGLE_STRIP produces the same quads
                    vbos[data.drawIndex] = new DisplayListVBO.SubVBO(vao, GL11.GL_TRIANGLE_STRIP, start, vertexCount & ~1);
                } else if (data.drawMode == GL11.GL_POLYGON) {
                    // GL_POLYGON is removed in core profile; convert to GL_TRIANGLE_FAN which is equivalent for convex polygons
                    vbos[data.drawIndex] = new DisplayListVBO.SubVBO(vao, GL11.GL_TRIANGLE_FAN, start, vertexCount);
                } else {
                    vbos[data.drawIndex] = new DisplayListVBO.SubVBO(vao, data.drawMode, start, vertexCount);
                    if (lineDraws != null && LineQuads.segmentCount(data.drawMode, vertexCount) > 0) {
                        lineDraws.add(data.drawIndex);
                        lineDraws.add(start);
                        lineDraws.add(vertexCount);
                        lineDraws.add(data.drawMode);
                    }
                }
                start += vertexCount;
            }
            final MergedBuffer packed = mergeAndDelete(allBuffers);
            try {
                if (stored == format) {
                    vbo.allocate(packed.buffer, start);
                } else {
                    uploadExtended(vbo, format, stored, packed.address, start, formatData);
                }
                if (lineDraws != null && !lineDraws.isEmpty()) {
                    attachLineQuads(vbos, format, packed.buffer, lineDraws, fixedFunctionLines, shaderPackLines);
                }
            } finally {
                nmemFree(packed.address);
            }

            allBuffers.clear();
        }
        return new DisplayListVBO(vbos);
    }

    private static void uploadExtended(IVertexBuffer vbo, VertexFormat base, VertexFormat extended, long src,
                                       int count, List<FormatData> draws) {
        final int stride = extended.getVertexSize();
        final ByteBuffer buffer = memAlloc(Math.multiplyExact(count, stride));
        try {
            long address = memAddress0(buffer);
            ExtendedVertexFormats.widen(base, src, address, count);
            for (FormatData draw : draws) {
                ExtendedVertexFormats.writeExtras(extended, address, draw.vertexCount, draw.drawMode, true);
                address += (long) draw.vertexCount * stride;
            }
            vbo.allocate(buffer, count);
        } finally {
            memFree(buffer);
        }
    }

    private static final class MergedBuffer {
        private final ByteBuffer buffer;
        private final long address;

        private MergedBuffer(ByteBuffer buffer, long address) {
            this.buffer = buffer;
            this.address = address;
        }
    }

    private static final class FormatData {

        private final List<ByteBuffer> buffers;
        private final int drawMode;
        private final int drawIndex;
        private int vertexCount;

        public FormatData(List<ByteBuffer> buffers, int drawMode, int drawIndex) {
            this.buffers = buffers;
            this.drawMode = drawMode;
            this.drawIndex = drawIndex;
        }
    }
}
