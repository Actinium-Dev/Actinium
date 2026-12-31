package net.coderbot.iris.samplers;

import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import net.coderbot.iris.gl.texture.GlTexture;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.shaderpack.texture.TextureFilteringData;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.util.function.IntSupplier;

/** Modern entity overlays store the remaining base color weight in alpha. */
public final class EntityOverlayTexture implements IntSupplier, AutoCloseable {
    private static final int SIZE = 16;
    private GlTexture texture;

    private static int alpha(int u, boolean hurt) {
        return hurt ? 178 : (int) ((1.0F - u / 15.0F * 0.75F) * 255.0F);
    }

    public static float opacity(int u, boolean hurt) {
        return 1.0F - alpha(u, hurt) / 255.0F;
    }

    @Override
    public int getAsInt() {
        if (texture == null) texture = upload();
        return texture.handle();
    }

    private static GlTexture upload() {
        byte[] pixels = new byte[SIZE * SIZE * 4];
        int i = 0;
        for (int v = 0; v < SIZE; v++) {
            boolean hurt = v < SIZE / 2;
            for (int u = 0; u < SIZE; u++) {
                pixels[i++] = (byte) 255;
                pixels[i++] = (byte) (hurt ? 0 : 255);
                pixels[i++] = (byte) (hurt ? 0 : 255);
                pixels[i++] = (byte) alpha(u, hurt);
            }
        }
        // Unit zero triggers albedo and PBR callbacks during program binding.
        int active = GLSMTextures.getActiveTextureUnitForServerState();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + IrisSamplers.LIGHTMAP_TEXTURE_UNIT);
        int previous = GLSMTextures.getBoundTextureForServerState();
        try {
            return new GlTexture(TextureType.TEXTURE_2D, SIZE, SIZE, 0, GL11.GL_RGBA8, GL11.GL_RGBA,
                GL11.GL_UNSIGNED_BYTE, pixels, new TextureFilteringData(false, true));
        } finally {
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previous);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + active);
        }
    }

    @Override
    public void close() {
        if (texture != null) texture.destroy();
    }
}
