package com.dhj.actinium.compat.thaumicaugmentation;

import com.dhj.actinium.render.terrain.TileEntityGlStateGuard;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import org.lwjgl.opengl.GL13;

import java.util.function.IntConsumer;

/** Submits Thaumic Augmentation's shared FastTESR queue before the world lightmap is disabled. */
public final class ShaderTiles {
    private static IntConsumer pending;

    private ShaderTiles() {}

    /** The mod owns one queue for all tiles and cannot distinguish shadow submissions. */
    public static boolean enqueue(boolean shadow, IntConsumer draw) {
        if (shadow) return false;
        pending = draw;
        return true;
    }

    /** Actinium skips the vanilla damaged-block section where the mod normally draws its tiles. */
    public static void finishBlockEntityPass(int pass, boolean shadow) {
        if (pending == null || pass != 0 || shadow) return;
        IntConsumer draw = pending;
        pending = null;
        int program = GLSMPrograms.getActiveProgram();
        GLStateManager.beginForeignDraw();
        try {
            TileEntityGlStateGuard.push();
            try {
                GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
                draw.accept(pass);
            } finally {
                TileEntityGlStateGuard.pop();
                GLSMPrograms.glUseProgram(program);
            }
        } finally {
            GLStateManager.endForeignDraw();
        }
    }
}
