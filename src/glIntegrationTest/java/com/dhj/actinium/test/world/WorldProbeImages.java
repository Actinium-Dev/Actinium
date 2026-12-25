package com.dhj.actinium.test.world;

import com.dhj.actinium.api.render.world.RenderSize;
import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

/** Captures borrowed GL textures during their provider callbacks, before the host can reuse them. */
final class WorldProbeImages implements AutoCloseable {
    private static final int ROWS_PER_READ = 128;
    private static final int[] PACK = {
        GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS,
        GL12.GL_PACK_IMAGE_HEIGHT, GL12.GL_PACK_SKIP_IMAGES, GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST
    };

    private final Path directory;
    private final int[] previousPack = new int[PACK.length];
    private int framebuffer;
    private ByteBuffer pixels;

    WorldProbeImages(Path directory) {
        this.directory = directory;
        framebuffer = GLSMFramebuffer.glGenFramebuffers();
    }

    void color(String name, int texture, RenderSize size, boolean premultiplied) throws IOException {
        capture(name, texture, size, GL11.GL_RGBA, premultiplied);
    }

    void mask(String name, int texture, RenderSize size) throws IOException {
        capture(name, texture, size, GL11.GL_RED, false);
    }

    void motion(String name, int texture, RenderSize size) throws IOException {
        capture(name, texture, size, GL30.GL_RG, false);
    }

    private void capture(String name, int texture, RenderSize size, int format, boolean premultiplied) throws IOException {
        if (framebuffer == 0) throw new IllegalStateException("The image capture has closed");
        if (!GLSMTextures.glIsTexture(texture)) throw new IllegalArgumentException("Missing probe texture for " + name);
        int type = premultiplied ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage image = new BufferedImage(size.width(), size.height(), type);
        int previous = GLSMFramebuffer.getReadFramebuffer();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
        try {
            attach(texture);
            int status = GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER);
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Incomplete probe framebuffer for " + name + ": 0x" + Integer.toHexString(status));
            }
            read(image, format, premultiplied);
        } finally {
            try {
                attach(0);
            } finally {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previous);
            }
        }
        if (!ImageIO.write(image, "png", directory.resolve(name + ".png").toFile())) {
            throw new IOException("No PNG writer for " + name);
        }
    }

    private static void attach(int texture) {
        GLSMFramebuffer.glFramebufferTexture2D(GL30.GL_READ_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
            GL11.GL_TEXTURE_2D, texture, 0);
    }

    private void read(BufferedImage image, int format, boolean premultiplied) {
        int width = image.getWidth();
        int height = image.getHeight();
        int[] target = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        int bytes = format == GL30.GL_RG ? 2 * Float.BYTES : format == GL11.GL_RGBA ? 4 : 1;
        int capacity = Math.multiplyExact(Math.multiplyExact(width, bytes), Math.min(ROWS_PER_READ, height));
        if (pixels == null || pixels.capacity() < capacity) {
            pixels = MemoryUtilities.memRealloc(pixels, capacity).order(ByteOrder.nativeOrder());
        }

        // Read the driver state directly so a native addon's pack settings never become CPU buffer offsets.
        for (int i = 0; i < PACK.length; i++) previousPack[i] = RENDER_BACKEND.getInteger(PACK[i]);
        int pbo = RENDER_BACKEND.getInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        int clamp = RENDER_BACKEND.getInteger(GL30.GL_CLAMP_READ_COLOR);
        try {
            RENDER_BACKEND.bindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            for (int parameter : PACK) RENDER_BACKEND.pixelStorei(parameter, parameter == GL11.GL_PACK_ALIGNMENT ? 1 : 0);
            if (format == GL30.GL_RG) GL30.glClampColor(GL30.GL_CLAMP_READ_COLOR, GL11.GL_FALSE);
            int type = format == GL30.GL_RG ? GL11.GL_FLOAT : GL11.GL_UNSIGNED_BYTE;
            for (int y = 0; y < height; y += ROWS_PER_READ) {
                int rows = Math.min(ROWS_PER_READ, height - y);
                pixels.clear();
                RENDER_BACKEND.readPixels(0, y, width, rows, format, type, pixels);
                for (int row = 0; row < rows; row++) {
                    int start = (height - y - row - 1) * width;
                    for (int i = start; i < start + width; i++) target[i] = pixel(format, premultiplied);
                }
            }
        } finally {
            if (format == GL30.GL_RG) GL30.glClampColor(GL30.GL_CLAMP_READ_COLOR, clamp);
            for (int i = 0; i < PACK.length; i++) RENDER_BACKEND.pixelStorei(PACK[i], previousPack[i]);
            RENDER_BACKEND.bindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pbo);
        }
    }

    private int pixel(int format, boolean premultiplied) {
        if (format == GL30.GL_RG) {
            return velocity(pixels.getFloat()) << 16 | velocity(pixels.getFloat()) << 8 | 128;
        }
        int red = pixels.get() & 255;
        if (format == GL11.GL_RED) return red * 0x010101;
        int green = pixels.get() & 255;
        int blue = pixels.get() & 255;
        int alpha = pixels.get() & 255;
        if (!premultiplied) return red << 16 | green << 8 | blue;
        if (alpha == 0) return 0;
        return alpha << 24 | straight(red, alpha) << 16 | straight(green, alpha) << 8 | straight(blue, alpha);
    }

    private static int straight(int channel, int alpha) {
        return Math.min(255, (channel * 255 + alpha / 2) / alpha);
    }

    private static int velocity(float value) {
        return Math.max(0, Math.min(255, Math.round(128 + 8 * value)));
    }

    @Override
    public void close() {
        if (framebuffer == 0) return;
        GLSMFramebuffer.glDeleteFramebuffers(framebuffer);
        framebuffer = 0;
        MemoryUtilities.memFree(pixels);
        pixels = null;
    }
}
