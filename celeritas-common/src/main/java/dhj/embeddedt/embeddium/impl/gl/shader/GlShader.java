package dhj.embeddedt.embeddium.impl.gl.shader;

import com.mitchej123.lwjgl.GL20;
import com.mitchej123.lwjgl.GL43;
import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

import dhj.embeddedt.embeddium.impl.gl.GlObject;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import com.gtnewhorizons.angelica.glsm.GLDebug;

/**
 * A compiled OpenGL shader object.
 */
public class GlShader extends GlObject {
    private static final Logger LOGGER = LogManager.getLogger(GlShader.class);

    private final String name;

    public GlShader(ShaderType type, String name, String src) {
        this.name = name;

        final int handle = LWJGL.glCreateShader(type.id);
        try {
            LWJGL.glShaderSourceSafe(handle, src);
            LWJGL.glCompileShader(handle);
            final String log = LWJGL.glGetShaderInfoLog(handle, 4096);
            if (!log.isEmpty()) LOGGER.warn("Shader compilation log for {}: {}", name, log);
            if (LWJGL.glGetShaderi(handle, GL20.GL_COMPILE_STATUS) != GL20.GL_TRUE) {
                throw new IllegalStateException("Shader compilation failed for " + name + ": " + log);
            }
            GLDebug.nameObject(GL43.GL_SHADER, handle, name);
            this.setHandle(handle);
        } catch (RuntimeException | Error failure) {
            LWJGL.glDeleteShader(handle);
            throw failure;
        }
    }

    public String getName() {
        return this.name;
    }

    @Override
    protected void destroyInternal() {
        LWJGL.glDeleteShader(this.handle());
    }
}

