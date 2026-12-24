package com.gtnewhorizons.angelica.lwjgl3;

/** Exercises the ES clear path even on drivers that expose EXT_clear_texture. */
public final class GlesTextureClearFixture {
    private GlesTextureClearFixture() {}

    public static void clearThroughFramebuffer(int texture) {
        GlesTextureClear.clear(texture, 0);
    }
}
