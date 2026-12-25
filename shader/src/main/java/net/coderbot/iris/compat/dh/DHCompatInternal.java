package net.coderbot.iris.compat.dh;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.override.rendering.IDhApiGenericObjectShaderProgram;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.gl.texture.DepthBufferFormat;
import net.coderbot.iris.gl.texture.DepthCopyStrategy;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.rendertarget.DepthTexture;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.coderbot.iris.rendertarget.WorldViewBridge;
import net.coderbot.iris.shaderpack.CloudSetting;
import net.coderbot.iris.shaderpack.ProgramSource;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;

public class DHCompatInternal {
    public static final DHCompatInternal SHADERLESS = new DHCompatInternal(null, false);
    static boolean dhEnabled;
    private static int guiScale = -1;
    private final DeferredWorldRenderingPipeline pipeline;
    public boolean shouldOverrideShadow;
    public boolean shouldOverride;
    private GlFramebuffer dhGenericFramebuffer;
    private IrisLodRenderProgram solidProgram;
    private IrisGenericRenderProgram genericShader;
    private IrisGenericRenderProgram genericShadowShader;
    private IrisLodRenderProgram translucentProgram;
    private IrisLodRenderProgram shadowProgram;
    private GlFramebuffer dhTerrainFramebuffer;
    private DhFrameBufferWrapper dhTerrainFramebufferWrapper;
    private GlFramebuffer dhWaterFramebuffer;
    private GlFramebuffer dhShadowFramebuffer;
    private DhFrameBufferWrapper dhShadowFramebufferWrapper;
    private GlFramebuffer depthSource;
    private DepthTexture depthTexNoTranslucent;
    private final DepthCopyStrategy depthCopy = DepthCopyStrategy.fastest(false);
    private int storedDepthTex = -1;
    private boolean incompatible = false;
    private int depthWidth;
    private int depthHeight;
    private long depthGeneration;
    private IRenderTargetExt depthTarget;
    private int depthVersion;
    private boolean opaqueDepthCopied;

    public DHCompatInternal(DeferredWorldRenderingPipeline pipeline, boolean dhShadowEnabled) {
        this.pipeline = pipeline;

        if (pipeline == null || !hasRenderingEnabled()) {
            return;
        }

        if (pipeline.getDHTerrainShader().isEmpty()) {
            Iris.logger.warn("No DH shader found in this pack.");
            incompatible = true;
            return;
        }

        try {
            createPrograms(pipeline, dhShadowEnabled);
        } catch (RuntimeException | Error failure) {
            clear();
            throw failure;
        }
    }

    private void createPrograms(DeferredWorldRenderingPipeline pipeline, boolean dhShadowEnabled) {
        ProgramSource terrain = pipeline.getDHTerrainShader().get();
        solidProgram = IrisLodRenderProgram.createProgram(terrain.getName(), false, false, terrain, pipeline.getCustomUniforms(), pipeline);

        ProgramSource generic = pipeline.getDHGenericShader().get();
        genericShader = IrisGenericRenderProgram.createProgram(generic.getName() + "_g", false, false, generic, pipeline.getCustomUniforms(), pipeline);
        dhGenericFramebuffer = pipeline.createDHFramebuffer(generic, false);

        ProgramSource water = pipeline.getDHWaterShader().orElse(terrain);
        translucentProgram = IrisLodRenderProgram.createProgram(water.getName(), false, true, water, pipeline.getCustomUniforms(), pipeline);
        dhWaterFramebuffer = pipeline.createDHFramebuffer(water, true);

        if (pipeline.getDHShadowShader().isPresent() && dhShadowEnabled && pipeline.hasShadowRenderTargets()) {
            ProgramSource shadow = pipeline.getDHShadowShader().get();
            shadowProgram = IrisLodRenderProgram.createProgram(shadow.getName(), true, false, shadow, pipeline.getCustomUniforms(), pipeline);
            genericShadowShader = IrisGenericRenderProgram.createProgram(shadow.getName() + "_g", true, false, shadow, pipeline.getCustomUniforms(), pipeline);
            dhShadowFramebuffer = pipeline.createDHFramebufferShadow(shadow);
            dhShadowFramebufferWrapper = new DhFrameBufferWrapper(dhShadowFramebuffer);
            shouldOverrideShadow = true;
        }

        dhTerrainFramebuffer = pipeline.createDHFramebuffer(terrain, false);
        dhTerrainFramebufferWrapper = new DhFrameBufferWrapper(dhTerrainFramebuffer);

        shouldOverride = true;
    }

    public static int getDhBlockRenderDistance() {
        if (DhApi.Delayed.configs == null || !dhEnabled) {
            return Minecraft.getMinecraft().gameSettings.renderDistanceChunks * 16;
        }

        return DhApi.Delayed.configs.graphics().chunkRenderDistance().getValue() * 16;
    }

    public static int getRenderDistance() {
        return getDhBlockRenderDistance();
    }

    public static float getFarPlane() {
        if (DhApi.Delayed.configs == null) {
            return 0;
        }

        int lodChunkDist = DhApi.Delayed.configs.graphics().chunkRenderDistance().getValue();
        int lodBlockDist = lodChunkDist * 16;
        return (float) ((lodBlockDist + 512) * Math.sqrt(2));
    }

    public static float getNearPlane() {
        if (DhApi.Delayed.renderProxy == null) {
            return 0;
        }

        return DhApi.Delayed.renderProxy.getNearClipPlaneDistanceInBlocks(CapturedRenderingState.INSTANCE.getTickDelta());
    }

    static boolean hasRenderingEnabled() {
        return DhApi.Delayed.configs != null && DhApi.Delayed.configs.graphics().renderingEnabled().getValue();
    }

    public static boolean checkFrame() {
        if (DhApi.Delayed.configs == null) return false;
        boolean enabled = hasRenderingEnabled();
        int scale = Minecraft.getMinecraft().gameSettings.guiScale;
        boolean changed = enabled != dhEnabled || (guiScale != -1 && guiScale != scale);
        dhEnabled = enabled;
        guiScale = scale;
        if (changed && IrisApi.getInstance().isShaderPackInUse()) {
            Iris.loadShaderpackWhenPossible();
        }
        return enabled;
    }

    public boolean incompatiblePack() {
        return incompatible;
    }

    void prepareOpaqueDepth(int depthTex, int width, int height, long generation) {
        if (depthTex <= 0 || width <= 0 || height <= 0) {
            throw new IllegalStateException("DH reported an invalid depth texture or extent: " + depthTex + " at " + width + "x" + height);
        }
        opaqueDepthCopied = false;
        boolean resized = depthWidth != width || depthHeight != height;
        if (resized) {
            DepthTexture replacement = new DepthTexture(width, height, DepthBufferFormat.DEPTH32F);
            if (depthTexNoTranslucent != null) {
                depthTexNoTranslucent.destroy();
            }
            depthTexNoTranslucent = replacement;
        }
        if (depthSource == null) {
            depthSource = new GlFramebuffer();
            depthSource.noDrawBuffers();
            depthSource.noReadBuffer();
        }
        if (resized || storedDepthTex != depthTex || depthGeneration != generation) {
            depthSource.addDepthAttachmentBypass(depthTex);
            dhTerrainFramebuffer.addDepthAttachmentBypass(depthTex);
            dhWaterFramebuffer.addDepthAttachmentBypass(depthTex);
            dhGenericFramebuffer.addDepthAttachmentBypass(depthTex);
            if (!depthSource.isComplete()) {
                throw new IllegalStateException("DH depth framebuffer is incomplete for texture " + depthTex);
            }
            storedDepthTex = depthTex;
            depthWidth = width;
            depthHeight = height;
            depthGeneration = generation;
        }
        // Clear the whole DH extent even if the pack uses smaller color attachments.
        depthSource.bindAsDrawBuffer();
        GLSMAttribStack.glPushAttrib(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_SCISSOR_BIT);
        try {
            GLSMRasterizer.disableScissorTest();
            GLSMDepthStencilAlpha.glDepthMask(true);
            GLSMDepthStencilAlpha.glClearDepth(1.0);
            GLSMFramebuffer.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        } finally {
            GLSMAttribStack.glPopAttrib();
            dhTerrainFramebuffer.bind();
        }
        depthTarget = (IRenderTargetExt) WorldViewBridge.framebuffer();
        depthVersion = depthTarget.iris$getDepthBufferVersion();
    }

    public void clear() {
        LodRendererEvents.unbind(this);
        if (solidProgram != null) {
            solidProgram.free();
            solidProgram = null;
        }
        if (translucentProgram != null) {
            translucentProgram.free();
            translucentProgram = null;
        }
        if (shadowProgram != null) {
            shadowProgram.free();
            shadowProgram = null;
        }
        if (genericShader != null) {
            genericShader.free();
            genericShader = null;
        }
        if (genericShadowShader != null) {
            genericShadowShader.free();
            genericShadowShader = null;
        }
        if (depthSource != null) {
            depthSource.destroy();
            depthSource = null;
        }
        if (depthTexNoTranslucent != null) {
            depthTexNoTranslucent.destroy();
            depthTexNoTranslucent = null;
        }
        shouldOverrideShadow = false;
        shouldOverride = false;
        dhTerrainFramebuffer = null;
        dhWaterFramebuffer = null;
        dhShadowFramebuffer = null;
        storedDepthTex = -1;
        depthTarget = null;
        opaqueDepthCopied = false;
        depthWidth = depthHeight = 0;

        dhTerrainFramebufferWrapper = null;
        dhShadowFramebufferWrapper = null;
        dhGenericFramebuffer = null;
    }

    public IrisLodRenderProgram getSolidShader() {
        return solidProgram;
    }

    public GlFramebuffer getSolidFB() {
        return dhTerrainFramebuffer;
    }

    public DhFrameBufferWrapper getSolidFBWrapper() {
        return dhTerrainFramebufferWrapper;
    }

    public IrisLodRenderProgram getShadowShader() {
        return shadowProgram;
    }

    public GlFramebuffer getShadowFB() {
        return dhShadowFramebuffer;
    }

    public DhFrameBufferWrapper getShadowFBWrapper() {
        return dhShadowFramebufferWrapper;
    }

    public IrisLodRenderProgram getTranslucentShader() {
        return translucentProgram;
    }

    public int getStoredDepthTex() {
        return storedDepthTex;
    }

    IRenderTargetExt getDepthTarget() {
        return depthGeneration == LodRendererEvents.textureGeneration() ? depthTarget : null;
    }

    int getCachedDepthBufferVersion() {
        return depthVersion;
    }

    void copyOpaqueDepth() {
        depthCopy.copy(depthSource, storedDepthTex, null, depthTexNoTranslucent.getTextureId(), depthWidth, depthHeight);
        opaqueDepthCopied = true;
    }

    public GlFramebuffer getTranslucentFB() {
        return dhWaterFramebuffer;
    }

    public GlFramebuffer getGenericFB() {
        return dhGenericFramebuffer;
    }

    public int getDepthTexNoTranslucent() {
        if (!opaqueDepthCopied) return 0;

        return depthTexNoTranslucent.getTextureId();
    }

    public IDhApiGenericObjectShaderProgram getGenericShader(boolean shadow) {
        return shadow ? genericShadowShader : genericShader;
    }

    public boolean avoidRenderingClouds() {
        return pipeline != null && (pipeline.getDHCloudSetting() == CloudSetting.OFF || (pipeline.getDHCloudSetting() == CloudSetting.DEFAULT && pipeline.getCloudSetting() == CloudSetting.OFF));
    }
}
