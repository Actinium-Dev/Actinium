package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.glsm.backend.VertexFetchFormat;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ProgramObject;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryVertexCompiler.Metadata;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.spvc.Spvc;

import java.util.LinkedHashMap;

import static org.lwjgl.sdl.SDLGPU.SDL_CopyGPUBufferToBuffer;

/** Copies the consumed ranges of the original VAO streams into the VS compute byte buffer. */
final class GeometryVertexInputs {
    private static final class Span {
        long start = Long.MAX_VALUE;
        long end;
        int destination;
    }

    private final LinkedHashMap<Long, Span> streams = new LinkedHashMap<>();
    final int bytes;

    GeometryVertexInputs(ContextState state, ProgramObject graphics, ResourceManager resources, Metadata metadata,
                         int[] vertexIds, int instances, int baseInstance) {
        var vao = state.currentVao;
        long minVertex = Long.MAX_VALUE;
        long maxVertex = 0;
        for (int id : vertexIds) {
            minVertex = Math.min(minVertex, Integer.toUnsignedLong(id));
            maxVertex = Math.max(maxVertex, Integer.toUnsignedLong(id));
        }
        int mask = graphics.vertexInputMask;
        long[] handles = new long[ContextState.MAX_VERTEX_ATTRIBS];
        long[] offsets = new long[handles.length];
        int[] strides = new int[handles.length];
        for (int loc = 0; loc < handles.length; loc++) {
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
            long first = divisor == 0 ? minVertex : Integer.toUnsignedLong(baseInstance);
            long last = divisor == 0 ? maxVertex : first + (instances - 1L) / divisor;
            long end = Math.addExact(Math.addExact(offset, Math.multiplyExact(last, stride)), width);
            if (offset < 0 || stride < 0 || end > resources.getBufferSize(buffer))
                throw new IllegalArgumentException("Draw exceeds geometry attribute " + loc + " in buffer " + buffer);
            Span span = streams.computeIfAbsent(handle, ignored -> new Span());
            span.start = Math.min(span.start, (offset + first * stride) & ~3L);
            span.end = Math.max(span.end, end);
            handles[loc] = handle;
            offsets[loc] = offset;
            strides[loc] = stride;
        }
        int size = 0;
        for (Span span : streams.values()) {
            span.destination = size;
            size = Math.toIntExact((size + span.end - span.start + 3L) & ~3L);
        }
        bytes = Math.max(Integer.BYTES, size);
        for (int loc = 0; loc < handles.length; loc++) {
            Span span = streams.get(handles[loc]);
            if (span == null) continue;
            // GLSL adds the original vertex index times the stride using unsigned arithmetic.
            int offset = (int) (span.destination + offsets[loc] - span.start);
            metadata.array(loc, vao.attribType[loc], vao.attribSize[loc], vao.attribNormalized[loc],
                vao.attribIsInteger[loc], offset, strides[loc], vao.bindingDivisor[vao.attribBinding[loc]]);
        }
    }

    private static void constant(Metadata metadata, float[] defaults, int type, int loc) {
        int c = loc * 4;
        if (type == Spvc.SPVC_BASETYPE_FP64) {
            metadata.constantDouble(loc, defaults[c], defaults[c+1], defaults[c+2], defaults[c+3]);
        } else if (type == Spvc.SPVC_BASETYPE_INT32 || type == Spvc.SPVC_BASETYPE_UINT32) {
            metadata.constant(loc, (int) (long) defaults[c], (int) (long) defaults[c+1],
                (int) (long) defaults[c+2], (int) (long) defaults[c+3]);
        } else {
            metadata.constant(loc, Float.floatToRawIntBits(defaults[c]), Float.floatToRawIntBits(defaults[c+1]),
                Float.floatToRawIntBits(defaults[c+2]), Float.floatToRawIntBits(defaults[c+3]));
        }
    }

    void copy(ContextState st, long pass, long destination) {
        try (var stack = MemoryStack.stackPush()) {
            var src = SDL_GPUBufferLocation.calloc(stack);
            var dst = SDL_GPUBufferLocation.calloc(stack).buffer(destination);
            boolean cycle = true;
            for (var entry : streams.entrySet()) {
                long handle = entry.getKey();
                Span span = entry.getValue();
                src.buffer(handle).offset((int) span.start);
                dst.offset(span.destination);
                SDL_CopyGPUBufferToBuffer(pass, src, dst, Math.toIntExact(span.end - span.start), cycle);
                cycle = false;
                st.frameUses.add(handle);
            }
        }
    }
}
