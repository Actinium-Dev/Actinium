package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.FramePlan;
import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.upscaling.RenderCapability;
import com.dhj.actinium.api.render.upscaling.TemporalSession;
import com.dhj.actinium.api.render.upscaling.UpscalingSession;
import com.dhj.actinium.api.render.upscaling.WorldRenderProvider;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.TemporalInputs;
import com.dhj.actinium.api.render.world.WorldRenderContext;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import com.dhj.actinium.render.world.WorldRenderRegistrations.Selection;
import net.minecraft.client.shader.Framebuffer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Applies selection changes at the outer frame boundary and owns the active algorithm and target. */
final class WorldFrameDispatch {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/WorldRendering");
    private static final Set<RenderCapability> TEMPORAL_INPUTS = Set.of(RenderCapability.CAMERA_MATRICES,
        RenderCapability.HAND_MATRICES, RenderCapability.PROJECTION_JITTER, RenderCapability.MOTION_VECTORS);

    private final WorldRenderRegistrations<WorldRenderProvider> registrations;
    private final Environment environment;
    private final Supplier<WorldFrameTargets> targetFactory;
    private final WorldFrameHistoryAccess history;

    private final FrameGenerationDispatch generation;
    private CameraMotionVectors vectors;
    private FrameTiming timing;
    private Set<HistoryResetReason> resets;
    private boolean processing;
    private boolean tracking;
    private boolean bypassed;
    private Session active;
    private WorldFrameTargets targets;
    private boolean drawing;
    private long candidateStart;
    private long lastSuccessStart;
    private long frameIndex;
    private boolean interrupted;

    WorldFrameDispatch(WorldRenderRegistrations<WorldRenderProvider> registrations, Environment environment,
                       Supplier<WorldFrameTargets> targetFactory, WorldFrameHistoryAccess history, FrameGenerationDispatch generation) {
        this.generation = generation;
        this.registrations = registrations;
        this.environment = environment;
        this.targetFactory = targetFactory;
        this.history = history;
    }

    void begin(float partialTicks) {
        Selection<WorldRenderProvider> requested = registrations.selection();
        boolean idle = requested.entry() == null && !generation.active();
        if (idle && active == null) {
            return;
        }

        long context = environment.contextHandle();
        if (active != null && active.context() != context) {
            boolean selected = requested.entry() == active.selection().entry();
            refuse(selected ? requested : active.selection(), CloseReason.DEVICE_LOST,
                "The OpenGL context changed or was lost", context);
            if (selected) {
                return;
            }
        }
        if (active != null && (idle || active.selection() != requested)) {
            closeActive(requested.releaseReason(), context);
        }
        if (idle) {
            return;
        }

        String stage = "checking capabilities";
        try {
            if (requested.entry() == null && active == null) {
                active = new Session(requested, null, null, Set.of(), context);
            }
            Set<RenderCapability> requirements = active == null
                ? Set.copyOf(requested.entry().provider().requirements()) : active.requirements();
            String unsupported = environment.unsupported(requirements);
            if (unsupported != null) {
                refuse(requested, CloseReason.UNSUPPORTED, unsupported, context);
                return;
            }
            String taaOption = environment.shaderPackTemporalAAOption();
            boolean temporal = active == null ? requirements.stream().anyMatch(TEMPORAL_INPUTS::contains)
                : active.temporal() != null;
            if (temporal && rejectTemporalAA(requested, context, taaOption)) {
                return;
            }
            if (active == null && !open(requested, context, requirements, temporal, taaOption)) {
                return;
            }

            Framebuffer main = environment.nativeTarget();
            RenderSize output = new RenderSize(main.framebufferWidth, main.framebufferHeight);
            long start = System.nanoTime();
            timing = new FrameTiming(frameIndex, frameIndex == 0 ? 0 : start - lastSuccessStart, partialTicks);
            stage = "planning the frame";
            WorldRenderContext frame = new WorldRenderContext(output, timing, taaOption != null);
            FramePlan plan = active.algorithm() == null ? FramePlan.bypass()
                : Objects.requireNonNull(active.algorithm().plan(frame), "plan");
            processing = plan.processing();
            if (!processing && !generation.active()) {
                skip();
                return;
            }

            RenderSize input = processing ? plan.input() : output;
            if (!environment.supports(input)) {
                throw new IllegalArgumentException("World size exceeds the OpenGL limits: " + input);
            }
            boolean needsHistory = active.temporal() != null || generation.active();
            if (tracking && !needsHistory) {
                history.reset();
                releaseVectors();
            }
            tracking = needsHistory;
            if (tracking) {
                stage = "preparing temporal history";
                prepareTemporal(processing ? active.temporal() : null, timing, input, output);
            }
            stage = "starting the world framebuffer";
            if (targets == null) {
                targets = targetFactory.get();
            }
            targets.begin(main, input);
            candidateStart = start;
            drawing = true;
        } catch (RuntimeException | Error failure) {
            fail(requested, stage, failure);
        }
    }

    private boolean rejectTemporalAA(Selection<WorldRenderProvider> requested, long context, String option) {
        if (option == null || requested.entry().provider().toleratesShaderPackTemporalAA()) {
            return false;
        }
        refuse(requested, CloseReason.UNSUPPORTED,
            "Disable the shader pack's " + option + " option before enabling temporal upscaling", context);
        return true;
    }

    private boolean open(Selection<WorldRenderProvider> requested, long context, Set<RenderCapability> requirements,
                         boolean requiresTemporal, String taaOption) {
        UpscalingSession algorithm = Objects.requireNonNull(requested.entry().provider().open(), "session");
        TemporalSession temporal = algorithm instanceof TemporalSession session ? session : null;
        active = new Session(requested, algorithm, temporal, requirements, context);
        if (requiresTemporal && temporal == null) {
            refuse(requested, CloseReason.UNSUPPORTED, "The required temporal inputs need a TemporalSession", context);
            return false;
        }
        // A provider may open a temporal session without declaring any temporal inputs.
        if (!requiresTemporal && temporal != null) {
            return !rejectTemporalAA(requested, context, taaOption);
        }
        return true;
    }

    private void prepareTemporal(TemporalSession temporal, FrameTiming timing, RenderSize input, RenderSize output) {
        EnumSet<HistoryResetReason> reasons = EnumSet.noneOf(HistoryResetReason.class);
        reasons.addAll(history.prepare(input, output));
        if (frameIndex == 0 && !reasons.contains(HistoryResetReason.WORLD_CHANGE)) {
            reasons.add(HistoryResetReason.FIRST_FRAME);
        }
        if (interrupted) {
            reasons.add(HistoryResetReason.INTERRUPTED);
        }
        resets = Set.copyOf(reasons);
        if (temporal != null) {
            if (bypassed) reasons.add(HistoryResetReason.INTERRUPTED);
            if (!reasons.isEmpty()) temporal.invalidateHistory(Set.copyOf(reasons));
        }
        history.begin(temporal == null ? ProjectionJitter.ZERO
            : Objects.requireNonNull(temporal.jitter(timing, input), "jitter"), input);
    }

    boolean finish() {
        if (!drawing) {
            return false;
        }
        drawing = false;
        Session session = active;
        try {
            long context = environment.contextHandle();
            if (session.context() != context) {
                refuse(session.selection(), CloseReason.DEVICE_LOST, "The OpenGL context changed before presentation", context);
                return false;
            }
            targets.present(this::present);
            bypassed = !processing;
            if (tracking) {
                history.finishProjection();
                history.commit();
            }
            frameIndex++;
            lastSuccessStart = candidateStart;
            interrupted = false;
            return true;
        } catch (RuntimeException | Error failure) {
            fail(session.selection(), "presenting the world frame", failure);
            return false;
        }
    }

    private void present(OpenGlFrame gl) {
        WorldRenderFrame frame = new WorldRenderFrame(targets.source(), targets.output(), gl,
            tracking ? history.camera() : null, tracking ? history.hands() : null,
            tracking ? history.appliedJitter() : ProjectionJitter.ZERO);
        if (tracking) {
            TemporalInputs inputs = TemporalInputSources.resolve(frame);
            if (inputs.motionVectors() == null && (generation.active()
                    || processing && active.requirements().contains(RenderCapability.MOTION_VECTORS))) {
                if (vectors == null) vectors = new CameraMotionVectors();
                inputs = inputs.withMotionVectors(vectors.render(frame.source().size(), gl.sourceDepthTexture(), frame.camera()));
            }
            frame = new WorldRenderFrame(frame.source(), frame.output(), gl, frame.camera(), frame.hands(),
                frame.appliedJitter(), inputs);
            if (generation.active()) generation.prepare(frame, timing, resets);
        }
        if (processing) active.algorithm().upscale(frame);
        else targets.copyColor();
    }

    private void releaseVectors() {
        if (vectors != null) {
            CameraMotionVectors owned = vectors;
            vectors = null;
            owned.close();
        }
    }

    void end() {
        if (!drawing) {
            return;
        }
        drawing = false;
        Session session = active;
        try {
            long context = environment.contextHandle();
            if (session.context() != context) {
                refuse(session.selection(), CloseReason.DEVICE_LOST, "The OpenGL context changed during world drawing",
                    context);
                return;
            }
            targets.abort();
            if (tracking) {
                history.finishProjection();
            }
            interruptHistory();
        } catch (RuntimeException | Error failure) {
            fail(session.selection(), "aborting the world frame", failure);
        }
    }

    void skip() {
        if (drawing || active == null) {
            return;
        }
        Selection<WorldRenderProvider> requested = registrations.selection();
        if (active.selection() != requested) {
            closeActive(requested.releaseReason(), environment.contextHandle());
        } else if (!interrupted) {
            interruptHistory();
        }
    }

    private void interruptHistory() {
        if (active != null && (tracking || active.temporal() != null)) {
            history.reset();
            interrupted = true;
        }
    }

    boolean active() {
        return drawing;
    }

    Framebuffer target() {
        return targets.target();
    }

    /** Closes world-bound resources without changing the requested provider. */
    void worldChanged() {
        if (active != null) {
            closeActive(CloseReason.WORLD_CHANGE, environment.contextHandle());
        }
    }

    void shutdown() {
        registrations.shutdown();
        if (active != null) {
            closeActive(CloseReason.SHUTDOWN, environment.contextHandle());
        }
    }

    private static String name(Selection<WorldRenderProvider> selection) {
        return selection.entry() == null ? "native frame generation" : selection.entry().id();
    }

    private void refuse(Selection<WorldRenderProvider> selection, CloseReason reason, String message, long context) {
        LOGGER.warn("World rendering provider {}: {}", name(selection), message);
        registrations.reject(selection);
        closeActive(reason, context);
    }

    private void fail(Selection<WorldRenderProvider> selection, String stage, Throwable failure) {
        LOGGER.error("World rendering provider {} failed while {}", name(selection), stage, failure);
        registrations.reject(selection);
        closeActive(CloseReason.FAILED, environment.contextHandle());
        propagateFatal(failure);
    }

    private void closeActive(CloseReason reason, long context) {
        Session session = active;
        WorldFrameTargets ownedTargets = targets;
        active = null;
        targets = null;
        drawing = false;
        frameIndex = 0;
        interrupted = false;
        if (session == null) {
            return;
        }

        boolean lostContext = session.context() != context;
        String id = name(session.selection());
        if (!lostContext) cleanup(id, "releasing camera motion vectors", this::releaseVectors);
        vectors = null;
        bypassed = false;
        if (tracking || session.temporal() != null) {
            tracking = false;
            if (!lostContext) {
                cleanup(id, "restoring the world projection", history::finishProjection);
            }
            cleanup(id, "resetting temporal history",
                reason == CloseReason.WORLD_CHANGE ? history::worldChanged : history::reset);
        }
        if (ownedTargets != null && !lostContext) {
            cleanup(id, "releasing the world framebuffer", ownedTargets::close);
        }
        if (session.algorithm() != null) {
            cleanup(id, "closing the session", () -> session.algorithm().close(lostContext ? CloseReason.DEVICE_LOST : reason));
        }
    }

    static void cleanup(String id, String stage, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | Error failure) {
            LOGGER.error("World rendering provider {} failed while {}", id, stage, failure);
            propagateFatal(failure);
        }
    }

    static void propagateFatal(Throwable failure) {
        if (failure instanceof VirtualMachineError error) {
            throw error;
        }
        if (failure instanceof ThreadDeath death) {
            throw death;
        }
    }

    /** Supplies the render-thread state needed to validate providers and select frame targets. */
    interface Environment {
        /** Returns Minecraft's native framebuffer for direct drawing and presentation. */
        Framebuffer nativeTarget();

        /** Identifies the current graphics context for resource ownership and context-loss checks. */
        long contextHandle();

        /** Returns a reason to reject the requested capabilities, or null when supported. */
        String unsupported(Set<RenderCapability> requirements);

        /** Returns the enabled temporal AA option name, or null when none was detected. */
        String shaderPackTemporalAAOption();

        /** Checks whether the input size fits the backend texture and viewport limits. */
        boolean supports(RenderSize size);
    }

    private record Session(Selection<WorldRenderProvider> selection, UpscalingSession algorithm, TemporalSession temporal,
                           Set<RenderCapability> requirements, long context) {
    }
}
