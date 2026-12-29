package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.DisplayListManager;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.recording.CommandRecorder;
import com.gtnewhorizons.angelica.glsm.shader.ProgramBinaryCache;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.gl.buffer.ShaderStorageBufferHolder;
import net.coderbot.iris.gl.image.ImageHolder;
import net.coderbot.iris.gl.sampler.GlSampler;
import net.coderbot.iris.gl.sampler.SamplerHolder;
import net.coderbot.iris.gl.shader.GlShader;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.shader.ShaderCompileException;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.gl.state.ValueUpdateNotifier;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.shaderpack.ComputeSource;
import net.coderbot.iris.shaderpack.FilledIndirectPointer;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

public class ProgramBuilder extends ProgramUniforms.Builder implements SamplerHolder, ImageHolder, AutoCloseable {
	private final int program;
    private final RetainedPrograms.Sources sources;
    private boolean ownsProgram = true;
	private final ProgramSamplers.Builder samplers;
	private final ProgramImages.Builder images;

    private ProgramBuilder(String name, int program, IntSet reservedTextureUnits, RetainedPrograms.Sources sources) {
		super(name, program);

		this.program = program;
        this.sources = sources;
		this.samplers = ProgramSamplers.builder(getLinkedUniforms(), reservedTextureUnits);
		this.images = ProgramImages.builder(getLinkedUniforms());
	}

	public void bindAttributeLocation(int index, String name) {
		RenderSystem.bindAttributeLocation(program, index, name);
	}

	public static ProgramBuilder begin(String name, @Nullable String vertexSource, @Nullable String geometrySource,
                                       @Nullable String fragmentSource, IntSet reservedTextureUnits) {
		return begin(name, vertexSource, geometrySource, null, null, fragmentSource, reservedTextureUnits);
	}

	public static ProgramBuilder begin(String name, @Nullable String vertexSource, @Nullable String geometrySource,
									   @Nullable String tessControlSource, @Nullable String tessEvalSource,
                                       @Nullable String fragmentSource, IntSet reservedTextureUnits) {
		final RetainedPrograms.Sources sources = new RetainedPrograms.Sources(vertexSource, geometrySource, tessControlSource, tessEvalSource, fragmentSource, null);
		final int retained = RetainedPrograms.take(sources);
		final ProgramBinaryCache.Key cacheKey = retained != 0 && !ProgramBinaryCache.isFullCompileRunning() ? null : ProgramCreator.cacheKey();
		if (cacheKey != null) {
			if (vertexSource != null) cacheKey.stage(ShaderType.VERTEX.id, vertexSource);
			if (geometrySource != null) cacheKey.stage(ShaderType.GEOMETRY.id, geometrySource);
			if (tessControlSource != null) cacheKey.stage(ShaderType.TESSELATION_CONTROL.id, tessControlSource);
			if (tessEvalSource != null) cacheKey.stage(ShaderType.TESSELATION_EVAL.id, tessEvalSource);
			if (fragmentSource != null) cacheKey.stage(ShaderType.FRAGMENT.id, fragmentSource);
		}
		if (retained != 0) {
			if (cacheKey == null || ProgramBinaryCache.saveRetained(cacheKey, retained)) {
                return initialize(name, retained, reservedTextureUnits, sources);
			}
			GLSMPrograms.glDeleteProgram(retained);
		}

		if (cacheKey != null) {
			final int saved = ProgramCreator.load(name, cacheKey);
			if (saved != 0) {
                return initialize(name, saved, reservedTextureUnits, sources);
			}
		}

        int program = compileGraphics(name, cacheKey, vertexSource, geometrySource, tessControlSource, tessEvalSource,
            fragmentSource, GLSMPrograms::glShaderSource, ProgramCreator::bindDefaultAttributes);
        return initialize(name, program, reservedTextureUnits, sources);
    }

    /** Terrain and DH use their own vertex layouts and own the linked program. */
    public static int compileGraphics(String name, @Nullable ProgramBinaryCache.Key cacheKey, String vertexSource,
                                      @Nullable String geometrySource, @Nullable String tessControlSource,
                                      @Nullable String tessEvalSource, String fragmentSource,
                                      BiConsumer<Integer, String> uploadSource, IntConsumer bindAttributes) {
        var shaders = new ObjectArrayList<GlShader>(5);
        try {
            shaders.add(buildShader(ShaderType.VERTEX, name, vertexSource, uploadSource));
            if (geometrySource != null) shaders.add(buildShader(ShaderType.GEOMETRY, name, geometrySource, uploadSource));
            if (tessControlSource != null) shaders.add(buildShader(ShaderType.TESSELATION_CONTROL, name, tessControlSource, uploadSource));
            if (tessEvalSource != null) shaders.add(buildShader(ShaderType.TESSELATION_EVAL, name, tessEvalSource, uploadSource));
            shaders.add(buildShader(ShaderType.FRAGMENT, name, fragmentSource, uploadSource));
            return ProgramCreator.createWithBindings(name, cacheKey, bindAttributes, shaders.toArray(new GlShader[0]));
        } finally {
            for (GlShader shader : shaders) shader.destroy();
        }
	}

    public static ProgramBuilder beginCompute(String name, @Nullable String source, IntSet reservedTextureUnits) {
		if (!RenderSystem.supportsCompute()) {
            throw new ShaderCompileException(ShaderType.COMPUTE.fileName(name), "Compute shaders are unavailable for " + name);
		}

		final RetainedPrograms.Sources sources = new RetainedPrograms.Sources(null, null, null, null, null, source);
		final int retained = RetainedPrograms.take(sources);
		final ProgramBinaryCache.Key cacheKey = retained != 0 && !ProgramBinaryCache.isFullCompileRunning() ? null : ProgramCreator.cacheKey();
		if (cacheKey != null) {
			if (source != null) cacheKey.stage(ShaderType.COMPUTE.id, source);
		}
		if (retained != 0) {
			if (cacheKey == null || ProgramBinaryCache.saveRetained(cacheKey, retained)) {
                return initialize(name, retained, reservedTextureUnits, sources);
			}
			GLSMPrograms.glDeleteProgram(retained);
		}

		if (cacheKey != null) {
			final int saved = ProgramCreator.load(name, cacheKey);
			if (saved != 0) {
                return initialize(name, saved, reservedTextureUnits, sources);
			}
		}

		GlShader compute = new GlShader(ShaderType.COMPUTE, ShaderType.COMPUTE.fileName(name), source);
        try {
            int program = ProgramCreator.create(name, cacheKey, compute);
            return initialize(name, program, reservedTextureUnits, sources);
        } finally {
            compute.destroy();
        }
	}

    private static ProgramBuilder initialize(String name, int program, IntSet reserved, RetainedPrograms.Sources sources) {
        try {
            if (sources.tessEval() != null) GLSMPrograms.registerTrianglePatchProgram(program);
            initializeFallbackUniforms(program);
            return new ProgramBuilder(name, program, reserved, sources);
        } catch (RuntimeException | Error failure) {
            GLSMPrograms.glDeleteProgram(program);
            throw failure;
        }
    }

	/**
	 * Seeds the uniforms that shader pack code reads before the first pass update. A program restored from the
	 * binary cache skips linking and never receives these values, so they are set right after the program exists.
	 */
	private static void initializeFallbackUniforms(int programId) {
		final int previous = GLSMPrograms.getActiveProgram();
		final CommandRecorder recorder = DisplayListManager.isRecording() ? DisplayListManager.pauseRecording() : null;
		try {
			GLSMPrograms.glUseProgram(programId);
			seedUniform1i(programId, "iris_currentAlphaFunc", 7);
			seedUniform1f(programId, "iris_currentAlphaTest", -1.0f);
			seedUniform1f(programId, "alphaTestRef", -1.0f);
			final int modulator = GLSMPrograms.glGetUniformLocation(programId, "iris_ColorModulator");
			if (modulator != -1) {
				RenderSystem.uniform4f(modulator, 1.0f, 1.0f, 1.0f, 1.0f);
			}
		} finally {
			GLSMPrograms.glUseProgram(previous);
			if (recorder != null) DisplayListManager.resumeRecording(recorder);
		}
	}

	private static void seedUniform1i(int programId, String name, int value) {
		final int location = GLSMPrograms.glGetUniformLocation(programId, name);
		if (location != -1) {
			RenderSystem.uniform1i(location, value);
		}
	}

	private static void seedUniform1f(int programId, String name, float value) {
		final int location = GLSMPrograms.glGetUniformLocation(programId, name);
		if (location != -1) {
			RenderSystem.uniform1f(location, value);
		}
	}

    public Program build() {
        if (!ownsProgram) throw new IllegalStateException("The program builder is closed");
        var result = new Program(program, sources, super.buildUniforms(), samplers.build(), images.build());
        ownsProgram = false;
        return result;
    }

    public ComputeProgram buildCompute(ComputeSource source, @Nullable ShaderStorageBufferHolder buffers) {
        try (var builder = this) {
            var pointer = FilledIndirectPointer.basedOff(buffers, source.getIndirectPointer());
            var relative = source.getWorkGroupRelative();
            var absolute = source.getWorkGroups();
            var compute = builder.buildCompute();
            compute.setWorkGroupInfo(relative, absolute, pointer);
            return compute;
        }
    }

    public ComputeProgram buildCompute() {
        if (!ownsProgram) throw new IllegalStateException("The program builder is closed");
        var result = new ComputeProgram(program, sources, super.buildUniforms(), samplers.build(), images.build());
        ownsProgram = false;
        return result;
    }

    /** A linked program has no owner if a sampler or uniform fails before build completes. */
    @Override
    public void close() {
        if (ownsProgram) {
            ownsProgram = false;
            GLSMPrograms.glDeleteProgram(program);
        }
    }

    private static GlShader buildShader(ShaderType type, String program, String source, BiConsumer<Integer, String> uploadSource) {
        return new GlShader(type, type.fileName(program), source, uploadSource);
    }

	@Override
	public int getProgramId() {
		return program;
	}

	@Override
	public void addExternalSampler(int textureUnit, String... names) {
		samplers.addExternalSampler(textureUnit, names);
	}

	@Override
	public boolean hasSampler(String name) {
		return samplers.hasSampler(name);
	}

	@Override
	public boolean addDefaultSampler(TextureType type, IntSupplier texture, ValueUpdateNotifier notifier, GlSampler sampler, String... names) {
		return samplers.addDefaultSampler(type, texture, notifier, sampler, names);
	}

	@Override
	public boolean addDynamicSampler(TextureType type, IntSupplier texture, GlSampler sampler, String... names) {
		return samplers.addDynamicSampler(type, texture, sampler, names);
	}

	@Override
	public boolean addDynamicSampler(TextureType type, IntSupplier texture, ValueUpdateNotifier notifier, IntSupplier sampler, String... names) {
		return samplers.addDynamicSampler(type, texture, notifier, sampler, names);
	}

	@Override
	public boolean hasImage(String name) {
		return images.hasImage(name);
	}

	@Override
	public void addTextureImage(IntSupplier textureID, InternalTextureFormat internalFormat, String name) {
		images.addTextureImage(textureID, internalFormat, name);
	}
}
