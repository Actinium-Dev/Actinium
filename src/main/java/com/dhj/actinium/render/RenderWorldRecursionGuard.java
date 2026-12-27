package com.dhj.actinium.render;

import com.dhj.actinium.compat.ichunutil.PortalRenderState;
import net.minecraft.client.renderer.culling.ICamera;

import java.util.function.BooleanSupplier;

/**
 * Tracks the render thread's world pass depth and BetterPortals dependency renders.
 * Iris prepares separate pipelines for sequential views and keeps the parent's pipeline during recursive calls.
 */
public final class RenderWorldRecursionGuard {
    private static int depth;
    private static int portalSubviewDepth;
    private static ICamera unculledCamera;
    private static long worldPassId;
    private static boolean beganTranslucents;

    private RenderWorldRecursionGuard() {
    }

    /**
     * Marks the start of one {@code renderWorldPass} invocation. Must be balanced by {@link #exit()},
     * even when the pass throws.
     */
    public static void enter() {
        if (depth == 0) {
            worldPassId++;
            beganTranslucents = false;
        }
        depth++;
    }

    /**
     * Marks the end of one {@code renderWorldPass} invocation.
     *
     * @throws IllegalStateException when no invocation is on the stack (unbalanced enter/exit)
     */
    public static void exit() {
        if (depth == 0) {
            throw new IllegalStateException("renderWorldPass exit without a matching enter");
        }
        if (--depth == 0) {
            unculledCamera = null;
        }
    }

    /**
     * Returns whether the current pass runs nested inside another {@code renderWorldPass}. The
     * outermost pass runs at depth 1 and is not considered nested.
     */
    public static boolean isNested() {
        return depth > 1;
    }

    /**
     * Replaying deferred lighting for another translucent layer erases draws over the lit scene.
     * Recursive calls share the outer pipeline but keep their own draw and batch flushes.
     */
    public static boolean claimTranslucentPrelude() {
        if (depth != 1) return true;
        if (beganTranslucents) return false;
        beganTranslucents = true;
        return true;
    }

    /** Runs BetterPortals' dependent views even when they enter renderWorldPass at depth one. */
    public static void renderPortalSubviews(Runnable render) {
        portalSubviewDepth++;
        try {
            render.run();
        } finally {
            portalSubviewDepth--;
        }
    }

    /** Identifies the main view among sequential and recursive world passes. */
    public static boolean isMainView() {
        return depth == 1 && portalSubviewDepth == 0 && !PortalRenderState.isRenderingPortal();
    }

    /** Applies the main view's shader pack setting to the camera supplied by this pass. */
    public static void bypassFrustumFor(ICamera camera) {
        unculledCamera = camera;
    }

    public static boolean bypassesFrustumCulling() {
        return unculledCamera != null && isMainView();
    }

    public static boolean bypassesFrustumCulling(ICamera camera) {
        return unculledCamera == camera && bypassesFrustumCulling();
    }

    /** Restores the camera's original clipping for a query required by vanilla renderer rules. */
    public static boolean testWithFrustumCulling(ICamera camera, BooleanSupplier test) {
        if (!bypassesFrustumCulling(camera)) {
            return test.getAsBoolean();
        }

        unculledCamera = null;
        try {
            return test.getAsBoolean();
        } finally {
            unculledCamera = camera;
        }
    }

    /** Identifies the active outer view, or returns zero outside it and during nested views. */
    public static long outerPassId() {
        return depth == 1 ? worldPassId : 0;
    }
}
