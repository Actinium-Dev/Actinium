package com.gtnewhorizons.angelica.rendering.tesr;

import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Converts vanilla vertex storage into the shared eight-int layout the batched entity and block
 * entity draws read.
 *
 * <table>
 *   <caption>Per-vertex int slots</caption>
 *   <tr><th>Index</th><th>Content</th></tr>
 *   <tr><td>0-2</td><td>position, {@code Float.floatToRawIntBits}</td></tr>
 *   <tr><td>3-4</td><td>primary texture coordinate, {@code Float.floatToRawIntBits}</td></tr>
 *   <tr><td>5</td><td>colour, {@code 0xAABBGGRR}</td></tr>
 *   <tr><td>6</td><td>normal, three signed bytes {@code x | y << 8 | z << 16}</td></tr>
 *   <tr><td>7</td><td>lightmap, {@code blockLight | skyLight << 16}</td></tr>
 * </table>
 *
 * <p>Slots the format does not fill stay zero; {@code TessellatorStreamingDrawer.fillMissingAttributes}
 * fills them from GL state before the vertices are queued.</p>
 */
public final class SharedVertexLayout {

    /** Ints per vertex in the shared layout. */
    public static final int VERTEX_INTS = 8;

    private static final int POSITION = 0;
    private static final int TEXTURE = 3;
    private static final int COLOR = 5;
    private static final int NORMAL = 6;
    private static final int LIGHTMAP = 7;

    private SharedVertexLayout() {
    }

    /** @return whether the format carries the given element */
    public static boolean has(VertexFormat format, VertexFormatElement.EnumUsage usage, int index) {
        if (format == null) {
            return false;
        }
        for (int i = 0, n = format.getElementCount(); i < n; i++) {
            final VertexFormatElement element = format.getElement(i);
            if (element.getUsage() == usage && element.getIndex() == index) {
                return true;
            }
        }
        return false;
    }

    /**
     * Packs {@code vertexCount} vertices into {@code destination}.
     *
     * @param destination array of at least {@code vertexCount * VERTEX_INTS} ints
     */
    public static void pack(ByteBuffer source, VertexFormat format, int vertexCount, int[] destination) {
        pack(source, format, vertexCount, destination, false);
    }

    private static void pack(ByteBuffer source, VertexFormat format, int vertexCount, int[] destination,
                             boolean clearMissing) {
        if (vertexCount == 0) {
            return;
        }
        final int stride = format.getSize();
        if (format == DefaultVertexFormats.ITEM && stride == 7 * Integer.BYTES) {
            packItem(source, vertexCount, destination, clearMissing);
            return;
        }
        int elementOffset = 0;
        int writtenSlots = 0;
        for (int i = 0, n = format.getElementCount(); i < n; i++) {
            final VertexFormatElement element = format.getElement(i);
            final VertexFormatElement.EnumUsage usage = element.getUsage();
            final int offsetInVertex = elementOffset;
            elementOffset += element.getSize();

            if (usage == VertexFormatElement.EnumUsage.POSITION) {
                writtenSlots |= 0b00000111;
                for (int vertex = 0; vertex < vertexCount; vertex++) {
                    final int at = vertex * stride + offsetInVertex;
                    final int base = vertex * VERTEX_INTS + POSITION;
                    destination[base] = Float.floatToRawIntBits(source.getFloat(at));
                    destination[base + 1] = Float.floatToRawIntBits(source.getFloat(at + 4));
                    destination[base + 2] = Float.floatToRawIntBits(source.getFloat(at + 8));
                }
            } else if (usage == VertexFormatElement.EnumUsage.UV && element.getIndex() == 0) {
                writtenSlots |= 0b00011000;
                for (int vertex = 0; vertex < vertexCount; vertex++) {
                    final int at = vertex * stride + offsetInVertex;
                    final int base = vertex * VERTEX_INTS + TEXTURE;
                    destination[base] = Float.floatToRawIntBits(source.getFloat(at));
                    destination[base + 1] = Float.floatToRawIntBits(source.getFloat(at + 4));
                }
            } else if (usage == VertexFormatElement.EnumUsage.COLOR) {
                writtenSlots |= 0b00100000;
                for (int vertex = 0; vertex < vertexCount; vertex++) {
                    destination[vertex * VERTEX_INTS + COLOR] = source.getInt(vertex * stride + offsetInVertex);
                }
            } else if (usage == VertexFormatElement.EnumUsage.NORMAL) {
                writtenSlots |= 0b01000000;
                for (int vertex = 0; vertex < vertexCount; vertex++) {
                    final int at = vertex * stride + offsetInVertex;
                    destination[vertex * VERTEX_INTS + NORMAL] = readNormal(source, at);
                }
            } else if (usage == VertexFormatElement.EnumUsage.UV && element.getIndex() == 1) {
                writtenSlots |= 0b10000000;
                for (int vertex = 0; vertex < vertexCount; vertex++) {
                    final int at = vertex * stride + offsetInVertex;
                    destination[vertex * VERTEX_INTS + LIGHTMAP] = (source.getShort(at) & 0xFFFF)
                        | (source.getShort(at + 2) & 0xFFFF) << 16;
                }
            }
        }
        if (clearMissing && writtenSlots != 0xFF) {
            final int limit = vertexCount * VERTEX_INTS;
            for (int slot = 0; slot < VERTEX_INTS; slot++) {
                if ((writtenSlots & (1 << slot)) == 0) {
                    for (int index = slot; index < limit; index += VERTEX_INTS) destination[index] = 0;
                }
            }
        }
    }

    /** ITEM stores color before UV and has no lightmap. Read each vertex in one pass. */
    private static void packItem(ByteBuffer source, int vertexCount, int[] destination, boolean clearMissing) {
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            int at = vertex * (7 * Integer.BYTES);
            int base = vertex * VERTEX_INTS;
            destination[base + POSITION] = source.getInt(at);
            destination[base + POSITION + 1] = source.getInt(at + 4);
            destination[base + POSITION + 2] = source.getInt(at + 8);
            destination[base + COLOR] = source.getInt(at + 12);
            destination[base + TEXTURE] = source.getInt(at + 16);
            destination[base + TEXTURE + 1] = source.getInt(at + 20);
            destination[base + NORMAL] = readNormal(source, at + 24);
            if (clearMissing) destination[base + LIGHTMAP] = 0;
        }
    }

    private static int readNormal(ByteBuffer source, int at) {
        return (source.get(at) & 0xFF) | (source.get(at + 1) & 0xFF) << 8 | (source.get(at + 2) & 0xFF) << 16;
    }

    /** Retains temporary packing capacity while keeping arrays returned to snapshot callers independent. */
    public static final class PackedVertices {
        private static final int[] EMPTY = new int[0];

        private int[] reusable = EMPTY;
        private int[] snapshot = EMPTY;
        private int[] current = EMPTY;
        private int packedCount = -1;
        private VertexFormat packedFormat;

        /** Returns a stable array whose changes remain visible to the current draw. */
        public int[] owned(ByteBuffer source, VertexFormat format, int vertexCount) {
            if (!matches(format, vertexCount)) {
                final int[] packed = allocate(vertexCount);
                packVertices(source, format, vertexCount, packed, false);
                snapshot = packed;
            } else if (current != snapshot) {
                snapshot = Arrays.copyOf(current, vertexCount * VERTEX_INTS);
                current = snapshot;
            }
            return snapshot;
        }

        /** Returns a view valid until reset, snapshot materialisation, or a change in vertex count or format. */
        public int[] borrowed(ByteBuffer source, VertexFormat format, int vertexCount) {
            if (!matches(format, vertexCount)) {
                final int required = vertexCount * VERTEX_INTS;
                if (reusable.length < required) {
                    reusable = new int[Math.max(required, reusable.length * 2)];
                }
                packVertices(source, format, vertexCount, reusable, true);
            }
            return current;
        }

        /** Returns the ITEM source only when no shared array can contain edits for this draw. */
        public ByteBuffer originalItemVertices(ByteBuffer source, VertexFormat format, int vertexCount) {
            if (format != DefaultVertexFormats.ITEM || format.getSize() != 7 * Integer.BYTES
                || matches(format, vertexCount)) return null;
            return source;
        }

        /** Reports snapshot storage independently of the reusable draw capacity. */
        public int ownedSize() {
            return snapshot.length;
        }

        /** Replaces the legacy array; the next read rebuilds its packed contents. */
        public void setOwned(int[] buffer) {
            snapshot = buffer;
            invalidate();
        }

        /** Discards the current view while retaining temporary capacity. */
        public void reset() {
            snapshot = EMPTY;
            invalidate();
        }

        /** Invalidates a view after the builder rewinds or replaces its vertices. */
        public void invalidate() {
            current = EMPTY;
            packedFormat = null;
            packedCount = -1;
        }

        private boolean matches(VertexFormat format, int vertexCount) {
            return packedCount == vertexCount && packedFormat == format;
        }

        private static int[] allocate(int vertexCount) {
            return vertexCount <= 0 ? EMPTY : new int[vertexCount * VERTEX_INTS];
        }

        private void packVertices(ByteBuffer source, VertexFormat format, int vertexCount, int[] destination,
                                  boolean clearMissing) {
            invalidate();
            if (vertexCount > 0) {
                if (format == null) {
                    throw new IllegalStateException("Packing " + vertexCount + " vertices without a vertex format");
                }
                pack(source, format, vertexCount, destination, clearMissing);
            }
            current = destination;
            packedFormat = format;
            packedCount = vertexCount;
        }
    }
}
