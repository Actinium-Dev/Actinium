package net.coderbot.iris.postprocess;

import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import net.coderbot.iris.debug.IrisGlDebug;
import net.coderbot.iris.gl.blending.BlendModeOverride;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.framebuffer.MinecraftFramebufferHelper;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.gl.program.ProgramBuilder;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.program.ProgramUniforms;
import net.coderbot.iris.gl.texture.DepthCopyStrategy;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelType;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.pipeline.PipelineConstruction;
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.util.function.IntSupplier;

public class CenterDepthSampler {
	private static final double LN2 = Math.log(2);
	private boolean hasFirstSample;
	private boolean everRetrieved;
	private final Program program;
	private final GlFramebuffer framebuffer;
	private final int texture;
	private final int altTexture;
	private boolean destroyed;

	public CenterDepthSampler(IntSupplier depthSupplier, float halfLife) {
        var construction = new PipelineConstruction();
        try {
            this.texture = GLSMTextures.glGenTextures();
            construction.onFailure(() -> GLSMTextures.glDeleteTextures(texture));
            this.altTexture = GLSMTextures.glGenTextures();
            construction.onFailure(() -> GLSMTextures.glDeleteTextures(altTexture));
            this.framebuffer = new GlFramebuffer();
            construction.onFailure(framebuffer::destroy);

            InternalTextureFormat format = GLStateManager.capabilities.OpenGL32 ? InternalTextureFormat.R32F : InternalTextureFormat.RGB16;
            setupColorTexture(texture, format);
            setupColorTexture(altTexture, format);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);

            this.framebuffer.addColorAttachment(0, texture);
            String vsh = ShaderLoader.getShaderSource("angelica:centerDepth.vsh");
            String fsh = ShaderLoader.getShaderSource("angelica:centerDepth.fsh");
            var reserved = ReadOnlyIntSets.view(new IntLinkedOpenHashSet(new int[]{0, 1, 2}));
            try (var builder = ProgramBuilder.begin("centerDepthSmooth", vsh, null, fsh, reserved)) {
                builder.addDynamicSampler(depthSupplier, "depth");
                builder.addDynamicSampler(() -> altTexture, "altDepth");
                builder.uniform1f(UniformUpdateFrequency.PER_FRAME, "lastFrameTime", SystemTimeUniforms.TIMER::getLastFrameTime);
                builder.uniform1f(UniformUpdateFrequency.ONCE, "decay", () -> (1.0f / ((halfLife * 0.1) / LN2)));
                this.program = builder.build();
            }
            construction.onFailure(program::destroy);
            FullScreenQuadRenderer.INSTANCE.prepare(framebuffer, program, null);
        } catch (RuntimeException | Error failure) {
            construction.abort(failure);
            throw failure;
        }
    }

	public void sampleCenterDepth() {
        IrisGlDebug.check("center-depth:start");
		if ((hasFirstSample && (!everRetrieved)) || destroyed) {
			return;
		}

		hasFirstSample = true;

		this.framebuffer.bind();
        IrisGlDebug.check("center-depth:bind-fbo");
		this.program.use();
        IrisGlDebug.check("center-depth:use-program");

		GLSMRasterizer.glViewport(0, 0, 1, 1);

        BlendModeOverride.restore();
        boolean blend = GLSMEnable.glIsEnabled(GL11.GL_BLEND);
        GLSMBlend.disableBlend();
        try {
            FullScreenQuadRenderer.INSTANCE.render();
        } finally {
            if (blend) GLSMBlend.enableBlend();
        }
        IrisGlDebug.check("center-depth:render");

		ProgramUniforms.clearActiveUniforms();
		ProgramSamplers.clearActiveSamplers();

		DepthCopyStrategy.fastest(false).copy(this.framebuffer, texture, null, altTexture, 1, 1);
        IrisGlDebug.check("center-depth:copy");

        MinecraftFramebufferHelper.bindWorldFramebuffer(true);
        IrisGlDebug.check("center-depth:restore-main");
	}

	public void setupColorTexture(int texture, InternalTextureFormat format) {
		RenderSystem.texImage2D(texture, GL11.GL_TEXTURE_2D, 0, format.getGlFormat(), 1, 1, 0, format.getPixelFormat().getGlFormat(), PixelType.FLOAT.getGlFormat(), null);

		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
		RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
	}

	public int getCenterDepthTexture() {
		return altTexture;
	}

	public void setUsage(boolean usage) {
		everRetrieved |= usage;
	}

    public void destroy() {
        releaseResources(null);
    }

    public void releaseResources(@Nullable Throwable failure) {
        if (destroyed) return;
        if (failure == null) program.destroy();
        else PipelineConstruction.cleanup(failure, program::discard);
        PipelineConstruction.cleanup(failure, framebuffer::destroy);
        PipelineConstruction.cleanup(failure, () -> GLSMTextures.glDeleteTextures(altTexture));
        PipelineConstruction.cleanup(failure, () -> GLSMTextures.glDeleteTextures(texture));
        destroyed = true;
    }
}
