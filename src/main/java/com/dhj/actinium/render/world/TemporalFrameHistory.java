package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.HandMatrices;
import com.dhj.actinium.api.render.world.RenderSize;

import java.util.EnumSet;
import java.util.Set;

/** Tracks continuity between frames that reached presentation. */
final class TemporalFrameHistory {
    private static final double TELEPORT_DISTANCE_SQUARED = 8.0 * 8.0;

    private Context prepared;
    private Snapshot previous;
    private boolean interrupted;
    private boolean worldChanged;

    Set<HistoryResetReason> prepare(Context current) {
        EnumSet<HistoryResetReason> reasons = EnumSet.noneOf(HistoryResetReason.class);
        if (worldChanged) {
            reasons.add(HistoryResetReason.WORLD_CHANGE);
        }
        if (interrupted || prepared != null) {
            reasons.add(HistoryResetReason.INTERRUPTED);
        }
        if (previous == null) {
            if (reasons.isEmpty()) {
                reasons.add(HistoryResetReason.FIRST_FRAME);
            }
        } else {
            Context last = previous.context();
            if (last.world() != current.world() || last.dimension() != current.dimension()) {
                reasons.add(HistoryResetReason.WORLD_CHANGE);
            }
            if (last.camera() != current.camera() || last.perspective() != current.perspective()) {
                reasons.add(HistoryResetReason.CAMERA_CHANGE);
            }
            if (!last.input().equals(current.input()) || !last.output().equals(current.output())) {
                reasons.add(HistoryResetReason.RESIZE);
            }
            if (last.shaderRevision() != current.shaderRevision()) {
                reasons.add(HistoryResetReason.SHADER_RELOAD);
            }
            if (!reasons.contains(HistoryResetReason.WORLD_CHANGE) && !reasons.contains(HistoryResetReason.CAMERA_CHANGE)
                && last.distanceSquared(current) > TELEPORT_DISTANCE_SQUARED) {
                reasons.add(HistoryResetReason.TELEPORT);
            }
        }
        if (!reasons.isEmpty()) {
            previous = null;
        }
        prepared = current;
        return Set.copyOf(reasons);
    }

    void begin(RenderSize input) {
        if (prepared == null || !prepared.input().equals(input)) {
            throw new IllegalStateException("Temporal frame input must match the prepared render size");
        }
    }

    CameraMatrices camera(CameraMatrices.Frame current) {
        return new CameraMatrices(current, previous == null ? null : previous.camera());
    }

    HandMatrices hands(HandMatrices.Frame current) {
        return new HandMatrices(current, previous == null ? null : previous.hands());
    }

    void commit(CameraMatrices.Frame camera, HandMatrices.Frame hands) {
        if (prepared == null) {
            throw new IllegalStateException("Temporal history commit requires a prepared frame");
        }
        previous = new Snapshot(prepared, camera, hands);
        prepared = null;
        interrupted = false;
        worldChanged = false;
    }

    void reset() {
        interrupted |= previous != null || prepared != null;
        previous = null;
        prepared = null;
    }

    void worldChanged() {
        previous = null;
        prepared = null;
        interrupted = false;
        worldChanged = true;
    }

    record Context(Object world, int dimension, Object camera, int perspective,
                   RenderSize input, RenderSize output, int shaderRevision, double x, double y, double z) {
        double distanceSquared(Context other) {
            double dx = x - other.x;
            double dy = y - other.y;
            double dz = z - other.z;
            return dx * dx + dy * dy + dz * dz;
        }
    }

    private record Snapshot(Context context, CameraMatrices.Frame camera, HandMatrices.Frame hands) {
    }
}
