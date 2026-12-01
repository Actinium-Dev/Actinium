package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFlags;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;

/** Unit X/Z corners in an upward-facing triangle strip. */
public final class ShadowQuadMesh {
    public static final int VERTEX_FLAGS = VertexFlags.TEXTURE_BIT;
    public static final int VERTEX_COUNT = 4;

    private int vao;
    private int vbo;
    private final boolean projected;

    public ShadowQuadMesh() {
        this(false);
    }

    /** Selects receiver projection inputs for a separate lazily created VAO. */
    public ShadowQuadMesh(boolean projected) {
        this.projected = projected;
    }

    /** Returns the lazily created VAO, shared by all runs of this renderer. */
    public int vao() {
        if (vao != 0) return vao;
        final ByteBuffer corners = BufferUtils.createByteBuffer(8 * Float.BYTES);
        corners.putFloat(0).putFloat(0).putFloat(0).putFloat(1);
        corners.putFloat(1).putFloat(0).putFloat(1).putFloat(1).flip();
        vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        vbo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        GLSMBuffers.glBufferData(GL15.GL_ARRAY_BUFFER, corners, GL15.GL_STATIC_DRAW);
        final int location = VertexFormatElement.Usage.PRIMARY_UV.getAttributeLocation();
        GLSMVertexInput.glEnableVertexAttribArray(location);
        GLSMVertexInput.glVertexAttribPointer(location, 2, GL11.GL_FLOAT, false, 8, 0L);
        if (projected) ProjectedShadowInstancedAttribs.enableInstanceArrays();
        else ShadowInstancedAttribs.enableInstanceArrays();
        return vao;
    }

    /** Deletes only the static corner geometry; the caller owns the instance ring. */
    public void delete() {
        if (vbo != 0) GLSMBuffers.glDeleteBuffers(vbo);
        if (vao != 0) GLSMVertexInput.glDeleteVertexArrays(vao);
        vbo = 0;
        vao = 0;
    }
}
