package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.Registration;
import com.dhj.actinium.api.render.upscaling.WorldRenderProvider;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;

/** Render-thread entry points for the outer world pass and its native output. */
public final class WorldRenderFrames {
    private static final WorldRenderRegistrations REGISTRATIONS = new WorldRenderRegistrations();
    private static final WorldFrameDispatch DISPATCH = new WorldFrameDispatch(REGISTRATIONS,
        new WorldFrameSupport(), WorldFramebuffer::new, new WorldFrameHistoryAccessImpl());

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

    /** Returns a revision that also changes for pending selections, so caches yield to the next world pass. */
    public static long revision() {
        return REGISTRATIONS.revision();
    }

    /** Selects and starts the candidate before the first world clear and camera setup. */
    public static void begin(float partialTicks) {
        if (!RenderWorldRecursionGuard.isNested()) {
            DISPATCH.begin(partialTicks);
        }
    }

    /** Presents the completed scene before native overlays. Repeated calls have no effect. */
    public static void finish() {
        if (!RenderWorldRecursionGuard.isNested()) {
            DISPATCH.finish();
        }
    }

    /** Aborts a candidate that did not reach presentation. Call from the outer pass's finally block. */
    public static void end() {
        if (!RenderWorldRecursionGuard.isNested()) {
            DISPATCH.end();
        }
    }

    /** Retires a deselected session or invalidates temporal history when an outer frame is skipped. */
    public static void skip() {
        if (!RenderWorldRecursionGuard.isNested()) {
            DISPATCH.skip();
        }
    }

    /** Releases the old world's session and targets on the render thread while keeping the provider selected. */
    public static void worldChanged() {
        DISPATCH.worldChanged();
    }

    /** Closes the session and releases its world target before the graphics context is destroyed. */
    public static void shutdown() {
        DISPATCH.shutdown();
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
