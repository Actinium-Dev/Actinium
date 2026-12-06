package net.coderbot.iris.debug.flight;

import com.gtnewhorizons.angelica.glsm.hooks.GpuCheckpointType;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandPhase;
import com.gtnewhorizons.angelica.glsm.hooks.GpuCommandType;
import java.util.Objects;

/** Dispatches events only after the DEBUG artifact installs a recording destination. */
public final class GlFlightRecording {
    private static volatile GlFlightEvents events;

    private GlFlightRecording() {}

    public static void install(GlFlightEvents destination) {
        events = Objects.requireNonNull(destination, "destination");
    }

    public static void beginFrame(long frameId) {
        GlFlightEvents destination = events;
        if (destination != null) destination.beginFrame(frameId);
    }

    public static void endFrame() {
        GlFlightEvents destination = events;
        if (destination != null) destination.endFrame();
    }

    public static void beginSwap() {
        GlFlightEvents destination = events;
        if (destination != null) destination.beginSwap();
    }

    public static void endSwap() {
        GlFlightEvents destination = events;
        if (destination != null) destination.endSwap();
    }

    public static void markStage(String label) {
        GlFlightEvents destination = events;
        if (destination != null) destination.markStage(label);
    }

    public static boolean isEnabled() {
        GlFlightEvents destination = events;
        return destination != null && destination.isEnabled();
    }

    public static void requestCheckpoint(int commandCode) {
        GlFlightEvents destination = events;
        if (destination != null) destination.requestCheckpoint(commandCode);
    }

    public static void gpuCommand(GpuCommandType type, GpuCommandPhase phase, int program, int drawFramebuffer, int operand0, int operand1) {
        GlFlightEvents destination = events;
        if (destination != null) destination.gpuCommand(type, phase, program, drawFramebuffer, operand0, operand1);
    }

    public static void gpuCheckpoint(GpuCheckpointType type, long checkpointId, int commandCode) {
        GlFlightEvents destination = events;
        if (destination != null) destination.gpuCheckpoint(type, checkpointId, commandCode);
    }

    public static void beginStreamingSync(GlFlightStreamingSource source) {
        GlFlightEvents destination = events;
        if (destination != null) destination.beginStreamingSync(source);
    }

    public static void endStreamingSync(GlFlightStreamingSource source) {
        GlFlightEvents destination = events;
        if (destination != null) destination.endStreamingSync(source);
    }

    public static void dimensionChange(String previousDimension, String currentDimension) {
        GlFlightEvents destination = events;
        if (destination != null) destination.dimensionChange(previousDimension, currentDimension);
    }

    public static void beginPipelineCreate(String dimension) {
        GlFlightEvents destination = events;
        if (destination != null) destination.beginPipelineCreate(dimension);
    }

    public static void endPipelineCreate(String dimension) {
        GlFlightEvents destination = events;
        if (destination != null) destination.endPipelineCreate(dimension);
    }

    public static void beginPipelineDestroy(String dimension) {
        GlFlightEvents destination = events;
        if (destination != null) destination.beginPipelineDestroy(dimension);
    }

    public static void endPipelineDestroy(String dimension) {
        GlFlightEvents destination = events;
        if (destination != null) destination.endPipelineDestroy(dimension);
    }

    public static void closeNormally() {
        GlFlightEvents destination = events;
        if (destination != null) destination.closeNormally();
    }
}
