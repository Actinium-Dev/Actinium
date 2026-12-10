package dhj.embeddedt.embeddium.impl.render.chunk.vertex.format;

import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;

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
        if (!layout.supportsAttributeFetch()) {
            if (!isPullingSupported()) {
                throw new UnsupportedOperationException("Layout must be pulled by the vertex shader, which this device does not support: " + layout);
            }
            return pulledMode();
        }

        return isPullingSupported() ? pulledMode() : ATTRIBUTES;
    }

    public static boolean isPullingSupported() {
        return RenderDevice.INSTANCE.getDeviceFunctions().textureBufferFunctions().isSupported();
    }

    private static VertexFetchMode pulledMode() {
        return PULLED;
    }
}
