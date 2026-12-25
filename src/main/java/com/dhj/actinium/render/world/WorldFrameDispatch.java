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
import com.dhj.actinium.api.render.world.ColorSpace;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.TemporalInputs;
import com.dhj.actinium.api.render.world.WorldRenderContext;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import com.dhj.actinium.api.render.world.WorldRenderTarget;
import com.dhj.actinium.render.world.WorldRenderRegistrations.Selection;
import net.coderbot.iris.rendertarget.ShaderFrame;
import net.minecraft.client.shader.Framebuffer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Applies selection changes at the outer frame boundary and owns the active algorithm and target. */
final class WorldFrameDispatch {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/WorldRendering");
    private static final Set<RenderCapability> TEMPORAL_INPUTS = Set.of(RenderCapability.CAMERA_MATRICES,
        RenderCapability.HAND_MATRICES, RenderCapability.PROJECTION_JITTER, RenderCapability.MOTION_VECTORS,
        RenderCapability.TEMPORAL_MASKS);

    private final WorldRenderRegistrations<WorldRenderProvider> registrations;
    private final Environment environment;
    private final Supplier<WorldFrameTargets> targetFactory;
    private final WorldFrameHistoryAccess history;

    private final FrameGenerationDispatch generation;
    private TemporalFrameInputs inputs;
    private WorldColorTarget reconstructed;
    private ShaderFrame shader;
    private boolean processedScene;
    private Throwable sceneFailure;
    private FrameTiming timing;
    private Set<HistoryResetReason> resets;
    private boolean processing;
    private boolean tracking;
    private boolean bypassed;
    private Session active;
    private WorldFrameTargets targets;
    private boolean drawing;
    private boolean awaitingDisplay;
    private RenderSize plannedInput;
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

    /** A second display loop or outer pass cannot inherit an image that never reached the window. */
    void beginDisplayFrame() {
        if (awaitingDisplay) skip();
    }

    void begin(float partialTicks) {
        beginDisplayFrame();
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
            plannedInput = input;
            if (!environment.supports(input)) {
                throw new IllegalArgumentException("World size exceeds the OpenGL limits: " + input);
            }
            boolean needsHistory = active.temporal() != null || generation.active();
            if (tracking && !needsHistory) {
                history.reset();
                inputs.close();
                inputs = null;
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
            shader = null;
            processedScene = false;
            sceneFailure = null;
            if (tracking) {
                if (inputs == null) inputs = new TemporalFrameInputs();
                inputs.begin(generation.active() || processing && requirements.contains(RenderCapability.MOTION_VECTORS),
                    generation.active() || processing && requirements.contains(RenderCapability.TEMPORAL_MASKS),
                    !resets.isEmpty());
            }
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
            if (sceneFailure != null) {
                fail(session.selection(), "reconstructing the shader scene", sceneFailure);
                return false;
            }
            bypassed = !processing;
            if (tracking) history.finishProjection();
            awaitingDisplay = true;
            return true;
        } catch (RuntimeException | Error failure) {
            fail(session.selection(), "presenting the world frame", failure);
            return false;
        }
    }

    /** Publishes camera and geometry history once Minecraft has swapped the real image. */
    boolean displayed() {
        if (!awaitingDisplay) {
            skip();
            return false;
        }
        Session session = active;
        try {
            long context = environment.contextHandle();
            if (session.context() != context) {
                refuse(session.selection(), CloseReason.DEVICE_LOST, "The OpenGL context changed during display", context);
                return false;
            }
            if (environment.presentationSuppressed()) {
                skip();
                return false;
            }
            awaitingDisplay = false;
            if (tracking) {
                history.commit();
                inputs.commit();
            }
            frameIndex++;
            lastSuccessStart = candidateStart;
            interrupted = false;
            return true;
        } catch (RuntimeException | Error failure) {
            fail(session.selection(), "committing displayed history", failure);
            return false;
        }
    }

    void captureOpaque() {
        if (tracking) inputs.captureOpaque(targets.target());
    }

    int layeredFramebuffer(int target) {
        return tracking ? inputs.layeredFramebuffer(target) : target;
    }

    boolean acceptsShaderInputs() {
        return active() && sceneFailure == null;
    }

    /** The pack keeps its original color and depth alive until final shading finishes. */
    int processShaderFrame(ShaderFrame candidate) {
        if (!acceptsShaderInputs()) return 0;
        if (candidate.colorTexture() == 0) {
            shader = candidate;
            return 0;
        }
        if (!processing) return 0;
        try {
            ColorSpace colorSpace = ColorSpace.valueOf(candidate.colorSpace().name());
            if (!active.selection().entry().provider().acceptsShaderScene(candidate.colorFormat(), colorSpace)) {
                return 0;
            }
            if (environment.contextHandle() != active.context()) {
                throw new IllegalStateException("The OpenGL context changed before shader reconstruction");
            }
            RenderSize size = targets.source().size();
            WorldRenderTarget source = new WorldRenderTarget(size, size, candidate.colorFormat());
            OpenGlFrame nativeGl = targets.openGl();
            try (var saved = new WorldFramebufferState()) {
                if (reconstructed == null) reconstructed = new WorldColorTarget(GL11.GL_LINEAR);
                reconstructed.bind(targets.output().size(), candidate.colorFormat());
                OpenGlFrame gl = new OpenGlFrame(candidate.colorTexture(), nativeGl.sourceDepthTexture(),
                    reconstructed.texture(), reconstructed.framebuffer());
                shader = candidate;
                process(source, reconstructed.description(), gl, nativeGl);
            }
            // Final now targets the native framebuffer. Commit the frame only after that pass succeeds.
            processedScene = true;
            return reconstructed.texture();
        } catch (RuntimeException | Error failure) {
            propagateFatal(failure);
            // Defer cleanup until Iris has finished sampling the original world attachments.
            sceneFailure = failure;
            return 0;
        }
    }

    private void present(OpenGlFrame gl) {
        if (sceneFailure != null) {
            targets.copyColor();
        } else if (!processedScene) {
            process(targets.source(), targets.output(), gl, gl);
        }
    }

    private void process(WorldRenderTarget source, WorldRenderTarget output, OpenGlFrame gl, OpenGlFrame nativeGl) {
        TemporalInputs auxiliary = tracking ? TemporalInputs.EMPTY : TemporalFrameInputs.shaderInputs(shader, source.size());
        WorldRenderFrame frame = new WorldRenderFrame(source, output, gl, tracking ? history.camera() : null,
            tracking ? history.hands() : null, tracking ? history.appliedJitter() : TemporalFrameInputs.shaderJitter(shader),
            auxiliary);
        if (tracking) {
            frame = inputs.resolve(frame, shader);
            if (generation.active()) {
                WorldRenderFrame preparation = gl == nativeGl ? frame : new WorldRenderFrame(source, targets.output(),
                    new OpenGlFrame(gl.sourceColorTexture(), gl.sourceDepthTexture(), nativeGl.outputColorTexture(),
                        nativeGl.outputFramebuffer()), frame.camera(), frame.hands(), frame.appliedJitter(),
                    frame.temporalInputs());
                generation.prepare(preparation, timing, resets);
            }
        }
        if (processing) active.algorithm().upscale(frame);
        else targets.copyColor();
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
        } else if (awaitingDisplay || !interrupted) {
            interruptHistory();
        }
    }

    private void interruptHistory() {
        awaitingDisplay = false;
        if (active != null && (tracking || active.temporal() != null)) {
            history.reset();
            if (inputs != null) inputs.reset();
            interrupted = true;
        }
    }

    boolean active() {
        return drawing && !processedScene;
    }

    boolean pending() {
        return drawing;
    }

    /** Only a successful reconstruction may be exported as an upscaled image. */
    RenderSize reconstructedInput() {
        return awaitingDisplay && processing ? plannedInput : null;
    }

    boolean usesTemporalSession() {
        return active != null && active.temporal() != null;
    }

    boolean matchesSelection(Selection<WorldRenderProvider> expected) {
        return active != null && active.selection() == expected && registrations.selection() == expected;
    }

    /** A failed auxiliary view must not deselect the live upscaler or prepare interpolated frames. */
    WorldFrameDispatch comparison(Selection<WorldRenderProvider> selection) {
        if (!matchesSelection(selection) || active.algorithm() == null || frameIndex == 0) {
            throw new IllegalStateException("Enable an upscaler and wait for a displayed frame");
        }
        Session live = active;
        var entry = selection.entry();
        var separate = new WorldRenderRegistrations<WorldRenderProvider>();
        separate.register(entry.id(), new WorldRenderProvider() {
            @Override
            public Set<RenderCapability> requirements() {
                return live.requirements();
            }

            @Override
            public UpscalingSession open() {
                if (!matchesSelection(selection) || active != live) {
                    throw new IllegalStateException("The displayed upscaler changed during comparison");
                }
                UpscalingSession additional = entry.provider().open();
                if (additional == live.algorithm()) {
                    throw new IllegalStateException("This upscaler requires a separate session for comparisons");
                }
                return additional;
            }
        });
        separate.activate(entry.id());
        return new WorldFrameDispatch(separate, environment, targetFactory, new WorldFrameHistoryAccessImpl(),
            new FrameGenerationDispatch(new WorldRenderRegistrations<>(), environment));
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
        shutdown(CloseReason.SHUTDOWN);
    }

    void shutdown(CloseReason reason) {
        registrations.shutdown();
        if (active != null) {
            closeActive(reason, environment.contextHandle());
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
        awaitingDisplay = false;
        frameIndex = 0;
        interrupted = false;
        if (session == null) {
            return;
        }

        boolean lostContext = session.context() != context;
        String id = name(session.selection());
        if (inputs != null) {
            TemporalFrameInputs owned = inputs;
            inputs = null;
            cleanup(id, "releasing temporal inputs", lostContext ? owned::abandon : owned::close);
        }
        if (reconstructed != null && !lostContext) cleanup(id, "releasing the shader scene", reconstructed::close);
        reconstructed = null;
        shader = null;
        processedScene = false;
        sceneFailure = null;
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

        /** Reports a real frame for which the backend intentionally skipped the swap. */
        boolean presentationSuppressed();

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
