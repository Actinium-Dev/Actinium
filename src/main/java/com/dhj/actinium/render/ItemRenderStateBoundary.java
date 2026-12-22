package com.dhj.actinium.render;

import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import net.minecraft.client.renderer.block.model.IBakedModel;
import org.lwjgl.opengl.GL11;

/**
 * Isolates item renderers that execute arbitrary fixed-function GL code from the shader pipeline.
 */
public final class ItemRenderStateBoundary {
    private ItemRenderStateBoundary() {
    }

    public static void draw(IBakedModel model, Runnable original) {
        if (!model.isBuiltInRenderer()) {
            original.run();
            return;
        }
        begin();
        try {
            original.run();
        } finally {
            end();
        }
    }

    /**
     * Saves the tracked GL state and defers shader-pipeline synchronization for a built-in renderer.
     */
    private static void begin() {
        GLSMAttribStack.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GLStateManager.beginForeignDraw();
    }

    /**
     * Restores the tracked GL state before allowing the shader pipeline to resynchronize.
     */
    private static void end() {
        try {
            GLSMAttribStack.glPopAttrib();
        } finally {
            GLStateManager.endForeignDraw();
        }
    }
}
