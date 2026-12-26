package com.dhj.actinium.render.world;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import net.minecraft.client.shader.Framebuffer;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;

final class ComparisonImages {
    private static final int[] PACK_PARAMETERS = {
            GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS
    };

    private ComparisonImages() {
    }

    /** The read and draw buffer selections belong to the FBO, outside the GLSM attribute stack. */
    static void drawView(Framebuffer main, Runnable draw) {
        try (var ignored = new WorldFramebufferState()) {
            int framebuffer = main.framebufferObject;
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            int read = RENDER_BACKEND.getInteger(GL11.GL_READ_BUFFER);
            IntBuffer buffers = BufferUtils.createIntBuffer(RENDER_BACKEND.getInteger(GL20.GL_MAX_DRAW_BUFFERS));
            for (int i = 0; i < buffers.capacity(); i++) {
                buffers.put(i, RENDER_BACKEND.getInteger(GL20.GL_DRAW_BUFFER0 + i));
            }
            try {
                GLSMPrograms.glUseProgram(0);
                WorldFramebuffer.bindNative(main, true);
                WorldFrameHistory.withIsolatedMatrices(draw);
            } finally {
                if (main.framebufferObject == framebuffer) {
                    GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
                    GLSMFramebuffer.glReadBuffer(read);
                    GLSMFramebuffer.glDrawBuffers(buffers);
                }
            }
        }
    }

    static BufferedImage capture(Framebuffer main) {
        int width = main.framebufferWidth;
        int height = main.framebufferHeight;
        if (main.framebufferObject <= 0 || width <= 0 || height <= 0
                || width > main.framebufferTextureWidth || height > main.framebufferTextureHeight) {
            throw new IllegalStateException("No native framebuffer available for comparison capture");
        }

        ByteBuffer rgba = memAlloc(Math.multiplyExact(Math.multiplyExact(width, height), 4));
        try {
            int previousReadFramebuffer = GLSMFramebuffer.getReadFramebuffer();
            try {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.framebufferObject);
                int previousReadBuffer = RENDER_BACKEND.getInteger(GL11.GL_READ_BUFFER);
                try {
                    GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
                    if (GLSMFramebuffer.glGetFramebufferAttachmentParameteri(GL30.GL_READ_FRAMEBUFFER,
                            GL30.GL_COLOR_ATTACHMENT0, GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) == GL11.GL_NONE
                            || GLSMFramebuffer.glCheckFramebufferStatus(GL30.GL_READ_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                        throw new IllegalStateException("Native framebuffer is incomplete for comparison capture");
                    }
                    readTightlyPacked(width, height, rgba);
                } finally {
                    GLSMFramebuffer.glReadBuffer(previousReadBuffer);
                }
            } finally {
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousReadFramebuffer);
            }

            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            int[] rgb = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
            for (int y = height - 1; y >= 0; y--) {
                int row = y * width;
                int offset = (height - 1 - y) * width * 4;
                for (int x = 0; x < width; x++, offset += 4) {
                    int red = Byte.toUnsignedInt(rgba.get(offset));
                    int green = Byte.toUnsignedInt(rgba.get(offset + 1));
                    int blue = Byte.toUnsignedInt(rgba.get(offset + 2));
                    rgb[row + x] = (red << 16) | (green << 8) | blue;
                }
            }
            return image;
        } finally {
            memFree(rgba);
        }
    }

    private static void readTightlyPacked(int width, int height, ByteBuffer rgba) {
        // Only the row layout applies to a two-dimensional read of unsigned bytes.
        int[] previousPack = new int[PACK_PARAMETERS.length];
        for (int i = 0; i < PACK_PARAMETERS.length; i++) {
            previousPack[i] = RENDER_BACKEND.getInteger(PACK_PARAMETERS[i]);
        }
        try {
            for (int parameter : PACK_PARAMETERS) {
                GLSMTextures.glPixelStorei(parameter, parameter == GL11.GL_PACK_ALIGNMENT ? 1 : 0);
            }
            GLSMFramebuffer.glReadPixels(0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
        } finally {
            for (int i = 0; i < PACK_PARAMETERS.length; i++) {
                GLSMTextures.glPixelStorei(PACK_PARAMETERS[i], previousPack[i]);
            }
        }
    }

    static Path save(Path screenshots, BufferedImage nativeImage, BufferedImage upscaled, BufferedImage shaded)
            throws IOException {
        Path directory = Files.createTempDirectory(Files.createDirectories(screenshots), "world-comparison-");
        Path nativeFile = directory.resolve("native.png");
        Path upscaledFile = directory.resolve("upscaled.png");
        Path shadedFile = directory.resolve("shaded.png");
        try {
            writePng(nativeFile, nativeImage);
            writePng(upscaledFile, upscaled);
            writePng(shadedFile, shaded);
            return directory;
        } catch (IOException | RuntimeException failure) {
            IOException error = new IOException("Failed to save world comparison in " + directory, failure);
            for (Path path : new Path[]{nativeFile, upscaledFile, shadedFile, directory}) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException | SecurityException cleanupFailure) {
                    error.addSuppressed(cleanupFailure);
                }
            }
            throw error;
        }
    }

    private static void writePng(Path path, BufferedImage image) throws IOException {
        try (OutputStream output = Files.newOutputStream(path)) {
            if (!ImageIO.write(image, "png", output)) {
                throw new IOException("PNG writer unavailable for " + path);
            }
        }
    }
}
