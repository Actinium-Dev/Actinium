package net.irisshaders.iris.api.v0;

import net.minecraft.client.renderer.vertex.VertexFormat;

import java.nio.ByteBuffer;

/** Writes text quads with the attributes needed by entity and text shaders. */
public interface IrisTextVertexSink {
    /** Returns the 1.12.2 vertex layout for submitting these quads. */
    VertexFormat getUnderlyingVertexFormat();

    /** Returns the provider's buffer, positioned after the last complete quad. */
    ByteBuffer getUnderlyingByteBuffer();

    /** Appends a glyph from its top-left and bottom-right corners with packed ABGR and light coordinates. */
    void quad(float x1, float y1, float x2, float y2, float z, int color,
              float u1, float v1, float u2, float v2, int light);
}
