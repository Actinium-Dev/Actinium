package com.dhj.actinium.debug.gl;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.gl.PixelReaderImpl;
import com.gtnewhorizons.angelica.debugger.gl.RenderPixelDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureStatus;
import com.gtnewhorizons.angelica.glsm.debug.RenderPixelDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.*;

class RenderPixelDiagnosticsTest {
    @TempDir Path directory;
    private final PixelTestAccess gl = new PixelTestAccess();
    private final PixelTestAccess.Output output = new PixelTestAccess.Output();
    private final Map<Integer, Integer> originalPack = new HashMap<>(gl.pack);

    private CaptureSession start(RenderSubject.Kind kind, String filter, CaptureEvidence... evidence) {
        CaptureSession session = CaptureSession.create(directory);
        EnumSet<CaptureEvidence> selected = EnumSet.noneOf(CaptureEvidence.class);
        selected.addAll(List.of(evidence));
        session.configure(new CaptureOptions(true, CaptureFilter.parse(kind, filter), selected));
        session.request(CaptureSession.Mode.CONTINUOUS);
        session.beginFrame(1, Map::of);
        return session;
    }

    private RenderPixelDiagnostics diagnostics(CaptureSession session) {
        return new RenderPixelDiagnosticsImpl(session, gl, new PixelReaderImpl(gl, output));
    }

    private static CaptureScope pass(CaptureSession session, String name) {
        return session.open(new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", name)), "pass", 1, false);
    }

    private static List<JsonObject> events(CaptureSession session, String type) throws Exception {
        return Files.readAllLines(session.status().file()).stream().map(s -> JsonParser.parseString(s).getAsJsonObject())
            .filter(r -> type.equals(r.get("type").getAsString())).toList();
    }

    @Test void disabledEvidenceAndUnselectedOperationsSkipAllReads() {
        try (CaptureSession session = start(RenderSubject.Kind.PASS, "name=selected", CaptureEvidence.PIXELS)) {
            RenderPixelDiagnostics diagnostics = diagnostics(session);
            try (CaptureScope ignored = pass(session, "other")) {
                diagnostics.captureFramebuffer("frame", 2);
                diagnostics.captureTextures("textures", null);
                diagnostics.capturePass("pass", null);
                assertEquals(0, gl.calls);
            }
            session.stop("manual");
            diagnostics.captureFramebuffer("frame", 1);
            assertEquals(0, gl.calls);
        }
        try (CaptureSession session = start(RenderSubject.Kind.ANY, "", CaptureEvidence.STATE);
             CaptureScope ignored = pass(session, "selected")) {
            diagnostics(session).captureFramebuffer("frame", 1);
            diagnostics(session).exportTexture("atlas", 21, 1, 1);
            assertEquals(0, gl.calls);
        }
    }

    @Test void capturesDrawFramebufferWithOffsetViewportAndRestoresBothReadSelections() throws Exception {
        gl.readBuffers.put(9, GL30.GL_COLOR_ATTACHMENT0 + 3);
        try (CaptureSession session = start(RenderSubject.Kind.ANY, "", CaptureEvidence.PIXELS)) {
            try (CaptureScope ignored = pass(session, "selected")) {
                diagnostics(session).captureFramebuffer("draw", 2);
            }
            session.stop("manual");
            assertTrue(gl.reads.stream().allMatch(read -> read.framebuffer() == 9));
            assertEquals(60, gl.reads.getFirst().x());
            assertEquals(60, gl.reads.getFirst().y());
            assertEquals(15, gl.reads.size());
            assertEquals(GL30.GL_COLOR_ATTACHMENT0 + 3, gl.readBuffers.get(9));
            JsonObject data = events(session, "framebuffer_pixels").getFirst().getAsJsonObject("data");
            assertEquals(9, data.get("framebuffer").getAsInt());
            assertEquals(2, data.getAsJsonArray("color").size());
            assertEquals(5, data.getAsJsonArray("depth").size());
            assertRestored();
        }
    }

    @Test void textureAliasesShareReadsWithinOneEventAndRepeatedEventsRemainDistinct() throws Exception {
        try (CaptureSession session = start(RenderSubject.Kind.ANY, "", CaptureEvidence.PIXELS)) {
            try (CaptureScope ignored = pass(session, "selected")) {
                RenderPixelDiagnostics diagnostics = diagnostics(session);
                Map<String, Integer> names = Map.of("colortex0", 21, "gcolor", 21, "depthtex0", 22);
                for (int i = 0; i < 300; i++) diagnostics.captureTextures("before", names);
            }
            session.stop("manual");
            List<JsonObject> events = events(session, "texture_pixels");
            assertEquals(600, events.size());
            assertEquals(3000, gl.reads.size());
            JsonObject color = events.stream().map(r -> r.getAsJsonObject("data"))
                .filter(r -> r.get("texture").getAsInt() == 21).findFirst().orElseThrow();
            assertEquals(2, color.getAsJsonArray("names").size());
            assertRestored();
        }
    }

    @Test void unsupportedBackendRecordsAvailabilityWithoutQueries() throws Exception {
        gl.available = false;
        try (CaptureSession session = start(RenderSubject.Kind.ANY, "", CaptureEvidence.PIXELS)) {
            try (CaptureScope ignored = pass(session, "selected")) {
                diagnostics(session).captureFramebuffer("draw", 1);
            }
            session.stop("manual");
            assertEquals(0, gl.calls);
            assertEquals("backend_readback_unavailable", events(session, "pixels_unavailable").getFirst()
                .getAsJsonObject("data").get("reason").getAsString());
        }
    }

    @Test void readFailureRestoresStateAndEndsTheCapture() throws Exception {
        gl.readFailure = new IllegalStateException("readback failed");
        try (CaptureSession session = start(RenderSubject.Kind.ANY, "", CaptureEvidence.PIXELS)) {
            try (CaptureScope ignored = pass(session, "selected")) {
                diagnostics(session).captureTextures("textures", Map.of("color", 21));
            }
            assertEquals(CaptureStatus.State.FAILED, session.status().state());
            assertTrue(events(session, "texture_pixels").isEmpty());
            assertRestored();
        }
    }

    @Test void atlasImagesKeepMipDimensionsOrientationAndSessionAttribution() throws Exception {
        try (CaptureSession session = start(RenderSubject.Kind.RESOURCE, "name=example:atlas", CaptureEvidence.PIXELS)) {
            RenderPixelDiagnostics diagnostics = diagnostics(session);
            diagnostics.exportTexture("other:atlas", 21, 2, 1);
            assertEquals(0, gl.calls);
            diagnostics.exportTexture("example:atlas", 21, 2, 1);
            session.stop("manual");
            List<JsonObject> images = events(session, "texture_image");
            assertEquals(2, images.size());
            for (int level = 0; level < images.size(); level++) {
                JsonObject data = images.get(level).getAsJsonObject("data");
                Path file = session.status().file().getParent().resolve(data.get("file").getAsString());
                var bitmap = ImageIO.read(file.toFile());
                assertEquals(32 >> level, bitmap.getWidth());
                assertEquals(16 >> level, bitmap.getHeight());
                int offset = (bitmap.getHeight() - 1) * bitmap.getWidth() * 4;
                int expected = 0xff000000 | (offset % 251) << 16 | ((offset + 1) % 251) << 8 | (offset + 2) % 251;
                assertEquals(expected, bitmap.getRGB(0, 0));
                assertEquals(level, data.get("level").getAsInt());
                assertTrue(images.get(level).get("operationId").getAsLong() > 0);
            }
            assertRestored();
        }
    }

    private void assertRestored() {
        assertEquals(4, gl.readFramebuffer);
        assertEquals(9, gl.drawFramebuffer);
        assertEquals(GL30.GL_COLOR_ATTACHMENT0 + 2, gl.readBuffers.get(4));
        assertEquals(6, gl.texture);
        assertEquals(12, gl.packBuffer);
        assertEquals(originalPack, gl.pack);
        assertEquals(gl.created, gl.deleted);
        assertTrue(gl.liveFramebuffers.isEmpty());
    }

    @Test void imageDirectoryFailureEndsCaptureBeforeGraphicsReadback() throws Exception {
        try (CaptureSession session = start(RenderSubject.Kind.ANY, "", CaptureEvidence.PIXELS)) {
            Path recording = session.status().file();
            Files.writeString(recording.resolveSibling(recording.getFileName() + ".images"), "occupied");
            diagnostics(session).exportTexture("atlas", 21, 1, 1);
            assertEquals(CaptureStatus.State.FAILED, session.status().state());
            assertEquals(0, gl.calls);
            assertTrue(events(session, "texture_image").isEmpty());
        }
    }
}
