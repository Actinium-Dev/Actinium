package com.dhj.actinium.render;

import com.dhj.actinium.api.render.terrain.TerrainProjection;
import com.dhj.actinium.compat.ichunutil.PortalRenderState;
import com.dhj.actinium.render.terrain.ActiniumWorldRenderer;
import com.dhj.actinium.render.terrain.VintageRenderSectionManager;
import com.gtnewhorizons.angelica.compat.mojang.Camera;
import dhj.embeddedt.embeddium.api.render.chunk.TerrainScope;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.renderer.culling.ICamera;
import org.joml.Matrix4f;

import java.util.function.BooleanSupplier;

/**
 * Tracks the render thread's world pass depth and BetterPortals dependency renders.
 * Iris prepares separate pipelines for sequential views and keeps the parent's pipeline during recursive calls.
 */
public final class RenderWorldRecursionGuard {
    private static final TerrainScope PASS_EXIT = RenderWorldRecursionGuard::exit;
    private static int depth;
    private static int portalSubviewDepth;
    private static ICamera unculledCamera;
    private static long worldPassId;
    private static SavedTerrainView savedTerrainViews;
    private static SavedCamera savedCamera;
    private static int terrainRenderers;

    private RenderWorldRecursionGuard() {
    }

    /** Registration follows a live renderer, including after the factory has been unregistered. */
    public static TerrainScope trackTerrainRenderer() {
        terrainRenderers++;
        return () -> terrainRenderers--;
    }

    /** A dependent pass may render another world while its parent still owns a terrain pipeline. */
    public static boolean tracksTerrain() {
        return terrainRenderers > 0;
    }

    /** A nested pass with a saved camera can update its own physical origin. */
    public static boolean hasSavedCamera() {
        return savedCamera != null && savedCamera.depth == depth;
    }

    /** Pair each successful entry with one exit, preserving a draw failure if camera restoration also fails. */
    public static TerrainScope enterPass() {
        enter();
        return PASS_EXIT;
    }

    /**
     * Marks the start of one {@code renderWorldPass} invocation. Must be balanced by {@link #exit()},
     * even when the pass throws.
     */
    public static void enter() {
        if (tracksTerrain() && (depth != 0 || isPortalSubview())) {
            savedCamera = new SavedCamera(depth + 1, saveCamera(true), savedCamera);
        }
        if (depth == 0) {
            worldPassId++;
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
        var saved = hasSavedCamera() ? savedCamera : null;
        if (saved != null) savedCamera = saved.previous;
        try (TerrainScope camera = saved == null ? null : saved.restore) {
            restoreTerrainViews();
        } finally {
            if (--depth == 0) unculledCamera = null;
        }
    }

    /** Sequential views can update Iris uniforms even when recursive passes keep the enclosing shader pipeline. */
    private static TerrainScope saveCamera(boolean saveVanilla) {
        var camera = Camera.INSTANCE.saveState();
        var projection = TerrainProjection.save();
        var vanilla = saveVanilla ? ActiveRenderInfoState.save() : null;
        var unculled = unculledCamera;
        var iris = CapturedRenderingState.INSTANCE;
        var gbuffer = new Matrix4f(iris.getGbufferProjection());
        float tickDelta = iris.getTickDelta();
        return () -> {
            unculledCamera = unculled;
            try (projection; vanilla; TerrainScope physical = camera::run) {
                iris.setGbufferProjection(gbuffer);
                iris.setTickDelta(tickDelta);
            }
        };
    }

    /** Saves one renderer's terrain state before its first mutation in the current dependent pass. */
    public static void saveTerrainView(ActiniumWorldRenderer renderer, boolean portalCamera) {
        boolean insidePass = depth != 0 || portalSubviewDepth != 0;
        if (!insidePass || (!isNested() && !portalCamera && !isPortalSubview())) {
            return;
        }
        VintageRenderSectionManager manager = renderer.getRenderSectionManager();
        for (SavedTerrainView saved = savedTerrainViews; inCurrentView(saved); saved = saved.previous) {
            if (saved.renderer == renderer && saved.manager == manager) {
                return;
            }
        }
        TerrainScope scope = renderer.saveTerrainView();
        if (scope != null) {
            savedTerrainViews = new SavedTerrainView(renderer, manager, depth, portalSubviewDepth, scope, savedTerrainViews);
        }
    }

    private static boolean inCurrentView(SavedTerrainView saved) {
        return saved != null && saved.depth == depth && saved.portalDepth == portalSubviewDepth;
    }

    private static void restoreTerrainViews() {
        Throwable failure = null;
        while (inCurrentView(savedTerrainViews)) {
            SavedTerrainView saved = savedTerrainViews;
            savedTerrainViews = saved.previous;
            try {
                saved.scope.close();
            } catch (RuntimeException | Error restoreFailure) {
                if (failure == null) {
                    failure = restoreFailure;
                } else if (failure != restoreFailure) {
                    failure.addSuppressed(restoreFailure);
                }
            }
        }
        if (failure instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (failure instanceof Error error) {
            throw error;
        }
    }

    private record SavedTerrainView(ActiniumWorldRenderer renderer, VintageRenderSectionManager manager, int depth,
                                    int portalDepth, TerrainScope scope, SavedTerrainView previous) {}

    private record SavedCamera(int depth, TerrainScope restore, SavedCamera previous) {}

    /**
     * Returns whether the current pass runs nested inside another {@code renderWorldPass}. The
     * outermost pass runs at depth 1 and is not considered nested.
     */
    public static boolean isNested() {
        return depth > 1;
    }

    /** Runs BetterPortals' dependent views even when they enter renderWorldPass at depth one. */
    public static void renderPortalSubviews(Runnable render) {
        TerrainScope camera = tracksTerrain() ? saveCamera(false) : null;
        portalSubviewDepth++;
        Throwable failure = null;
        try {
            render.run();
        } catch (RuntimeException | Error renderFailure) {
            failure = renderFailure;
            throw renderFailure;
        } finally {
            try (camera) {
                restoreTerrainViews();
            } catch (RuntimeException | Error restoreFailure) {
                if (failure == null) {
                    throw restoreFailure;
                }
                if (failure != restoreFailure) {
                    failure.addSuppressed(restoreFailure);
                }
            } finally {
                portalSubviewDepth--;
            }
        }
    }

    /** Identifies the main view among sequential and recursive world passes. */
    public static boolean isMainView() {
        return depth == 1 && !isPortalSubview();
    }

    /** Includes sequential portal dependency views as well as a portal rendered recursively. */
    public static boolean isPortalSubview() {
        return portalSubviewDepth != 0 || PortalRenderState.isRenderingPortal();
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
