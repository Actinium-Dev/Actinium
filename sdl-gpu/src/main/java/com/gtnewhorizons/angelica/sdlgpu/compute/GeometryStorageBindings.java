package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.sdlgpu.compute.GeometryDispatcher.BufferReadback;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ComputeBindingMap;
import org.lwjgl.opengl.GL30;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

import static org.lwjgl.sdl.SDLGPU.SDL_CopyGPUBufferToBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ;

/** Temporarily substitutes internal SSBOs and materializes GL ranges for SDL whole-buffer bindings. */
final class GeometryStorageBindings implements AutoCloseable {
    private record Binding(int slot, int buffer, long offset, long size) {}
    private record View(int source, int temporary, long offset, int size, boolean writable) {}

    private final ContextState st;
    private final FrameManager frames;
    private final ResourceManager resources;
    private final BufferReadback readback;
    private final List<Binding> saved = new ArrayList<>();
    private final List<View> views = new ArrayList<>();
    private int privateSlots;
    private ByteBuffer[] uniformBlocks;

    GeometryStorageBindings(ContextState st, FrameManager frames, ResourceManager resources, BufferReadback readback) {
        this.st = st;
        this.frames = frames;
        this.resources = resources;
        this.readback = readback;
    }

    ByteBuffer[] uniformBlocks(ComputeBindingMap map) {
        int[] slots = map.uboGlSlots();
        for (int i = 0; i < slots.length; i++) {
            if (map.uboIsDefaultBlock()[i]) continue;
            int slot = slots[i];
            int buffer = st.boundUboByIndex[slot];
            long handle = resources.getBufferHandle(buffer);
            if (handle == 0) continue;
            int offset = st.uboRangeOffset[slot];
            long bytes = resources.getBufferSize(buffer) - offset;
            if (st.uboRangeSize[slot] > 0) bytes = Math.min(bytes, st.uboRangeSize[slot]);
            if (map.uboSizes()[i] > 0) bytes = Math.min(bytes, map.uboSizes()[i]);
            if (offset < 0 || bytes <= 0) throw new IllegalArgumentException("Invalid geometry UBO range at binding " + slot);
            int size = Math.toIntExact(bytes);
            if (uniformBlocks == null) uniformBlocks = new ByteBuffer[slots.length];
            var block = uniformBlocks[i] = MemoryUtil.memAlloc(size);
            readback.read(handle, offset, size, block);
            block.flip();
        }
        return uniformBlocks;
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
        for (int slot : map.roSsboGlSlots()) prepare(slot, SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ, lengthQuery);
        for (int slot : map.rwSsboGlSlots()) prepare(slot, SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE, lengthQuery);
    }

    void prepareRaster(int[] slots, boolean lengthQuery) {
        for (int slot : slots) prepare(slot, SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ, lengthQuery);
    }

    private void prepare(int slot, int flags, boolean lengthQuery) {
        if ((privateSlots & (1 << slot)) != 0) return;
        int source = st.boundSsboByIndex[slot];
        if (source == 0) return;
        boolean write = flags == SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
        int usage = resources.getBufferUsage(source);
        long length = resources.getBufferSize(source);
        long offset = st.ssboRangeOffset[slot];
        int size = Math.toIntExact(st.ssboRangeSize[slot] == 0 ? length : st.ssboRangeSize[slot]);
        if (offset < 0 || size <= 0 || offset > length - size)
            throw new IllegalArgumentException("Invalid SSBO range at geometry binding " + slot);
        for (View other : views) {
            if (source != other.source || offset + size <= other.offset || other.offset + other.size <= offset) continue;
            if (offset == other.offset && size == other.size && write == other.writable) {
                if (other.temporary != 0) substitute(slot, other.temporary);
                return;
            }
            if (write || other.writable)
                throw new IllegalArgumentException("Overlapping writable geometry SSBO views for buffer " + source);
        }
        int temporary = 0;
        if (lengthQuery || offset != 0 || size != length || (usage & flags) == 0) {
            temporary = resources.genBuffer();
            long handle = lengthQuery ? resources.createExactStorageBuffer(temporary, flags, size)
                : resources.createBuffer(temporary, flags, size);
            if (handle == 0)
                throw new IllegalStateException("Failed to create geometry SSBO view at binding " + slot);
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
                    readback.read(resources.getBufferHandle(view.source), Math.toIntExact(first), count, mapped);
                }
            }
            written.accept(view.source);
            resources.dropArrayShadow(view.source);
            resources.dropEboShadow(view.source);
        }
    }

    private void transfer(View view, boolean back) {
        long handle = resources.getBufferHandle(view.source);
        if (handle == 0) {
            transferCpuStore(view, back);
            return;
        }
        long pass = copyPass();
        try (var stack = MemoryStack.stackPush()) {
            var original = SDL_GPUBufferLocation.calloc(stack).buffer(handle).offset((int) view.offset);
            var temporary = SDL_GPUBufferLocation.calloc(stack).buffer(resources.getBufferHandle(view.temporary));
            SDL_CopyGPUBufferToBuffer(pass, back ? temporary : original, back ? original : temporary, view.size, false);
            st.frameUses.add(handle);
        }
    }

    private long copyPass() {
        long pass = frames.ensureCopyPass();
        if (pass == 0) throw new IllegalStateException("No copy pass for geometry SSBO range");
        return pass;
    }

    private void transferCpuStore(View view, boolean back) {
        ByteBuffer shadow = resources.getUboShadow(view.source);
        if (shadow == null) throw new IllegalStateException("Missing geometry SSBO store for buffer " + view.source);
        int offset = Math.toIntExact(view.offset);
        var range = shadow.slice(offset, view.size);
        long temporary = resources.getBufferHandle(view.temporary);
        var mapping = resources.getPersistentMapping(view.source);
        if (back) {
            readback.read(temporary, 0, view.size, range);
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
        if (uniformBlocks != null)
            for (ByteBuffer block : uniformBlocks) if (block != null) MemoryUtil.memFree(block);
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
