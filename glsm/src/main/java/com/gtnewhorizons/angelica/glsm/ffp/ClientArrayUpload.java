package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.backend.VertexFetchFormat;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager.Attrib;

import java.nio.ByteBuffer;

/** Reusable stream layout for the current draw. Offsets are relative to the start of its VBO reservation. */
final class ClientArrayUpload {
    final int[] offsets = new int[VAOManager.MAX_ATTRIBS];
    final int[] lengths = new int[VAOManager.MAX_ATTRIBS];
    int requiredBytes;
    int totalBytes;

    void plan(Attrib[] attribs, int first, int count, boolean forceFull) {
        final boolean full = forceFull || count < 0;
        int active = 0;
        for (int i = 0; i < attribs.length; i++) {
            offsets[i] = -1;
            final Attrib a = attribs[i];
            if (a != null && a.isClientSide()) active |= 1 << i;
        }
        if (!full && first >= 0 && count > 1 && Integer.bitCount(active) > 1
            && planInterleaved(attribs, active, first, count)) return;

        requiredBytes = totalBytes = 0;
        for (int mask = active; mask != 0; mask &= mask - 1) {
            final int i = Integer.numberOfTrailingZeros(mask);
            final Attrib a = attribs[i];
            offsets[i] = requiredBytes;
            lengths[i] = full ? a.clientPointer.remaining() : VAOManager.computeUploadLength(a, first, count);
            requiredBytes = aligned((long) requiredBytes + lengths[i]);
            totalBytes += lengths[i];
        }
    }

    private boolean planInterleaved(Attrib[] attribs, int active, int first, int count) {
        int base = Integer.numberOfTrailingZeros(active);
        final int stride = attribs[base].stride;
        if (stride <= 0) return false;

        // Captured pointers are distinct views. A common end lets us recover field offsets from their lengths.
        final ByteBuffer reference = attribs[base].clientPointer;
        if (!reference.isDirect()) return false;
        final long end = MemoryUtilities.memAddress(reference) + reference.remaining();
        for (int mask = active; mask != 0; mask &= mask - 1) {
            final int i = Integer.numberOfTrailingZeros(mask);
            final Attrib a = attribs[i];
            final ByteBuffer data = a.clientPointer;
            if (!a.isPointerShaped() || a.stride != stride || a.divisor != 0 || !data.isDirect()
                || MemoryUtilities.memAddress(data) + data.remaining() != end) return false;
            if (data.remaining() > attribs[base].clientPointer.remaining()) base = i;
        }

        final int available = attribs[base].clientPointer.remaining();
        int vertexEnd = 0;
        for (int mask = active; mask != 0; mask &= mask - 1) {
            final int i = Integer.numberOfTrailingZeros(mask);
            final Attrib a = attribs[i];
            final int offset = available - a.clientPointer.remaining();
            final int width = VertexFetchFormat.elementBytes(a.type, a.size);
            if (offset > stride - width || offset % VertexFetchFormat.elementBytes(a.type, 1) != 0) return false;
            vertexEnd = Math.max(vertexEnd, offset + width);
            offsets[i] = offset;
            lengths[i] = 0;
        }

        // The driver still applies first. Keep its prefix and omit only the final vertex's trailing padding.
        final long bytes = ((long) first + count - 1) * stride + vertexEnd;
        if (bytes > available) return false;
        lengths[base] = totalBytes = (int) bytes;
        requiredBytes = aligned(bytes);
        return true;
    }

    private static int aligned(long bytes) {
        // The next attribute or draw may start with a double.
        return Math.toIntExact((bytes + 7) & -8L);
    }
}
