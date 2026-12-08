package com.dhj.actinium.debug.scene;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.scene.BackendCaptureGraphicsImpl;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureStatus;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import net.coderbot.iris.debug.ShaderRenderCaptures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import static org.junit.jupiter.api.Assertions.*;

class RenderCaptureGLTest extends GLStateManagerIntegrationFixture {
    @TempDir Path directory;

    @Test void recordsRealChangesAndDetectsBypassedStateWithoutMutatingBindings() throws Exception {
        installDefaultGlsmConfig();
        Object identity = new Object();
        GLStateManager.bindDisplayContext(identity, context);
        GLStateManager.markSplashComplete("RenderCaptureGLTest");
        GLStateManager.glDepthFunc(GL11.GL_LESS);
        GLStateManager.glActiveTexture(GL13.GL_TEXTURE0);
        GLStateManager.glViewport(0, 0, 64, 64);
        GLStateManager.glDisable(GL11.GL_CULL_FACE);
        GLStateManager.glDisable(GL11.GL_SCISSOR_TEST);
        GLStateManager.glScissor(0, 0, 64, 64);
        int texture = GLStateManager.glGenTextures();
        try (CaptureSession session = CaptureSession.create(directory, new BackendCaptureGraphicsImpl())) {
            RenderCaptures.install(session);
            session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.ENTITY, "id=7"),
                EnumSet.allOf(CaptureEvidence.class)));
            session.request(CaptureSession.Mode.NEXT_FRAME);
            session.beginFrame(42, Map::of);
            long contextId = RenderCaptures.graphicsContext(GLStateManager.getBoundContextToken());
            try (CaptureScope ignored = session.open(new RenderSubject(RenderSubject.Kind.ENTITY, Map.of("id", "7")),
                "renderer", contextId, false)) {
                GLStateManager.glDepthFunc(GL11.GL_LEQUAL);
                GLStateManager.glEnable(GL11.GL_BLEND);
                GLStateManager.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GLStateManager.glViewport(2, 3, 40, 41);
                GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, texture);
                GL11.glDepthFunc(GL11.GL_ALWAYS);
                GL11.glEnable(GL11.GL_CULL_FACE);
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
                GL11.glScissor(4, 5, 20, 21);
            }
            assertEquals(GL11.GL_ALWAYS, GL11.glGetInteger(GL11.GL_DEPTH_FUNC));
            assertEquals(GL13.GL_TEXTURE0, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            session.endFrame(true);
            assertEquals(CaptureStatus.State.COMPLETE, session.status().state());
            List<JsonObject> records = Files.readAllLines(session.status().file()).stream()
                .map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
            List<JsonObject> changes = records.stream().filter(record -> record.get("type").getAsString().equals("state_change")).toList();
            assertTrue(changes.stream().anyMatch(record -> record.getAsJsonObject("data").get("field").getAsString().equals("depth_func")));
            assertTrue(changes.stream().anyMatch(record -> record.getAsJsonObject("data").get("field").getAsString().equals("texture_binding")));
            assertTrue(changes.stream().allMatch(record -> record.get("stackSite").getAsString().equals("change")));
            JsonObject exit = records.stream().filter(record -> record.get("type").getAsString().equals("state_snapshot"))
                .filter(record -> record.getAsJsonObject("data").get("checkpoint").getAsString().equals("exit")).findFirst().orElseThrow();
            assertEquals("detection", exit.get("stackSite").getAsString());
            var state = exit.getAsJsonObject("data").getAsJsonObject("state");
            assertEquals(GL11.GL_LEQUAL, state.getAsJsonObject("cached").get("depthFunc").getAsInt());
            assertEquals(GL11.GL_ALWAYS, state.getAsJsonObject("driver").get("depthFunc").getAsInt());
            assertFalse(state.getAsJsonObject("cached").get("cull").getAsBoolean());
            assertTrue(state.getAsJsonObject("driver").get("cull").getAsBoolean());
            assertFalse(state.getAsJsonObject("cached").get("scissor").getAsBoolean());
            assertTrue(state.getAsJsonObject("driver").get("scissor").getAsBoolean());
            assertEquals(JsonParser.parseString("[4,5,20,21]"), state.getAsJsonObject("driver").get("scissorBox"));
            assertEquals("glsm_fixed_function_emulation", state.get("alphaStateSource").getAsString());
            for (String field : List.of("cull", "scissor", "scissorBox")) {
                assertTrue(state.getAsJsonArray("differences").asList().stream().anyMatch(value ->
                    value.getAsJsonObject().get("field").getAsString().equals(field)), field);
            }
            assertTrue(state.getAsJsonArray("differences").asList().stream().anyMatch(value ->
                value.getAsJsonObject().get("field").getAsString().equals("depthFunc")));
            int cubeTexture = GLStateManager.glGenTextures();
            try {
                GLStateManager.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, cubeTexture);
                GLStateManager.ctx().depthTest.setUnknownState();
                GLStateManager.ctx().cullState.setUnknownState();
                GLStateManager.ctx().scissorTest.setUnknownState();
                GL11.glEnable(GL11.GL_DEPTH_TEST);
                Map<String, ?> observed = new BackendCaptureGraphicsImpl().snapshot();
                Map<?, ?> cached = (Map<?, ?>) observed.get("cached");
                assertEquals(GL13.GL_TEXTURE_CUBE_MAP, cached.get("textureTarget"));
                assertEquals(cubeTexture, cached.get("textureBinding"));
                assertFalse(cached.containsKey("texture2d"));
                assertEquals(false, ((Map<?, ?>) observed.get("knownState")).get("depthTest"));
                List<?> differences = (List<?>) observed.get("differences");
                assertTrue(differences.stream().noneMatch(value -> ((Map<?, ?>) value).get("field").equals("depthTest")));
                assertTrue(differences.stream().noneMatch(value -> ((Map<?, ?>) value).get("field").equals("cull")));
                assertTrue(differences.stream().noneMatch(value -> ((Map<?, ?>) value).get("field").equals("scissor")));
                assertEquals(cubeTexture, GL11.glGetInteger(GL13.GL_TEXTURE_BINDING_CUBE_MAP));
                assertEquals(texture, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLStateManager.glDisable(GL11.GL_DEPTH_TEST);
                GLStateManager.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, 0);
                GLStateManager.glDeleteTextures(cubeTexture);
            }
            session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.PASS, "name=composite5"),
                EnumSet.allOf(CaptureEvidence.class)));
            assertTrue(session.request(CaptureSession.Mode.NEXT_FRAME));
            session.beginFrame(43, Map::of);
            int program = GLStateManager.glCreateProgram();
            try {
                try (CaptureScope shadow = ShaderRenderCaptures.pass("shadow", "shadow", true)) {
                    long shadowOperation = session.context().operationId();
                    assertThrows(IllegalStateException.class, () -> {
                        try (CaptureScope pass = ShaderRenderCaptures.pass("composite5", "composite", false)) {
                            ShaderRenderCaptures.program("raster", program, 0, 2);
                            throw new IllegalStateException("draw failed");
                        }
                    });
                    assertEquals(shadowOperation, session.context().operationId());
                }
                session.endFrame(true);
                List<JsonObject> passRecords = Files.readAllLines(session.status().file()).stream()
                    .map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
                JsonObject selectedProgram = passRecords.stream().filter(record -> record.get("type").getAsString().equals("shader_program"))
                    .findFirst().orElseThrow();
                assertEquals(program, selectedProgram.getAsJsonObject("data").get("program").getAsInt());
                assertTrue(selectedProgram.getAsJsonObject("data").get("resourceId").getAsLong() > 0);
                assertEquals(JsonParser.parseString("[0,2]"), selectedProgram.getAsJsonObject("data").get("drawBuffers"));
                List<JsonObject> markers = passRecords.stream().filter(record -> record.has("graphicsMarker")).toList();
                assertEquals(2, markers.size());
                assertTrue(markers.stream().allMatch(record -> record.get("operationId").equals(selectedProgram.get("operationId"))));
                assertTrue(markers.stream().allMatch(record -> record.get("graphicsMarkerEmitted").getAsBoolean()
                    == BackendManager.RENDER_BACKEND.supportsDebugOutput()));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLStateManager.glDeleteProgram(program);
            }
        } finally {
            GLStateManager.glDepthFunc(GL11.GL_LESS);
            GLStateManager.glDisable(GL11.GL_CULL_FACE);
            GLStateManager.glDisable(GL11.GL_SCISSOR_TEST);
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, 0);
            GLStateManager.glDeleteTextures(texture);
            GLStateManager.retireDisplayContext(identity);
        }
    }
}
