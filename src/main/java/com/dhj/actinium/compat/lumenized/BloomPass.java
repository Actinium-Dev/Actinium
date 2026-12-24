package com.dhj.actinium.compat.lumenized;

import com.dhj.actinium.render.translucency.TranslucencyLayers;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.util.BlockRenderLayer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** Combines each clear/bind pair and reuses an untouched bloom target across empty groups. */
public final class BloomPass {
    private final BloomSubmissionState state = new BloomSubmissionState();
    private final GLSMFramebuffer.DrawTargetWatch translucent = new GLSMFramebuffer.DrawTargetWatch();
    private Framebuffer main;
    private Framebuffer bloom;
    private Framebuffer pendingClear;
    private boolean reusable;
    private int depthType;
    private int depthName;

    void reset() {
        translucent.end();
        main = bloom = pendingClear = null;
        reusable = false;
        state.reset();
    }

    public void scheduleClear(Framebuffer target) {
        pendingClear = target;
    }

    public void bind(Framebuffer target, boolean viewport, RenderGlobal renderer, BlockRenderLayer layer) {
        if (pendingClear == null) {
            target.bindFramebuffer(viewport);
            captureDepth(target);
            return;
        }
        if (pendingClear != target) throw new IllegalStateException("Bloom target changed between clear and bind");
        pendingClear = null;
        if (bloom == null) {
            var client = Minecraft.getMinecraft();
            beginTerrain(target, renderer != null && client != null && renderer == client.renderGlobal
                && main == client.getFramebuffer() && BloomTerrain.isEmpty(layer));
        } else {
            beginGroup(target);
        }
    }

    private void captureDepth(Framebuffer target) {
        main = target;
        depthType = GLSMFramebuffer.glGetFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER,
            GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE);
        depthName = depthType == GL11.GL_NONE ? 0 : GLSMFramebuffer.glGetFramebufferAttachmentParameteri(
            GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
    }

    void beginTerrain(Framebuffer target, boolean passesEmpty) {
        bloom = target;
        clearColor(target);
        if (depthName != 0) {
            if (depthType == GL30.GL_RENDERBUFFER) {
                GLSMFramebuffer.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                    GL30.GL_RENDERBUFFER, depthName);
            } else if (depthType == GL11.GL_TEXTURE) {
                GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT,
                    GL11.GL_TEXTURE_2D, depthName, 0);
            }
        }
        GLStateManager.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthMask(false);
        state.beginTerrain(passesEmpty && reusable && GLSMFramebuffer.getDrawFramebuffer() == target.framebufferObject,
            colorWrites());
    }

    private static long colorWrites() {
        return GLSMDraws.drawCalls + GLStateManager.ctx().colorTransferGeneration;
    }

    private void clearColor(Framebuffer target) {
        // Vanilla framebufferClear also binds the display. The next operation immediately needs this FBO.
        target.bindFramebuffer(true);
        float[] color = target.framebufferColor;
        GLSMBlend.glClearColor(color[0], color[1], color[2], color[3]);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
        reusable = fullyCleared(target);
    }

    private static boolean fullyCleared(Framebuffer target) {
        var ctx = GLStateManager.ctx();
        var mask = ctx.colorMask;
        float[] color = target.framebufferColor;
        return !GLStateManager.shouldBypassCache() && !ctx.scissorTest.isEnabled() && !ctx.stencilTest.isEnabled()
            && (GLSMHooks.depthColorHandler == null || !GLSMHooks.depthColorHandler.isOverrideHeld())
            && !ctx.colorLogicOpState.isEnabled() && mask.red && mask.green && mask.blue && mask.alpha
            && color[0] == 0 && color[1] == 0 && color[2] == 0 && color[3] == 0;
    }

    public boolean skipTerrainCopy(Framebuffer target, boolean standardImage) {
        state.finishSource(colorWrites());
        if (!state.empty()) return false;
        if (!standardImage || target != main || !fullyCleared(bloom) || !samples(bloom)
                || GLSMFramebuffer.getDrawFramebuffer() != bloom.framebufferObject
                || TranslucencyLayers.INSTANCE.redirectsMainBind()) {
            state.requireFilter();
            return false;
        }
        var ctx = GLStateManager.ctx();
        if (!knownBlend()
                || !BloomSubmissionState.transparentBlackIsIdentity(ctx.blendMode.isEnabled(), ctx.blendState)) {
            return false;
        }
        main.bindFramebuffer(true);
        GLStateManager.enableDepthTest();
        return true;
    }

    /** A translucent callback can draw into the public bloom FBO and restore the main target. */
    public void watchTranslucentLayer() {
        if (state.empty()) translucent.begin(bloom.framebufferObject);
    }

    /** The input composite multiplies the world by the destination alpha, which is zero for empty terrain. */
    public boolean skipInput(Framebuffer target) {
        if (state.isGroup()) state.finishSource(colorWrites());
        if (state.empty() && !state.isGroup() && (!translucent.end() || target != bloom || !fullyCleared(target)
                || !samples(main) || !knownBlend()
                || !BloomSubmissionState.masksWithZeroAlpha(GLSMBlend.isEffectiveBlendEnabled(), GLSMBlend.getBlendState())
                || TranslucencyLayers.INSTANCE.redirectsMainBind())) {
            state.requireFilter();
        }
        return state.empty();
    }

    private static boolean samples(Framebuffer source) {
        return GLStateManager.getActiveTextureUnit() == 0
            && GLStateManager.getBoundTextureForServerState(0) == source.framebufferTexture;
    }

    private static boolean knownBlend() {
        return !GLSMBlend.isLayerBlending() && !GLSMBlend.getBlendState().isFuncUnknown()
            && (GLSMHooks.blendHandler == null || !GLSMHooks.blendHandler.isOverrideHeld());
    }

    private void beginGroup(Framebuffer target) {
        // Ticket validation and shouldRender may inspect the bound FBO before the first preDraw.
        var viewport = GLStateManager.ctx().viewportState;
        if (target != bloom || !reusable || !state.empty() || !fullyCleared(target)) {
            clearColor(target);
        } else if (GLSMFramebuffer.getDrawFramebuffer() != target.framebufferObject
                || GLSMFramebuffer.getReadFramebuffer() != target.framebufferObject || viewport.x != 0 || viewport.y != 0
                || viewport.width != target.framebufferWidth || viewport.height != target.framebufferHeight) {
            target.bindFramebuffer(true);
        }
        bloom = target;
        state.beginGroup(colorWrites());
    }

    public boolean acceptTicket(boolean renderable) {
        state.accept(renderable);
        return renderable;
    }

    public boolean runFilter(boolean preservesBlack) {
        if (!state.isGroup() && !preservesBlack) state.requireFilter();
        return !state.empty();
    }

    public boolean skipOutput() { return state.empty(); }
}
