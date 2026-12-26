package com.gtnewhorizons.angelica.lwjgl3;

import org.lwjgl.opengl.GL11C;

import java.nio.ByteBuffer;

/** Exercises the ES clear path even on drivers that expose EXT_clear_texture. */
public final class GlesTextureClearFixture {
    private GlesTextureClearFixture() {}

    public static void clearThroughFramebuffer(int texture) {
        GlesTextureClear.clear(texture, 0, 0, 0, null);
    }

    public static void clearRgbThroughFramebuffer(int texture, int type, ByteBuffer pixel) {
        GlesTextureClear.clear(texture, 0, GL11C.GL_RGB, type, pixel);
    }
}
