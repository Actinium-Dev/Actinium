package com.dhj.actinium.debug.scene;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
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
import com.gtnewhorizons.angelica.glsm.debug.capture.ShaderCapture;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.StateSyncVerifier;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.SdlDrawCapture;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Base64;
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
        ContextState sdl = new ContextState();
        SdlDrawCapture sdlCapture = new SdlDrawCapture(null);
        try (CaptureSession session = CaptureSession.create(directory)) {
            RenderCaptures.install(session);
            session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.PASS, "name=selected"),
                EnumSet.of(CaptureEvidence.STATE, CaptureEvidence.RESOURCES)));
            GlDiagnostics diagnostics = new GlDiagnosticsImpl(session, new BackendCaptureGraphicsImpl());
            assertTrue(session.request(CaptureSession.Mode.CONTINUOUS));
            session.beginFrame(1, Map::of);
            try (CaptureScope ignored = pass(session, "other")) {
                diagnostics.logStreamingDraw(0, -1, -1, 2, 0, 0, false, 0, 0, packed);
                FontRenderCapture.event("unselected", () -> { fail("Unselected metadata evaluated"); return Map.of(); });
                sdlCapture.draw(null, "unselected", 0, 0, 0, 0, 0, 0);
                ShaderCapture.binary("unselected", "spv", null);
            }
            int[] vertex = {Float.floatToRawIntBits(1.25f), Float.floatToRawIntBits(-2f), Float.floatToRawIntBits(3.5f),
                Float.floatToRawIntBits(.25f), Float.floatToRawIntBits(.75f), 0xFFFFFFFF, 0x007F00FF, 0x00F000A0};
            format.writeToBuffer0(memAddress0(packed) + 8, vertex, 8);
            vertex[0] = Float.floatToRawIntBits(Float.NaN);
            format.writeToBuffer0(memAddress0(packed) + 8 + format.getVertexSize(), vertex, 8);
            packed.position(8).order(ByteOrder.BIG_ENDIAN);
            try (CaptureScope ignored = pass(session, "selected")) {
                sdl.boundProgram = 42;
                sdl.boundProgramObj = new ShaderManager.ProgramObject();
                sdl.boundProgramObj.uniformSlotCount = 1;
                sdl.boundProgramObj.nameToLocation.put("u_AlphaRef", 0);
                sdl.uniformStaging(sdl.boundProgramObj).uniformDataBySlot[0] = new float[]{0.25f};
                sdl.currentVao.attribEnabledMask = 1;
                sdl.currentVao.attribSize[0] = 3;
                sdl.currentVao.bindingBuffer[0] = 17;
                sdl.currentVao.bindingOffset[0] = 64;
                sdlCapture.draw(sdl, "elementsInstanced", GL11.GL_TRIANGLES, 12, GL11.GL_UNSIGNED_SHORT, 3, 7, 5);
                sdl.uniformStaging(sdl.boundProgramObj).uniformDataBySlot[0][0] = 0.75f;
                sdlCapture.indirect(sdl, GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 0x100000040L, 4, 20);
                StateSyncVerifier.verify(1, 2, 3, 4, 5, 6, 7, 8);
                ByteBuffer binary = ByteBuffer.wrap(new byte[]{0, 1, 2, 3, 4});
                binary.position(1).limit(4);
                ShaderCapture.binary("cross:1:vertex", "spv", binary);
                assertEquals(1, binary.position());
                assertEquals(4, binary.limit());
                ShaderCapture.source("compat:vertex", "compat_transform", () -> Map.of("original", "void main() {}"));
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
            JsonObject sdlDraw = events(records, "sdl_draw").getFirst().getAsJsonObject("data");
            assertEquals(5, sdlDraw.get("instances").getAsInt());
            assertEquals(7, sdlDraw.get("baseVertex").getAsInt());
            assertEquals(0.25f, sdlDraw.getAsJsonObject("uniforms").getAsJsonArray("u_AlphaRef").get(0).getAsFloat());
            assertEquals(17, sdlDraw.getAsJsonArray("attributes").get(0).getAsJsonObject().get("buffer").getAsInt());
            assertEquals(64, sdlDraw.getAsJsonArray("attributes").get(0).getAsJsonObject().get("bufferOffset").getAsInt());
            assertEquals(0x100000040L, events(records, "sdl_draw_indirect").getFirst().getAsJsonObject("data").get("offset").getAsLong());
            assertEquals(4, events(records, "sdl_state_difference").size());
            List<JsonObject> sources = events(records, "shader_source");
            assertEquals(2, sources.size());
            assertArrayEquals(new byte[]{1, 2, 3}, Base64.getDecoder().decode(sources.getFirst().getAsJsonObject("data").get("data").getAsString()));
            assertEquals("void main() {}", sources.getLast().getAsJsonObject("data").get("original").getAsString());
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
            if (sdl.boundProgramObj != null) sdl.uniformStaging(sdl.boundProgramObj).free();
            MemoryUtilities.nmemFree(sdl.vboBindingsAddr);
            sdl.eboBinding.free();
            sdl.cachedViewport.free();
            sdl.cachedScissor.free();
            sdl.cachedBlendColor.free();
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
