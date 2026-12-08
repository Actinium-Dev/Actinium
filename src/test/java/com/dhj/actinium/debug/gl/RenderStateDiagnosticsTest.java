package com.dhj.actinium.debug.gl;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.gl.GlStateAccess;
import com.gtnewhorizons.angelica.debugger.gl.RenderStateDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.scene.CaptureGraphics;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureStatus;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics.MainFramebuffer;
import com.gtnewhorizons.angelica.glsm.debug.RenderStateDiagnostics.TargetPair;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import static org.junit.jupiter.api.Assertions.*;

class RenderStateDiagnosticsTest {
    @TempDir Path directory;
    private final Access gl = new Access();
    private int framebufferReads;
    private int errorLogs;
    private int snapshots;

    private CaptureSession start() {
        CaptureSession session = CaptureSession.create(directory);
        session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.PASS, "name=selected"),
            EnumSet.of(CaptureEvidence.STATE)));
        assertTrue(session.request(CaptureSession.Mode.CONTINUOUS));
        session.beginFrame(1, Map::of);
        return session;
    }

    private RenderStateDiagnostics diagnostics(CaptureSession session) {
        return new RenderStateDiagnosticsImpl(session, gl, new CaptureGraphics() {
            @Override public Map<String, ?> snapshot() { snapshots++; return Map.of("driver", Map.of("program", 7)); }
            @Override public boolean mark(String label) { return false; }
        }, () -> {
            framebufferReads++;
            return new MainFramebuffer(41, 42, 800, 600, 1600, 1200);
        }, (level, message, failure, arguments) -> errorLogs++);
    }

    private static CaptureScope pass(CaptureSession session, String name) {
        return session.open(new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", name)), "pass", 1, false);
    }

    private static List<JsonObject> events(CaptureSession session, String type) throws Exception {
        return Files.readAllLines(session.status().file()).stream().map(line -> JsonParser.parseString(line).getAsJsonObject())
            .filter(record -> type.equals(record.get("type").getAsString())).toList();
    }

    @Test void unselectedAndStoppedCaptureSkipQueriesAndInputDecoding() {
        try (CaptureSession session = start()) {
            RenderStateDiagnostics diagnostics = diagnostics(session);
            try (CaptureScope ignored = pass(session, "other")) {
                diagnostics.check("disabled");
                diagnostics.logMinecraftGlError("disabled", GL11.GL_INVALID_OPERATION);
                diagnostics.logTerrainMidTexSample(1, 0, 0, 0, 0, 0, null, null);
                diagnostics.logCeleritasProgram("disabled", 1, null);
                diagnostics.logSamplerIntercept(1, "disabled", 0, false, (String[]) null);
                diagnostics.logCeleritasTerrainState("disabled", 1, false, 0);
                diagnostics.logFullscreenPassState("disabled", "source", 1, null, null, null, false, false);
                diagnostics.logWorldPassState("disabled", "phase", "subject");
            }
            session.stop("manual");
            diagnostics.check("stopped");
            assertEquals(0, gl.calls);
            assertEquals(0, framebufferReads);
            assertEquals(0, snapshots);
            assertEquals(0, errorLogs);
        }
    }

    @Test void repeatedEventsKeepIndividualOperationAssociation() throws Exception {
        try (CaptureSession session = start()) {
            RenderStateDiagnostics diagnostics = diagnostics(session);
            try (CaptureScope ignored = pass(session, "selected")) {
                for (int i = 0; i < 1200; i++) {
                    diagnostics.logSamplerInitialization(7, "mode", "tex", 3, 2);
                    diagnostics.logTerrainMaterialSample("block", 8, 1, 15, 2, 3, 4, .25f, .75f);
                }
                diagnostics.logSamplerIntercept(7, "mode", 2, true, "a", "b");
            }
            session.stop("manual");
            List<JsonObject> samplers = events(session, "sampler_initialization");
            assertEquals(1200, samplers.size());
            assertEquals(1200, events(session, "terrain_material_sample").size());
            assertEquals(2, samplers.getLast().getAsJsonObject("data").get("assignedUnit").getAsInt());
            assertTrue(samplers.getLast().get("operationId").getAsLong() > 0);
            assertEquals(List.of("a", "b"), events(session, "sampler_intercept").getFirst().getAsJsonObject("data")
                .getAsJsonArray("names").asList().stream().map(e -> e.getAsString()).toList());
            assertEquals(0, gl.calls);
        }
    }

    @Test void checkpointsAndSuppliedErrorsRetainEveryOccurrence() throws Exception {
        try (CaptureSession session = start()) {
            RenderStateDiagnostics diagnostics = diagnostics(session);
            try (CaptureScope ignored = pass(session, "selected")) {
                diagnostics.logMinecraftGlError("clean", 0);
                assertEquals(0, framebufferReads);
                gl.nextError = GL11.GL_INVALID_ENUM;
                diagnostics.check("composite");
                diagnostics.check("present");
                for (int i = 0; i < 100; i++) diagnostics.logMinecraftGlError("draw", GL11.GL_INVALID_VALUE);
            }
            session.stop("manual");
            assertEquals(2, gl.errorReads);
            assertEquals(101, errorLogs);
            assertEquals(101, snapshots);
            assertEquals(1, events(session, "gl_checkpoint_error").size());
            List<JsonObject> errors = events(session, "game_gl_error");
            assertEquals(100, errors.size());
            JsonObject data = errors.getLast().getAsJsonObject("data");
            assertEquals("present", data.get("lastStage").getAsString());
            assertEquals(41, data.getAsJsonObject("mainFramebuffer").get("framebuffer").getAsInt());
            assertEquals(7, data.getAsJsonObject("state").getAsJsonObject("driver").get("program").getAsInt());
        }
    }

    @Test void uniformsKeepNumericMatricesAndSkipMissingLocations() throws Exception {
        try (CaptureSession session = start()) {
            RenderStateDiagnostics diagnostics = diagnostics(session);
            try (CaptureScope ignored = pass(session, "selected")) {
                gl.uniformsPresent = true;
                diagnostics.logCeleritasTerrainState("terrain", 7, true, .5f);
                assertTrue(gl.uniformReads > 0);
                gl.uniformsPresent = false;
                gl.uniformReads = 0;
                diagnostics.logCeleritasTerrainState("terrain", 7, false, 0);
                assertEquals(0, gl.uniformReads);
            }
            session.stop("manual");
            List<JsonObject> records = events(session, "celeritas_terrain_state");
            assertEquals(.25f, records.getFirst().getAsJsonObject("data").getAsJsonArray("textureMatrix").get(0).getAsFloat());
            assertTrue(records.getLast().getAsJsonObject("data").get("textureMatrix").isJsonNull());
        }
    }

    @Test void fullscreenHistoryAndOverridePredicatesRemainStructured() throws Exception {
        try (CaptureSession session = start()) {
            RenderStateDiagnostics diagnostics = diagnostics(session);
            try (CaptureScope ignored = pass(session, "selected")) {
                diagnostics.logFullscreenPassState("composite", "source", 7, new int[]{3}, Set.of(3), new TargetPair(91, 92), true, false);
                diagnostics.logFullscreenPassState("composite", "source", 7, new int[]{3}, Set.of(), new TargetPair(91, 92), true, false);
                diagnostics.logProgramOverrideDecision("program", "terrain", 1, 2, 3, true, true, false, true, true);
            }
            session.stop("manual");
            List<JsonObject> states = events(session, "fullscreen_pass_state");
            assertEquals(92, states.getFirst().getAsJsonObject("data").get("historyRead").getAsInt());
            assertEquals(91, states.getLast().getAsJsonObject("data").get("historyRead").getAsInt());
            assertTrue(events(session, "program_override_decision").getFirst().getAsJsonObject("data").get("invokedOverride").getAsBoolean());
        }
    }

    @Test void queryFailureEndsRecordingAndReportsFailure() {
        try (CaptureSession session = start()) {
            RenderStateDiagnostics diagnostics = diagnostics(session);
            try (CaptureScope ignored = pass(session, "selected")) {
                gl.uniformFailure = new IllegalStateException("uniform unavailable");
                diagnostics.logCeleritasTerrainState("terrain", 7, true, .5f);
                assertEquals(CaptureStatus.State.FAILED, session.status().state());
            }
        }
    }

    private static final class Access implements GlStateAccess {
        int calls;
        int errorReads;
        int nextError;
        int activeUnit = GL13.GL_TEXTURE0 + 5;
        int uniformReads;
        boolean uniformsPresent;
        RuntimeException bindingFailure;
        RuntimeException uniformFailure;

        @Override
        public int error() {
            calls++;
            errorReads++;
            int result = nextError;
            nextError = 0;
            return result;
        }

        @Override
        public int integer(int parameter) {
            calls++;
            if (parameter == GL13.GL_ACTIVE_TEXTURE) return activeUnit;
            if (parameter == GL11.GL_TEXTURE_BINDING_2D) {
                if (bindingFailure != null) throw bindingFailure;
                return 100 + activeUnit - GL13.GL_TEXTURE0;
            }
            return 17;
        }

        @Override
        public void integers(int parameter, IntBuffer values) {
            calls++;
            assertEquals(GL11.GL_VIEWPORT, parameter);
            values.put(0, 3).put(1, 5).put(2, 800).put(3, 600);
        }

        @Override
        public boolean bool(int parameter) { calls++; return true; }
        @Override
        public void booleans(int parameter, ByteBuffer values) { calls++; }
        @Override
        public boolean enabled(int capability) { calls++; return true; }
        @Override
        public int uniformLocation(int program, String name) { calls++; if (uniformFailure != null) throw uniformFailure; return uniformsPresent ? 2 : -1; }
        @Override
        public int uniformInt(int program, int location) { calls++; uniformReads++; return 6; }
        @Override
        public float uniformFloat(int program, int location) { calls++; uniformReads++; return .5f; }
        @Override
        public void uniformFloats(int program, int location, FloatBuffer values) {
            calls++;
            uniformReads++;
            for (int i = 0; i < 16; i++) values.put(i, i + .25f);
        }
        @Override
        public void floats(int parameter, FloatBuffer values) {
            calls++;
            for (int i = 0; i < 16; i++) values.put(i, i + .5f);
        }
        @Override
        public int attributeLocation(int program, String name) { calls++; return 2; }
        @Override
        public int framebufferAttachment(int target, int attachment, int parameter) { calls++; return 0; }
        @Override
        public void activeTexture(int texture) { calls++; activeUnit = texture; }
    }
}
