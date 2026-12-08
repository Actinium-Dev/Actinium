package com.dhj.actinium.debug.scene;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizons.angelica.client.font.FontRenderCapture;
import com.gtnewhorizons.angelica.debugger.gl.GlDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.scene.BackendCaptureGraphicsImpl;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureStatus;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.debug.GlDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAddress0;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.*;

class DrawCaptureGLTest extends GLStateManagerIntegrationFixture {
    @TempDir Path directory;

    @Test void capturesPackedVerticesAttributesAndRepeatedEventsWithoutChangingInput() throws Exception {
        installDefaultGlsmConfig();
        Object identity = new Object();
        GLStateManager.bindDisplayContext(identity, context);
        GLStateManager.recreateDefaultVertexArray();
        GLStateManager.markSplashComplete("DrawCaptureGLTest");
        var format = DefaultVertexFormat.POSITION_COLOR_TEXTURE_LIGHT_NORMAL;
        ByteBuffer packed = memAlloc(8 + format.getVertexSize() * 2);
        try (CaptureSession session = CaptureSession.create(directory)) {
            RenderCaptures.install(session);
            session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.PASS, "name=selected"),
                EnumSet.of(CaptureEvidence.STATE)));
            GlDiagnostics diagnostics = new GlDiagnosticsImpl(session, new BackendCaptureGraphicsImpl());
            assertTrue(session.request(CaptureSession.Mode.CONTINUOUS));
            session.beginFrame(1, Map::of);
            try (CaptureScope ignored = pass(session, "other")) {
                diagnostics.logStreamingDraw(0, -1, -1, 2, 0, 0, false, 0, 0, packed);
                FontRenderCapture.event("unselected", () -> { fail("Unselected metadata evaluated"); return Map.of(); });
            }
            int[] vertex = {Float.floatToRawIntBits(1.25f), Float.floatToRawIntBits(-2f), Float.floatToRawIntBits(3.5f),
                Float.floatToRawIntBits(.25f), Float.floatToRawIntBits(.75f), 0xFFFFFFFF, 0x007F00FF, 0x00F000A0};
            format.writeToBuffer0(memAddress0(packed) + 8, vertex, 8);
            vertex[0] = Float.floatToRawIntBits(Float.NaN);
            format.writeToBuffer0(memAddress0(packed) + 8 + format.getVertexSize(), vertex, 8);
            packed.position(8).order(ByteOrder.BIG_ENDIAN);
            try (CaptureScope ignored = pass(session, "selected")) {
                diagnostics.logStreamingDraw(GL11.GL_TRIANGLES, format.getVertexFlags(), format.getVertexSize(), 2,
                    format.getVertexSize() * 2, 0, false, 0, 0, packed);
                for (int i = 0; i < 1200; i++) {
                    diagnostics.logFfpPreDraw(format.getVertexFlags());
                    FontRenderCapture.color(false, -1, -1);
                }
            }
            assertEquals(8, packed.position());
            assertEquals(packed.capacity(), packed.limit());
            assertEquals(ByteOrder.BIG_ENDIAN, packed.order());
            session.stop("manual");
            session.endFrame(true);
            assertEquals(CaptureStatus.State.COMPLETE, session.status().state());
            List<JsonObject> records = records(session);
            JsonObject draw = events(records, "streaming_draw").getFirst().getAsJsonObject("data");
            assertEquals(2, draw.get("vertexSampleCount").getAsInt());
            assertEquals(16, draw.getAsJsonArray("attributes").size());
            JsonObject attribute = draw.getAsJsonArray("attributes").get(0).getAsJsonObject();
            assertTrue(attribute.has("integer") && attribute.has("divisor") && attribute.has("genericPointer"));
            var elements = draw.getAsJsonArray("vertices").get(0).getAsJsonObject().getAsJsonArray("elements");
            assertEquals(JsonParser.parseString("[1.25,-2.0,3.5]"), elements.get(0).getAsJsonObject().get("components"));
            assertEquals(JsonParser.parseString("[255,255,255,255]"), elements.get(1).getAsJsonObject().get("components"));
            assertEquals(JsonParser.parseString("[0.25,0.75]"), elements.get(2).getAsJsonObject().get("components"));
            assertEquals(JsonParser.parseString("[160,240]"), elements.get(3).getAsJsonObject().get("components"));
            assertEquals(JsonParser.parseString("[-1,0,127]"), elements.get(4).getAsJsonObject().get("components"));
            assertEquals("NaN", draw.getAsJsonArray("vertices").get(1).getAsJsonObject().getAsJsonArray("elements")
                .get(0).getAsJsonObject().getAsJsonArray("components").get(0).getAsString());
            assertEquals(1200, events(records, "ffp_pre_draw").size());
            assertEquals(1200, events(records, "font_color").size());
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            assertTrue(session.request(CaptureSession.Mode.CONTINUOUS));
            session.beginFrame(2, Map::of);
            try (CaptureScope ignored = pass(session, "selected")) {
                packed.limit(10);
                diagnostics.logStreamingDraw(GL11.GL_TRIANGLES, format.getVertexFlags(), format.getVertexSize(), 2,
                    0, 0, false, 0, 0, packed);
                assertEquals(CaptureStatus.State.FAILED, session.status().state());
            }
            session.endFrame(true);
            assertTrue(session.request(CaptureSession.Mode.CONTINUOUS));
            session.beginFrame(3, Map::of);
            try (CaptureScope ignored = pass(session, "selected")) {
                FontRenderCapture.event("failed_font_query", () -> { throw new IllegalStateException("query failed"); });
                assertEquals(CaptureStatus.State.FAILED, session.status().state());
            }
            session.endFrame(true);
        } finally {
            memFree(packed);
            GLStateManager.retireDisplayContext(identity);
        }
    }

    private static CaptureScope pass(CaptureSession session, String name) {
        return session.open(new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", name)), "draw", 1, false);
    }

    private static List<JsonObject> records(CaptureSession session) throws Exception {
        return Files.readAllLines(session.status().file()).stream().map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
    }

    private static List<JsonObject> events(List<JsonObject> records, String type) {
        return records.stream().filter(record -> type.equals(record.get("type").getAsString())).toList();
    }
}
