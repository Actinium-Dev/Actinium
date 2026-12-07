package com.gtnewhorizons.angelica.debugger.gl;

import com.gtnewhorizons.angelica.debugger.gl.PixelReadSession.Image;
import com.gtnewhorizons.angelica.debugger.gl.PixelReadSession.Texture;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResourceAction;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL20;

/** Writes scoped pixel data and atlas images through the manual capture lifecycle. */
public final class RenderPixelDiagnosticsImpl implements RenderPixelDiagnostics {
    private final CaptureSession capture;
    private final PixelAccess gl;
    private final PixelReader reader;
    private final AtomicLong nextImage = new AtomicLong();

    public RenderPixelDiagnosticsImpl(CaptureSession capture, PixelAccess gl, PixelReader reader) {
        this.capture = Objects.requireNonNull(capture);
        this.gl = Objects.requireNonNull(gl);
        this.reader = Objects.requireNonNull(reader);
    }

    @Override public boolean isEnabled() { return capture.wants(CaptureEvidence.PIXELS); }

    private boolean available(String label) {
        if (!isEnabled()) return false;
        if (reader.isAvailable()) return true;
        emit("pixels_unavailable", Map.of("label", label, "reason", "backend_readback_unavailable"));
        return false;
    }

    @Override
    public void captureFramebuffer(String label, int colorAttachments) {
        if (!isEnabled()) return;
        try {
            if (!available(label)) return;
            IntBuffer viewport = BufferUtils.createIntBuffer(4);
            gl.integers(GL11.GL_VIEWPORT, viewport);
            int width = viewport.get(2), height = viewport.get(3);
            if (width <= 0 || height <= 0) {
                emit("pixels_unavailable", Map.of("label", label, "reason", "empty_viewport"));
                return;
            }
            int framebuffer = gl.integer(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            List<Map<String, ?>> colors = new ArrayList<>();
            List<Map<String, ?>> depth = new ArrayList<>();
            try (PixelReadSession sample = reader.open()) {
                sample.selectDrawFramebuffer();
                int count = framebuffer == 0 ? Math.min(1, colorAttachments) : colorAttachments;
                for (int attachment = 0; attachment < count; attachment++) {
                    if (!sample.hasColorAttachment(attachment)) continue;
                    sample.selectAttachment(attachment);
                    List<Map<String, ?>> points = new ArrayList<>();
                    for (int[] point : points(width, height)) {
                        int x = viewport.get(0) + point[0], y = viewport.get(1) + point[1];
                        points.add(pixel(x, y, sample.currentColor(x, y)));
                    }
                    colors.add(Map.of("attachment", attachment, "samples", points));
                }
                for (int[] point : points(width, height)) {
                    int x = viewport.get(0) + point[0], y = viewport.get(1) + point[1];
                    Float value = sample.currentDepth(x, y);
                    if (value == null) break;
                    depth.add(Map.of("x", x, "y", y, "value", number(value)));
                }
            }
            emit("framebuffer_pixels", Map.of("label", label, "framebuffer", framebuffer,
                "resourceId", resource("framebuffer", framebuffer),
                "viewport", List.of(viewport.get(0), viewport.get(1), width, height),
                "color", colors, "depth", depth));
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void captureTextures(String label, Map<String, Integer> textures) {
        if (!isEnabled()) return;
        try {
            if (!available(label)) return;
            Map<Integer, List<String>> aliases = new LinkedHashMap<>();
            textures.forEach((name, id) -> aliases.computeIfAbsent(id, ignored -> new ArrayList<>()).add(name));
            try (PixelReadSession sample = reader.open()) {
                for (var entry : aliases.entrySet()) {
                    int id = entry.getKey();
                    Texture texture = sample.texture(id);
                    Map<String, Object> data = new LinkedHashMap<>();
                    data.put("label", label);
                    data.put("names", List.copyOf(entry.getValue()));
                    data.put("texture", id);
                    data.put("resourceId", resource("texture", id));
                    data.put("level", 0);
                    data.put("available", texture != null);
                    if (texture != null) {
                        data.put("width", texture.width());
                        data.put("height", texture.height());
                        data.put("internalFormat", texture.internalFormat());
                        data.put("depth", texture.depth());
                        List<Map<String, ?>> values = new ArrayList<>();
                        for (int[] point : points(texture.width(), texture.height())) {
                            if (texture.depth()) {
                                Float value = sample.depth(texture, point[0], point[1]);
                                values.add(pixel(point[0], point[1], value == null ? null : new double[]{value}));
                            } else values.add(pixel(point[0], point[1], sample.color(texture, point[0], point[1])));
                        }
                        data.put("samples", values);
                    }
                    emit("texture_pixels", data);
                }
            }
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void capturePass(String label, Map<String, Integer> targets) {
        if (!isEnabled()) return;
        try {
            if (!available(label)) return;
            int program = gl.integer(GL20.GL_CURRENT_PROGRAM);
            List<PixelAccess.Sampler> samplers = gl.samplers(program);
            Map<String, Integer> textures = new LinkedHashMap<>(targets);
            List<Map<String, ?>> bindings = new ArrayList<>();
            for (PixelAccess.Sampler sampler : samplers) {
                textures.put("sampler:" + sampler.name(), sampler.texture());
                bindings.add(Map.of("name", sampler.name(), "type", sampler.type(), "unit", sampler.unit(), "texture", sampler.texture()));
            }
            emit("sampler_bindings", Map.of("label", label, "program", program, "samplers", bindings));
            captureTextures(label, textures);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void exportTexture(String name, int texture, int levels, long graphicsContext) {
        if (!capture.accepts(CaptureEvidence.PIXELS)) return;
        try (CaptureScope ignored = capture.open(new RenderSubject(RenderSubject.Kind.RESOURCE,
                Map.of("name", name, "type", "atlas")), "atlas_image", graphicsContext, false)) {
            if (!available(name)) return;
            Path recording = capture.status().file();
            Path directory = recording.resolveSibling(recording.getFileName() + ".images");
            Files.createDirectories(directory);
            long imageId = nextImage.incrementAndGet();
            try (PixelReadSession sample = reader.open()) {
                for (int level = 0; level < levels; level++) {
                    Image image = sample.image(texture, level);
                    Path file = directory.resolve(imageId + "-" + level + ".png");
                    BufferedImage bitmap = new BufferedImage(image.width(), image.height(), BufferedImage.TYPE_INT_ARGB);
                    byte[] rgba = image.rgba();
                    for (int y = 0; y < image.height(); y++) {
                        for (int x = 0; x < image.width(); x++) {
                            int offset = (y * image.width() + x) * 4;
                            int color = Byte.toUnsignedInt(rgba[offset + 3]) << 24
                                | Byte.toUnsignedInt(rgba[offset]) << 16
                                | Byte.toUnsignedInt(rgba[offset + 1]) << 8 | Byte.toUnsignedInt(rgba[offset + 2]);
                            bitmap.setRGB(x, image.height() - 1 - y, color);
                        }
                    }
                    if (!ImageIO.write(bitmap, "png", file.toFile())) throw new IOException("PNG writer unavailable");
                    emit("texture_image", Map.of("name", name, "texture", texture, "resourceId", resource("texture", texture),
                        "level", level, "width", image.width(), "height", image.height(),
                        "file", recording.getParent().relativize(file).toString().replace((char) 92, (char) 47),
                        "imageOrigin", "top_left"));
                }
            }
        } catch (IOException failure) { capture.failed(new UncheckedIOException(failure));
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    private long resource(String type, int name) {
        if (name <= 0) return 0;
        CaptureContext context = capture.context();
        return capture.resource(context.graphicsContextId(), type, name, CaptureResourceAction.OBSERVE, Map.of());
    }

    private void emit(String type, Map<String, ?> data) {
        capture.event(CaptureEvidence.PIXELS, type, data, CaptureStackSite.DETECTION);
    }

    private static int[][] points(int width, int height) {
        return new int[][] {{width / 2, height / 2}, {width / 4, height / 4},
            {width * 3 / 4, height / 4}, {width / 4, height * 3 / 4}, {width * 3 / 4, height * 3 / 4}};
    }

    private static Map<String, ?> pixel(int x, int y, double[] values) {
        if (values == null) return Map.of("x", x, "y", y, "available", false);
        List<Object> components = new ArrayList<>();
        for (double value : values) components.add(number(value));
        return Map.of("x", x, "y", y, "value", components);
    }

    private static Object number(double value) { return Double.isFinite(value) ? value : Double.toString(value); }
}
