package dhj.embeddedt.embeddium.impl.render.chunk.compile.executor;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.glsm.debug.DebugCapabilities;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.model.light.debug.AODebug;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.TerrainCapture;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildContext;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.ChunkTaskOutput;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import com.dhj.actinium.render.terrain.deferred.DeferredMeshScheduler;
import com.dhj.actinium.render.terrain.deferred.DeferredSectionMesh;
import com.dhj.actinium.render.terrain.deferred.RecordingDeferredSlice;
import dhj.embeddedt.embeddium.impl.util.task.CancellationToken;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceMaps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(10)
class TerrainCaptureTest {
    @TempDir static Path directory;
    private static CaptureSession session;
    private boolean previousDebug;

    @BeforeAll static void install() {
        session = CaptureSession.create(directory);
        RenderCaptures.install(session);
    }

    @BeforeEach void start() {
        previousDebug = DebugCapabilities.isAvailable();
        DebugCapabilities.install(true);
        session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.SECTION, "x=3;y=4;z=5"),
            EnumSet.of(CaptureEvidence.STATE)));
        assertTrue(session.request(CaptureSession.Mode.CONTINUOUS));
        session.beginFrame(40, Map::of);
    }

    @AfterEach void stop() {
        session.endFrame(true);
        session.stop("test_finished");
        DebugCapabilities.install(previousDebug);
    }
    @AfterAll static void close() { session.close(); }

    @Test void aoEvidenceUsesSelectedSectionAndResourceEvidenceWithoutLimits() throws IOException {
        session.endFrame(true);
        session.stop("select_resources");
        session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.SECTION, "x=3;y=4;z=5"),
            EnumSet.of(CaptureEvidence.RESOURCES)));
        assertTrue(session.request(CaptureSession.Mode.CONTINUOUS));
        session.beginFrame(41, Map::of);
        RenderSection selected = new RenderSection(null, 3, 4, 5, 0);
        RenderSection excluded = new RenderSection(null, 9, 4, 5, 0);
        Material material = new Material(TerrainRenderPass.builder().name("test_solid")
            .primitiveType(QuadPrimitiveType.TRIANGULATED).vertexType(ChunkMeshFormats.COMPACT).build(),
            AlphaCutoffParameter.ZERO, true);
        var vertices = ChunkVertexEncoder.Vertex.uninitializedQuad();
        vertices[0].x = 3.5f;
        vertices[0].u = 0.25f;
        vertices[0].v = 0.75f;
        vertices[0].light = 0xF000F0;
        long selectedOperation;
        try (CaptureScope ignored = RenderCaptures.open(selected.captureSubject(), "terrain_build", 0, false)) {
            selectedOperation = RenderCaptures.context().operationId();
            TerrainCapture.quad("block_model", material, vertices, () -> Map.of("blockId", 1));
            vertices[0].x = 14;
            for (int i = 0; i < 12; i++) {
                AODebug.logFaceData("face", 11, 12, 13, "UP", true,
                    new float[]{0.1f, 0.2f, 0.3f, 0.4f}, new float[]{0.5f, 0.6f, 0.7f, 0.8f});
            }
        }
        try (CaptureScope ignored = RenderCaptures.open(excluded.captureSubject(), "terrain_build", 0, false)) {
            TerrainCapture.quad("excluded", null, null, () -> { fail("Unselected quad extracted"); return Map.of(); });
            AODebug.logFaceData("face", 99, 99, 99, "DOWN", false, new float[]{1}, new float[]{2});
        }
        session.stop("test_finished");
        List<JsonObject> records = Files.readAllLines(session.status().file()).stream()
            .map(line -> JsonParser.parseString(line).getAsJsonObject())
            .filter(record -> record.get("type").getAsString().equals("ao_face")).toList();
        assertEquals(12, records.size());
        JsonObject first = records.getFirst();
        assertTrue(records.stream().allMatch(record -> record.get("operationId").getAsLong() == selectedOperation));
        JsonObject data = first.getAsJsonObject("data");
        assertEquals("face", data.get("stage").getAsString());
        assertEquals("UP", data.get("direction").getAsString());
        assertEquals(JsonParser.parseString("[11,12,13]"), data.get("position"));
        assertEquals("world", data.get("positionSpace").getAsString());
        assertEquals(JsonParser.parseString("[0.1,0.2,0.3,0.4]"), data.get("corners"));
        assertEquals(JsonParser.parseString("[0.5,0.6,0.7,0.8]"), data.get("result"));
        List<JsonObject> quads = events().stream().filter(record -> record.get("type").getAsString().equals("terrain_quad")).toList();
        assertEquals(1, quads.size());
        assertEquals(selectedOperation, quads.getFirst().get("operationId").getAsLong());
        JsonObject quad = quads.getFirst().getAsJsonObject("data");
        assertEquals("test_solid", quad.get("pass").getAsString());
        assertEquals(material.bits(), quad.get("material").getAsInt());
        JsonObject vertex = quad.getAsJsonArray("vertices").get(0).getAsJsonObject();
        assertEquals(JsonParser.parseString("[3.5,0.0,0.0]"), vertex.get("position"));
        assertEquals(JsonParser.parseString("[0.25,0.75]"), vertex.get("uv"));
        assertEquals(0xF000F0, vertex.get("light").getAsInt());
    }

    @Test void workerAndUploadKeepOriginalSubmissionAcrossFrames() throws Exception {
        Task task = new Task();
        AtomicReference<ChunkJobResult<ChunkTaskOutput>> delivered = new AtomicReference<>();
        var job = new ChunkJobTyped<>(task, delivered::set);
        CaptureContext root = session.context();
        session.endFrame(true);
        session.beginFrame(41, Map::of);
        try (var worker = Executors.newSingleThreadExecutor()) {
            worker.submit(() -> {
                job.execute(null);
                assertNull(RenderCaptures.context());
            }).get();
        }
        var result = (ChunkTaskOutput) assertInstanceOf(ChunkJobResult.Success.class, delivered.get()).output();
        CaptureContext build = result.renderCapture();
        assertEquals(40, build.frameId());
        assertEquals(task.section.captureSubject(), build.subject());
        assertNotEquals(root.operationId(), build.operationId());
        assertTrue(result.hasCaptureTask());
        result.beginProfileUpload(0);
        result.finishProfileTask(TaskEvent.Stage.UPLOAD_SUBMITTED, 0, 0);
        result.finishProfileTask(TaskEvent.Stage.DISCARDED_ABORTED, 0, -1);
        assertFalse(result.hasCaptureTask());
        assertEquals(41, session.context().frameId());
        session.stop("test_finished");
        List<JsonObject> events = events();
        assertEquals(List.of("terrain_submitted", "terrain_execution_started", "terrain_executed",
            "terrain_upload_started", "terrain_upload_submitted"), types(events));
        for (JsonObject event : events) {
            assertEquals(40, event.get("frameId").getAsLong());
        }
        long submitted = events.getFirst().get("operationId").getAsLong();
        assertEquals(submitted, parent(build.operationId()));
        assertEquals(build.operationId(), events.get(1).get("operationId").getAsLong());
        assertEquals(build.operationId(), events.get(2).get("operationId").getAsLong());
        assertEquals(build.operationId(), parent(events.get(3).get("operationId").getAsLong()));
        assertEquals(build.operationId(), parent(events.get(4).get("operationId").getAsLong()));
        assertEquals(task.section.captureId(), events.getLast().getAsJsonObject("data").get("sectionId").getAsLong());
    }

    @Test void queuedCancellationReleasesContextAndRecordsOneOutcome() throws IOException {
        Task task = new Task();
        var job = new ChunkJobTyped<>(task, result -> assertNull(result));
        job.setCancelled();
        job.execute(null);
        assertEquals(1, task.releases);
        assertFalse(job.isStarted());
        session.stop("test_finished");
        assertEquals(List.of("terrain_submitted", "terrain_cancelled_before_execution"), types(events()));
    }

    @Test void deferredHandoffAndExecutionFailureHaveDistinctOutcomes() throws IOException {
        Task deferred = new Task();
        deferred.deferred = true;
        new ChunkJobTyped<>(deferred, result -> assertNull(result)).execute(null);
        Task failed = new Task();
        failed.failure = new IllegalStateException("mesh build failed");
        new ChunkJobTyped<>(failed, result -> assertSame(failed.failure,
            assertInstanceOf(ChunkJobResult.Failure.class, result).throwable())).execute(null);
        session.stop("test_finished");
        assertEquals(List.of("terrain_submitted", "terrain_execution_started", "terrain_deferred",
            "terrain_submitted", "terrain_execution_started", "terrain_failed"), types(events()));
        assertEquals(IllegalStateException.class.getName(), events().getLast().getAsJsonObject("data").get("exception").getAsString());
    }

    @Test void oldTaskDoesNotAttachItselfToANewRecording() throws IOException {
        AtomicReference<ChunkJobResult<ChunkTaskOutput>> delivered = new AtomicReference<>();
        var job = new ChunkJobTyped<>(new Task(), delivered::set);
        session.endFrame(true);
        session.stop("restart");
        assertTrue(session.request(CaptureSession.Mode.CONTINUOUS));
        session.beginFrame(42, Map::of);
        CaptureContext current = session.context();
        job.execute(null);
        var result = (ChunkTaskOutput) assertInstanceOf(ChunkJobResult.Success.class, delivered.get()).output();
        assertNull(result.renderCapture());
        result.beginProfileUpload(0);
        result.finishProfileTask(TaskEvent.Stage.UPLOAD_SUBMITTED, 0, 0);
        assertEquals(current, session.context());
        session.stop("test_finished");
        assertTrue(events().isEmpty());
    }

    @Test void deferredCaptureAndFinishKeepOriginalFrameThroughScheduler() throws IOException {
        runDeferred(false);
        session.stop("test_finished");
        List<JsonObject> events = events();
        assertEquals(List.of("terrain_deferred_capture_started", "terrain_deferred_capture_completed",
            "terrain_submitted", "terrain_execution_started", "terrain_executed"), types(events));
        assertTrue(events.stream().allMatch(event -> event.get("frameId").getAsLong() == 40));
    }

    @Test void obsoleteDeferredMeshRecordsDiscardWithoutExecutingHandler() throws IOException {
        runDeferred(true);
        session.stop("test_finished");
        List<JsonObject> events = events();
        assertEquals(List.of("terrain_deferred_discarded"), types(events));
        assertEquals("obsolete", events.getFirst().getAsJsonObject("data").get("reason").getAsString());
        assertEquals(40, events.getFirst().get("frameId").getAsLong());
    }

    private void runDeferred(boolean obsolete) {
        ChunkBuilder builder = new ChunkBuilder(ChunkBuilder.ManagedBlocker.NONE, () -> new ChunkBuildContext(null), -1);
        var queue = new ArrayList<Runnable>();
        var results = new ConcurrentLinkedQueue<ChunkJobResult<? extends ChunkTaskOutput>>();
        DeferredMeshScheduler scheduler = new DeferredMeshScheduler(null, builder, RecordingDeferredSlice::new,
            queue::add, queue::remove, results);
        RenderSection section = new RenderSection(null, 3, 4, 5, 0);
        try {
            DeferredSectionMesh mesh;
            try (CaptureScope ignored = RenderCaptures.open(section.captureSubject(), "terrain_build", 0, false)) {
                mesh = new DeferredSectionMesh(new DeferredSectionMesh.Handler() {
                    @Override public boolean isObsolete() { return obsolete; }
                    @Override public ChunkJobResult<ChunkBuildOutput> captureDeferred(DeferredSectionMesh value) {
                        assertFalse(obsolete);
                        assertEquals(40, RenderCaptures.context().frameId());
                        return null;
                    }
                    @Override public ChunkBuildOutput finishDeferred(DeferredSectionMesh value, ChunkBuildContext context) {
                        assertFalse(obsolete);
                        return new ChunkBuildOutput(section, null, Reference2ReferenceMaps.emptyMap(), 40);
                    }
                    @Override public void retryLater(DeferredSectionMesh value) { fail("Unexpected retry"); }
                }, new CancellationToken() {
                    @Override public boolean isCancelled() { return false; }
                    @Override public void setCancelled() { fail("Unexpected cancellation"); }
                }, scheduler.acquireBuffers(),
                    ((RecordingDeferredSlice) scheduler.acquireSlice()).attachSnapshot(), true, 1, 0);
            }
            scheduler.submit(mesh);
            session.endFrame(true);
            session.beginFrame(41, Map::of);
            CaptureContext current = session.context();
            scheduler.runImportant();
            assertEquals(current, session.context());
            assertEquals(0, scheduler.pendingCount());
            if (obsolete) {
                assertTrue(results.isEmpty());
            } else {
                var result = (ChunkTaskOutput) assertInstanceOf(ChunkJobResult.Success.class, results.poll()).output();
                assertEquals(40, result.renderCapture().frameId());
                assertNotEquals(mesh.renderCapture().operationId(), result.renderCapture().operationId());
            }
        } finally {
            scheduler.markDestroyed();
            builder.shutdown();
            scheduler.releaseOrphans();
        }
    }

    private static List<JsonObject> events() throws IOException {
        return Files.readAllLines(session.status().file()).stream()
            .map(line -> JsonParser.parseString(line).getAsJsonObject())
            .filter(record -> record.get("type").getAsString().startsWith("terrain_")).toList();
    }

    private static List<String> types(List<JsonObject> events) {
        return events.stream().map(event -> event.get("type").getAsString()).toList();
    }

    private static long parent(long operation) throws IOException {
        return Files.readAllLines(session.status().file()).stream()
            .map(line -> JsonParser.parseString(line).getAsJsonObject())
            .filter(record -> record.get("type").getAsString().equals("operation_begin")
                && record.get("operationId").getAsLong() == operation)
            .findFirst().orElseThrow().get("parentOperationId").getAsLong();
    }

    private static final class Task extends ChunkBuilderTask<ChunkTaskOutput> {
        final RenderSection section = new RenderSection(null, 3, 4, 5, 0);
        boolean deferred;
        RuntimeException failure;
        int releases;

        @Override public RenderSection captureSection() { return section; }
        @Override public boolean captureDeferred() { return deferred; }
        @Override public ChunkTaskOutput execute(ChunkBuildContext context, CancellationToken cancellation) {
            if (failure != null) throw failure;
            return deferred ? null : new ChunkBuildOutput(section, null, Reference2ReferenceMaps.emptyMap(), 40);
        }
        @Override public void releaseUnstartedContext() { releases++; }
    }
}
