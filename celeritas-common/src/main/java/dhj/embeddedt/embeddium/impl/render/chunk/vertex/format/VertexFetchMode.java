package dhj.embeddedt.embeddium.impl.render.chunk.vertex.format;

import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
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

    private static VertexFetchMode supportedPullingMode() {
        if (LWJGL.isOpenGLVersionSupported(4, 3)
                && LWJGL.glGetInteger(GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS) > 0
                && LWJGL.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS) > VertexFetchGenerator.VERTEX_DATA_STORAGE_BINDING) {
            return PULLED_STORAGE;
        }
        return LWJGL.isOpenGLVersionSupported(3, 3)
                && RenderDevice.INSTANCE.getDeviceFunctions().textureBufferFunctions().queryMaxTexels() > 0
                ? PULLED : ATTRIBUTES;
    }
}
