package dhj.embeddedt.embeddium.impl.gl.shader.uniform;

import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

public class GlUniformFloat4v extends GlUniform<float[]> {
    private final FloatBuffer scratchBuffer = BufferUtils.createFloatBuffer(4);

    public GlUniformFloat4v(int index) {
        super(index);
    }

    @Override
    public void set(float[] value) {
        if (value.length != 4) {
            throw new IllegalArgumentException("value.length != 4");
        }

        LWJGL.glUniform4fv(this.index, value);
    }

    public void setArray(FloatBuffer values) {
        if (values.remaining() % 4 != 0) {
            throw new IllegalArgumentException("Expected complete vec4 values");
        }
        LWJGL.glUniform4fv(this.index, values);
    }

    public void set(float x, float y, float z, float w) {
        this.scratchBuffer.clear();
        this.scratchBuffer.put(x).put(y).put(z).put(w);
        this.scratchBuffer.flip();
        LWJGL.glUniform4fv(this.index, this.scratchBuffer);
    }
}

