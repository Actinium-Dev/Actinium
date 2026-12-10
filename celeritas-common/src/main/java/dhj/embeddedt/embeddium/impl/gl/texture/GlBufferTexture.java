package dhj.embeddedt.embeddium.impl.gl.texture;

import com.mitchej123.lwjgl.GL30;
import com.mitchej123.lwjgl.GL31;
import dhj.embeddedt.embeddium.impl.gl.GlObject;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBuffer;
import dhj.embeddedt.embeddium.impl.gl.functions.TextureBufferFunctions;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/**
 * OpenGL texture exposing a buffer as 32-bit unsigned integer texels.
 */
public class GlBufferTexture extends GlObject {
    private GlBuffer attachedBuffer;

    public GlBufferTexture() {
        this.setHandle(LWJGL.glGenTextures());
    }

    public void bind(TextureBufferFunctions functions, GlBuffer buffer) {
        this.bind(functions, buffer, GL30.GL_R32UI);
    }

    public void bind(TextureBufferFunctions functions, GlBuffer buffer, int internalFormat) {
        LWJGL.glBindTexture(GL31.GL_TEXTURE_BUFFER, this.handle());

        if (this.attachedBuffer != buffer) {
            functions.texBuffer(GL31.GL_TEXTURE_BUFFER, internalFormat, buffer);
            this.attachedBuffer = buffer;
        }
    }

    @Override
    protected void destroyInternal() {
        LWJGL.glDeleteTextures(this.handle());
        this.attachedBuffer = null;
    }
}
