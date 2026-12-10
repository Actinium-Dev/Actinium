package dhj.embeddedt.embeddium.impl.render.chunk.shader;

import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;

/** Binds the geometry arena for a pulled terrain pass and restores the previous indexed binding. */
public final class TerrainVertexBufferBinding implements AutoCloseable {
    private static final int TARGET = GL43.GL_SHADER_STORAGE_BUFFER;
    private static final int SLOT = VertexFetchGenerator.VERTEX_DATA_STORAGE_BINDING;

    private final VertexFetchMode mode;
    private final RenderDevice device;
    private final int textureUnit;
    private final int previousBinding;
    private final int previousStorageBuffer;
    private final long previousOffset;
    private final long previousSize;

    public TerrainVertexBufferBinding(VertexFetchMode mode, RenderDevice device, int samplerUnit) {
        this.mode = mode;
        this.device = device;
        if (mode == VertexFetchMode.PULLED_STORAGE) {
            this.textureUnit = 0;
            this.previousStorageBuffer = GLSMQueries.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING);
            this.previousBinding = GLSMBuffers.getIndexedBufferBinding(TARGET, SLOT);
            this.previousOffset = this.previousBinding == 0 ? 0 : GLSMQueries.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START, SLOT);
            this.previousSize = this.previousBinding == 0 ? 0 : GLSMQueries.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, SLOT);
        } else if (mode == VertexFetchMode.PULLED) {
            this.textureUnit = GL13.GL_TEXTURE0 + samplerUnit;
            this.previousStorageBuffer = 0;
            this.previousOffset = 0;
            this.previousSize = 0;
            int previousUnit = GLSMQueries.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            GLSMTextures.glActiveTexture(this.textureUnit);
            try {
                this.previousBinding = GLSMQueries.glGetInteger(GL31.GL_TEXTURE_BINDING_BUFFER);
            } finally {
                GLSMTextures.glActiveTexture(previousUnit);
            }
        } else {
            throw new IllegalArgumentException("Vertex attributes do not use a pulled buffer binding");
        }
    }

    public void bind(RenderRegion.DeviceResources resources) {
        this.bind(resources.getGeometryPage(0));
    }

    /** Selects the geometry buffer for the following draws. */
    public void bind(RenderRegion.GeometryPage page) {
        var buffer = page.getVertexBuffer();
        if (this.mode == VertexFetchMode.PULLED_STORAGE) {
            GLSMBuffers.glBindBufferBase(TARGET, SLOT, buffer.handle());
        } else {
            int previousUnit = GLSMQueries.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            GLSMTextures.glActiveTexture(this.textureUnit);
            try {
                page.getOrCreateGeometryTexture().bind(this.device.getDeviceFunctions().textureBufferFunctions(), buffer);
            } finally {
                GLSMTextures.glActiveTexture(previousUnit);
            }
        }
    }

    @Override
    public void close() {
        if (this.mode == VertexFetchMode.PULLED_STORAGE) {
            if (this.previousSize > 0) {
                GLSMBuffers.glBindBufferRange(TARGET, SLOT, this.previousBinding, this.previousOffset, this.previousSize);
            } else {
                GLSMBuffers.glBindBufferBase(TARGET, SLOT, this.previousBinding);
            }
            GLSMBuffers.glBindBuffer(TARGET, this.previousStorageBuffer);
        } else {
            int previousUnit = GLSMQueries.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            GLSMTextures.glActiveTexture(this.textureUnit);
            try {
                GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, this.previousBinding);
            } finally {
                GLSMTextures.glActiveTexture(previousUnit);
            }
        }
    }
}
