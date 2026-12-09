package com.dhj.actinium.debug.gl;

import com.gtnewhorizons.angelica.debugger.gl.GlStateAccess;
import com.gtnewhorizons.angelica.debugger.gl.PixelAccess;
import com.gtnewhorizons.angelica.debugger.shader.DiagnosticOutput;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.message.ParameterizedMessage;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.*;

/** Models independent framebuffer bindings, texture storage and CPU pixel destinations. */
final class PixelTestAccess implements PixelAccess, GlStateAccess {
    final Map<Integer, Integer> pack = new HashMap<>(Map.of(
        GL11.GL_PACK_ALIGNMENT, 8, GL11.GL_PACK_ROW_LENGTH, 19, GL11.GL_PACK_SKIP_ROWS, 3,
        GL11.GL_PACK_SKIP_PIXELS, 7, GL12.GL_PACK_IMAGE_HEIGHT, 23, GL12.GL_PACK_SKIP_IMAGES, 2,
        GL11.GL_PACK_SWAP_BYTES, 1, GL11.GL_PACK_LSB_FIRST, 1));
    final Map<Integer, Integer> readBuffers = new HashMap<>(Map.of(4, GL30.GL_COLOR_ATTACHMENT0 + 2, 0, GL11.GL_FRONT));
    final Map<Integer, Integer> drawBuffers = new HashMap<>(Map.of(9, GL30.GL_COLOR_ATTACHMENT0 + 3));
    final Map<Integer, Storage> textures = new HashMap<>(Map.of(
        21, new Storage(32, 16, false), 22, new Storage(64, 32, true), 23, new Storage(0, 0, false)));
    final Map<Integer, Map<Integer, Integer>> attachments = new HashMap<>();
    final Set<Integer> liveFramebuffers = new HashSet<>();
    final List<Read> reads = new ArrayList<>();
    int calls;
    int readFramebuffer = 4;
    int drawFramebuffer = 9;
    int texture = 6;
    int packBuffer = 12;
    int activeUnit = GL13.GL_TEXTURE0 + 5;
    int created;
    int deleted;
    int status = GL30.GL_FRAMEBUFFER_COMPLETE;
    int depthType = GL11.GL_TEXTURE;
    RuntimeException readFailure;
    RuntimeException textureFailure;
    RuntimeException packRestoreFailure;
    boolean available = true;
    int componentType = GL11.GL_FLOAT;
    @Override public List<Sampler> samplers(int program) { return List.of(); }
    @Override public boolean isAvailable() { return available; }
    @Override public int attachmentComponentType(int attachment) { return componentType; }
    @Override public int textureParameter(int level, int parameter) {
        int value = textureParameter(parameter);
        return parameter == GL11.GL_TEXTURE_WIDTH || parameter == GL11.GL_TEXTURE_HEIGHT ? Math.max(1, value >> level) : value;
    }
    @Override public void textureImage(int level, ByteBuffer pixels) {
        beforeRead(0, 0, GL11.GL_RGBA);
        for (int i = 0; i < pixels.capacity(); i++) pixels.put(i, (byte) (i % 4 == 3 ? 255 : i % 251));
    }
    @Override public void readIntegers(int x, int y, int type, IntBuffer target) {
        beforeRead(x, y, GL30.GL_RGBA_INTEGER);
        target.put(0, -1).put(1, Integer.MAX_VALUE).put(2, Integer.MIN_VALUE).put(3, 1);
    }

    record Storage(int width, int height, boolean depth) {}
    record Read(int framebuffer, int buffer, int x, int y, int format) {}
    record Event(Level level, String message, Throwable failure, Object[] arguments) {
        String formatted() { return new ParameterizedMessage(message, arguments).getFormattedMessage(); }
    }
    static final class Output implements DiagnosticOutput {
        final List<Event> events = new ArrayList<>();
        @Override
        public void log(Level level, String message, Throwable failure, Object... args) {
            events.add(new Event(level, message, failure, args.clone()));
        }
    }

    @Override
    public int integer(int parameter) {
        calls++;
        if (pack.containsKey(parameter)) return pack.get(parameter);
        return switch (parameter) {
            case GL30.GL_READ_FRAMEBUFFER_BINDING -> readFramebuffer;
            case GL30.GL_DRAW_FRAMEBUFFER_BINDING -> drawFramebuffer;
            case GL11.GL_READ_BUFFER -> readBuffers.getOrDefault(readFramebuffer, GL11.GL_NONE);
            case GL11.GL_DRAW_BUFFER -> drawBuffers.getOrDefault(drawFramebuffer, GL11.GL_NONE);
            case GL11.GL_TEXTURE_BINDING_2D -> texture;
            case GL21.GL_PIXEL_PACK_BUFFER_BINDING -> packBuffer;
            case GL13.GL_ACTIVE_TEXTURE -> activeUnit;
            default -> 0;
        };
    }
    @Override
    public void bindFramebuffer(int target, int framebuffer) {
        calls++;
        if (target == GL30.GL_READ_FRAMEBUFFER) readFramebuffer = framebuffer;
        else if (target == GL30.GL_DRAW_FRAMEBUFFER) drawFramebuffer = framebuffer;
        else fail("Probe must bind read and draw separately");
    }
    @Override
    public int createFramebuffer() {
        calls++;
        int framebuffer = 100 + ++created;
        liveFramebuffers.add(framebuffer);
        attachments.put(framebuffer, new HashMap<>());
        return framebuffer;
    }
    @Override
    public void deleteFramebuffer(int framebuffer) {
        calls++;
        assertTrue(liveFramebuffers.remove(framebuffer));
        attachments.remove(framebuffer);
        readBuffers.remove(framebuffer);
        drawBuffers.remove(framebuffer);
        if (readFramebuffer == framebuffer) readFramebuffer = 0;
        if (drawFramebuffer == framebuffer) drawFramebuffer = 0;
        deleted++;
    }
    @Override
    public void disableDrawOutputs() { calls++; drawBuffers.put(drawFramebuffer, GL11.GL_NONE); }
    @Override
    public void readBuffer(int buffer) { calls++; readBuffers.put(readFramebuffer, buffer); }
    @Override
    public void attach(int attachment, int texture) { calls++; attachments.get(readFramebuffer).put(attachment, texture); }
    @Override
    public int framebufferStatus() {
        calls++;
        Map<Integer, Integer> bound = attachments.get(readFramebuffer);
        assertNotNull(bound);
        int color = bound.getOrDefault(GL30.GL_COLOR_ATTACHMENT0, 0);
        int depth = bound.getOrDefault(GL30.GL_DEPTH_ATTACHMENT, 0);
        assertTrue((color == 0) != (depth == 0));
        assertEquals(GL11.GL_NONE, drawBuffers.get(readFramebuffer));
        assertEquals(depth == 0 ? GL30.GL_COLOR_ATTACHMENT0 : GL11.GL_NONE, readBuffers.get(readFramebuffer));
        return status;
    }
    @Override
    public int attachmentType(int attachment) {
        calls++;
        if (attachment >= GL30.GL_COLOR_ATTACHMENT0 && attachment < GL30.GL_COLOR_ATTACHMENT0 + 16) return GL11.GL_TEXTURE;
        assertEquals(readFramebuffer == 0 ? GL11.GL_DEPTH : GL30.GL_DEPTH_ATTACHMENT, attachment);
        return depthType;
    }
    @Override
    public void bindTexture(int texture) { calls++; this.texture = texture; }
    @Override
    public int textureParameter(int parameter) {
        calls++;
        if (textureFailure != null) throw textureFailure;
        Storage storage = textures.get(texture);
        return switch (parameter) {
            case GL11.GL_TEXTURE_WIDTH -> storage.width();
            case GL11.GL_TEXTURE_HEIGHT -> storage.height();
            case GL11.GL_TEXTURE_INTERNAL_FORMAT -> storage.depth() ? GL14.GL_DEPTH_COMPONENT24 : GL11.GL_RGBA8;
            case GL14.GL_TEXTURE_DEPTH_SIZE -> storage.depth() ? 24 : 0;
            default -> throw new AssertionError("Unexpected texture query: " + parameter);
        };
    }
    @Override
    public void pixelStore(int parameter, int value) {
        calls++;
        if (packRestoreFailure != null && parameter == GL11.GL_PACK_ALIGNMENT && value == 8) throw packRestoreFailure;
        pack.put(parameter, value);
    }
    @Override
    public void packBuffer(int buffer) { calls++; packBuffer = buffer; }

    private void beforeRead(int x, int y, int format) {
        assertEquals(9, drawFramebuffer);
        assertEquals(0, packBuffer);
        pack.forEach((key, value) -> assertEquals(key == GL11.GL_PACK_ALIGNMENT ? 1 : 0, value));
        reads.add(new Read(readFramebuffer, readBuffers.get(readFramebuffer), x, y, format));
        if (readFailure != null) throw readFailure;
    }
    @Override
    public void readFloats(int x, int y, int format, FloatBuffer target) {
        calls++;
        beforeRead(x, y, format);
        for (int i = 0; i < (format == GL11.GL_DEPTH_COMPONENT ? 1 : 4); i++) target.put(i, .25f + i);
    }
    @Override
    public int error() { calls++; return 0; }
    @Override
    public void integers(int parameter, IntBuffer values) {
        calls++;
        assertEquals(GL11.GL_VIEWPORT, parameter);
        values.put(0, 10).put(1, 20).put(2, 100).put(3, 80);
    }
    @Override
    public boolean bool(int parameter) { calls++; return true; }
    @Override
    public void booleans(int parameter, ByteBuffer values) { calls++; for (int i = 0; i < 4; i++) values.put(i, (byte) 1); }
    @Override
    public boolean enabled(int capability) { calls++; return true; }
    @Override
    public int uniformLocation(int program, String name) { calls++; return -1; }
    @Override
    public int uniformInt(int program, int location) { throw new AssertionError("Missing uniform queried"); }
    @Override
    public float uniformFloat(int program, int location) { throw new AssertionError("Missing uniform queried"); }
    @Override
    public void uniformFloats(int program, int location, FloatBuffer values) { throw new AssertionError("Missing uniform queried"); }
    @Override
    public void floats(int parameter, FloatBuffer values) { calls++; for (int i = 0; i < 16; i++) values.put(i, .5f); }
    @Override
    public int attributeLocation(int program, String name) { calls++; return -1; }
    @Override
    public int framebufferAttachment(int target, int attachment, int parameter) { calls++; return 0; }
    @Override
    public void activeTexture(int texture) { calls++; activeUnit = texture; }
}
