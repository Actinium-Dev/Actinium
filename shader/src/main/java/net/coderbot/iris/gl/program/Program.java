package net.coderbot.iris.gl.program;

import com.gtnewhorizons.angelica.glsm.RenderSystem;
import net.coderbot.iris.gl.GlResource;
import net.coderbot.iris.gl.blending.DepthColorStorage;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;

public final class Program extends GlResource {
	private final ProgramUniforms uniforms;
	private final ProgramSamplers samplers;
	private final ProgramImages images;
	private final boolean readsCurrentEntityAttribute;
	private final boolean readsInlineGlint;

	@Nullable
	private final RetainedPrograms.Sources sources;

	Program(int program, @Nullable RetainedPrograms.Sources sources, ProgramUniforms uniforms, ProgramSamplers samplers, ProgramImages images) {
		super(program);

		this.sources = sources;

		this.uniforms = uniforms;
		this.samplers = samplers;
		this.images = images;
		this.readsCurrentEntityAttribute = RenderSystem.getAttribLocation(program, "mc_Entity") >= 0
			|| RenderSystem.getAttribLocation(program, "iris_CurrentEntityAttribute") >= 0;
		this.readsInlineGlint = RenderSystem.getUniformLocation(program, "iris_GlintTransform") >= 0;

		DepthColorStorage.registerOwnedProgram(program);
	}

	private static int managedBindProgram;

	/** Whether the given program id was bound by {@link #use()} rather than by a foreign renderer. */
	public static boolean isManagedBind(int program) {
		return program != 0 && managedBindProgram == program;
	}

	public void use() {
		RenderSystem.memoryBarrier(GL42.GL_SHADER_IMAGE_ACCESS_BARRIER_BIT | GL42.GL_TEXTURE_FETCH_BARRIER_BIT | GL43.GL_SHADER_STORAGE_BARRIER_BIT);
		bindManaged(getGlId());

		uniforms.update();
		samplers.update();
		images.update();
	}

	static void bindManaged(int program) {
		final int previousManagedBind = managedBindProgram;
		managedBindProgram = program;
		try {
			GLSMPrograms.glUseProgram(program);
		} finally {
			managedBindProgram = previousManagedBind;
		}
	}

	public static void unbind() {
		ProgramUniforms.clearActiveUniforms();
		ProgramSamplers.clearActiveSamplers();
		GLSMPrograms.glUseProgram(0);
	}

	@Override
    public void destroyInternal() {
		DepthColorStorage.unregisterOwnedProgram(getGlId());
		if (sources != null) {
			RetainedPrograms.retain(sources, getGlId());
		} else {
			GLSMPrograms.glDeleteProgram(getGlId());
		}
	}

	/**
	 * @return the OpenGL ID of this program.
	 * @deprecated this should be encapsulated eventually
	 */
	@Deprecated
	public int getProgramId() {
		return getGlId();
	}

	/** Whether the linked program receives the per-draw material attribute. */
	public boolean readsCurrentEntityAttribute() {
		return readsCurrentEntityAttribute;
	}

	public boolean readsInlineGlint() {
		return readsInlineGlint;
	}

	public int getActiveImages() {
		return images.getActiveImages();
	}
}
