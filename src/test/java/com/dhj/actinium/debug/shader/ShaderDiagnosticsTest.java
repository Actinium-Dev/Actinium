package com.dhj.actinium.debug.shader;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.shader.PbrDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.shader.ShaderDiagnosticsImpl;
import com.gtnewhorizons.angelica.glsm.debug.PbrDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.BlockIds;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.Color;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.MetadataSample;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.Position;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.RenderState;
import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics.ResolvedIds;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import net.coderbot.iris.debug.PBRDebug;
import net.coderbot.iris.debug.ShaderRegressionDebug;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class ShaderDiagnosticsTest {
    @TempDir Path directory;
    private final Color color = new Color(0, 0, 0, 0);
    private final RenderState state = new RenderState("ENTITIES", 12, -1);

    private CaptureSession start(RenderSubject.Kind kind, String filter, EnumSet<CaptureEvidence> evidence) {
        CaptureSession session = CaptureSession.create(directory);
        session.configure(new CaptureOptions(true, CaptureFilter.parse(kind, filter), evidence));
        assertTrue(session.request(CaptureSession.Mode.CONTINUOUS));
        session.beginFrame(30, Map::of);
        return session;
    }

    private static CaptureScope entity(CaptureSession session, int id) {
        return session.open(new RenderSubject(RenderSubject.Kind.ENTITY, Map.of("id", Integer.toString(id))), "model", 0, false);
    }

    private static List<JsonObject> records(CaptureSession session) throws IOException {
        return Files.readAllLines(session.status().file()).stream().map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
    }

    private static List<JsonObject> events(CaptureSession session, String type) throws IOException {
        return records(session).stream().filter(record -> type.equals(record.get("type").getAsString())).toList();
    }

    @Test void selectedEntityRetainsEveryObservationAndItsOperation() throws Exception {
        try (CaptureSession session = start(RenderSubject.Kind.ENTITY, "id=7", EnumSet.allOf(CaptureEvidence.class))) {
            ShaderDiagnostics shader = new ShaderDiagnosticsImpl(session);
            try (CaptureScope ignored = entity(session, 8)) {
                assertFalse(shader.isEnabled());
                shader.entityColor(null, null, null, 0, 0, null);
            }
            long operation;
            try (CaptureScope ignored = entity(session, 7)) {
                operation = session.context().operationId();
                for (int i = 0; i < 1200; i++) shader.entityColor("draw", "entity", color, 0, 0, state);
            }
            session.endFrame(true);
            List<JsonObject> events = events(session, "entity_color");
            assertEquals(1200, events.size());
            assertTrue(events.stream().allMatch(event -> event.get("operationId").getAsLong() == operation));
            assertEquals(1200, events.stream().map(event -> event.get("sequence").getAsLong()).distinct().count());
            assertEquals("detection", events.getFirst().get("stackSite").getAsString());
        }
    }

    @Test void phaseTerrainAndMetadataRetainTypedFields() throws Exception {
        try (CaptureSession session = start(RenderSubject.Kind.ANY, "", EnumSet.of(CaptureEvidence.STATE))) {
            ShaderDiagnostics shader = new ShaderDiagnosticsImpl(session);
            shader.entityPhase("after", "mob", "<none>", "NONE", false, state);
            shader.itemState("held", "one", new Color(1, 0, 0, 1), state);
            Position position = new Position(4, 5, 6);
            shader.terrainState("quad", "stone", position, "SOLID", new BlockIds(2, 3, 7, 8), (short) 9, (byte) 10);
            shader.terrainIdResolution("stone", position, 2, 3, new ResolvedIds(11, 12, 13, 14));
            shader.blockMetaMap("mapping", "stone", true, List.of(new MetadataSample(3, 8, 9), new MetadataSample(1, 4, 5)));
            session.endFrame(true);
            JsonObject phase = events(session, "entity_phase").getFirst().getAsJsonObject("data");
            assertEquals("NONE", phase.get("previousPhase").getAsString());
            assertFalse(phase.get("beganEntityPhase").getAsBoolean());
            assertEquals(12, phase.getAsJsonObject("renderState").get("renderedEntity").getAsInt());
            JsonObject item = events(session, "item_state").getFirst().getAsJsonObject("data");
            assertEquals(JsonParser.parseString("[1,0,0,1]"), item.get("entityColor"));
            JsonObject terrain = events(session, "terrain_material").getFirst().getAsJsonObject("data");
            assertEquals(JsonParser.parseString("[4,5,6]"), terrain.get("position"));
            assertEquals(7, terrain.get("vanillaBlockId").getAsInt());
            assertEquals(8, terrain.get("shaderBlockId").getAsInt());
            assertEquals(10, terrain.get("lightValue").getAsInt());
            JsonObject ids = events(session, "terrain_id_resolution").getFirst().getAsJsonObject("data");
            assertEquals(11, ids.get("providerId").getAsInt());
            assertEquals(12, ids.get("actualStateId").getAsInt());
            assertEquals(13, ids.get("nbtId").getAsInt());
            assertEquals(14, ids.get("resolvedId").getAsInt());
            var samples = events(session, "block_metadata_map").getFirst().getAsJsonObject("data").getAsJsonArray("samples");
            assertEquals(3, samples.get(0).getAsJsonObject().get("metadata").getAsInt());
            assertEquals(5, samples.get(1).getAsJsonObject().get("resolved").getAsInt());
        }
    }

    @Test void pbrEvidenceUsesResourceSelectionAndKeepsRepeatedLoadsAndFailures() throws Exception {
        try (CaptureSession session = start(RenderSubject.Kind.RESOURCE, "type=NORMAL;name=test:atlas", EnumSet.allOf(CaptureEvidence.class))) {
            PbrDiagnostics pbr = new PbrDiagnosticsImpl(session);
            pbr.spriteFailed("SPECULAR", "test:unselected", null);
            pbr.spriteLoaded("NORMAL", "test:atlas", 16, 32, 2, -1);
            pbr.textureLoaded("NORMAL", "test:atlas");
            pbr.textureLoaded("NORMAL", "test:atlas");
            pbr.spriteMissing("NORMAL", "test:atlas", "FileNotFoundException");
            pbr.spriteFailed("NORMAL", "test:atlas", new IllegalStateException("decode failed", new IOException("bad image")));
            pbr.atlasUploaded("NORMAL", "test:atlas", 1024, 512, 4, 25, 3);
            pbr.atlasClosed("NORMAL", "test:atlas");
            session.endFrame(true);
            assertEquals(2, events(session, "pbr_texture_loaded").size());
            JsonObject sprite = events(session, "pbr_sprite_loaded").getFirst().getAsJsonObject("data");
            assertEquals(32, sprite.get("height").getAsInt());
            assertEquals(-1, sprite.get("metadataFrames").getAsInt());
            JsonObject failed = events(session, "pbr_sprite_failed").getFirst();
            assertEquals(1, events(session, "pbr_sprite_failed").size());
            String trace = failed.getAsJsonObject("data").get("exceptionStack").getAsString();
            assertTrue(trace.contains("IllegalStateException: decode failed"));
            assertTrue(trace.contains("Caused by: java.io.IOException: bad image"));
            JsonObject operation = events(session, "operation_begin").stream()
                .filter(event -> event.get("operationId").equals(failed.get("operationId"))).findFirst().orElseThrow();
            assertEquals("test:atlas", operation.getAsJsonObject("subject").getAsJsonObject("fields").get("name").getAsString());
            assertEquals(25, events(session, "pbr_atlas_uploaded").getFirst().getAsJsonObject("data").get("sprites").getAsInt());
            assertEquals(1, events(session, "pbr_atlas_closed").size());
        }
    }

    @Test void workerMaterialEventsKeepSubmissionFrameAcrossFrames() throws Exception {
        try (CaptureSession session = start(RenderSubject.Kind.SECTION, "x=4", EnumSet.of(CaptureEvidence.STATE));
             var workers = Executors.newSingleThreadExecutor()) {
            ShaderDiagnostics shader = new ShaderDiagnosticsImpl(session);
            var submitted = session.context();
            session.endFrame(true);
            session.beginFrame(31, Map::of);
            workers.submit(() -> {
                try (CaptureScope binding = session.bind(submitted);
                     CaptureScope section = session.open(new RenderSubject(RenderSubject.Kind.SECTION, Map.of("x", "4")), "build", 0, false)) {
                    shader.terrainIdResolution("stone", new Position(64, 5, 6), 2, 3, new ResolvedIds(11, 12, 13, 14));
                }
            }).get();
            session.endFrame(true);
            JsonObject event = events(session, "terrain_id_resolution").getFirst();
            assertEquals(30, event.get("frameId").getAsInt());
            assertEquals(0, event.get("graphicsContextId").getAsInt());
        }
    }

    @Test void disabledBridgesSkipAllGameStateExtraction() {
        try (CaptureSession session = CaptureSession.create(directory)) {
            PbrDiagnostics pbr = new PbrDiagnosticsImpl(session);
            ShaderDiagnostics shader = new ShaderDiagnosticsImpl(session);
            PBRDebug.install(pbr);
            ShaderRegressionDebug.install(shader);
            PBRDebug.spriteLoaded(null, null, null);
            PBRDebug.textureLoaded(null, null);
            PBRDebug.spriteMissing(null, null, null);
            PBRDebug.spriteFailed(null, null, null);
            PBRDebug.atlasUploaded(null, 0, 0, 0, 0, 0);
            PBRDebug.atlasClosed(null);
            ShaderRegressionDebug.logEntityColor(null, null, 0, 0, 0, 0);
            ShaderRegressionDebug.logEntityPhase(null, null, null, null, false);
            ShaderRegressionDebug.logItemState(null, null);
            ShaderRegressionDebug.logTerrainState(null, null, null, null, 0, 0, 0, 0, (short) 0, (byte) 0);
            ShaderRegressionDebug.logTerrainIdResolution(null, null, 0, 0, 0, 0, 0, 0);
            ShaderRegressionDebug.logBlockMetaMap(null, null);
            assertNull(session.status().file());
            assertFalse(ShaderRegressionDebug.isEnabled());
        }
    }
}
