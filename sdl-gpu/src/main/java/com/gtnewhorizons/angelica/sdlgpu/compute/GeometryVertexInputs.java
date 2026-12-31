package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.glsm.backend.VertexFetchFormat;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryVertexCompiler.Metadata;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.spvc.Spvc;

import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.sdl.SDLGPU.SDL_CopyGPUBufferToBuffer;

/** Copies the consumed ranges of the original VAO streams into the VS compute byte buffer. */
final class GeometryVertexInputs {
    private static final class Span {
        final long handle;
        long start;
        long end;
        int destination;

        Span(long handle, long start, long end) {
            this.handle = handle;
            this.start = start;
            this.end = end;
        }
    }

    private final List<Span> streams = new ArrayList<>();
    final long bytes;

    private Span span(long handle, long start, long end, int storageRange, boolean single) {
        for (Span span : streams) {
            if (span.handle != handle) continue;
            long first = Math.min(start, span.start);
            long last = Math.max(end, span.end);
            // At the smallest draw size, copy disjoint attributes separately to skip gaps in a shared VBO.
            if (last - first > storageRange || single && (start > span.end || end < span.start)) continue;
            span.start = first;
            span.end = last;
            return span;
        }
        var span = new Span(handle, start, end);
        streams.add(span);
        return span;
    }

    GeometryVertexInputs(ContextState state, ProgramObject graphics, ResourceManager resources, Metadata metadata,
                         int[] vertexIds, int vertexOffset, int vertices, int firstInstance, int instances,
                         int baseInstance, int storageRange) {
        var vao = state.currentVao;
        long minVertex = Long.MAX_VALUE;
        long maxVertex = 0;
        for (int i = vertexOffset; i < vertexOffset + vertices; i++) {
            int id = vertexIds[i];
            minVertex = Math.min(minVertex, Integer.toUnsignedLong(id));
            maxVertex = Math.max(maxVertex, Integer.toUnsignedLong(id));
        }
        int mask = graphics.vertexInputMask;
        Span[] spans = new Span[ContextState.MAX_VERTEX_ATTRIBS];
        long[] offsets = new long[spans.length];
        int[] strides = new int[spans.length];
        for (int loc = 0; loc < spans.length; loc++) {
            if ((mask & (1 << loc)) == 0) continue;
            if (!vao.attribEnabled[loc]) {
                constant(metadata, state.attribDefaults, graphics.vertexInputBaseType[loc], loc);
                continue;
            }
            int binding = vao.attribBinding[loc];
            int glType = vao.attribType[loc];
            int width = VertexFetchFormat.elementBytes(glType, vao.attribSize[loc]);
            int stride = vao.bindingStride[binding];
            long offset = Math.addExact(vao.bindingOffset[binding], vao.attribRelativeOffset[loc]);
            int buffer = vao.bindingBuffer[binding];
            long handle = resources.getBufferHandle(buffer);
            if (handle == 0) throw new IllegalArgumentException("No GPU buffer for geometry attribute " + loc);
            long divisor = Integer.toUnsignedLong(vao.bindingDivisor[binding]);
            long first = divisor == 0 ? minVertex : Integer.toUnsignedLong(baseInstance) + firstInstance / divisor;
            long last = divisor == 0 ? maxVertex : Integer.toUnsignedLong(baseInstance) + (firstInstance + instances - 1L) / divisor;
            long end = Math.addExact(Math.addExact(offset, Math.multiplyExact(last, stride)), width);
            if (offset < 0 || stride < 0 || end > resources.getBufferSize(buffer))
                throw new IllegalArgumentException("Draw exceeds geometry attribute " + loc + " in buffer " + buffer);
            spans[loc] = span(handle, (offset + first * stride) & ~3L, end, storageRange, vertices == 1 && instances == 1);
            offsets[loc] = offset;
            strides[loc] = stride;
        }
        long size = 0;
        for (Span span : streams) {
            span.destination = (int) size;
            size = (size + span.end - span.start + 3L) & ~3L;
            if (size > storageRange) {
                bytes = size;
                return;
            }
        }
        bytes = Math.max(Integer.BYTES, size);
        for (int loc = 0; loc < spans.length; loc++) {
            Span span = spans[loc];
            if (span == null) continue;
            // GLSL adds the original vertex index times the stride using unsigned arithmetic.
            int offset = (int) (span.destination + offsets[loc] - span.start);
            metadata.array(loc, vao.attribType[loc], vao.attribSize[loc], vao.attribNormalized[loc],
                vao.attribIsInteger[loc], offset, strides[loc], vao.bindingDivisor[vao.attribBinding[loc]]);
        }
    }

    private static void constant(Metadata metadata, int[] defaults, int type, int loc) {
        int c = loc * ContextState.ATTRIB_DEFAULT_WORDS;
        if (type == Spvc.SPVC_BASETYPE_FP64) {
            metadata.constantDouble(loc, Float.intBitsToFloat(defaults[c]), Float.intBitsToFloat(defaults[c + 1]),
                Float.intBitsToFloat(defaults[c + 2]), Float.intBitsToFloat(defaults[c + 3]));
        } else {
            if (type == Spvc.SPVC_BASETYPE_INT32 || type == Spvc.SPVC_BASETYPE_UINT32) c += ContextState.ATTRIB_DEFAULT_COMPONENTS;
            metadata.constant(loc, defaults[c], defaults[c + 1], defaults[c + 2], defaults[c + 3]);
        }
    }

    void copy(ContextState st, long pass, long destination) {
        try (var stack = MemoryStack.stackPush()) {
            var src = SDL_GPUBufferLocation.calloc(stack);
            var dst = SDL_GPUBufferLocation.calloc(stack).buffer(destination);
            boolean cycle = true;
            for (Span span : streams) {
                src.buffer(span.handle).offset((int) span.start);
                dst.offset(span.destination);
                SDL_CopyGPUBufferToBuffer(pass, src, dst, Math.toIntExact(span.end - span.start), cycle);
                cycle = false;
                st.frameUses.add(span.handle);
            }
        }
    }
}
