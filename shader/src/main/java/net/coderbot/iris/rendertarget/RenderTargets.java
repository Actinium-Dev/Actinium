package net.coderbot.iris.rendertarget;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizon.gtnhlib.util.ReadOnlyIntSets;
import com.gtnewhorizons.angelica.glsm.GLDebug;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.texture.TextureInfoCache;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntSets;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import lombok.Getter;
import net.coderbot.iris.Iris;
import net.coderbot.iris.debug.IrisDebugOptions;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.gl.texture.DepthCopyStrategy;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.PackRenderTargetDirectives;
import net.minecraft.client.shader.Framebuffer;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector2i;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;


public class RenderTargets {
	private static final boolean FB_RETRY = Boolean.parseBoolean(System.getProperty("actinium.fbRetry", "true"));

    // Some mobile GL translation layers report incomplete status for renderable attachments.
	private static boolean loggedAdvisoryBypass;

	private final RenderTarget[] targets;
	private final PackDirectives packDirectives;
	private final Int2ObjectMap<PackRenderTargetDirectives.RenderTargetSettings> settings;
	private final InternalTextureFormat[] colorFormats;
	@Getter
	private int allocatedCount;
	private boolean destroyed;
	private int currentDepthTexture;
	private DepthBufferFormat currentDepthFormat;

    @Getter
	private final DepthTexture noTranslucents;
	private final DepthTexture noHand;
	private final GlFramebuffer depthSourceFb;
	private final GlFramebuffer noTranslucentsDestFb;
	private final GlFramebuffer noHandDestFb;
	private DepthCopyStrategy copyStrategy;

    private final ObjectArrayList<GlFramebuffer> ownedFramebuffers;

	private int cachedWidth;
	private int cachedHeight;
	@Getter
    private boolean fullClearRequired;
	private boolean preTranslucentDepthCopied;
    private boolean preHandDepthCopied;
    private int finalSceneIndex = -1;
    private int finalSceneTexture;

	private Object depthOwner;
	private int cachedDepthBufferVersion;

    public RenderTargets(Framebuffer target, PackDirectives packDirectives) {
        this(target, target.framebufferWidth, target.framebufferHeight, ((IRenderTargetExt) target).iris$getDepthTextureId(),
            ((IRenderTargetExt) target).iris$getDepthBufferVersion(), getDepthFormat(((IRenderTargetExt) target).iris$getDepthTextureId()),
            packDirectives);
    }

    public RenderTargets(int width, int height, int depthTexture, int depthBufferVersion,
                         DepthBufferFormat depthFormat, Int2ObjectMap<PackRenderTargetDirectives.RenderTargetSettings> renderTargets,
                         PackDirectives packDirectives) {
        this(null, width, height, depthTexture, depthBufferVersion, depthFormat, renderTargets, packDirectives);
    }

    RenderTargets(Object depthOwner, int width, int height, int depthTexture, int depthBufferVersion,
                  DepthBufferFormat depthFormat, PackDirectives packDirectives) {
        this(depthOwner, width, height, depthTexture, depthBufferVersion, depthFormat,
            packDirectives.getRenderTargetDirectives().getRenderTargetSettings(), packDirectives);
    }

    private RenderTargets(Object depthOwner, int width, int height, int depthTexture, int depthBufferVersion,
                          DepthBufferFormat depthFormat, Int2ObjectMap<PackRenderTargetDirectives.RenderTargetSettings> renderTargets,
                          PackDirectives packDirectives) {
        targets = new RenderTarget[renderTargets.size()];
        this.packDirectives = packDirectives;
        this.settings = renderTargets;
        colorFormats = new InternalTextureFormat[targets.length];
        boolean gles = RenderSystem.isGLES();
        var glesImageFormats = packDirectives.getGlesImageFormats();

        // Compute shaders need the storage layout before their active image uniforms are known.
        for (var iterator = FastutilIterators.fastIterator(renderTargets); iterator.hasNext(); ) {
            var entry = iterator.next();
            int index = entry.getIntKey();
            var imageFormat = gles ? glesImageFormats.get("colorimg" + index) : null;
            colorFormats[index] = imageFormat == null ? entry.getValue().getInternalFormat().getColorRenderableFallback()
                : imageFormat.getGlesImageFormat();
        }
		this.currentDepthTexture = depthTexture;
		this.currentDepthFormat = depthFormat;
		this.copyStrategy = DepthCopyStrategy.fastest(currentDepthFormat.isCombinedStencil());

		this.cachedWidth = width;
		this.cachedHeight = height;
		this.depthOwner = depthOwner;
		this.cachedDepthBufferVersion = depthBufferVersion;

        this.ownedFramebuffers = new ObjectArrayList<>();

		fullClearRequired = true;

		// Depth copies use the full world extent even when colortex0 has a custom size.
		this.depthSourceFb = createDepthFramebuffer(currentDepthTexture);
		this.noTranslucents = new DepthTexture(width, height, currentDepthFormat);
		this.noHand = new DepthTexture(width, height, currentDepthFormat);
		this.noTranslucentsDestFb = createDepthFramebuffer(noTranslucents.getTextureId());
		this.noHandDestFb = createDepthFramebuffer(noHand.getTextureId());
	}

	public void destroy() {
        if (destroyed) return;
        destroyed = true;
        final var ownedFramebuffersSize = ownedFramebuffers.size();
        final Object[] ownedFramebuffersArray = ownedFramebuffers.elements();
        for (int ownedIndex = 0; ownedIndex < ownedFramebuffersSize; ownedIndex++) {
            GlFramebuffer owned = (GlFramebuffer) ownedFramebuffersArray[ownedIndex];
			owned.destroy();
		}

		for (RenderTarget target : targets) {
			if (target != null) target.destroy();
		}

		noTranslucents.destroy();
		noHand.destroy();
	}

	public int getRenderTargetCount() {
		return targets.length;
	}

	public @Nullable RenderTarget get(int index) {
		return targets[index];
	}

    public InternalTextureFormat getColorFormat(int index) {
        return colorFormats[index];
    }

    public RenderTarget getOrCreate(int index) {
        if (destroyed) throw new IllegalStateException("Cannot allocate a render target after pipeline destruction");
        if (index < 0 || index >= targets.length) {
            throw new IllegalArgumentException("Invalid colortex index " + index + ", expected 0.." + (targets.length - 1));
        }
        if (targets[index] != null) return targets[index];

        Vector2i size = packDirectives.getTextureScaleOverride(index, cachedWidth, cachedHeight);
        var format = colorFormats[index];
        var imageFormat = RenderSystem.isGLES() ? packDirectives.getGlesImageFormats().get("colorimg" + index) : null;
        var builder = RenderTarget.builder().setDimensions(size.x, size.y);
        if (imageFormat != null) {
            builder.setGlesImageFormat(imageFormat);
        } else {
            builder.setInternalFormat(format).setPixelFormat(format.getPixelFormat());
        }
        var target = builder.build();
        var directives = settings.get(index);
        if (!fullClearRequired) {
            try {
                initializeLateTarget(target, directives.getClearColor(index));
            } catch (RuntimeException | Error failure) {
                target.destroy();
                throw failure;
            }
        }
        targets[index] = target;
        allocatedCount++;
        if (format != directives.getInternalFormat()) {
            Iris.logger.info("Render target {} using fallback format {} (requested {})", index, format, directives.getInternalFormat());
        }
        if (GLSMPerfDebug.isEnabled()) {
            Iris.logger.info("[IrisRenderTargets] colortex{} format={} size={}x{} late={}", index, format, size.x, size.y, !fullClearRequired);
        }
        return target;
    }

    // Terrain programs can link after setup has already seeded persistent history.
    private static void initializeLateTarget(RenderTarget target, @Nullable Vector4f color) {
        int draw = GLSMFramebuffer.getDrawFramebuffer();
        int read = GLSMFramebuffer.getReadFramebuffer();
        GlFramebuffer framebuffer = new GlFramebuffer();
        GLSMAttribStack.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_SCISSOR_BIT);
        try {
            framebuffer.addColorAttachment(0, target.getMainTexture());
            framebuffer.addColorAttachment(1, target.getAltTexture());
            framebuffer.drawBuffers(new int[]{0, 1});
            framebuffer.bind();
            GLSMRasterizer.disableScissorTest();
            GLSMBlend.glColorMask(true, true, true, true);
            int type = target.getInternalFormat().getClearType();
            int[] types = type == GL11.GL_FLOAT ? null : new int[]{type, type};
            if (color == null) {
                var fog = GLStateManager.getFogColor();
                GLSMFramebuffer.clearColorBuffers(types, (float) fog.x, (float) fog.y, (float) fog.z, 1.0F);
            } else {
                GLSMFramebuffer.clearColorBuffers(types, color.x, color.y, color.z, color.w);
            }
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GLSMAttribStack.glPopAttrib();
            framebuffer.destroy();
        }
    }

    public void logAllocation(int fullClearPasses, int frameClearPasses) {
        if (!GLSMPerfDebug.isEnabled()) return;
        long texels = 0;
        for (RenderTarget target : targets) {
            if (target != null) texels += 2L * target.getWidth() * target.getHeight();
        }
        Iris.logger.info("[IrisRenderTargets] world={}x{} allocated={}/{} textures={} unused={} level0Texels={} fullClearPasses={} frameClearPasses={}",
            cachedWidth, cachedHeight, allocatedCount, targets.length, 2 * allocatedCount, targets.length - allocatedCount,
            texels, fullClearPasses, frameClearPasses);
    }

    /** Resolves sampler and image bindings without redirecting the pack's persistent history attachments. */
    public int getColorTexture(int index, IntSet flipped) {
        if (index == finalSceneIndex) return finalSceneTexture;
        RenderTarget target = targets[index];
        return flipped.contains(index) ? target.getAltTexture() : target.getMainTexture();
    }

    void setFinalScene(int index, int texture) {
        finalSceneIndex = index;
        finalSceneTexture = texture;
    }

    int depthBeforeHand() {
        return preHandDepthCopied ? noHand.getTextureId() : 0;
    }

    int depthBeforeTranslucents() {
        return preTranslucentDepthCopied ? noTranslucents.getTextureId() : 0;
    }

	public int getDepthTexture() {
		return currentDepthTexture;
	}

	public DepthTexture getDepthTextureNoTranslucents() {
		return noTranslucents;
	}

	public DepthTexture getDepthTextureNoHand() {
		return noHand;
	}

    public boolean resizeIfNeeded(Framebuffer target, PackDirectives packDirectives) {
        IRenderTargetExt attachments = (IRenderTargetExt) target;
        int depthTexture = attachments.iris$getDepthTextureId();
        return resizeIfNeeded(target, attachments.iris$getDepthBufferVersion(), depthTexture,
            target.framebufferWidth, target.framebufferHeight, getDepthFormat(depthTexture), packDirectives);
    }

    public boolean resizeIfNeeded(int newDepthBufferVersion, int newDepthTextureId, int newWidth, int newHeight,
                                  DepthBufferFormat newDepthFormat, PackDirectives packDirectives) {
        return resizeIfNeeded(depthOwner, newDepthBufferVersion, newDepthTextureId, newWidth, newHeight, newDepthFormat, packDirectives);
    }

    boolean resizeIfNeeded(Object newDepthOwner, int newDepthBufferVersion, int newDepthTextureId,
                           int newWidth, int newHeight, DepthBufferFormat newDepthFormat, PackDirectives packDirectives) {
        boolean sizeChanged = newWidth != cachedWidth || newHeight != cachedHeight;
        boolean depthFormatChanged = newDepthFormat != currentDepthFormat;
        boolean depthChanged = depthOwner != newDepthOwner || cachedDepthBufferVersion != newDepthBufferVersion
            || currentDepthTexture != newDepthTextureId || depthFormatChanged;

        if (depthChanged) {
            depthOwner = newDepthOwner;
            cachedDepthBufferVersion = newDepthBufferVersion;
            currentDepthTexture = newDepthTextureId;
            for (GlFramebuffer framebuffer : ownedFramebuffers) {
                if (framebuffer != noHandDestFb && framebuffer != noTranslucentsDestFb
                    && !framebuffer.isDepthAttachmentManagedExternally() && framebuffer.hasDepthAttachment()) {
                    framebuffer.addDepthAttachment(newDepthTextureId);
                }
            }
        }

        if (depthFormatChanged) {
            currentDepthFormat = newDepthFormat;
            copyStrategy = DepthCopyStrategy.fastest(newDepthFormat.isCombinedStencil());
        }

        if (depthFormatChanged || sizeChanged) {
            noTranslucents.resize(newWidth, newHeight, newDepthFormat);
            noHand.resize(newWidth, newHeight, newDepthFormat);
            noTranslucentsDestFb.addDepthAttachment(noTranslucents.getTextureId());
            noHandDestFb.addDepthAttachment(noHand.getTextureId());
        }

        if (sizeChanged) {
            for (int i = 0; i < targets.length; i++) {
                if (targets[i] == null) continue;
                targets[i].resize(packDirectives.getTextureScaleOverride(i, newWidth, newHeight), ownedFramebuffers);
            }
            cachedWidth = newWidth;
            cachedHeight = newHeight;
            fullClearRequired = true;
        }

        if (depthChanged || sizeChanged) {
            onLevelRenderStart();
        }

        return sizeChanged;
    }

    private static DepthBufferFormat getDepthFormat(int depthTexture) {
        return DepthBufferFormat.fromGlEnumOrDefault(TextureInfoCache.INSTANCE.getInfo(depthTexture).getInternalFormat());
    }

    private GlFramebuffer createDepthFramebuffer(int texture) {
        GlFramebuffer framebuffer = new GlFramebuffer();
        ownedFramebuffers.add(framebuffer);
        framebuffer.addDepthAttachment(texture);
        framebuffer.noDrawBuffers();
        framebuffer.noReadBuffer();
        return framebuffer;
    }

	public void copyPreTranslucentDepth() {
		if (preTranslucentDepthCopied) {
			return;
		}
        copyStrategy.copy(depthSourceFb, currentDepthTexture, noTranslucentsDestFb, noTranslucents.getTextureId(), cachedWidth, cachedHeight);
        preTranslucentDepthCopied = true;
    }

    public void copyPreHandDepth() {
        if (preHandDepthCopied) return;
        copyStrategy.copy(depthSourceFb, currentDepthTexture, noHandDestFb, noHand.getTextureId(), cachedWidth, cachedHeight);
        preHandDepthCopied = true;
    }

    public void onFullClear() {
		fullClearRequired = false;
	}

    /** Bloom may re-enter the translucent pass, so depthtex1 must retain the first copy for this view. */
	public void onLevelRenderStart() {
		preTranslucentDepthCopied = false;
        preHandDepthCopied = false;
	}

	public GlFramebuffer createFramebufferWritingToMain(int[] drawBuffers) {
		return createFullFramebuffer(false, drawBuffers);
	}

	public GlFramebuffer createFramebufferWritingToAlt(int[] drawBuffers) {
		return createFullFramebuffer(true, drawBuffers);
	}

	public GlFramebuffer createClearFramebuffer(boolean alt, int[] clearBuffers) {
        IntSet stageWritesToMain = IntSets.EMPTY_SET;

		if (!alt) {
            stageWritesToMain = invert(IntSets.EMPTY_SET, clearBuffers);
		}

		return createColorFramebuffer(stageWritesToMain, clearBuffers);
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

		framebuffer.addDepthAttachment(currentDepthTexture);

		// NB: Before OpenGL 3.0, all framebuffers are required to have a color attachment no matter what.
		framebuffer.addColorAttachment(0, getOrCreate(0).getMainTexture());
		framebuffer.noDrawBuffers();

		return framebuffer;
	}

    public GlFramebuffer createDHFramebuffer(IntSet stageWritesToAlt, int[] drawBuffers) {
		final GlFramebuffer framebuffer;

		if (drawBuffers.length == 0) {
			framebuffer = createEmptyFramebuffer();
		} else {
            IntSet stageWritesToMain = invert(stageWritesToAlt, drawBuffers);
			framebuffer = createColorFramebuffer(stageWritesToMain, drawBuffers);
		}

		// DH attaches its own depth texture before the opaque LOD pass.
		framebuffer.setDepthAttachmentManagedExternally(true);
		return framebuffer;
	}

    public GlFramebuffer createGbufferFramebuffer(IntSet stageWritesToAlt, int[] drawBuffers) {
		if (drawBuffers.length == 0) {
			return createEmptyFramebuffer();
		}

        IntSet stageWritesToMain = invert(stageWritesToAlt, drawBuffers);
        GlFramebuffer framebuffer =  createColorFramebuffer(stageWritesToMain, drawBuffers);
        framebuffer.addDepthAttachment(currentDepthTexture);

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
        final GlFramebuffer framebuffer = createColorFramebuffer(stageWritesToMain, drawBuffers);
        framebuffer.addDepthAttachment(currentDepthTexture);

		return framebuffer;
	}

    public GlFramebuffer createColorFramebuffer(IntSet stageWritesToMain, int[] drawBuffers) {
		if (drawBuffers.length == 0) {
			throw new IllegalArgumentException("Framebuffer must have at least one color buffer");
		}

        final GlFramebuffer framebuffer = new GlFramebuffer();
        ownedFramebuffers.add(framebuffer);

		final int[] actualDrawBuffers = new int[drawBuffers.length];

		for (int i = 0; i < actualDrawBuffers.length; i++) {
			actualDrawBuffers[i] = i;
		}

		setupColorAttachments(framebuffer, stageWritesToMain, drawBuffers);

		framebuffer.drawBuffers(actualDrawBuffers);
        framebuffer.readBuffer(0);

		final int status = framebuffer.checkStatus();
		if (status == GL30.GL_FRAMEBUFFER_COMPLETE) {
			return framebuffer;
		}

		final String diagnostics = describeFramebuffer(stageWritesToMain, drawBuffers, framebuffer);
		Iris.logger.warn("Failed to create color framebuffer: status={} ({})\n{}",
				String.format("0x%04X", status), GLDebug.getFramebufferStatusName(status), diagnostics);

		if (isAdvisoryFboStatus()) {
			if (!loggedAdvisoryBypass) {
				loggedAdvisoryBypass = true;
				Iris.logger.info("Advisory FBO status mode active (actinium.advisoryFboStatus override or 'Ignore Framebuffer Errors' option); incomplete framebuffers will be used anyway");
			}
			Iris.logger.warn("Framebuffer reported incomplete but will be used anyway (advisory mode)");
			return framebuffer;
		}

		if (!FB_RETRY) {
			throw new IllegalStateException("Unexpected error while creating framebuffer: status="
					+ String.format("0x%04X", status) + " (" + GLDebug.getFramebufferStatusName(status) + ")\n" + diagnostics);
		}

        // Mobile GL translation layers can retain stale framebuffer bindings.
		GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);

		final GlFramebuffer retry = new GlFramebuffer();
		setupColorAttachments(retry, stageWritesToMain, drawBuffers);
		retry.drawBuffers(actualDrawBuffers);
		retry.readBuffer(0);

		final int retryStatus = retry.checkStatus();
		if (retryStatus == GL30.GL_FRAMEBUFFER_COMPLETE) {
			Iris.logger.warn("Framebuffer recovered on retry (first status={} ({}))",
					String.format("0x%04X", status), GLDebug.getFramebufferStatusName(status));
			ownedFramebuffers.add(retry);
			destroyFramebuffer(framebuffer);
			return retry;
		}

		destroyFramebuffer(retry);
		throw new IllegalStateException("Unexpected error while creating framebuffer: status="
				+ String.format("0x%04X", status) + " (" + GLDebug.getFramebufferStatusName(status) + "), retry status="
				+ String.format("0x%04X", retryStatus) + " (" + GLDebug.getFramebufferStatusName(retryStatus) + ")\n" + diagnostics);
	}

    private void setupColorAttachments(GlFramebuffer framebuffer, IntSet stageWritesToMain, int[] drawBuffers) {
		for (int i = 0; i < drawBuffers.length; i++) {
			final RenderTarget target = getOrCreate(drawBuffers[i]);

			final int textureId = stageWritesToMain.contains(drawBuffers[i]) ? target.getMainTexture() : target.getAltTexture();

			framebuffer.addColorAttachment(i, textureId);
        }
	}

    private String describeFramebuffer(IntSet stageWritesToMain, int[] drawBuffers, GlFramebuffer framebuffer) {
		final StringBuilder sb = new StringBuilder();

		for (int i = 0; i < drawBuffers.length; i++) {
			final RenderTarget target = this.get(drawBuffers[i]);
			final boolean main = stageWritesToMain.contains(drawBuffers[i]);
			final int textureId = main ? target.getMainTexture() : target.getAltTexture();
			sb.append(String.format("  drawBuffer[%d]: colortex%d texture=%d (%s) format=%s (gl=0x%X) size=%dx%d%n",
					i, drawBuffers[i], textureId, main ? "main" : "alt",
					target.getInternalFormat(), target.getInternalFormat().getGlFormat(),
					target.getWidth(), target.getHeight()));
		}

		for (int i = 0; i < drawBuffers.length; i++) {
			sb.append(String.format("  attachment[%d]: objectType=0x%X objectName=%d%n", i,
					framebuffer.getAttachmentParameter(i, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE),
					framebuffer.getAttachmentParameter(i, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME)));
		}

		for (int i = 0; i < drawBuffers.length; i++) {
			final RenderTarget target = this.get(drawBuffers[i]);
			final int textureId = stageWritesToMain.contains(drawBuffers[i]) ? target.getMainTexture() : target.getAltTexture();
			sb.append(String.format("  texture %d: level0 width=%d internalFormat=0x%X%n", textureId,
					RenderSystem.getTexLevelParameteri(textureId, 0, GL11.GL_TEXTURE_WIDTH),
					RenderSystem.getTexLevelParameteri(textureId, 0, GL11.GL_TEXTURE_INTERNAL_FORMAT)));
		}

		return sb.toString();
	}

	public void destroyFramebuffer(GlFramebuffer framebuffer) {
		framebuffer.destroy();
		ownedFramebuffers.remove(framebuffer);
	}

	public int getCurrentWidth() {
		return cachedWidth;
	}

	public int getCurrentHeight() {
		return cachedHeight;
	}

	// -Dactinium.advisoryFboStatus=true|false forces advisory mode; otherwise the GUI option decides.
	private static boolean isAdvisoryFboStatus() {
		final String override = System.getProperty("actinium.advisoryFboStatus");
		if (override != null) {
			return Boolean.parseBoolean(override);
		}

		try {
			return IrisDebugOptions.ignoreFramebufferErrors();
		} catch (RuntimeException failure) {
            Iris.logger.error("Could not read the framebuffer debugging option", failure);
			return false;
		}
	}
}
