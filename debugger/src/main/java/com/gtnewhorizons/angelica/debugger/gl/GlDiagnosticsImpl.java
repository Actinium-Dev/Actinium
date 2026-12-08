package com.gtnewhorizons.angelica.debugger.gl;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.debugger.scene.CaptureGraphics;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.debug.GlDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.ffp.VAOManager;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Records submitted draw metadata and vertex evidence in the selected manual operation. */
public final class GlDiagnosticsImpl implements GlDiagnostics {
    private final CaptureSession capture;
    private final CaptureGraphics graphics;

    public GlDiagnosticsImpl(CaptureSession capture, CaptureGraphics graphics) {
        this.capture = Objects.requireNonNull(capture);
        this.graphics = Objects.requireNonNull(graphics);
    }

    @Override public boolean isEnabled() { return capture.wants(CaptureEvidence.STATE); }
    @Override public boolean shouldLogDrawDiagnostics() { return isEnabled(); }

    @Override
    public void logStreamingDraw(int drawMode, int flags, int vertexSize, int vertexCount, int byteCount, int firstVertex, boolean persistent, int vao, int bufferId, ByteBuffer packed) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("drawMode", drawMode);
            data.put("flags", flags);
            data.put("vertexSize", vertexSize);
            data.put("vertexCount", vertexCount);
            data.put("byteCount", byteCount);
            data.put("firstVertex", firstVertex);
            data.put("persistent", persistent);
            data.put("vao", vao);
            data.put("bufferId", bufferId);
            List<Map<String, ?>> samples = vertices(packed, flags, vertexSize, vertexCount);
            data.put("vertexSampleCount", samples.size());
            data.put("vertices", samples);
            data.put("attributes", attributes(null));
            data.put("attributeSource", "glsm");
            data.put("state", graphics.snapshot());
            capture.event(CaptureEvidence.STATE, "streaming_draw", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logQuadConversion(int firstVertex, int vertexCount, int eboId, int prevEbo, long indexOffset) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("firstVertex", firstVertex);
            data.put("vertexCount", vertexCount);
            data.put("eboId", eboId);
            data.put("prevEbo", prevEbo);
            data.put("indexOffset", indexOffset);
            data.put("state", graphics.snapshot());
            capture.event(CaptureEvidence.STATE, "quad_conversion", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logFfpPreDraw(int flags) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("flags", flags);
            capture.event(CaptureEvidence.STATE, "ffp_pre_draw", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logDrawArrays(String path, int mode, int first, int count) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("path", path);
            data.put("mode", mode);
            data.put("first", first);
            data.put("count", count);
            data.put("attributes", attributes(null));
            data.put("attributeSource", "glsm");
            data.put("state", graphics.snapshot());
            capture.event(CaptureEvidence.STATE, "draw_arrays", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logDrawElements(String path, int mode, int count, int type, long offset) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("path", path);
            data.put("mode", mode);
            data.put("count", count);
            data.put("type", type);
            data.put("offset", offset);
            data.put("attributes", attributes(null));
            data.put("attributeSource", "glsm");
            data.put("state", graphics.snapshot());
            capture.event(CaptureEvidence.STATE, "draw_elements", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logClientArrayUpload(int totalBytes, int capacity, int targetVbo, int savedVbo, int[] offsets) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("totalBytes", totalBytes);
            data.put("capacity", capacity);
            data.put("targetVbo", targetVbo);
            data.put("savedVbo", savedVbo);
            data.put("attributes", attributes(offsets));
            data.put("attributeSource", "glsm");
            capture.event(CaptureEvidence.STATE, "client_array_upload", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logBufferBuilderUpload(String format, int drawMode, int vertexFlags, int stride, int vertexCount, int byteCount, int vao, int vbo) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("format", format);
            data.put("drawMode", drawMode);
            data.put("vertexFlags", vertexFlags);
            data.put("stride", stride);
            data.put("vertexCount", vertexCount);
            data.put("byteCount", byteCount);
            data.put("vao", vao);
            data.put("vbo", vbo);
            capture.event(CaptureEvidence.STATE, "buffer_builder_upload", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logVertexBufferUpload(String format, int vertexFlags, int stride, int byteCount, int vbo, int vao) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("format", format);
            data.put("vertexFlags", vertexFlags);
            data.put("stride", stride);
            data.put("byteCount", byteCount);
            data.put("vbo", vbo);
            data.put("vao", vao);
            capture.event(CaptureEvidence.STATE, "vertex_buffer_upload", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logVertexBufferDraw(String format, int drawMode, int vertexFlags, int stride, int vertexCount, int vbo, int vao) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("format", format);
            data.put("drawMode", drawMode);
            data.put("vertexFlags", vertexFlags);
            data.put("stride", stride);
            data.put("vertexCount", vertexCount);
            data.put("vbo", vbo);
            data.put("vao", vao);
            data.put("state", graphics.snapshot());
            capture.event(CaptureEvidence.STATE, "vertex_buffer_draw", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    @Override
    public void logDrawOnActiveProgram(String path, int drawMode, int flags, int vertexCount, int program) {
        if (!isEnabled()) return;
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("path", path);
            data.put("drawMode", drawMode);
            data.put("flags", flags);
            data.put("vertexCount", vertexCount);
            data.put("program", program);
            data.put("attributes", attributes(null));
            data.put("attributeSource", "glsm");
            data.put("state", graphics.snapshot());
            capture.event(CaptureEvidence.STATE, "draw_on_active_program", data, CaptureStackSite.DETECTION);
        } catch (RuntimeException failure) { capture.failed(failure); }
    }

    private static List<Map<String, ?>> attributes(int[] offsets) {
        List<Map<String, ?>> values = new ArrayList<>();
        for (int index = 0; index < VAOManager.MAX_ATTRIBS; index++) {
            if (offsets != null && offsets[index] < 0) continue;
            VAOManager.Attrib attribute = GLStateManager.getVertexAttrib(index);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("index", index);
            data.put("enabled", attribute.enabled);
            data.put("size", attribute.size);
            data.put("type", attribute.type);
            data.put("normalized", attribute.normalized);
            data.put("integer", attribute.integer);
            data.put("divisor", attribute.divisor);
            data.put("genericPointer", attribute.genericPointer);
            data.put("stride", attribute.stride);
            data.put("offset", attribute.offset);
            data.put("buffer", attribute.vboId);
            if (offsets != null) {
                data.put("destination", offsets[index]);
                ByteBuffer pointer = attribute.clientPointer;
                data.put("clientBuffer", pointer == null ? null : Map.of("position", pointer.position(),
                    "limit", pointer.limit(), "remaining", pointer.remaining()));
            }
            values.add(data);
        }
        return values;
    }

    static List<Map<String, ?>> vertices(ByteBuffer buffer, int flags, int stride, int count) {
        if (buffer == null || count <= 0) return List.of();
        VertexFormat format = DefaultVertexFormat.ALL_FORMATS[flags];
        if (format == null || stride < format.getVertexSize()) {
            throw new IllegalArgumentException("Vertex stride does not match packed attributes");
        }
        ByteBuffer data = buffer.duplicate().order(ByteOrder.nativeOrder());
        List<Map<String, ?>> samples = new ArrayList<>();
        for (int index = 0; index < Math.min(count, 2); index++) {
            int offset = Math.addExact(data.position(), Math.multiplyExact(index, stride));
            if (offset > data.limit() - stride) throw new IllegalArgumentException("Packed vertex exceeds buffer limit");
            List<Map<String, ?>> elements = new ArrayList<>();
            int elementOffset = 0;
            for (VertexFormatElement element : format.getElements()) {
                if (element.getUsage() != VertexFormatElement.Usage.PADDING) {
                    List<Object> components = new ArrayList<>();
                    for (int component = 0; component < element.getCount(); component++) {
                        components.add(component(data, offset + elementOffset + component * element.getType().getSize(), element.getType()));
                    }
                    elements.add(Map.of("usage", element.getUsage().name(), "index", element.getIndex(),
                        "type", element.getType().name(), "offset", elementOffset, "components", components));
                }
                elementOffset += element.getByteSize();
            }
            samples.add(Map.of("index", index, "elements", elements));
        }
        return samples;
    }

    private static Object component(ByteBuffer data, int offset, VertexFormatElement.Type type) {
        return switch (type) {
            case FLOAT -> number(data.getFloat(offset));
            case BYTE -> (int) data.get(offset);
            case UBYTE -> Byte.toUnsignedInt(data.get(offset));
            case SHORT -> (int) data.getShort(offset);
            case USHORT -> Short.toUnsignedInt(data.getShort(offset));
            case INT -> data.getInt(offset);
            case UINT -> Integer.toUnsignedLong(data.getInt(offset));
        };
    }

    private static Object number(float value) { return Float.isFinite(value) ? value : Float.toString(value); }
}
