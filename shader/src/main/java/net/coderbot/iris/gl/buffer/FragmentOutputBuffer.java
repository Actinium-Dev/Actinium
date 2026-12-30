package net.coderbot.iris.gl.buffer;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import net.coderbot.iris.Iris;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL43;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static net.coderbot.iris.pipeline.transform.RwImageStoreExtractor.VG_FRAGMENT_SSBO_BINDING;
import static org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER;

/** Fullscreen passes in one renderer reuse the storage between compute and rasterization. */
public final class FragmentOutputBuffer {
    private int id;
    private long capacity;
    private int generic;
    private int previous;
    private long offset;
    private long size;
    private boolean bound;

    public void bind(int width, int height, int words, int vertexWords) {
        long pixels = (long) width * height;
        // The three header words address the clipped viewport in framebuffer coordinates.
        long bytes = Math.multiplyExact(Math.addExact(3L + vertexWords, Math.multiplyExact(pixels, words)), Integer.BYTES);
        var state = GLStateManager.ctx();
        boolean bypass = GLStateManager.shouldBypassCache();
        int slot = VG_FRAGMENT_SSBO_BINDING;
        generic = bypass ? RENDER_BACKEND.getInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING) : state.boundStorageBuffer;
        previous = GLSMBuffers.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, slot);
        offset = bypass ? RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_START, slot) : state.storageBufferOffsets[slot];
        size = bypass ? RENDER_BACKEND.getInteger64Indexed(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, slot) : state.storageBufferSizes[slot];
        bound = true;
        if (bytes > capacity) {
            ShaderStorageBuffer.checkBlockSize(slot, bytes, RENDER_BACKEND.getInteger64(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE));
            ShaderStorageBufferHolder.checkAvailableMemory(bytes, RenderSystem.getVRAM());
            if (id == 0) id = GLSMBuffers.glGenBuffers();
            if (id == 0) throw new IllegalStateException("Cannot create fullscreen fragment output buffer");
            GLSMBuffers.glBindBuffer(GL_SHADER_STORAGE_BUFFER, id);
            GLSMBuffers.glBufferData(GL_SHADER_STORAGE_BUFFER, bytes, GL15.GL_DYNAMIC_COPY);
            long actual = RENDER_BACKEND.getBoundBufferSize(GL_SHADER_STORAGE_BUFFER);
            if (actual != bytes) throw new IllegalStateException("Fullscreen fragment output allocated " + actual + " of " + bytes + " bytes");
            if (GLSMDebug.isEnabled()) {
                Iris.logger.info("[IrisFragmentResults] viewport={}x{} wordsPerPixel={} vertexWords={} previousBytes={} bytes={}",
                    width, height, words, vertexWords, capacity, bytes);
            }
            capacity = bytes;
        }
        GLSMBuffers.glBindBufferBase(GL_SHADER_STORAGE_BUFFER, slot, id);
    }

    public void restore() {
        if (!bound) return;
        bound = false;
        try {
            GLStateManager.beforeUncapturedStateChange();
        } finally {
            if (previous != 0 && size != 0) {
                GLSMBuffers.glBindBufferRange(GL_SHADER_STORAGE_BUFFER, VG_FRAGMENT_SSBO_BINDING, previous, offset, size);
            } else {
                GLSMBuffers.glBindBufferBase(GL_SHADER_STORAGE_BUFFER, VG_FRAGMENT_SSBO_BINDING, previous);
            }
            if (generic != previous) GLSMBuffers.glBindBuffer(GL_SHADER_STORAGE_BUFFER, generic);
        }
    }

    public void destroy() {
        if (id != 0) GLSMBuffers.glDeleteBuffers(id);
        id = 0;
        capacity = 0;
    }
}
