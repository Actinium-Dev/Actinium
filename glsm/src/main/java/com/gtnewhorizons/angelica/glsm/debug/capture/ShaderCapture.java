package com.gtnewhorizons.angelica.glsm.debug.capture;

import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.Map;
import java.util.function.Supplier;

/** Associates compiled shader representations with the manual resource capture. */
public final class ShaderCapture {
    private ShaderCapture() {}

    /** Records each compilation result, including repeated inputs and transformations. */
    public static void source(String name, String phase, Supplier<Map<String, ?>> data) {
        if (!RenderCaptures.accepts(CaptureEvidence.RESOURCES)) return;
        CaptureContext parent = RenderCaptures.context();
        try (CaptureScope ignored = RenderCaptures.open(new RenderSubject(RenderSubject.Kind.RESOURCE,
                Map.of("name", name, "type", "shader")), phase, parent == null ? 0 : parent.graphicsContextId(), false)) {
            RenderCaptures.event(CaptureEvidence.RESOURCES, "shader_source", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) {
            RenderCaptures.failed(failure);
        }
    }

    /** Copies binary output without consuming the compiler buffer. */
    public static void binary(String name, String format, ByteBuffer data) {
        source(name, "cross_compile", () -> {
            ByteBuffer copy = data.duplicate();
            byte[] bytes = new byte[copy.remaining()];
            copy.get(bytes);
            return Map.of("format", format, "encoding", "base64", "size", bytes.length,
                "data", Base64.getEncoder().encodeToString(bytes));
        });
    }
}
