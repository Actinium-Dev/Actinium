package dhj.embeddedt.embeddium.impl.gl.texture;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.mitchej123.lwjgl.GL30;
import com.mitchej123.lwjgl.GL31;
import dhj.embeddedt.embeddium.impl.gl.GlObject;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBuffer;
import dhj.embeddedt.embeddium.impl.gl.functions.TextureBufferFunctions;

/**
 * OpenGL texture exposing a buffer as 32-bit unsigned integer texels.
 */
public class GlBufferTexture extends GlObject {
    private GlBuffer attachedBuffer;

    public GlBufferTexture() {
        this.setHandle(GLSMTextures.glGenTextures());
    }

    public void bind(TextureBufferFunctions functions, GlBuffer buffer) {
        GLSMTextures.glBindTexture(GL31.GL_TEXTURE_BUFFER, this.handle());

        if (this.attachedBuffer != buffer) {
            functions.texBuffer(GL31.GL_TEXTURE_BUFFER, GL30.GL_R32UI, buffer);
            this.attachedBuffer = buffer;
        }
    }

    @Override
    protected void destroyInternal() {
        GLSMTextures.glDeleteTextures(this.handle());
        this.attachedBuffer = null;
    }
}
