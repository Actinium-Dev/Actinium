package net.coderbot.iris.compat.dh;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

// DH 3.5 still builds offset vertices but its native VAO only handles the 16-byte layout.
final class DhTerrainVertexArray {
    private final int vao = GLSMVertexInput.glGenVertexArrays();
    private final boolean hasOffsetData;
    private final int stride;

    DhTerrainVertexArray(boolean hasOffsetData) {
        this.hasOffsetData = hasOffsetData;
        stride = hasOffsetData ? 24 : 16;
        int previous = GLSMVertexInput.getBoundVAO();
        bind();
        for (int i = 0; i < (hasOffsetData ? 5 : 3); i++) {
            GLSMVertexInput.glEnableVertexAttribArray(i);
        }
        GLSMVertexInput.glBindVertexArray(previous);
    }

    void bind() {
        GLSMVertexInput.glBindVertexArray(vao);
    }

    void unbind() {
        GLSMVertexInput.glBindVertexArray(0);
    }

    void bindVertexBuffer(int vbo) {
        // DH has already attached the quad index buffer to this VAO.
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GLSMVertexInput.glVertexAttribIPointer(0, 4, GL11.GL_UNSIGNED_SHORT, stride, 0L);
        GLSMVertexInput.glVertexAttribPointer(1, 4, GL11.GL_UNSIGNED_BYTE, true, stride, 8L);
        GLSMVertexInput.glVertexAttribIPointer(2, 4, GL11.GL_UNSIGNED_BYTE, stride, 12L);
        if (hasOffsetData) {
            GLSMVertexInput.glVertexAttribIPointer(3, 4, GL11.GL_UNSIGNED_BYTE, stride, 16L);
            GLSMVertexInput.glVertexAttribIPointer(4, 4, GL11.GL_UNSIGNED_BYTE, stride, 20L);
        }
    }

    void free() {
        GLSMVertexInput.glDeleteVertexArrays(vao);
    }
}
