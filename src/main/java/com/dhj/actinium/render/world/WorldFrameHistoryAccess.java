package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.HandMatrices;
import com.dhj.actinium.api.render.world.RenderSize;

import java.util.Set;

/** Gives the render-thread scheduler access to temporal history and projection capture. */
interface WorldFrameHistoryAccess {
    /** Checks continuity and returns the reasons to invalidate history before choosing jitter. */
    Set<HistoryResetReason> prepare(RenderSize input, RenderSize output);

    /** Starts capture for the prepared frame using the requested input-pixel jitter. */
    void begin(ProjectionJitter jitter, RenderSize input);

    /** Returns the captured camera matrices and any valid previous camera matrices for reconstruction. */
    CameraMatrices camera();

    /** Returns the captured hand and arm transforms and any valid previous transforms for reconstruction. */
    HandMatrices hands();

    /** Returns the jitter applied to the scene projection, or zero if it stayed stable. */
    ProjectionJitter appliedJitter();

    /** Restores the stable world projection once while keeping the captured frame available for commit. */
    void finishProjection();

    /** Publishes the successfully presented frame as history for the next temporal frame. */
    void commit();

    /** Discards the prepared frame and previous history so a later frame starts without history. */
    void reset();

    /** Drops references to the departing world and camera, and records the change for the next frame. */
    void worldChanged();
}

final class WorldFrameHistoryAccessImpl implements WorldFrameHistoryAccess {
    @Override
    public Set<HistoryResetReason> prepare(RenderSize input, RenderSize output) {
        return WorldFrameHistory.prepare(input, output);
    }

    @Override
    public void begin(ProjectionJitter jitter, RenderSize input) {
        WorldFrameHistory.begin(jitter, input);
    }

    @Override
    public CameraMatrices camera() {
        return WorldFrameHistory.camera();
    }

    @Override
    public HandMatrices hands() {
        return WorldFrameHistory.hands();
    }

    @Override
    public ProjectionJitter appliedJitter() {
        return WorldFrameHistory.appliedJitter();
    }

    @Override
    public void finishProjection() {
        WorldFrameHistory.finishProjection();
    }

    @Override
    public void commit() {
        WorldFrameHistory.commit();
    }

    @Override
    public void reset() {
        WorldFrameHistory.reset();
    }

    @Override
    public void worldChanged() {
        WorldFrameHistory.worldChanged();
    }
}
