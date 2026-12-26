package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizons.angelica.glsm.GLContextState;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import org.lwjgl.opengl.GL43;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Supplies per-draw storage offsets to fixed-function and shader-pack model programs. */
public final class GpuModelDrawState {
    private GpuModelDrawState() {}

    /** Returns the first part or projected-shadow entity in the currently bound storage. */
    public static int partBase() {
        return GLStateManager.ctx().gpuModelPartBase;
    }

    /** Updates the draw offset and notifies the active shader-pack program. */
    public static void setPartBase(int partBase) {
        final GLContextState context = GLStateManager.ctx();
        if (context.gpuModelPartBase == partBase) return;
        context.gpuModelPartBase = partBase;
        if (context.gpuModelPartBaseListener != null) context.gpuModelPartBaseListener.run();
    }

    /** Attaches the uniform listener belonging to the active shader-pack program. */
    public static void setPartBaseListener(Runnable listener) {
        GLStateManager.ctx().gpuModelPartBaseListener = listener;
    }

    /** Tests the two vertex-storage blocks used by shared cube inputs. */
    public static boolean supportsSharedCubes() {
        return supportsVertexStorage(2, 8);
    }

    /** Tests the single vertex-storage block used by projected shadow entities. */
    public static boolean supportsProjectedShadows() {
        return supportsVertexStorage(1, 7);
    }

    private static boolean supportsVertexStorage(int blocks, int bindings) {
        if (!RENDER_BACKEND.isOpenGL()) return RENDER_BACKEND.supportsGpuCubeData();
        if (RenderSystem.getMaxGlslVersion() < 430) return false;
        final GLContextState context = GLStateManager.ctx();
        if (context.gpuModelVertexStorageBlocks < 0) {
            context.gpuModelVertexStorageBlocks = RENDER_BACKEND.getInteger(GL43.GL_MAX_VERTEX_SHADER_STORAGE_BLOCKS);
            context.gpuModelStorageBindings = RENDER_BACKEND.getInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS);
        }
        return context.gpuModelVertexStorageBlocks >= blocks && context.gpuModelStorageBindings >= bindings;
    }
}
