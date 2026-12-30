package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.compute.GeometryDispatcher.BufferReadback;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.BufferParams;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ComputeStorageAliases;
import com.gtnewhorizons.angelica.sdlgpu.shader.ComputeStorageAliases.Range;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ComputeBindingMap;
import org.lwjgl.opengl.GL30;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntConsumer;

import static org.lwjgl.sdl.SDLGPU.SDL_CopyGPUBufferToBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ;

/** Temporarily substitutes internal SSBOs and materializes GL ranges for SDL whole-buffer bindings. */
final class GeometryStorageBindings implements AutoCloseable {
    private record Binding(int slot, int buffer, long offset, long size) {}
    private record View(int source, int temporary, long offset, long size, boolean writable) {}
    private record Request(int slot, int source, long offset, long size, int usage) {
        long end() { return offset + size; }
        boolean writes() { return usage == SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE; }
    }

    private final ContextState st;
    private final FrameManager frames;
    private final ResourceManager resources;
    private final BufferReadback readback;
    private final List<Binding> saved = new ArrayList<>();
    private final List<View> views = new ArrayList<>();
    private int privateSlots;
    ByteBuffer[] uniformBlocks;
    ComputeStorageAliases aliases;

    GeometryStorageBindings(ContextState st, FrameManager frames, ResourceManager resources, BufferReadback readback) {
        this.st = st;
        this.frames = frames;
        this.resources = resources;
        this.readback = readback;
    }

    private void prepareUniformBlocks(ComputeBindingMap map) {
        int[] slots = map.ubos().slots();
        for (int i = 0; i < slots.length; i++) {
            if (i == map.ubos().defaultSlot()) continue;
            int slot = slots[i];
            int buffer = st.boundUboByIndex[slot];
            long handle = resources.getBufferHandle(buffer);
            if (handle == 0) continue;
            long offset = st.uboRangeOffset[slot];
            long bytes = resources.getBufferSize(buffer) - offset;
            if (st.uboRangeSize[slot] > 0) bytes = Math.min(bytes, st.uboRangeSize[slot]);
            int declaredSize = map.ubos().blocks()[i].size();
            if (offset < 0 || bytes < declaredSize)
                throw new IllegalArgumentException("Geometry UBO at binding " + slot + " needs " + declaredSize + " bytes, has " + bytes);
            // FrameManager reuses the view for other ranges. ComputeBinder consumes it immediately at push time.
            if (frames.uniformBlockView(st, slot, declaredSize) != null) continue;
            if (uniformBlocks == null) uniformBlocks = new ByteBuffer[slots.length];
            var block = uniformBlocks[i] = MemoryUtilities.memAlloc(declaredSize);
            readback.read(handle, BufferParams.sdlBytes(offset), declaredSize, block);
            if (block.flip().remaining() != declaredSize)
                throw new IllegalStateException("Incomplete geometry UBO read at binding " + slot);
        }
    }

    void bind(int slot, int buffer) {
        privateSlots |= 1 << slot;
        substitute(slot, buffer);
    }

    private void substitute(int slot, int buffer) {
        saved.add(new Binding(slot, st.boundSsboByIndex[slot], st.ssboRangeOffset[slot], st.ssboRangeSize[slot]));
        st.boundSsboByIndex[slot] = buffer;
        st.ssboRangeOffset[slot] = 0;
        st.ssboRangeSize[slot] = 0;
        st.ssboBindGen++;
    }

    void prepare(ComputeBindingMap map, boolean lengthQuery) {
        prepareStorage(map, lengthQuery, false);
        prepareUniformBlocks(map);
    }

    void prepareComputeRanges(ComputeBindingMap map) {
        prepareStorage(map, true, true);
    }

    private void prepareStorage(ComputeBindingMap map, boolean lengthQuery, boolean rangesOnly) {
        List<Request> requests = new ArrayList<>();
        collect(requests, map.roSsboGlSlots(), SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ);
        collect(requests, map.rwSsboGlSlots(), SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE);
        requests.sort(Comparator.comparingInt(Request::source).thenComparingLong(Request::offset));
        List<Range> ranges = new ArrayList<>();
        for (int first = 0; first < requests.size();) {
            Request head = requests.get(first);
            long end = head.end();
            int last = first + 1;
            while (last < requests.size()) {
                Request next = requests.get(last);
                if (next.source != head.source || next.offset >= end) break;
                end = Math.max(end, next.end());
                last++;
            }
            List<Request> group = requests.subList(first, last);
            // A base binding can overlap a range on the same buffer and must share its writes.
            if (rangesOnly && group.stream().noneMatch(r -> st.ssboRangeSize[r.slot] != 0)) {
                first = last;
                continue;
            }
            Request writer = group.stream().filter(Request::writes).findFirst().orElse(null);
            if (group.size() > 1 && writer != null) {
                materialize(writer.slot, head.source, head.offset, end - head.offset, writer.usage, false);
                for (Request r : group) {
                    ranges.add(new Range(r.slot, writer.slot, r.offset - head.offset, lengthQuery ? r.size : 0));
                }
            } else {
                for (Request r : group) materialize(r.slot, r.source, r.offset, r.size, r.usage, lengthQuery);
            }
            first = last;
        }
        if (!ranges.isEmpty()) aliases = new ComputeStorageAliases(map, ranges);
    }

    void prepareRaster(int[] slots, boolean lengthQuery) {
        List<Request> requests = new ArrayList<>();
        collect(requests, slots, SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ);
        for (Request r : requests) materialize(r.slot, r.source, r.offset, r.size, r.usage, lengthQuery);
    }

    private void collect(List<Request> requests, int[] slots, int usage) {
        for (int slot : slots) {
            if ((privateSlots & (1 << slot)) != 0) continue;
            int source = st.boundSsboByIndex[slot];
            if (source == 0) continue;
            long length = resources.getBufferSize(source);
            long offset = st.ssboRangeOffset[slot];
            long requested = st.ssboRangeSize[slot];
            long size = requested == 0 ? length : Math.min(requested, length - offset);
            if (offset < 0 || offset >= length || size <= 0)
                throw new IllegalArgumentException("SSBO binding " + slot + " has no data at offset " + offset
                    + " in buffer " + source + " of " + length + " bytes (requested " + requested + ")");
            requests.add(new Request(slot, source, offset, size, usage));
        }
    }

    private void materialize(int slot, int source, long offset, long size, int flags, boolean lengthQuery) {
        boolean write = flags == SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
        int usage = resources.getBufferUsage(source);
        long length = resources.getBufferSize(source);
        int temporary = 0;
        if (lengthQuery || offset != 0 || size != length || (usage & flags) == 0) {
            temporary = resources.genBuffer();
            long handle = lengthQuery ? resources.createExactStorageBuffer(temporary, flags, size)
                : resources.createBuffer(temporary, flags, size);
            if (handle == 0)
                throw new IllegalStateException("Failed to create SSBO view at binding " + slot);
        }
        View view = new View(source, temporary, offset, size, write);
        views.add(view);
        if (temporary != 0) {
            transfer(view, false);
            substitute(slot, temporary);
        }
    }

    void writeBack(IntConsumer written) {
        for (View view : views) if (view.writable) {
            if (view.temporary != 0) transfer(view, true);
            var mapping = resources.getPersistentMapping(view.source);
            if (mapping != null && (mapping.accessFlags & GL30.GL_MAP_READ_BIT) != 0
                && resources.getBufferHandle(view.source) != 0) {
                long first = Math.max(view.offset, mapping.offset);
                long end = Math.min(view.offset + view.size, mapping.offset + mapping.length);
                if (first < end) {
                    int count = Math.toIntExact(end - first);
                    var mapped = mapping.staging.slice(Math.toIntExact(mapping.stagingIndex(first)), count);
                    readStorage(resources.getBufferHandle(view.source), BufferParams.sdlBytes(first), mapped);
                }
            }
            written.accept(view.source);
            resources.dropArrayShadow(view.source);
            resources.dropEboShadow(view.source);
        }
    }

    private void readStorage(long handle, int offset, ByteBuffer target) {
        if (readback == null) throw new IllegalStateException("Missing SSBO readback for mapped storage");
        readback.read(handle, offset, target.remaining(), target);
        if (target.hasRemaining()) throw new IllegalStateException("Incomplete SSBO range readback");
    }

    private void transfer(View view, boolean back) {
        long handle = resources.getBufferHandle(view.source);
        if (handle == 0) {
            transferCpuStore(view, back);
            return;
        }
        long pass = copyPass();
        try (var stack = MemoryStack.stackPush()) {
            var original = SDL_GPUBufferLocation.calloc(stack).buffer(handle).offset(BufferParams.sdlBytes(view.offset));
            var temporary = SDL_GPUBufferLocation.calloc(stack).buffer(resources.getBufferHandle(view.temporary));
            SDL_CopyGPUBufferToBuffer(pass, back ? temporary : original, back ? original : temporary,
                BufferParams.sdlBytes(view.size), false);
            st.frameUses.add(handle);
        }
    }

    private long copyPass() {
        long pass = frames.ensureCopyPass();
        if (pass == 0) throw new IllegalStateException("No copy pass for SSBO range");
        return pass;
    }

    private void transferCpuStore(View view, boolean back) {
        ByteBuffer shadow = resources.getUboShadow(view.source);
        if (shadow == null) throw new IllegalStateException("Missing SSBO store for buffer " + view.source);
        int offset = Math.toIntExact(view.offset);
        var range = shadow.slice(offset, Math.toIntExact(view.size));
        long temporary = resources.getBufferHandle(view.temporary);
        var mapping = resources.getPersistentMapping(view.source);
        if (back) {
            readStorage(temporary, 0, range);
            st.uboRangeGen++;
        } else {
            resources.uploadToBuffer(copyPass(), range, temporary, 0, false);
        }
        if (mapping == null || (mapping.accessFlags & GL30.GL_MAP_FLUSH_EXPLICIT_BIT) != 0) return;
        long first = Math.max(view.offset, mapping.offset);
        long end = Math.min(view.offset + view.size, mapping.offset + mapping.length);
        if (end <= first) return;
        int count = Math.toIntExact(end - first);
        var mapped = mapping.staging.slice(Math.toIntExact(mapping.stagingIndex(first)), count);
        if (back) {
            mapped.put(shadow.slice(Math.toIntExact(first), count));
        } else {
            resources.uploadToBuffer(copyPass(), mapped, temporary, first - view.offset, false);
        }
    }

    @Override
    public void close() {
        if (uniformBlocks != null) {
            for (var block : uniformBlocks) if (block != null) MemoryUtilities.memFree(block);
        }
        for (int i = saved.size() - 1; i >= 0; i--) {
            Binding b = saved.get(i);
            st.boundSsboByIndex[b.slot] = b.buffer;
            st.ssboRangeOffset[b.slot] = b.offset;
            st.ssboRangeSize[b.slot] = b.size;
        }
        if (!saved.isEmpty()) st.ssboBindGen++;
        for (View view : views) if (view.temporary != 0) resources.deleteBuffer(view.temporary);
    }
}
