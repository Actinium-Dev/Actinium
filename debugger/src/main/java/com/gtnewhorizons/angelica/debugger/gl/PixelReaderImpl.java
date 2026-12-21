package com.gtnewhorizons.angelica.debugger.gl;

import com.gtnewhorizons.angelica.debugger.shader.DiagnosticOutput;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.apache.logging.log4j.Level;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

/** Owns each probe framebuffer only for the duration of a synchronous sampling call. */
public final class PixelReaderImpl implements PixelReader {
    private static final int[] PACK_PARAMETERS = {GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH,
        GL11.GL_PACK_SKIP_ROWS, GL11.GL_PACK_SKIP_PIXELS, GL12.GL_PACK_IMAGE_HEIGHT,
        GL12.GL_PACK_SKIP_IMAGES, GL11.GL_PACK_SWAP_BYTES, GL11.GL_PACK_LSB_FIRST};
    private final PixelAccess gl;
    private final DiagnosticOutput output;

    public PixelReaderImpl(PixelAccess gl, DiagnosticOutput output) {
        this.gl = Objects.requireNonNull(gl);
        this.output = Objects.requireNonNull(output);
    }

    @Override
    public PixelReadSession open() { return new SessionImpl(); }
    @Override
    public boolean isAvailable() { return gl.isAvailable(); }

    private final class SessionImpl implements PixelReadSession {
        private final int readFramebuffer = gl.integer(GL30.GL_READ_FRAMEBUFFER_BINDING);
        private final int drawFramebuffer = gl.integer(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        private final int readBuffer = gl.integer(GL11.GL_READ_BUFFER);
        private final int textureBinding = gl.integer(GL11.GL_TEXTURE_BINDING_2D);
        private final int packBuffer = gl.integer(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        private final int[] packValues = new int[PACK_PARAMETERS.length];
        private final FloatBuffer floats = BufferUtils.createFloatBuffer(4);
        private final IntBuffer integers = BufferUtils.createIntBuffer(4);
        private final Map<Integer, Texture> textures = new HashMap<>();
        private int selectedReadBuffer = readBuffer;
        private int selectedFramebuffer = readFramebuffer;
        private Integer drawReadBuffer;
        private int framebuffer;
        private boolean packPrepared;
        private boolean closed;

        SessionImpl() {
            for (int i = 0; i < packValues.length; i++) packValues[i] = gl.integer(PACK_PARAMETERS[i]);
        }

        @Override
        public Image image(int texture, int level) {
            requireOpen();
            if (texture <= 0 || level < 0) throw new IllegalArgumentException("Invalid texture image request");
            try {
                gl.bindTexture(texture);
                int width = gl.textureParameter(level, GL11.GL_TEXTURE_WIDTH);
                int height = gl.textureParameter(level, GL11.GL_TEXTURE_HEIGHT);
                if (width <= 0 || height <= 0) throw new IllegalStateException("Texture image has no storage: " + texture + ":" + level);
                byte[] rgba = new byte[Math.multiplyExact(Math.multiplyExact(width, height), 4)];
                ByteBuffer pixels = memAlloc(rgba.length);
                try {
                    preparePack();
                    gl.textureImage(level, pixels);
                    pixels.get(rgba);
                } finally { memFree(pixels); }
                return new Image(width, height, rgba);
            } finally {
                gl.bindTexture(textureBinding);
            }
        }

        @Override
        public void selectDrawFramebuffer() {
            requireOpen();
            gl.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, drawFramebuffer);
            if (drawReadBuffer == null) drawReadBuffer = gl.integer(GL11.GL_READ_BUFFER);
            selectedFramebuffer = drawFramebuffer;
            selectedReadBuffer = drawReadBuffer;
        }

        @Override
        public boolean hasColorAttachment(int attachment) {
            requireOpen();
            if (attachment < 0) throw new IllegalArgumentException("Negative color attachment");
            bindOriginalRead();
            if (selectedFramebuffer == 0) return selectedReadBuffer != GL11.GL_NONE;
            return gl.attachmentType(GL30.GL_COLOR_ATTACHMENT0 + attachment) != GL11.GL_NONE;
        }

        @Override
        public Texture texture(int texture) {
            requireOpen();
            if (texture <= 0) return null;
            if (textures.containsKey(texture)) return textures.get(texture);
            try {
                gl.bindTexture(texture);
                int width = gl.textureParameter(GL11.GL_TEXTURE_WIDTH);
                int height = gl.textureParameter(GL11.GL_TEXTURE_HEIGHT);
                Texture result = width <= 0 || height <= 0 ? null
                    : new Texture(texture, width, height, gl.textureParameter(GL11.GL_TEXTURE_INTERNAL_FORMAT),
                        gl.textureParameter(GL14.GL_TEXTURE_DEPTH_SIZE) > 0);
                textures.put(texture, result);
                return result;
            } finally {
                gl.bindTexture(textureBinding);
            }
        }

        @Override
        public double[] color(Texture texture, int x, int y) {
            requireOpen();
            if (texture == null || !attach(texture)) return null;
            if (texture.depth()) {
                float depth = readFloats(clamp(x, texture.width()), clamp(y, texture.height()), GL11.GL_DEPTH_COMPONENT)[0];
                return new double[]{depth, depth, depth, 1};
            }
            return readColor(clamp(x, texture.width()), clamp(y, texture.height()), GL30.GL_COLOR_ATTACHMENT0);
        }

        @Override
        public Float depth(Texture texture, int x, int y) {
            requireOpen();
            if (texture == null) return null;
            if (!texture.depth()) throw new IllegalArgumentException("Texture has no depth storage: " + texture.id());
            if (!attach(texture)) return null;
            return readFloats(clamp(x, texture.width()), clamp(y, texture.height()), GL11.GL_DEPTH_COMPONENT)[0];
        }

        private boolean attach(Texture texture) {
            if (framebuffer == 0) {
                framebuffer = gl.createFramebuffer();
                if (framebuffer == 0) throw new IllegalStateException("Could not allocate pixel probe framebuffer");
                try {
                    gl.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, framebuffer);
                    gl.disableDrawOutputs();
                } finally {
                    gl.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer);
                }
            }
            gl.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, framebuffer);
            gl.attach(GL30.GL_COLOR_ATTACHMENT0, texture.depth() ? 0 : texture.id());
            gl.attach(GL30.GL_DEPTH_ATTACHMENT, texture.depth() ? texture.id() : 0);
            gl.readBuffer(texture.depth() ? GL11.GL_NONE : GL30.GL_COLOR_ATTACHMENT0);
            int status = gl.framebufferStatus();
            if (status == GL30.GL_FRAMEBUFFER_COMPLETE) return true;
            output.log(Level.WARN, "pixel-probe unavailable texture={} framebufferStatus=0x{}", null,
                texture.id(), Integer.toHexString(status));
            return false;
        }

        @Override
        public void selectAttachment(int attachment) {
            requireOpen();
            if (attachment < 0) throw new IllegalArgumentException("Negative color attachment");
            if (selectedFramebuffer != 0) selectedReadBuffer = GL30.GL_COLOR_ATTACHMENT0 + attachment;
            bindOriginalRead();
        }

        private void bindOriginalRead() {
            gl.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, selectedFramebuffer);
            gl.readBuffer(selectedReadBuffer);
        }

        @Override
        public double[] currentColor(int x, int y) {
            requireOpen();
            bindOriginalRead();
            if (selectedReadBuffer == GL11.GL_NONE) return null;
            int attachment = selectedReadBuffer;
            if (selectedFramebuffer == 0) {
                attachment = switch (selectedReadBuffer) {
                    case GL11.GL_FRONT, GL11.GL_LEFT -> GL11.GL_FRONT_LEFT;
                    case GL11.GL_BACK -> GL11.GL_BACK_LEFT;
                    case GL11.GL_RIGHT -> GL11.GL_FRONT_RIGHT;
                    default -> selectedReadBuffer;
                };
            }
            return readColor(x, y, attachment);
        }

        private double[] readColor(int x, int y, int attachment) {
            int type = gl.attachmentComponentType(attachment);
            double[] result = new double[4];
            if (type == GL11.GL_INT || type == GL11.GL_UNSIGNED_INT) {
                preparePack();
                integers.clear();
                gl.readIntegers(x, y, type, integers);
                for (int i = 0; i < result.length; i++) {
                    result[i] = type == GL11.GL_UNSIGNED_INT ? Integer.toUnsignedLong(integers.get(i)) : integers.get(i);
                }
            } else {
                float[] values = readFloats(x, y, GL11.GL_RGBA);
                for (int i = 0; i < result.length; i++) result[i] = values[i];
            }
            return result;
        }

        @Override
        public Float currentDepth(int x, int y) {
            requireOpen();
            bindOriginalRead();
            int attachment = selectedFramebuffer == 0 ? GL11.GL_DEPTH : GL30.GL_DEPTH_ATTACHMENT;
            if (gl.attachmentType(attachment) == GL11.GL_NONE) return null;
            return readFloats(x, y, GL11.GL_DEPTH_COMPONENT)[0];
        }

        private float[] readFloats(int x, int y, int format) {
            preparePack();
            floats.clear();
            gl.readFloats(x, y, format, floats);
            if (format == GL11.GL_DEPTH_COMPONENT) return new float[]{floats.get(0)};
            return new float[]{floats.get(0), floats.get(1), floats.get(2), floats.get(3)};
        }

        private void preparePack() {
            if (packPrepared) return;
            packPrepared = true;
            gl.packBuffer(0);
            for (int parameter : PACK_PARAMETERS) gl.pixelStore(parameter, parameter == GL11.GL_PACK_ALIGNMENT ? 1 : 0);
        }

        private void requireOpen() {
            if (closed) throw new IllegalStateException("Pixel probe session is closed");
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            RuntimeException failure = null;
            if (framebuffer != 0) failure = restore(failure, () -> gl.deleteFramebuffer(framebuffer));
            if (drawReadBuffer != null) {
                failure = restore(failure, () -> gl.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, drawFramebuffer));
                failure = restore(failure, () -> gl.readBuffer(drawReadBuffer));
            }
            failure = restore(failure, () -> gl.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, readFramebuffer));
            failure = restore(failure, () -> gl.readBuffer(readBuffer));
            failure = restore(failure, () -> gl.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, drawFramebuffer));
            failure = restore(failure, () -> gl.bindTexture(textureBinding));
            for (int i = 0; i < packValues.length; i++) {
                int index = i;
                failure = restore(failure, () -> gl.pixelStore(PACK_PARAMETERS[index], packValues[index]));
            }
            failure = restore(failure, () -> gl.packBuffer(packBuffer));
            if (failure != null) throw failure;
        }
    }

    private static RuntimeException restore(RuntimeException previous, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException failure) {
            if (previous == null) return failure;
            if (previous != failure) previous.addSuppressed(failure);
        }
        return previous;
    }

    private static int clamp(int coordinate, int size) { return Math.max(0, Math.min(coordinate, size - 1)); }
}
