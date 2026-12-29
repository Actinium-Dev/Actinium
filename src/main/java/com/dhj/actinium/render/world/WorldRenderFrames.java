package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.framegeneration.FrameGenerationProvider;
import com.dhj.actinium.api.render.upscaling.Registration;
import com.dhj.actinium.api.render.upscaling.SolidTerrainSession;
import com.dhj.actinium.api.render.upscaling.WorldRenderProvider;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.gtnewhorizons.angelica.glsm.DisplaySwap;
import net.coderbot.iris.Iris;
import net.coderbot.iris.apiimpl.IrisApiV0Impl;
import net.coderbot.iris.celeritas.CeleritasTerrainPipeline;
import net.coderbot.iris.celeritas.IrisTerrainPass;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.rendertarget.ShaderFrame;
import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;

/** Render-thread entry points for the outer world pass and its native output. */
public final class WorldRenderFrames {
    private static final WorldRenderRegistrations<WorldRenderProvider> REGISTRATIONS = new WorldRenderRegistrations<>();
    private static final WorldRenderRegistrations<FrameGenerationProvider> GENERATORS = new WorldRenderRegistrations<>();
    private static final WorldFrameSupport SUPPORT = new WorldFrameSupport();
    private static final FrameGenerationDispatch GENERATION = new FrameGenerationDispatch(GENERATORS, SUPPORT);
    private static final WorldFrameDispatch DISPATCH = new WorldFrameDispatch(REGISTRATIONS,
        SUPPORT, WorldFramebuffer::new, new WorldFrameHistoryAccessImpl(), GENERATION);

    private WorldRenderFrames() {
    }

    public static Registration register(String id, WorldRenderProvider provider) {
        return REGISTRATIONS.register(id, provider);
    }

    public static void activate(String id) {
        REGISTRATIONS.activate(id);
    }

    public static void deactivate() {
        REGISTRATIONS.deactivate();
    }

    public static Registration registerGeneration(String id, FrameGenerationProvider provider) {
        return GENERATORS.register(id, provider);
    }

    public static void activateGeneration(String id) {
        GENERATORS.activate(id);
    }

    public static void deactivateGeneration() {
        GENERATORS.deactivate();
    }

    /** Discards incomplete presentation data before Minecraft starts another display frame. */
    public static void beginDisplayFrame() {
        DISPATCH.beginDisplayFrame();
        GENERATION.beginDisplayFrame();
    }

    /** Captures the native scene after post-processing and before any HUD or screen draw. */
    public static void captureHudless(Framebuffer main) {
        if (!RenderWorldRecursionGuard.isNested()) {
            GENERATION.capture(main);
        }
    }

    /** Vanilla clears depth after RenderWorldLast, then draws first-person geometry at native size. */
    public static void beginNativeHand(Framebuffer main) {
        if (GENERATION.active() && RenderWorldRecursionGuard.outerPassId() != 0
            && (!Iris.enabled || !IrisApiV0Impl.INSTANCE.isShaderPackInUse())) {
            GENERATION.beginNativeHand(main);
        }
    }

    /** Water and block overlays can write fullscreen depth after the hand matrix is popped. */
    public static void endNativeHand(Framebuffer main) {
        if (RenderWorldRecursionGuard.outerPassId() != 0) GENERATION.endNativeHand(main);
    }

    public static boolean acceptsUi() {
        return GENERATION.acceptsUi();
    }

    public static void submitUi(int texture) {
        GENERATION.submitUi(texture);
    }

    /** Presents intermediate images before Minecraft draws the real image to the window. */
    public static void presentGenerated(Framebuffer main) {
        GENERATION.present(main);
    }

    /** Restricts a separate surface to the one real swap in Minecraft's display loop. */
    public static boolean armDisplaySwap() {
        if (!GENERATION.hasExternalSwap()) return false;
        DisplaySwap.arm(GENERATION::swapReal);
        return true;
    }

    /** Confirms the window has swapped the real image after any intermediate images. */
    public static void displayed() {
        if (DISPATCH.displayed()) {
            GENERATION.displayed();
        } else {
            GENERATION.skip();
        }
    }

    /** Limits CPU queueing to one outstanding real frame while interpolating. */
    public static int renderAheadLimit(int configured, boolean shaderWorld) {
        return GENERATION.active() && (configured > 0 || shaderWorld) ? 1 : configured;
    }

    /** Returns a revision that also changes for pending selections, so caches yield to the next world pass. */
    public static long revision() {
        return REGISTRATIONS.revision() + GENERATORS.revision();
    }

    /** Captures opaque color and depth before particles and translucent geometry. */
    public static void captureOpaque() {
        if (active() && (!Iris.enabled || !IrisApiV0Impl.INSTANCE.isShaderPackInUse())) DISPATCH.captureOpaque();
    }

    /** Supplies an additional coverage attachment when translucent layers are being resolved. */
    public static int layeredFramebuffer(int targetFramebuffer) {
        return active() ? DISPATCH.layeredFramebuffer(targetFramebuffer) : targetFramebuffer;
    }

    static boolean acceptsShaderInputs() {
        return active() && DISPATCH.acceptsShaderInputs();
    }

    /** Called after the shader terrain program and its draw target have been bound. */
    public static SolidTerrainDraw beginSolidTerrain() {
        SolidTerrainSession session = DISPATCH.solidTerrainSession();
        if (session == null || !RenderWorldRecursionGuard.isMainView()) return null;

        WorldRenderingPipeline world = Iris.getPipelineManager().getPipelineNullable();
        CeleritasTerrainPipeline terrain = world == null ? null : world.getCeleritasTerrainPipeline();
        if (terrain == null) return null;
        return SolidTerrainDraw.begin(session, Iris.getCurrentPackName(), terrain.getPassInfo(IrisTerrainPass.GBUFFER_SOLID));
    }

    static int processShaderFrame(ShaderFrame frame) {
        return acceptsShaderInputs() ? DISPATCH.processShaderFrame(frame) : 0;
    }

    /** Selects and starts the candidate before the first world clear and camera setup. */
    public static void begin(float partialTicks) {
        if (!RenderWorldRecursionGuard.isNested()) {
            GENERATION.begin();
            DISPATCH.begin(partialTicks);
        }
    }

    /** Presents the completed scene before native overlays. Repeated calls have no effect. */
    public static void finish() {
        if (!RenderWorldRecursionGuard.isNested() && DISPATCH.pending() && !DISPATCH.finish()) {
            GENERATION.skip();
        }
    }

    /** Aborts a candidate that did not reach presentation. Call from the outer pass's finally block. */
    public static void end() {
        if (!RenderWorldRecursionGuard.isNested()) {
            if (DISPATCH.pending()) {
                GENERATION.skip();
            }
            DISPATCH.end();
        }
    }

    /** Retires a deselected session or invalidates temporal history when an outer frame is skipped. */
    public static void skip() {
        if (!RenderWorldRecursionGuard.isNested()) {
            GENERATION.skip();
            DISPATCH.skip();
        }
    }

    /** Releases the old world's session and targets on the render thread while keeping the provider selected. */
    public static void worldChanged() {
        GENERATION.worldChanged();
        DISPATCH.worldChanged();
    }

    /** Closes the session and releases its world target before the graphics context is destroyed. */
    public static void shutdown() {
        GENERATION.shutdown();
        DISPATCH.shutdown();
        TemporalInputSources.shutdown();
    }

    /** Reports whether this outer pass is currently drawing into the independent world target. */
    public static boolean active() {
        return !RenderWorldRecursionGuard.isNested() && DISPATCH.active();
    }

    /** Returns the effective target, or Minecraft's native target outside the active outer pass. */
    public static Framebuffer target() {
        return active() ? DISPATCH.target() : Minecraft.getMinecraft().getFramebuffer();
    }
}
