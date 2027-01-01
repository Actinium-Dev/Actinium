package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizon.gtnhlib.client.renderer.vbo.VertexBuffer;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.streaming.ExtendedVertexFormats;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;

import java.nio.ByteBuffer;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;

/** Draws uploaded meshes, borrowed GPU output or retained copies of GPU output. */
public final class MeshBuffer {

    private static final VertexFormat EXTENDED_BATCH = ExtendedVertexFormats.of(ExtendedVertexFormats.BATCH);

    private VertexBuffer vbo;
    private int vao;
    private int gpuBuffer;
    private long gpuOffset;
    private VertexFormat gpuFormat;
    private int gpuDrawMode;
    private int gpuVertexCount;
    private int copiedBuffer;
    private long copiedCapacity;
    private long uploadedBytes;

    public void upload(VertexFormat format, int drawMode, ByteBuffer data, int vertexCount) {
        upload(format, drawMode, data, vertexCount, false);
    }

    public void upload(VertexFormat format, int drawMode, ByteBuffer data, int vertexCount, boolean dynamic) {
        if (format == EXTENDED_BATCH) {
            ExtendedVertexFormats.writeExtras(format, memAddress0(data) + data.position(), vertexCount, drawMode, true);
        }
        if (vbo == null || vbo.getDrawMode() != drawMode || vbo.getVertexFormat() != format) {
            if (vbo != null) vbo.delete();
            vbo = new VertexBuffer(format, drawMode);
        }
        if (dynamic) {
            vbo.uploadDynamic(data, vertexCount);
        } else {
            vbo.uploadStream(data, vertexCount);
        }
        uploadedBytes = data.remaining();
        gpuBuffer = 0;
        gpuFormat = null;
    }

    /** Borrows prepared GPU vertices until the caller retires or replaces their source range. */
    public void borrowGpu(VertexFormat format, int drawMode, int sourceBuffer, long sourceOffset, int vertexCount) {
        gpuBuffer = sourceBuffer;
        gpuOffset = sourceOffset;
        gpuFormat = format;
        gpuDrawMode = drawMode;
        gpuVertexCount = vertexCount;
    }

    /** Retains compute output independently of the provider's transient output lifetime. */
    public void copyFromGpu(VertexFormat format, int drawMode, int sourceBuffer, long sourceOffset, int vertexCount) {
        final long bytes = (long) format.getVertexSize() * vertexCount;
        final int previousRead = GLSMBuffers.getBoundCopyReadBuffer();
        final int previousWrite = GLSMBuffers.getBoundCopyWriteBuffer();
        try {
            if (copiedBuffer == 0) copiedBuffer = GLSMBuffers.glGenBuffers();
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, sourceBuffer);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, copiedBuffer);
            if (bytes > copiedCapacity) {
                GLSMBuffers.glBufferData(GL31.GL_COPY_WRITE_BUFFER, bytes, GL15.GL_DYNAMIC_COPY);
                copiedCapacity = bytes;
            }
            GLSMBuffers.glCopyBufferSubData(GL31.GL_COPY_READ_BUFFER, GL31.GL_COPY_WRITE_BUFFER,
                sourceOffset, 0L, bytes);
        } finally {
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_READ_BUFFER, previousRead);
            GLSMBuffers.glBindBuffer(GL31.GL_COPY_WRITE_BUFFER, previousWrite);
        }
        borrowGpu(format, drawMode, copiedBuffer, 0L, vertexCount);
    }

    public boolean isUploaded() {
        return gpuBuffer != 0 || vbo != null;
    }

    /** Counts owned vertex storage without charging the provider's borrowed output a second time. */
    public long allocatedBytes() {
        return uploadedBytes + copiedCapacity;
    }

    public void bind() {
        if (vao == 0) {
            vao = GLSMVertexInput.glGenVertexArrays();
        }
        GLSMVertexInput.glBindVertexArray(vao);
        if (gpuBuffer != 0) {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, gpuBuffer);
            gpuFormat.setupBufferState(gpuOffset);
        } else {
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo.getId());
            vbo.getVertexFormat().setupBufferState(0L);
        }
    }

    public void draw(int first, int count) {
        GLSMDraws.glDrawArrays(gpuBuffer != 0 ? gpuDrawMode : vbo.getDrawMode(), first, count);
    }

    public void unbind() {
        if (gpuBuffer != 0) gpuFormat.clearBufferState();
        else vbo.getVertexFormat().clearBufferState();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        GLSMVertexInput.glBindVertexArray(0);
    }

    public void render() {
        bind();
        try {
            draw(0, gpuBuffer != 0 ? gpuVertexCount : vbo.getVertexCount());
        } finally {
            unbind();
        }
    }

    public void delete() {
        if (vbo != null) {
            vbo.delete();
            vbo = null;
        }
        if (vao != 0) {
            GLSMVertexInput.glDeleteVertexArrays(vao);
            vao = 0;
        }
        if (copiedBuffer != 0) GLSMBuffers.glDeleteBuffers(copiedBuffer);
        copiedBuffer = 0;
        copiedCapacity = 0;
        gpuBuffer = 0;
        gpuOffset = 0L;
        gpuFormat = null;
        gpuVertexCount = 0;
        uploadedBytes = 0L;
    }

    public static ByteBuffer ensureCapacity(ByteBuffer buffer, int bytes, boolean preserve) {
        if (buffer == null) {
            return BufferUtils.createByteBuffer(Integer.highestOneBit(Math.max(bytes - 1, 1)) << 1);
        }
        if (preserve) {
            if (buffer.remaining() >= bytes) return buffer;
            int newCapacity = buffer.capacity() * 2;
            while (newCapacity - buffer.position() < bytes) newCapacity *= 2;
            final ByteBuffer grown = BufferUtils.createByteBuffer(newCapacity);
            buffer.flip();
            grown.put(buffer);
            return grown;
        }
        if (buffer.capacity() >= bytes) return buffer;
        return BufferUtils.createByteBuffer(Integer.highestOneBit(Math.max(bytes - 1, 1)) << 1);
    }
}
