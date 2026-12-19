package com.dhj.actinium.render.world;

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
        RenderCapability.HAND_MATRICES, RenderCapability.PROJECTION_JITTER);

    private final WorldRenderRegistrations registrations;
    private final Environment environment;
    private final Supplier<WorldFrameTargets> targetFactory;
    private final WorldFrameHistoryAccess history;

    private Session active;
    private WorldFrameTargets targets;
    private boolean drawing;
    private long candidateStart;
    private long lastSuccessStart;
    private long frameIndex;
    private boolean interrupted;

    WorldFrameDispatch(WorldRenderRegistrations registrations, Environment environment,
                       Supplier<WorldFrameTargets> targetFactory, WorldFrameHistoryAccess history) {
        this.registrations = registrations;
        this.environment = environment;
        this.targetFactory = targetFactory;
        this.history = history;
    }

    void begin(float partialTicks) {
        Selection requested = registrations.selection();
        if (requested.entry() == null && active == null) {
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
        if (active != null && active.selection() != requested) {
            closeActive(requested.releaseReason(), context);
        }
        if (requested.entry() == null) {
            return;
        }

        String stage = "checking capabilities";
        try {
            WorldRenderProvider provider = requested.entry().provider();
            Set<RenderCapability> requirements = active == null
                ? Set.copyOf(provider.requirements()) : active.requirements();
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
            FrameTiming timing = new FrameTiming(frameIndex, frameIndex == 0 ? 0 : start - lastSuccessStart, partialTicks);
            stage = "planning the frame";
            WorldRenderContext frame = new WorldRenderContext(output, timing, taaOption != null);
            FramePlan plan = Objects.requireNonNull(active.algorithm().plan(frame), "plan");
            if (!plan.processing()) {
                skip();
                return;
            }

            RenderSize input = plan.input();
            if (!environment.supports(input)) {
                throw new IllegalArgumentException("World size exceeds the OpenGL limits: " + input);
            }
            if (active.temporal() != null) {
                stage = "preparing temporal history";
                prepareTemporal(active.temporal(), timing, input, output);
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

    private boolean rejectTemporalAA(Selection requested, long context, String option) {
        if (option == null || requested.entry().provider().toleratesShaderPackTemporalAA()) {
            return false;
        }
        refuse(requested, CloseReason.UNSUPPORTED,
            "Disable the shader pack's " + option + " option before enabling temporal upscaling", context);
        return true;
    }

    private boolean open(Selection requested, long context, Set<RenderCapability> requirements,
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
        if (!reasons.isEmpty()) {
            temporal.invalidateHistory(Set.copyOf(reasons));
        }
        history.begin(Objects.requireNonNull(temporal.jitter(timing, input), "jitter"), input);
    }

    void finish() {
        if (!drawing) {
            return;
        }
        drawing = false;
        Session session = active;
        boolean temporal = session.temporal() != null;
        try {
            long context = environment.contextHandle();
            if (session.context() != context) {
                refuse(session.selection(), CloseReason.DEVICE_LOST, "The OpenGL context changed before presentation", context);
                return;
            }
            targets.present(gl -> session.algorithm().upscale(new WorldRenderFrame(targets.source(), targets.output(), gl,
                temporal ? history.camera() : null, temporal ? history.hands() : null,
                temporal ? history.appliedJitter() : ProjectionJitter.ZERO)));
            if (temporal) {
                history.finishProjection();
                history.commit();
            }
            frameIndex++;
            lastSuccessStart = candidateStart;
            interrupted = false;
        } catch (RuntimeException | Error failure) {
            fail(session.selection(), "presenting the world frame", failure);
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
            if (session.temporal() != null) {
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
        Selection requested = registrations.selection();
        if (active.selection() != requested) {
            closeActive(requested.releaseReason(), environment.contextHandle());
        } else if (!interrupted) {
            interruptHistory();
        }
    }

    private void interruptHistory() {
        if (active != null && active.temporal() != null) {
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

    private void refuse(Selection selection, CloseReason reason, String message, long context) {
        LOGGER.warn("World rendering provider {}: {}", selection.entry().id(), message);
        registrations.reject(selection);
        closeActive(reason, context);
    }

    private void fail(Selection selection, String stage, Throwable failure) {
        LOGGER.error("World rendering provider {} failed while {}", selection.entry().id(), stage, failure);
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
        String id = session.selection().entry().id();
        if (session.temporal() != null) {
            if (!lostContext) {
                cleanup(id, "restoring the world projection", history::finishProjection);
            }
            cleanup(id, "resetting temporal history",
                reason == CloseReason.WORLD_CHANGE ? history::worldChanged : history::reset);
        }
        if (ownedTargets != null && !lostContext) {
            cleanup(id, "releasing the world framebuffer", ownedTargets::close);
        }
        cleanup(id, "closing the session", () -> session.algorithm().close(lostContext ? CloseReason.DEVICE_LOST : reason));
    }

    private static void cleanup(String id, String stage, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | Error failure) {
            LOGGER.error("World rendering provider {} failed while {}", id, stage, failure);
            propagateFatal(failure);
        }
    }

    private static void propagateFatal(Throwable failure) {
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

    private record Session(Selection selection, UpscalingSession algorithm, TemporalSession temporal,
                           Set<RenderCapability> requirements, long context) {
    }
}
