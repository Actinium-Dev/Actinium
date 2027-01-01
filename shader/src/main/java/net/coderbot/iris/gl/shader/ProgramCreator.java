// This file is based on code from Sodium by JellySquid, licensed under the LGPLv3 license.

package net.coderbot.iris.gl.shader;

import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.KHRDebug;

import java.util.function.IntConsumer;

public class ProgramCreator {

	private static final Logger LOGGER = LogManager.getLogger("ProgramCreator");

	public static final int MC_ENTITY = 11;
	public static final int MC_MID_TEX_COORD = 12;
	public static final int AT_TANGENT = 13;
	public static final int AT_MIDBLOCK = 14;

	private record AttributeBinding(String name, int location) {}

	private static final AttributeBinding[] ATTRIBUTE_BINDINGS = {
		new AttributeBinding("iris_InstEntity", InstancedAttribs.LOC_ENTITY),
		new AttributeBinding("mc_Entity", MC_ENTITY),
		new AttributeBinding("mc_midTexCoord", MC_MID_TEX_COORD),
		new AttributeBinding("iris_CubeTangent", AT_TANGENT),
		new AttributeBinding("at_tangent", AT_TANGENT),
		new AttributeBinding("at_midBlock", AT_MIDBLOCK)
	};

	@Nullable
	public static ProgramBinaryCache.Key cacheKey() {
		if (!ProgramBinaryCache.isEnabled()) return null;
		final ProgramBinaryCache.Key key = ProgramBinaryCache.key();
		for (AttributeBinding binding : ATTRIBUTE_BINDINGS) {
			key.attribute(binding.name(), binding.location());
		}
		return key;
	}

	public static int load(String name, ProgramBinaryCache.Key cacheKey) {
		final int program = ProgramBinaryCache.load(cacheKey);
		if (program != 0) {
			try {
				GLDebug.nameObject(KHRDebug.GL_PROGRAM, program, name);
			} catch (RuntimeException | Error failure) {
				GLSMPrograms.glDeleteProgram(program);
				if (failure instanceof RuntimeException error) throw ShaderCompileException.wrap(name, error);
				throw failure;
			}
		}
		return program;
	}

	public static int create(String name, GlShader... shaders) {
		return create(name, null, shaders);
	}

	public static int create(String name, @Nullable ProgramBinaryCache.Key cacheKey, GlShader... shaders) {
        return createWithBindings(name, cacheKey, ProgramCreator::bindDefaultAttributes, shaders);
    }

    public static void bindDefaultAttributes(int program) {
        for (AttributeBinding binding : ATTRIBUTE_BINDINGS) {
            RenderSystem.bindAttributeLocation(program, binding.location(), binding.name());
        }
    }

    public static int createWithBindings(String name, @Nullable ProgramBinaryCache.Key cacheKey,
                                         IntConsumer bindAttributes, GlShader... shaders) {
        Link link = request(name, bindAttributes, shaders);
        return finish(name, cacheKey, link, shaders);
    }

    public record Link(int program, long epoch) {}

    public static Link request(String name, IntConsumer bindAttributes, GlShader[] shaders) {
        int program = 0;
        try {
            program = GLSMPrograms.glCreateProgram();
            bindAttributes.accept(program);
            for (GlShader shader : shaders) GLSMPrograms.glAttachShader(program, shader.getHandle());
            return new Link(program, GLSMPrograms.requestLink(program));
        } catch (RuntimeException | Error failure) {
            if (program != 0) GLSMPrograms.glDeleteProgram(program);
            if (failure instanceof RuntimeException error) throw ShaderCompileException.wrap(name, error);
            throw failure;
        }
    }

    public static int finish(String name, @Nullable ProgramBinaryCache.Key cacheKey, Link link, GlShader[] shaders) {
        final int program = link.program();
        try {
            GLSMPrograms.finishLink(program, link.epoch());
            GLDebug.nameObject(KHRDebug.GL_PROGRAM, program, name);
            for (GlShader shader : shaders) RenderSystem.detachShader(program, shader.getHandle());
            String log = RenderSystem.getProgramInfoLog(program);
            if (!log.isEmpty()) LOGGER.warn("Program link log for {}: {}", name, log);
            if (GLSMPrograms.glGetProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
                throw new ShaderCompileException(name, log);
            }
            if (cacheKey != null) ProgramBinaryCache.save(cacheKey, program);
            return program;
        } catch (RuntimeException | Error failure) {
            if (program != 0) GLSMPrograms.glDeleteProgram(program);
            if (failure instanceof RuntimeException error) throw ShaderCompileException.wrap(name, error);
            throw failure;
        }
	}
}
