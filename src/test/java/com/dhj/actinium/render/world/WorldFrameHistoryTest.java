package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.HandMatrices;
import com.dhj.actinium.api.render.world.RenderSize;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldFrameHistoryTest {
    private static final RenderSize INPUT = new RenderSize(640, 360);
    private static final RenderSize OUTPUT = new RenderSize(1280, 720);
    private static final HandMatrices.Frame HIDDEN_HANDS = new HandMatrices.Frame(null, null, null, null);
    private final Object world = new Object();
    private final Object viewEntity = new Object();

    @Test
    void previousSnapshotsAdvanceOnlyOnCommit() {
        TemporalFrameHistory history = new TemporalFrameHistory();
        CameraMatrices.Frame first = cameraAt(0);
        CameraMatrices.Frame second = cameraAt(1);
        HandMatrices.Frame visibleHands = new HandMatrices.Frame(handTransform(), null, null, null);

        assertEquals(Set.of(HistoryResetReason.FIRST_FRAME), history.prepare(contextAt(0)));
        history.begin(INPUT);
        assertNull(history.camera(first).previous());
        assertNull(history.hands(visibleHands).previous());
        history.commit(first, visibleHands);

        assertTrue(history.prepare(contextAt(1)).isEmpty());
        history.begin(INPUT);
        CameraMatrices camera = history.camera(second);
        HandMatrices hands = history.hands(HIDDEN_HANDS);
        assertSame(first, camera.previous());
        assertSame(second, camera.current());
        assertSame(visibleHands, hands.previous());
        assertNull(hands.current().mainHand());
        history.commit(second, HIDDEN_HANDS);

        assertTrue(history.prepare(contextAt(2)).isEmpty());
        history.begin(INPUT);
        assertSame(second, history.camera(cameraAt(2)).previous());
        assertSame(HIDDEN_HANDS, history.hands(visibleHands).previous());
        assertSame(first, camera.previous());
        assertSame(visibleHands, hands.previous());
    }

    @Test
    void interruptedFramesDiscardThePreviousSnapshots() {
        TemporalFrameHistory history = historyWithPrevious();
        assertTrue(history.prepare(contextAt(1)).isEmpty());
        history.begin(INPUT);
        history.reset();
        history.reset();

        assertEquals(Set.of(HistoryResetReason.INTERRUPTED), history.prepare(contextAt(2)));
        history.begin(INPUT);
        assertNull(history.camera(cameraAt(2)).previous());
        assertNull(history.hands(HIDDEN_HANDS).previous());
        history.commit(cameraAt(2), HIDDEN_HANDS);
        assertTrue(history.prepare(contextAt(3)).isEmpty());
    }

    @Test
    void changingWorldOrDimensionInvalidatesHistory() {
        assertInvalidation(new TemporalFrameHistory.Context(new Object(), 0, viewEntity, 0, INPUT, OUTPUT, 0, 0, 0, 0),
            HistoryResetReason.WORLD_CHANGE);
        assertInvalidation(new TemporalFrameHistory.Context(world, -1, viewEntity, 0, INPUT, OUTPUT, 0, 0, 0, 0),
            HistoryResetReason.WORLD_CHANGE);
    }

    @Test
    void leavingAWorldDropsBothPreparedAndCommittedHistory() {
        TemporalFrameHistory history = historyWithPrevious();
        CameraMatrices.Frame current = cameraAt(1);
        history.prepare(contextAt(1));
        history.begin(INPUT);

        history.worldChanged();

        assertNull(history.camera(current).previous());
        assertNull(history.hands(HIDDEN_HANDS).previous());
        assertThrows(IllegalStateException.class, () -> history.commit(current, HIDDEN_HANDS));

        TemporalFrameHistory.Context nextWorld = new TemporalFrameHistory.Context(new Object(), 0, new Object(), 0,
            INPUT, OUTPUT, 0, 0, 0, 0);
        assertEquals(Set.of(HistoryResetReason.WORLD_CHANGE), history.prepare(nextWorld));
        history.begin(INPUT);
        history.commit(current, HIDDEN_HANDS);
        assertTrue(history.prepare(nextWorld).isEmpty());
    }

    @Test
    void changingCameraEntityOrViewModeInvalidatesHistory() {
        assertInvalidation(new TemporalFrameHistory.Context(world, 0, new Object(), 0, INPUT, OUTPUT, 0, 0, 0, 0),
            HistoryResetReason.CAMERA_CHANGE);
        assertInvalidation(new TemporalFrameHistory.Context(world, 0, viewEntity, 2, INPUT, OUTPUT, 0, 0, 0, 0),
            HistoryResetReason.CAMERA_CHANGE);
    }

    @Test
    void resizingEitherTargetInvalidatesHistory() {
        assertInvalidation(new TemporalFrameHistory.Context(world, 0, viewEntity, 0, new RenderSize(639, 359), OUTPUT, 0, 0, 0, 0),
            HistoryResetReason.RESIZE);
        assertInvalidation(new TemporalFrameHistory.Context(world, 0, viewEntity, 0, INPUT, new RenderSize(1281, 720), 0, 0, 0, 0),
            HistoryResetReason.RESIZE);
    }

    @Test
    void shaderReloadAndTeleportInvalidateHistory() {
        assertInvalidation(new TemporalFrameHistory.Context(world, 0, viewEntity, 0, INPUT, OUTPUT, 1, 0, 0, 0),
            HistoryResetReason.SHADER_RELOAD);
        assertInvalidation(contextAt(64), HistoryResetReason.TELEPORT);
    }

    @Test
    void jitterShiftsRasterCoordinatesByTheRequestedInputPixelsWithoutChangingDepth() {
        Matrix4f stable = new Matrix4f().translation(0.1f, 0.3f, 0).scale(2, 2, 1)
            .perspective((float) Math.toRadians(70), 16.0f / 9, 0.05f, 128.0f);
        Matrix4f original = new Matrix4f(stable);
        ProjectionJitter offset = new ProjectionJitter(0.25f, -0.375f);
        TemporalProjection projection = TemporalProjection.create(stable, offset, INPUT);

        assertTrue(projection.shifted());
        assertEquals(original, projection.stable());
        for (Vector4f point : new Vector4f[]{new Vector4f(0, 0, -1, 1), new Vector4f(2, -3, -40, 1)}) {
            Vector4f stableClip = projection.stable().transform(point, new Vector4f());
            Vector4f actualClip = projection.actual().transform(point, new Vector4f());
            assertEquals(offset.x(), pixel(actualClip.x, actualClip.w, INPUT.width())
                - pixel(stableClip.x, stableClip.w, INPUT.width()), 0.0001f);
            assertEquals(offset.y(), pixel(actualClip.y, actualClip.w, INPUT.height())
                - pixel(stableClip.y, stableClip.w, INPUT.height()), 0.0001f);
            assertEquals(stableClip.z, actualClip.z);
            assertEquals(stableClip.w, actualClip.w);
        }
        TemporalProjection zero = TemporalProjection.create(stable, ProjectionJitter.ZERO, INPUT);
        assertFalse(zero.shifted());
        assertEquals(original, zero.actual());
    }

    @Test
    void matrixSnapshotsAreIsolatedFromConstructorInputsAndAddonWrites() {
        float[] matrix = new Matrix4f().translation(2, 3, 4).get(new float[16]);
        float[] expected = matrix.clone();
        CameraMatrices.Position origin = new CameraMatrices.Position(0, 0, 0);
        CameraMatrices.Frame camera = new CameraMatrices.Frame(matrix, matrix, matrix, origin, origin, 0.05f, 128);
        HandMatrices.Transform hand = new HandMatrices.Transform(matrix, matrix, matrix, 0.125f);
        matrix[12] = 0;

        camera.stableProjection()[12] = 0;
        camera.actualProjection()[12] = 0;
        camera.modelView()[12] = 0;
        hand.stableProjection()[12] = 0;
        hand.actualProjection()[12] = 0;
        hand.modelView()[12] = 0;

        assertArrayEquals(expected, camera.stableProjection());
        assertArrayEquals(expected, camera.actualProjection());
        assertArrayEquals(expected, camera.modelView());
        assertArrayEquals(expected, hand.stableProjection());
        assertArrayEquals(expected, hand.actualProjection());
        assertArrayEquals(expected, hand.modelView());
    }

    private static float pixel(float clip, float w, int size) {
        return (clip / w + 1) * size / 2;
    }

    private void assertInvalidation(TemporalFrameHistory.Context changed, HistoryResetReason reason) {
        TemporalFrameHistory history = historyWithPrevious();
        assertEquals(Set.of(reason), history.prepare(changed));
        history.begin(changed.input());
        assertNull(history.camera(cameraAt(changed.x())).previous());
        assertNull(history.hands(HIDDEN_HANDS).previous());
    }

    private TemporalFrameHistory historyWithPrevious() {
        TemporalFrameHistory history = new TemporalFrameHistory();
        history.prepare(contextAt(0));
        history.begin(INPUT);
        history.commit(cameraAt(0), new HandMatrices.Frame(handTransform(), null, null, null));
        return history;
    }

    private TemporalFrameHistory.Context contextAt(double x) {
        return new TemporalFrameHistory.Context(world, 0, viewEntity, 0, INPUT, OUTPUT, 0, x, 0, 0);
    }

    private static CameraMatrices.Frame cameraAt(double x) {
        float[] matrix = new Matrix4f().get(new float[16]);
        CameraMatrices.Position origin = new CameraMatrices.Position(x, 0, 0);
        return new CameraMatrices.Frame(matrix, matrix, matrix, origin, origin, 0.05f, 128);
    }

    private static HandMatrices.Transform handTransform() {
        float[] matrix = new Matrix4f().get(new float[16]);
        return new HandMatrices.Transform(matrix, matrix, matrix, 0.125f);
    }
}
