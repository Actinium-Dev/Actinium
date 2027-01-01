package dhj.embeddedt.embeddium.impl.render.chunk.vertex.format;

import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import dhj.embeddedt.embeddium.impl.gl.functions.TextureBufferFunctions;
import org.lwjgl.opengl.GL43;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/**
 * Describes how a terrain vertex shader obtains vertex data.
 */
public enum VertexFetchMode {
    /** Vertex data is bound as vertex attributes. */
    ATTRIBUTES,
    /** Vertex data is read from a texture buffer. */
    PULLED,
    /** Vertex data is read from a shader storage buffer. */
    PULLED_STORAGE;

    private static final long MINIMUM_PULLING_BUFFER_BYTES = 32L * 1024 * 1024;

    public boolean isPulled() {
        return this == PULLED || this == PULLED_STORAGE;
    }

    public static VertexFetchMode select(ChunkVertexLayout layout) {
        if (layout.supportsAttributeFetch()) {
            return ATTRIBUTES;
        }
        VertexFetchMode mode = supportedPullingMode();
        if (mode == ATTRIBUTES) {
            throw new UnsupportedOperationException("Layout requires vertex pulling: " + layout);
        }
        return mode;
    }

    public static boolean isPullingSupported() {
        return supportedPullingMode().isPulled();
    }

    public static boolean usePulling() {
        return GLSMConfig.useVertexPulling.getAsBoolean() && isPullingSupported();
    }

    /** Maximum bytes addressable through this mode in the active context. */
    public long maxGeometryBufferBytes() {
        return switch (this) {
            case ATTRIBUTES -> Long.MAX_VALUE;
            case PULLED -> supportsBufferSampler()
                    ? Math.min(Integer.MAX_VALUE, (long) TextureBufferFunctions.pickBest().queryMaxTexels() * Integer.BYTES)
                    : 0;
            case PULLED_STORAGE -> RenderSystem.isOpenGL() && LWJGL.isOpenGLVersionSupported(4, 3)
                    && GLSMQueries.glGetInteger(GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS) > 0
                    && GLSMQueries.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) > VertexFetchGenerator.VERTEX_DATA_STORAGE_BINDING
                    ? GLSMQueries.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE)
                    : 0;
        };
    }

    private static boolean supportsBufferSampler() {
        if (RenderSystem.bufferTexturesAreStorageBuffers()) {
            return GLSMQueries.glGetInteger(GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS) > 0;
        }
        return RenderSystem.supportsIntegerTextureSampling() && LWJGL.isOpenGLVersionSupported(3, 3);
    }

    private static VertexFetchMode supportedPullingMode() {
        if (!RenderSystem.vertexIdIncludesBaseVertex()) return ATTRIBUTES;
        if (PULLED_STORAGE.maxGeometryBufferBytes() >= MINIMUM_PULLING_BUFFER_BYTES) {
            return PULLED_STORAGE;
        }
        return PULLED.maxGeometryBufferBytes() >= MINIMUM_PULLING_BUFFER_BYTES ? PULLED : ATTRIBUTES;
    }
}
