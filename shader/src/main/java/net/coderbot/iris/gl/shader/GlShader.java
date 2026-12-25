// This file is based on code from Sodium by JellySquid, licensed under the LGPLv3 license.

package net.coderbot.iris.gl.shader;

import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.GlResource;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.KHRDebug;

import java.util.Locale;
import java.util.function.BiConsumer;

public class GlShader extends GlResource {
    private static final Logger LOGGER = LogManager.getLogger("GlShader");

    private final String name;

    public GlShader(ShaderType type, String name, String src) {
        this(type, name, src, GLSMPrograms::glShaderSource);
    }

    public GlShader(ShaderType type, String name, String src, BiConsumer<Integer, String> uploadSource) {
        super(createShader(type, name, src, uploadSource));
        this.name = name;
    }

    private static int createShader(ShaderType type, String name, String src, BiConsumer<Integer, String> uploadSource) {
        int handle = 0;
        try {
            handle = GLSMPrograms.glCreateShader(type.id);
            uploadSource.accept(handle, src);
            GLSMPrograms.glCompileShader(handle);
            GLDebug.nameObject(KHRDebug.GL_SHADER, handle, name + "(" + type.name().toLowerCase(Locale.ROOT) + ")");

            final String log = RenderSystem.getShaderInfoLog(handle);
            if (!log.isEmpty()) LOGGER.warn("Shader compilation log for {}: {}", name, log);
            if (GLSMPrograms.glGetShaderi(handle, GL20.GL_COMPILE_STATUS) != GL11.GL_TRUE) {
                throw new ShaderCompileException(name, log);
            }
            return handle;
        } catch (RuntimeException | Error failure) {
            if (handle != 0) GLSMPrograms.glDeleteShader(handle);
            if (failure instanceof RuntimeException error) throw ShaderCompileException.wrap(name, error);
            throw failure;
        }
    }

    public String getName() {
        return this.name;
    }

    public int getHandle() {
    	return this.getGlId();
	}

    @Override
	protected void destroyInternal() {
        GLSMPrograms.glDeleteShader(this.getGlId());
	}
}
