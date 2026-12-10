package dhj.embeddedt.embeddium.impl.render.chunk.shader;

import dhj.embeddedt.embeddium.impl.gl.tessellation.GlPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import org.joml.Matrix4fc;

public interface ChunkShaderInterface {
    void setupState(TerrainRenderPass pass);
    default void restoreState() {}
    GlPrimitiveType getPrimitiveType();
    void setProjectionMatrix(Matrix4fc matrix);
    void setModelViewMatrix(Matrix4fc matrix);
    void setRegionOffset(float x, float y, float z);
    void setTextureSlot(ChunkShaderTextureSlot slot, int val);

    /** Returns the sampler unit assigned to the vertex buffer texture for this program. */
    default int getVertexDataTextureUnit() {
        throw new IllegalStateException("Program has no vertex data sampler");
    }

    default void setSectionAges(long timestamp, long[] loadTimes) {

    }
}
