package net.coderbot.iris.shadows;

import com.google.common.collect.ImmutableList;
import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.Iris;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.gl.texture.DepthCopyStrategy;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.pipeline.ClearPass;
import net.coderbot.iris.pipeline.ClearPassCreator;
import net.coderbot.iris.pipeline.PipelineConstruction;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.rendertarget.DepthTexture;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;


public class ShadowRenderTargets {
	private final RenderTarget[] targets;
	private final PackShadowDirectives shadowDirectives;
	private final DepthTexture mainDepth;
	private final DepthTexture noTranslucents;
	private final GlFramebuffer depthSourceFb;
	private final GlFramebuffer noTranslucentsDestFb;
	private final boolean[] flipped;

    private final ObjectArrayList<GlFramebuffer> ownedFramebuffers;
	private final int resolution;

	private final Vector4f defaultClearColor = new Vector4f(1.0F);
	private ImmutableList<ClearPass> clearPasses = ImmutableList.of();
	private int allocatedCount;
	private boolean clearPassesDirty;
	private boolean fullClearRequired = true;
	private boolean translucentDepthDirty;
	private boolean needsPreTranslucentDepth;
	private final InternalTextureFormat[] formats;
	private final IntList buffersToBeCleared;

	public ShadowRenderTargets(WorldRenderingPipeline pipeline, int resolution, PackShadowDirectives shadowDirectives) {
		if (resolution <= 0) {
			throw new IllegalArgumentException("shadowMapResolution must be positive, got " + resolution);
		}
		this.shadowDirectives = shadowDirectives;
		this.resolution = resolution;

		final int size = pipeline.hasFeature(FeatureFlags.HIGHER_SHADOWCOLOR) ? PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_IRIS : PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_OF;
		targets = new RenderTarget[size];
		formats = new InternalTextureFormat[size];
		flipped = new boolean[size];
		buffersToBeCleared = new IntArrayList();

		this.ownedFramebuffers = new ObjectArrayList<>();
		try {
			this.mainDepth = new DepthTexture(resolution, resolution, DepthBufferFormat.DEPTH);
			this.noTranslucents = new DepthTexture(resolution, resolution, DepthBufferFormat.DEPTH);

			createIfEmpty(0);
			if (RenderSystem.isGLES()) {
				for (int i = 1; i < targets.length; i++) {
					if (shadowDirectives.getColorSamplingSettings().get(i).isGlesStorageImage()) createIfEmpty(i);
				}
			}

			this.depthSourceFb = createFramebufferWritingToMain(new int[] {0});

			this.noTranslucentsDestFb = createFramebufferWritingToMain(new int[] {0});
			this.noTranslucentsDestFb.addDepthAttachment(this.noTranslucents.getTextureId());

			this.translucentDepthDirty = !RenderSystem.isGLES();
		} catch (RuntimeException | Error failure) {
			release(failure);
			throw failure;
		}
	}

	private void create(int index) {
		if (index >= targets.length) {
			throw new IllegalStateException("Tried to create shadow color buffer " + index + " but only " + targets.length + " are supported.");
		}

		PackShadowDirectives.SamplingSettings settings = shadowDirectives.getColorSamplingSettings().get(index);
		InternalTextureFormat format = settings.getFormat();
		var target = RenderTarget.builder()
			.setDimensions(resolution, resolution)
			.setNearestFiltering(settings.getNearest());
		if (RenderSystem.isGLES() && settings.isGlesStorageImage()) {
			target.setGlesImageFormat(format);
		} else {
			if (RenderSystem.isGLES()) format = format.getColorRenderableFallback();
			target.setInternalFormat(format).setPixelFormat(format.getPixelFormat());
		}
		targets[index] = fullClearRequired ? target.build() : target.buildCleared(settings.getClearColor());
		formats[index] = targets[index].getInternalFormat();

		if (settings.getClear()) {
			buffersToBeCleared.add(index);
		}

		allocatedCount++;
		clearPassesDirty = true;
	}

	public void createIfEmpty(int index) {
		if (targets[index] == null) {
			create(index);
		}
	}

	public RenderTarget getOrCreate(int index) {
		createIfEmpty(index);
		return targets[index];
	}

	public void generateMainColorMipmaps() {
		for (int index = 0; index < targets.length; index++) {
			if (shadowDirectives.getColorSamplingSettings().get(index).getMipmap()) {
				generateColorMipmaps(index, false);
			}
		}
	}

	void generateColorMipmaps(int index, boolean readFromAlt) {
		RenderTarget target = targets[index];
		// GLES requires a filterable format even when mip levels are sampled with nearest filtering.
		if (target == null || !target.getInternalFormat().allowsLinearFiltering()) {
			return;
		}

		int texture = readFromAlt ? target.getAltTexture() : target.getMainTexture();
		int minFilter = shadowDirectives.getColorSamplingSettings().get(index).getNearest()
			? GL11.GL_NEAREST_MIPMAP_NEAREST : GL11.GL_LINEAR_MIPMAP_LINEAR;
		DeferredTextureBinding.consume();
		int previousTexture = GLSMTextures.getBoundTextureForServerState();
		try {
			RenderSystem.generateMipmaps(texture, GL11.GL_TEXTURE_2D);
			RenderSystem.texParameteri(texture, GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, minFilter);
		} finally {
			GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
		}
	}

	public void flip(int target) {
		flipped[target] = !flipped[target];
	}

	public boolean isFlipped(int target) {
		return flipped[target];
	}

	public void destroy() {
		release(null);
	}

	private void release(@Nullable Throwable failure) {
		for (GlFramebuffer framebuffer : ownedFramebuffers) {
			PipelineConstruction.cleanup(failure, framebuffer::destroy);
		}
		for (RenderTarget target : targets) {
			if (target != null) PipelineConstruction.cleanup(failure, target::destroy);
		}
		if (noTranslucents != null) PipelineConstruction.cleanup(failure, noTranslucents::destroy);
		if (mainDepth != null) PipelineConstruction.cleanup(failure, mainDepth::destroy);
	}

	public int getRenderTargetCount() {
		return targets.length;
	}

	public RenderTarget get(int index) {
		return targets[index];
	}

	public int getResolution() {
		return resolution;
	}

	public DepthTexture getDepthTexture() {
		return mainDepth;
	}

	public DepthTexture getDepthTextureNoTranslucents() {
		return noTranslucents;
	}

	public GlFramebuffer getDepthSourceFb() {
		return depthSourceFb;
	}

	public void requirePreTranslucentDepth() {
		needsPreTranslucentDepth = true;
	}

	public void capturePreTranslucentDepth() {
		if (needsPreTranslucentDepth) {
			copyPreTranslucentDepth();
			GLSMPerfDebug.count(GLSMPerfDebug.Source.SHADOWTEX1_COPY);
		} else {
			GLSMPerfDebug.count(GLSMPerfDebug.Source.SHADOWTEX1_SKIPPED);
		}
	}

	public void copyPreTranslucentDepth() {
		if (translucentDepthDirty) {
			translucentDepthDirty = false;
			RenderSystem.blitFramebuffer(depthSourceFb.getId(), noTranslucentsDestFb.getId(), 0, 0, resolution, resolution,
				0, 0, resolution, resolution, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
		} else {
			DepthCopyStrategy.fastest(false).copy(depthSourceFb, mainDepth.getTextureId(), noTranslucentsDestFb, noTranslucents.getTextureId(),
				resolution, resolution);
		}
	}

	public boolean isFullClearRequired() {
		return fullClearRequired;
	}

	public void clearColorBuffers() {
		if (clearPassesDirty) {
			var nextPasses = ClearPassCreator.createShadowClearPasses(this, fullClearRequired, shadowDirectives);
			for (ClearPass pass : clearPasses) {
				GlFramebuffer framebuffer = pass.getFramebuffer();
				ownedFramebuffers.remove(framebuffer);
				framebuffer.destroy();
			}
			clearPasses = nextPasses;
			if (GLSMPerfDebug.isEnabled()) {
				Iris.logger.info("[IrisShadowTargets] resolution={} allocated={}/{} textures={} level0Texels={} full={} clearPasses={}",
					resolution, allocatedCount, targets.length, 2 * allocatedCount, 2L * allocatedCount * resolution * resolution,
					fullClearRequired, clearPasses.size());
			}
		}
		for (ClearPass pass : clearPasses) pass.execute(defaultClearColor);
		// Persistent attachments only participate in the initial clear.
		clearPassesDirty = fullClearRequired && buffersToBeCleared.size() != allocatedCount;
		fullClearRequired = false;
	}

	public GlFramebuffer createFramebufferWritingToMain(int[] drawBuffers) {
		return createFullFramebuffer(false, drawBuffers);
	}

	public GlFramebuffer createFramebufferWritingToAlt(int[] drawBuffers) {
		return createFullFramebuffer(true, drawBuffers);
	}

    private IntSet invert(IntSet base, int[] relevant) {
        IntSet inverted = new IntLinkedOpenHashSet();

		for (int i : relevant) {
			if (!base.contains(i)) {
				inverted.add(i);
			}
		}

        return ReadOnlyIntSets.view(inverted);
	}

	private GlFramebuffer createEmptyFramebuffer() {
		GlFramebuffer framebuffer = new GlFramebuffer();
		ownedFramebuffers.add(framebuffer);

		framebuffer.addDepthAttachment(mainDepth.getTextureId());

		// NB: Before OpenGL 3.0, all framebuffers are required to have a color
		// attachment no matter what.
		framebuffer.addColorAttachment(0, getOrCreate(0).getMainTexture());
		framebuffer.noDrawBuffers();

		return framebuffer;
	}

    public GlFramebuffer createDHFramebuffer(IntSet stageWritesToAlt, int[] drawBuffers) {
		if (drawBuffers.length == 0) {
			return createEmptyFramebuffer();
		}

        IntSet stageWritesToMain = invert(stageWritesToAlt, drawBuffers);

		GlFramebuffer framebuffer = createColorFramebuffer(stageWritesToMain, drawBuffers);

		framebuffer.addDepthAttachment(mainDepth.getTextureId());

		return framebuffer;
	}

    public GlFramebuffer createShadowFramebuffer(IntSet stageWritesToAlt, int[] drawBuffers) {
        GlFramebuffer framebuffer;
        if (drawBuffers.length == 0) {
            framebuffer = createEmptyFramebuffer();
        } else {
            framebuffer = createColorFramebuffer(invert(stageWritesToAlt, drawBuffers), drawBuffers);
            framebuffer.addDepthAttachment(mainDepth.getTextureId());
        }
        framebuffer.markRedrawnEachFrame();
        return framebuffer;
    }

	private GlFramebuffer createFullFramebuffer(boolean clearsAlt, int[] drawBuffers) {
		if (drawBuffers.length == 0) {
			return createEmptyFramebuffer();
		}

        IntSet stageWritesToMain = IntSets.EMPTY_SET;

		if (!clearsAlt) {
            stageWritesToMain = invert(IntSets.EMPTY_SET, drawBuffers);
		}

		return createColorFramebufferWithDepth(stageWritesToMain, drawBuffers);
	}

    public GlFramebuffer createColorFramebufferWithDepth(IntSet stageWritesToMain, int[] drawBuffers) {
		GlFramebuffer framebuffer = createColorFramebuffer(stageWritesToMain, drawBuffers);

		framebuffer.addDepthAttachment(mainDepth.getTextureId());

		return framebuffer;
	}

    public GlFramebuffer createColorFramebuffer(IntSet stageWritesToMain, int[] drawBuffers) {
		if (drawBuffers.length == 0) {
			throw new IllegalArgumentException("Framebuffer must have at least one color buffer");
		}

		GlFramebuffer framebuffer = new GlFramebuffer();
		ownedFramebuffers.add(framebuffer);

		int[] actualDrawBuffers = new int[drawBuffers.length];

		for (int i = 0; i < drawBuffers.length; i++) {
			actualDrawBuffers[i] = i;

			if (drawBuffers[i] >= getRenderTargetCount()) {
				throw new IllegalStateException("Render target with index " + drawBuffers[i] + " is not supported, only "
					+ getRenderTargetCount() + " render targets are supported.");
			}

			RenderTarget target = this.getOrCreate(drawBuffers[i]);

			int textureId = stageWritesToMain.contains(drawBuffers[i]) ? target.getMainTexture() : target.getAltTexture();

			framebuffer.addColorAttachment(i, textureId);
		}

		framebuffer.drawBuffers(actualDrawBuffers);
		framebuffer.readBuffer(0);

		int status = framebuffer.checkStatus();
		if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
			throw new IllegalStateException("Incomplete shadow framebuffer at resolution " + resolution
				+ ", status=0x" + Integer.toHexString(status));
		}

		return framebuffer;
	}

	public int getColorTextureId(int i) {
		RenderTarget target = get(i);
		if (target == null) {
			return 0;
		}
		return isFlipped(i) ? target.getAltTexture() : target.getMainTexture();
	}

	public PackShadowDirectives.DepthSamplingSettings getDepthSamplingSettings(int index) {
		return shadowDirectives.getDepthSamplingSettings().get(index);
	}

	public int getNumColorTextures() {
		return targets.length;
	}

	public InternalTextureFormat getColorTextureFormat(int index) {
		return formats[index];
	}

    public IntSet snapshot() {
        IntSet builder = new IntLinkedOpenHashSet();
		for (int i = 0; i < flipped.length; i++) {
			if (flipped[i]) {
				builder.add(i);
			}
		}

        return ReadOnlyIntSets.view(builder);
	}

	public IntList getBuffersToBeCleared() {
		return buffersToBeCleared;
	}
}
