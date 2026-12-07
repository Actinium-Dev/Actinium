package com.dhj.actinium.debug.scene;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureGraphics;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOutput;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSessionImpl;
import com.gtnewhorizons.angelica.debugger.scene.CaptureStatus;
import com.gtnewhorizons.angelica.debugger.scene.JsonLineCaptureOutputImpl;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureResourceAction;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class CaptureSessionTest {
    @TempDir Path directory;

    private static CaptureOptions options(RenderSubject.Kind kind, String expression) {
        return new CaptureOptions(true, CaptureFilter.parse(kind, expression), EnumSet.allOf(CaptureEvidence.class));
    }

    private static RenderSubject entity(int id) {
        return new RenderSubject(RenderSubject.Kind.ENTITY, Map.of("id", Integer.toString(id), "type", "minecraft:pig"));
    }

    private CaptureSession start(CaptureSession.Mode mode, CaptureOptions options) {
        CaptureSession session = CaptureSession.create(directory.resolve("captures"));
        session.configure(options);
        assertTrue(session.request(mode));
        session.beginFrame(100, () -> Map.of("backend", "test"));
        return session;
    }

    private static List<JsonObject> records(CaptureSession session) throws IOException {
        return Files.readAllLines(session.status().file()).stream().map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
    }

    private static List<JsonObject> events(CaptureSession session, String type) throws IOException {
        return records(session).stream().filter(record -> type.equals(record.get("type").getAsString())).toList();
    }

    private static CaptureGraphics observations(Supplier<Map<String, ?>> snapshot) {
        return new CaptureGraphics() {
            @Override public Map<String, ?> snapshot() { return snapshot.get(); }
            @Override public boolean mark(String label) { return false; }
        };
    }

    @Test void disabledNeverExtractsEnvironmentOrCreatesFiles() {
        Path target = directory.resolve("disabled");
        try (CaptureSession session = CaptureSession.create(target)) {
            assertFalse(session.request(CaptureSession.Mode.NEXT_FRAME));
            session.beginFrame(1, () -> { throw new AssertionError("Disabled environment extraction"); });
            assertFalse(session.open(entity(7), "entity", 0, false).selected());
            assertFalse(session.wants(CaptureEvidence.STACKS));
            session.endFrame(true);
            assertFalse(Files.exists(target));
        }
    }

    @Test void manualRequestFreezesSelectionAndCompletesOneFrame() throws IOException {
        try (CaptureSession session = CaptureSession.create(directory)) {
            session.configure(options(RenderSubject.Kind.ENTITY, "id=7"));
            assertTrue(session.request(CaptureSession.Mode.NEXT_FRAME));
            assertFalse(session.request(CaptureSession.Mode.CONTINUOUS));
            session.configure(options(RenderSubject.Kind.ENTITY, "id=8"));
            session.beginFrame(99, () -> Map.of("backend", "test"));
            try (CaptureScope selected = session.open(entity(7), "entity", 0, false)) {
                assertTrue(selected.selected());
                session.event(CaptureEvidence.STATE, "program", Map.of("value", 17), CaptureStackSite.NONE);
            }
            try (CaptureScope excluded = session.open(entity(8), "entity", 0, false)) {
                assertFalse(excluded.selected());
                assertFalse(session.wants(CaptureEvidence.STACKS));
                session.event(CaptureEvidence.STATE, "program", Map.of("value", 22), CaptureStackSite.NONE);
            }
            session.endFrame(true);
            assertEquals(CaptureStatus.State.COMPLETE, session.status().state());
            assertEquals(1, events(session, "program").size());
            assertEquals(17, events(session, "program").getFirst().getAsJsonObject("data").get("value").getAsInt());
            assertEquals(records(session).size(), session.status().records());
            assertTrue(session.request(CaptureSession.Mode.NEXT_FRAME));
            session.beginFrame(100, Map::of);
            try (CaptureScope selected = session.open(entity(8), "entity", 0, false)) {
                assertTrue(selected.selected());
            }
            session.endFrame(true);
        }
    }

    @Test void evidenceFailureEndsRecordingAndAllowsScopesAndFramesToUnwind() throws IOException {
        try (CaptureSession session = start(CaptureSession.Mode.CONTINUOUS, options(RenderSubject.Kind.ANY, ""))) {
            try (CaptureScope ignored = session.open(entity(7), "renderer", 0, false)) {
                session.failed(new IllegalStateException("GPU readback failed"));
                assertEquals(CaptureStatus.State.FAILED, session.status().state());
                assertFalse(session.isActive());
                assertFalse(session.wants(CaptureEvidence.RESOURCES));
            }
            session.endFrame(true);
            assertEquals(CaptureStatus.State.FAILED, session.status().state());
            assertEquals("GPU readback failed", events(session, "capture_failure").getFirst().getAsJsonObject("data").get("message").getAsString());
            assertFalse(events(session, "session_end").getFirst().get("successful").getAsBoolean());
            assertTrue(session.request(CaptureSession.Mode.NEXT_FRAME));
            session.beginFrame(101, Map::of);
            session.endFrame(true);
            assertEquals(CaptureStatus.State.COMPLETE, session.status().state());
        }
    }

    @Test void sectionSelectionRetainsSharedBatchSubjectAndRestoresParent() throws IOException {
        try (CaptureSession session = start(CaptureSession.Mode.NEXT_FRAME, options(RenderSubject.Kind.SECTION, "x=3;y=4;z=5"))) {
            CaptureContext root = session.context();
            RenderSubject pass = new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", "solid"));
            RenderSubject selected = new RenderSubject(RenderSubject.Kind.SECTION, Map.of("x", "3", "y", "4", "z", "5"));
            RenderSubject excluded = new RenderSubject(RenderSubject.Kind.SECTION, Map.of("x", "6", "y", "4", "z", "5"));
            try (CaptureScope scope = session.openRelated(pass, "terrain_batch", 0, List.of(excluded, selected))) {
                assertTrue(scope.selected());
                assertEquals(pass, session.context().subject());
                assertEquals(root.frameId(), session.context().frameId());
                session.event(CaptureEvidence.STATE, "batch_state", Map.of("stateScope", "shared_batch"), CaptureStackSite.NONE);
            }
            assertEquals(root, session.context());
            try (CaptureScope scope = session.openRelated(pass, "terrain_batch", 0, List.of(excluded))) {
                assertFalse(scope.selected());
                assertFalse(session.wants(CaptureEvidence.STATE));
            }
            try (CaptureScope scope = session.openRelated(pass, "terrain_batch", 0, List.of())) {
                assertFalse(scope.selected());
            }
            assertEquals(root, session.context());
            session.endFrame(true);
            assertEquals(1, events(session, "batch_state").size());
        }
    }

    @Test void nestedViewsRestoreContextAcrossExceptionsAndRejectWrongCloseOrder() {
        try (CaptureSession session = start(CaptureSession.Mode.NEXT_FRAME, options(RenderSubject.Kind.ANY, ""))) {
            CaptureContext root = session.context();
            CaptureScope outer = session.open(new RenderSubject(RenderSubject.Kind.WORLD, Map.of()), "world", 3, true);
            CaptureContext world = session.context();
            CaptureScope inner = session.open(entity(3), "entity", 3, true);
            assertNotEquals(world.viewId(), session.context().viewId());
            assertThrows(IllegalStateException.class, outer::close);
            inner.close();
            assertEquals(world, session.context());
            outer.close();
            assertEquals(root, session.context());
            assertThrows(IllegalArgumentException.class, () -> {
                try (CaptureScope ignored = session.open(entity(4), "entity", 3, false)) {
                    throw new IllegalArgumentException("renderer failure");
                }
            });
            assertEquals(root, session.context());
            session.endFrame(false);
            assertEquals(CaptureStatus.State.FAILED, session.status().state());
        }
    }

    @Test void asynchronousBindingKeepsSubmissionFrameAndDoesNotCopyItsGraphicsContext() throws Exception {
        try (CaptureSession session = start(CaptureSession.Mode.CONTINUOUS, options(RenderSubject.Kind.ANY, ""));
             var executor = Executors.newSingleThreadExecutor()) {
            CaptureContext submission;
            try (CaptureScope ignored = session.open(entity(7), "submit", 31, true)) {
                submission = session.context();
            }
            session.endFrame(true);
            session.beginFrame(101, () -> { throw new AssertionError("Environment extracted twice"); });
            executor.submit(() -> {
                assertNull(session.context());
                try (CaptureScope ignored = session.bind(submission)) {
                    assertEquals(submission.frameId(), session.context().frameId());
                    assertEquals(submission.viewId(), session.context().viewId());
                    assertEquals(0, session.context().graphicsContextId());
                    session.event(CaptureEvidence.STATE, "worker", Map.of(), CaptureStackSite.NONE);
                }
                assertNull(session.context());
                try (CaptureScope ignored = session.open(entity(9), "unbound_worker", 0, false)) {
                    assertEquals(-1, session.context().frameId());
                }
            }).get();
            session.endFrame(true);
            session.stop("manual");
            assertEquals(submission.frameId(), events(session, "worker").getFirst().get("frameId").getAsLong());
        }
    }

    @Test void expiredAndNullBindingsSuppressEventsAndRestoreCurrentSession() throws IOException {
        try (CaptureSession session = start(CaptureSession.Mode.NEXT_FRAME, options(RenderSubject.Kind.ANY, ""))) {
            CaptureContext expired = session.context();
            session.endFrame(true);
            assertTrue(session.request(CaptureSession.Mode.NEXT_FRAME));
            session.beginFrame(101, Map::of);
            CaptureContext current = session.context();
            for (CaptureContext context : new CaptureContext[] { expired, null }) {
                try (CaptureScope binding = session.bind(context)) {
                    assertFalse(binding.selected());
                    assertNull(session.context());
                    try (CaptureScope operation = session.open(entity(7), "stale", 0, false)) {
                        assertFalse(operation.selected());
                        session.event(CaptureEvidence.STATE, "stale", Map.of(), CaptureStackSite.NONE);
                    }
                }
                assertEquals(current, session.context());
            }
            session.endFrame(true);
            assertTrue(events(session, "stale").isEmpty());
        }
    }

    @Test void repeatedEventsShareStacksButRetainEveryOccurrence() throws IOException {
        try (CaptureSession session = start(CaptureSession.Mode.NEXT_FRAME, options(RenderSubject.Kind.ANY, ""))) {
            for (int i = 0; i < 1500; i++) {
                session.event(CaptureEvidence.STATE_CHANGES, "state_change", Map.of("value", i), CaptureStackSite.CHANGE);
            }
            session.endFrame(true);
            List<JsonObject> changes = events(session, "state_change");
            assertEquals(1500, changes.size());
            assertEquals(1, changes.stream().map(change -> change.get("stackId").getAsLong()).distinct().count());
            assertEquals(1500, changes.stream().map(change -> change.get("sequence").getAsLong()).distinct().count());
            long stack = changes.getFirst().get("stackId").getAsLong();
            assertEquals(1, events(session, "stack").stream().filter(event -> event.get("stackId").getAsLong() == stack).count());
            assertEquals("change", changes.getFirst().get("stackSite").getAsString());
        }
    }

    @Test void anExecutingOldTaskCannotWriteIntoANewSession() throws Exception {
        try (CaptureSession session = start(CaptureSession.Mode.CONTINUOUS, options(RenderSubject.Kind.ANY, ""));
             var executor = Executors.newSingleThreadExecutor()) {
            CaptureContext submitted = session.context();
            CaptureScope binding = executor.submit(() -> session.bind(submitted)).get();
            session.endFrame(true);
            session.stop("manual");
            session.request(CaptureSession.Mode.NEXT_FRAME);
            session.beginFrame(101, Map::of);
            executor.submit(() -> {
                assertNull(session.context());
                assertFalse(session.wants(CaptureEvidence.STATE));
                try (CaptureScope operation = session.open(entity(5), "old_task", 0, false)) {
                    assertFalse(operation.selected());
                    session.event(CaptureEvidence.STATE, "old_task", Map.of(), CaptureStackSite.NONE);
                }
                binding.close();
                assertNull(session.context());
            }).get();
            session.endFrame(true);
            assertTrue(events(session, "old_task").isEmpty());
        }
    }

    @Test void frameAndScopeOwnershipViolationsPreserveTheValidOwnerState() throws Exception {
        try (CaptureSession session = start(CaptureSession.Mode.NEXT_FRAME, options(RenderSubject.Kind.ANY, ""));
             var executor = Executors.newSingleThreadExecutor()) {
            CaptureScope operation = session.open(entity(3), "entity", 0, false);
            CaptureContext expected = session.context();
            executor.submit(() -> {
                assertThrows(IllegalStateException.class, operation::close);
                assertThrows(IllegalStateException.class, () -> session.endFrame(true));
            }).get();
            assertEquals(expected, session.context());
            operation.close();
            session.endFrame(true);
            assertEquals(CaptureStatus.State.COMPLETE, session.status().state());
        }
    }

    @Test void disabledEvidenceDoesNotWriteEventsOrStackDefinitions() throws IOException {
        CaptureOptions selected = new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.ANY, ""),
            EnumSet.of(CaptureEvidence.STATE));
        try (CaptureSession session = start(CaptureSession.Mode.NEXT_FRAME, selected)) {
            assertFalse(session.wants(CaptureEvidence.STACKS));
            session.event(CaptureEvidence.PIXELS, "pixels", Map.of(), CaptureStackSite.DETECTION);
            session.event(CaptureEvidence.STATE, "state", Map.of(), CaptureStackSite.ENTRY);
            session.endFrame(true);
            assertTrue(events(session, "pixels").isEmpty());
            assertTrue(events(session, "stack").isEmpty());
            assertFalse(events(session, "state").getFirst().has("stackId"));
        }
    }

    @Test void stateQueriesRunOnlyInsideSelectedOperationsAndRestoreOnFailure() throws IOException {
        AtomicInteger queries = new AtomicInteger();
        try (CaptureSession session = new CaptureSessionImpl(JsonLineCaptureOutputImpl.factory(directory), System::nanoTime, observations(() -> {
            queries.incrementAndGet();
            return Map.of("program", 12);
        }))) {
            session.configure(options(RenderSubject.Kind.ENTITY, "id=7"));
            session.request(CaptureSession.Mode.NEXT_FRAME);
            session.beginFrame(1, Map::of);
            try (CaptureScope ignored = session.open(entity(8), "excluded", 0, false)) {
                assertEquals(0, queries.get());
            }
            try (CaptureScope ignored = session.open(entity(7), "selected", 0, false)) {
                assertEquals(1, queries.get());
            }
            assertEquals(2, queries.get());
            session.endFrame(true);
            assertEquals(2, events(session, "state_snapshot").size());
        }
        try (CaptureSession session = new CaptureSessionImpl(JsonLineCaptureOutputImpl.factory(directory), System::nanoTime, observations(() -> {
            throw new IllegalStateException("query failed");
        }))) {
            session.configure(options(RenderSubject.Kind.ANY, ""));
            session.request(CaptureSession.Mode.NEXT_FRAME);
            session.beginFrame(2, Map::of);
            session.endFrame(true);
            assertEquals(CaptureStatus.State.FAILED, session.status().state());
            assertNull(session.context());
        }
    }

    @Test void graphicsMarkersUseRecordedIdentitiesAndCloseAfterRenderFailure() throws IOException {
        List<String> markers = new ArrayList<>();
        CaptureGraphics graphics = new CaptureGraphics() {
            @Override public Map<String, ?> snapshot() { return Map.of(); }
            @Override public boolean mark(String label) { markers.add(label); return true; }
        };
        try (CaptureSession session = new CaptureSessionImpl(JsonLineCaptureOutputImpl.factory(directory), System::nanoTime, graphics)) {
            session.configure(options(RenderSubject.Kind.ENTITY, "id=7"));
            session.request(CaptureSession.Mode.NEXT_FRAME);
            session.beginFrame(15, Map::of);
            long context = session.graphicsContext(new Object());
            try (CaptureScope ignored = session.open(entity(8), "excluded", context, false)) {
                assertTrue(markers.isEmpty());
            }
            assertThrows(IllegalStateException.class, () -> {
                try (CaptureScope ignored = session.open(entity(7), "renderer", context, false)) {
                    throw new IllegalStateException("renderer failed");
                }
            });
            session.endFrame(false);
            assertEquals(2, markers.size());
            List<JsonObject> annotated = records(session).stream().filter(record -> record.has("graphicsMarker")).toList();
            assertEquals(2, annotated.size());
            assertEquals(markers, annotated.stream().map(record -> record.get("graphicsMarker").getAsString()).toList());
            assertEquals(annotated.getFirst().get("operationId"), annotated.getLast().get("operationId"));
            assertEquals(15, annotated.getFirst().get("frameId").getAsInt());
            assertTrue(annotated.stream().allMatch(record -> record.get("graphicsMarkerEmitted").getAsBoolean()));
            assertNull(session.context());
        }
    }

    @Test void asynchronousDriverErrorsRemainUnattributedAndAreNeverDeduplicated() throws Exception {
        try (CaptureSession session = start(CaptureSession.Mode.NEXT_FRAME, options(RenderSubject.Kind.ENTITY, "id=7"));
             var executor = Executors.newSingleThreadExecutor()) {
            executor.submit(() -> {
                for (int i = 0; i < 3; i++) session.driverMessage(12, "API", "ERROR", "HIGH", "driver test");
            }).get();
            session.endFrame(true);
            List<JsonObject> messages = events(session, "driver_message");
            assertEquals(3, messages.size());
            for (JsonObject message : messages) {
                assertFalse(message.has("frameId"));
                assertFalse(message.has("operationId"));
                assertEquals("unavailable", message.getAsJsonObject("data").get("attribution").getAsString());
                assertEquals("driver_callback", message.get("stackSite").getAsString());
            }
        }
    }

    @Test void retiredGraphicsContextsNeverReuseIdentityWithinSession() {
        try (CaptureSession session = start(CaptureSession.Mode.NEXT_FRAME, options(RenderSubject.Kind.ANY, ""))) {
            Object identity = new Object();
            long first = session.graphicsContext(identity);
            assertEquals(first, session.graphicsContext(identity));
            session.retireGraphicsContext(identity);
            assertNotEquals(first, session.graphicsContext(identity));
            assertEquals(0, session.graphicsContext(null));
            session.endFrame(true);
        }
    }

    @Test void resourceNamesRemainDistinctAcrossAllocationStorageAndContextLifetimes() throws IOException {
        try (CaptureSession session = start(CaptureSession.Mode.NEXT_FRAME, options(RenderSubject.Kind.ANY, ""))) {
            Object firstContext = new Object();
            long first = session.graphicsContext(firstContext);
            long second = session.graphicsContext(new Object());
            long texture = session.resource(first, "texture", 17, CaptureResourceAction.OBSERVE, Map.of());
            assertEquals(texture, session.resource(first, "texture", 17, CaptureResourceAction.OBSERVE, Map.of()));
            assertNotEquals(texture, session.resource(second, "texture", 17, CaptureResourceAction.OBSERVE, Map.of()));
            assertEquals(texture, session.resource(first, "texture", 17, CaptureResourceAction.STORAGE, Map.of("width", 32)));
            assertEquals(texture, session.resource(first, "texture", 17, CaptureResourceAction.DELETE_REQUEST, Map.of()));
            assertEquals(texture, session.resource(first, "texture", 17, CaptureResourceAction.OBSERVE, Map.of()));
            long replacement = session.resource(first, "texture", 17, CaptureResourceAction.CREATE, Map.of());
            assertNotEquals(texture, replacement);
            session.retireGraphicsContext(firstContext);
            long recreatedContext = session.graphicsContext(firstContext);
            assertNotEquals(replacement, session.resource(recreatedContext, "texture", 17, CaptureResourceAction.OBSERVE, Map.of()));
            session.endFrame(true);
            List<JsonObject> definitions = events(session, "resource");
            JsonObject storage = definitions.stream().filter(record -> record.get("action").getAsString().equals("storage")).findFirst().orElseThrow();
            assertEquals(texture, storage.get("resourceId").getAsLong());
            assertEquals(32, storage.getAsJsonObject("data").get("width").getAsInt());
            assertTrue(storage.get("storageGeneration").getAsLong() > 0);
        }
    }

    @Test void disableEndsRecordingAndArmedCancellationCreatesNoFile() throws IOException {
        try (CaptureSession session = start(CaptureSession.Mode.CONTINUOUS, options(RenderSubject.Kind.ANY, ""))) {
            session.configure(CaptureOptions.disabled());
            assertFalse(session.isActive());
            session.endFrame(true);
            assertNull(session.context());
            assertEquals("disabled", events(session, "session_end").getFirst().get("reason").getAsString());
            session.configure(options(RenderSubject.Kind.ANY, ""));
            assertTrue(session.request(CaptureSession.Mode.NEXT_FRAME));
            session.stop("world_exit");
            assertFalse(session.needsFrame());
            assertNull(session.status().file());
        }
    }

    @Test void unclosedOperationsFailTheSessionAndRestoreThreadState() {
        try (CaptureSession session = start(CaptureSession.Mode.NEXT_FRAME, options(RenderSubject.Kind.ANY, ""))) {
            CaptureScope leaked = session.open(entity(1), "entity", 0, false);
            session.endFrame(true);
            assertEquals(CaptureStatus.State.FAILED, session.status().state());
            assertNull(session.context());
            leaked.close();
            assertTrue(session.request(CaptureSession.Mode.NEXT_FRAME));
            session.beginFrame(101, Map::of);
            assertNotNull(session.context());
            session.endFrame(true);
            assertEquals(CaptureStatus.State.COMPLETE, session.status().state());
        }
    }

    @Test void fileFailureEndsRecordingReleasesOutputAndPreservesScopeRestoration() {
        for (String failureAt : List.of("append", "flush", "close")) {
            FailingOutput output = new FailingOutput(directory.resolve(failureAt));
            try (CaptureSession session = new CaptureSessionImpl(id -> output, System::nanoTime)) {
                session.configure(options(RenderSubject.Kind.ANY, ""));
                session.request(CaptureSession.Mode.NEXT_FRAME);
                session.beginFrame(1, Map::of);
                CaptureScope scope = session.open(entity(2), "entity", 0, false);
                output.failureAt = failureAt;
                session.event(CaptureEvidence.STATE, "probe", Map.of(), CaptureStackSite.NONE);
                scope.close();
                session.endFrame(true);
                assertEquals(CaptureStatus.State.FAILED, session.status().state(), failureAt);
                assertTrue(output.closeAttempts.get() > 0, failureAt);
                assertFalse(session.isActive());
                assertNull(session.context());
            }
        }
    }

    @Test void openAndEnvironmentFailuresDoNotEscapeIntoRendering() {
        try (CaptureSession session = new CaptureSessionImpl(id -> { throw new IOException("disk unavailable"); }, System::nanoTime)) {
            session.configure(options(RenderSubject.Kind.ANY, ""));
            session.request(CaptureSession.Mode.NEXT_FRAME);
            assertDoesNotThrow(() -> session.beginFrame(1, Map::of));
            assertEquals(CaptureStatus.State.FAILED, session.status().state());
        }
        FailingOutput output = new FailingOutput(directory.resolve("environment"));
        CaptureSession session = new CaptureSessionImpl(id -> output, System::nanoTime);
        session.configure(options(RenderSubject.Kind.ANY, ""));
        session.request(CaptureSession.Mode.NEXT_FRAME);
        session.beginFrame(1, () -> { throw new IllegalStateException("environment unavailable"); });
        assertEquals(CaptureStatus.State.FAILED, session.status().state());
        assertEquals(1, output.closeAttempts.get());
        session.close();
        assertThrows(IllegalStateException.class, () -> session.request(CaptureSession.Mode.NEXT_FRAME));
        assertThrows(IllegalStateException.class, () -> session.configure(CaptureOptions.disabled()));
    }

    private static final class FailingOutput implements CaptureOutput {
        private final Path path;
        private final AtomicInteger closeAttempts = new AtomicInteger();
        private String failureAt = "";

        private FailingOutput(Path path) { this.path = path; }
        @Override public Path path() { return path; }
        @Override public void append(Map<String, ?> record) throws IOException { check("append"); }
        @Override public void flush() throws IOException { check("flush"); }
        @Override public void close() throws IOException { closeAttempts.incrementAndGet(); check("close"); }
        private void check(String action) throws IOException {
            if (action.equals(failureAt)) throw new IOException("failed " + action);
        }
    }
}
