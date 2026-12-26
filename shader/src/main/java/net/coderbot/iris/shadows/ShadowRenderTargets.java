package net.coderbot.iris.shadows;

import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import com.gtnewhorizons.angelica.glsm.DeferredTextureBinding;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.coderbot.iris.features.FeatureFlags;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.gl.texture.DepthCopyStrategy;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.rendertarget.DepthTexture;
import net.coderbot.iris.rendertarget.RenderTarget;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;


public class ShadowRenderTargets {
	private final RenderTarget[] targets;
	private final PackShadowDirectives shadowDirectives;
	private final DepthTexture mainDepth;
	private final DepthTexture noTranslucents;
	private final GlFramebuffer depthSourceFb;
	private final GlFramebuffer noTranslucentsDestFb;
	private final DepthCopyStrategy copyStrategy = DepthCopyStrategy.fastest(false);
	private final boolean snapshotCopiesImages = RenderSystem.isGLES() || RENDER_BACKEND.isSDLGPU();
	private final boolean[] flipped;

    private final ObjectArrayList<GlFramebuffer> ownedFramebuffers;
	private final int resolution;

	private boolean fullClearRequired;
	private boolean persistentColors;
	private boolean translucentDepthDirty;
	private boolean terrainSnapshotValid;
	private DepthTexture terrainDepthCache;
	private GlFramebuffer terrainDepthCacheFb;
	private int[] terrainColorCache;
	private GlFramebuffer[] terrainColorSrcFb;
	private GlFramebuffer[] terrainColorCacheFb;
	private final InternalTextureFormat[] formats;
	private final IntList buffersToBeCleared;

	public ShadowRenderTargets(WorldRenderingPipeline pipeline, int resolution, PackShadowDirectives shadowDirectives) {
		this.shadowDirectives = shadowDirectives;
		this.resolution = resolution;

		final int size = pipeline.hasFeature(FeatureFlags.HIGHER_SHADOWCOLOR) ? PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_IRIS : PackShadowDirectives.MAX_SHADOW_COLOR_BUFFERS_OF;
		targets = new RenderTarget[size];
		formats = new InternalTextureFormat[size];
		flipped = new boolean[size];
		buffersToBeCleared = new IntArrayList();

		this.mainDepth = new DepthTexture(resolution, resolution, DepthBufferFormat.DEPTH);
		this.noTranslucents = new DepthTexture(resolution, resolution, DepthBufferFormat.DEPTH);

        this.ownedFramebuffers = new ObjectArrayList<>();

		fullClearRequired = true;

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
		targets[index] = target.build();
		formats[index] = targets[index].getInternalFormat();

		if (settings.getClear()) {
			buffersToBeCleared.add(index);
		} else {
			persistentColors = true;
		}

		fullClearRequired = true;
		invalidateTerrainSnapshot();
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
		if (target != null) {
			target.setupMipmapping(readFromAlt);
		}
	}

	public void markAllDirty() {
		for (RenderTarget target : targets) {
			if (target != null) target.markBothDirty();
		}
	}

	public boolean hasPersistentColors() {
		return persistentColors;
	}

	public void flip(int target) {
		flipped[target] = !flipped[target];
	}

	public boolean isFlipped(int target) {
		return flipped[target];
	}

	public void destroy() {
        final var ownedFramebuffersSize = ownedFramebuffers.size();
        final Object[] ownedFramebuffersArray = ownedFramebuffers.elements();
        for (int ownedIndex = 0; ownedIndex < ownedFramebuffersSize; ownedIndex++) {
            GlFramebuffer owned = (GlFramebuffer) ownedFramebuffersArray[ownedIndex];
			owned.destroy();
		}

		for (RenderTarget target : targets) {
			if (target != null) {
				target.destroy();
			}
		}

		mainDepth.destroy();
		noTranslucents.destroy();
		invalidateTerrainSnapshot();
		if (terrainDepthCache != null) terrainDepthCache.destroy();
		if (terrainColorCache != null) {
			for (int texture : terrainColorCache) {
				if (texture != 0) GLSMTextures.glDeleteTextures(texture);
			}
		}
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

	public void copyPreTranslucentDepth() {
		if (translucentDepthDirty) {
			translucentDepthDirty = false;
			RenderSystem.blitFramebuffer(depthSourceFb.getId(), noTranslucentsDestFb.getId(), 0, 0, resolution, resolution,
				0, 0, resolution, resolution, GL11.GL_DEPTH_BUFFER_BIT, GL11.GL_NEAREST);
		} else {
			copyStrategy.copy(depthSourceFb, mainDepth.getTextureId(), noTranslucentsDestFb, noTranslucents.getTextureId(),
				resolution, resolution);
		}
	}

	public boolean isTerrainSnapshotValid() {
		return terrainSnapshotValid;
	}

	public void invalidateTerrainSnapshot() {
		terrainSnapshotValid = false;
	}

	/** Keep allocated textures but skip copying when the next pass must redraw terrain. */
	public boolean updateTerrainSnapshot(boolean alwaysRelay, boolean searchPending, boolean graphDirty) {
		if (alwaysRelay || searchPending || graphDirty) {
			invalidateTerrainSnapshot();
			return false;
		}
		captureTerrainSnapshot();
		return true;
	}

	public void captureTerrainSnapshot() {
		invalidateTerrainSnapshot();
		copyTerrainSnapshot(true);
		terrainSnapshotValid = true;
	}

	public void restoreTerrainSnapshot() {
		if (!terrainSnapshotValid) throw new IllegalStateException("No shadow terrain snapshot to restore");
		copyTerrainSnapshot(false);
	}

	private void copyTerrainSnapshot(boolean capture) {
		DeferredTextureBinding.consume();
		int previousTexture = GLSMTextures.getBoundTextureForServerState();
		int previousRead = GLSMFramebuffer.getReadFramebuffer();
		int previousDraw = GLSMFramebuffer.getDrawFramebuffer();
		try {
			if (capture) ensureTerrainCaches();
			copyTerrainTexture(capture, depthSourceFb, mainDepth.getTextureId(), terrainDepthCacheFb, terrainDepthCache.getTextureId());
			for (int i = 0; i < targets.length; i++) {
				RenderTarget target = targets[i];
				if (target == null) continue;
				copyTerrainTexture(capture, terrainColorSrcFb[i], target.getMainTexture(), terrainColorCacheFb[i], terrainColorCache[i]);
				if (!capture) target.markDirty(false);
			}
		} finally {
			GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
			GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
			GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
		}
	}

	private void copyTerrainTexture(boolean capture, GlFramebuffer liveFramebuffer, int liveTexture,
									GlFramebuffer cacheFramebuffer, int cacheTexture) {
		GlFramebuffer source = capture ? liveFramebuffer : cacheFramebuffer;
		int from = capture ? liveTexture : cacheTexture;
		int to = capture ? cacheTexture : liveTexture;
		if (snapshotCopiesImages) {
			GLSMTextures.glCopyImageSubData(from, GL11.GL_TEXTURE_2D, 0, 0, 0, 0,
				to, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, resolution, resolution, 1);
		} else {
			// Bind the source before copying so it sees storage changed by mipmap generation.
			copyStrategy.copy(source, from, null, to, resolution, resolution);
		}
	}

	private void ensureTerrainCaches() {
		if (terrainDepthCache == null) {
			terrainDepthCache = new DepthTexture(resolution, resolution, DepthBufferFormat.DEPTH);
			terrainColorCache = new int[targets.length];
			terrainColorSrcFb = new GlFramebuffer[targets.length];
			terrainColorCacheFb = new GlFramebuffer[targets.length];
		}
		if (!snapshotCopiesImages && terrainDepthCacheFb == null) {
			terrainDepthCacheFb = createSnapshotFramebuffer(terrainDepthCache.getTextureId(), true);
		}
		for (int i = 0; i < targets.length; i++) {
			if (targets[i] == null) continue;
			if (terrainColorCache[i] == 0) terrainColorCache[i] = targets[i].createSnapshotTexture();
			if (snapshotCopiesImages) continue;
			if (terrainColorSrcFb[i] == null) terrainColorSrcFb[i] = createSnapshotFramebuffer(targets[i].getMainTexture(), false);
			if (terrainColorCacheFb[i] == null) terrainColorCacheFb[i] = createSnapshotFramebuffer(terrainColorCache[i], false);
		}
	}

	private GlFramebuffer createSnapshotFramebuffer(int texture, boolean depth) {
		GlFramebuffer framebuffer = new GlFramebuffer();
		try {
			if (depth) {
				framebuffer.addDepthAttachment(texture);
				framebuffer.noDrawBuffers();
				framebuffer.noReadBuffer();
			} else {
				framebuffer.addColorAttachment(0, texture);
				framebuffer.readBuffer(0);
			}
			if (!framebuffer.isComplete()) throw new IllegalStateException("Incomplete shadow snapshot framebuffer for texture " + texture);
			ownedFramebuffers.add(framebuffer);
			return framebuffer;
		} catch (RuntimeException | Error failure) {
			framebuffer.destroy();
			throw failure;
		}
	}

	public boolean isFullClearRequired() {
		return fullClearRequired;
	}

	public void onFullClear() {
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
		if (drawBuffers.length == 0) {
			return createEmptyFramebuffer();
		}

        IntSet stageWritesToMain = invert(stageWritesToAlt, drawBuffers);
        GlFramebuffer framebuffer =  createColorFramebuffer(stageWritesToMain, drawBuffers);
        framebuffer.addDepthAttachment(mainDepth.getTextureId());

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
				// TODO: This causes resource leaks, also we should really verify this in the shaderpack parser...
				throw new IllegalStateException("Render target with index " + drawBuffers[i] + " is not supported, only "
					+ getRenderTargetCount() + " render targets are supported.");
			}

			RenderTarget target = this.getOrCreate(drawBuffers[i]);

			int textureId = stageWritesToMain.contains(drawBuffers[i]) ? target.getMainTexture() : target.getAltTexture();

			framebuffer.addColorAttachment(i, textureId);
		}

		framebuffer.drawBuffers(actualDrawBuffers);
		framebuffer.readBuffer(0);

		if (!framebuffer.isComplete()) {
			throw new IllegalStateException("Unexpected error while creating framebuffer");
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
