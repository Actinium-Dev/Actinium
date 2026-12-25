package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.framegeneration.FrameGenerationProvider;
import com.dhj.actinium.api.render.framegeneration.FrameGenerationSession;
import com.dhj.actinium.api.render.framegeneration.GeneratedFrame;
import com.dhj.actinium.api.render.framegeneration.NativeHandFrame;
import com.dhj.actinium.api.render.framegeneration.PresentationFrame;
import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.RenderCapability;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import com.dhj.actinium.api.render.world.WorldRenderTarget;
import com.dhj.actinium.render.frame.FramePacer;
import com.dhj.actinium.render.world.WorldRenderRegistrations.Selection;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.shader.Framebuffer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Coordinates the real world, HUD and swap callbacks without advancing world history on intermediate swaps. */
final class FrameGenerationDispatch {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/FrameGeneration");
    private static final Set<RenderCapability> REQUIRED = Set.of(RenderCapability.COLOR, RenderCapability.DEPTH,
        RenderCapability.CAMERA_MATRICES, RenderCapability.MOTION_VECTORS);

    private final WorldRenderRegistrations<FrameGenerationProvider> registrations;
    private final WorldFrameDispatch.Environment environment;
    private final Supplier<FramePresentation> presentationFactory;
    private final EnumSet<HistoryResetReason> resets = EnumSet.noneOf(HistoryResetReason.class);

    private Session session;
    private Candidate candidate;
    private NativeHandMotion hand;
    private RenderSize previousSize;
    private Candidate pendingDisplay;
    private FrameOutput output;
    private boolean awaitingDisplay;

    FrameGenerationDispatch(WorldRenderRegistrations<FrameGenerationProvider> registrations,
                            WorldFrameDispatch.Environment environment) {
        this(registrations, environment, FramePresentationImpl::new);
    }

    FrameGenerationDispatch(WorldRenderRegistrations<FrameGenerationProvider> registrations,
                            WorldFrameDispatch.Environment environment, Supplier<FramePresentation> presentationFactory) {
        this.registrations = registrations;
        this.environment = environment;
        this.presentationFactory = presentationFactory;
    }

    boolean active() {
        return session != null;
    }

    void beginDisplayFrame() {
        if (awaitingDisplay) skip();
        awaitingDisplay = active();
    }

    void begin() {
        Selection<FrameGenerationProvider> requested = registrations.selection();
        if (session != null && session.selection() != requested) {
            close(requested.releaseReason());
        }
        if (requested.entry() == null) return;

        try {
            if (session != null && !current()) return;
            String unsupported = environment.unsupported(REQUIRED);
            if (unsupported != null) {
                reject(requested, CloseReason.UNSUPPORTED, unsupported);
                return;
            }
            if (session == null) {
                open(requested);
                if (!current()) return;
            }
            if (candidate != null || pendingDisplay != null) invalidate(HistoryResetReason.INTERRUPTED);
            awaitingDisplay = true;
        } catch (RuntimeException | Error failure) {
            fail(requested, "starting the display frame", failure);
        }
    }

    private void open(Selection<FrameGenerationProvider> requested) {
        long context = environment.contextHandle();
        FramePresentation presentation = presentationFactory.get();
        try {
            if (!presentation.doubleBuffered()) {
                reject(requested, CloseReason.UNSUPPORTED, "Frame generation requires a double-buffered window");
                return;
            }
            try (var ignored = presentation.saveState()) {
                FrameGenerationSession algorithm = Objects.requireNonNull(requested.entry().provider().open(), "session");
                session = new Session(requested, context, algorithm, presentation);
                output = presentation.openOutput(algorithm);
            }
            resets.add(HistoryResetReason.FIRST_FRAME);
        } finally {
            if (session == null) {
                String id = requested.entry().id();
                if (environment.contextHandle() == context) {
                    WorldFrameDispatch.cleanup(id, "releasing presentation images", presentation::close);
                } else {
                    WorldFrameDispatch.cleanup(id, "forgetting lost presentation images", presentation::abandon);
                }
            }
        }
    }

    void prepare(WorldRenderFrame frame, FrameTiming timing, Set<HistoryResetReason> reasons) {
        if (!current()) return;
        Session owner = session;
        try {
            resets.addAll(reasons);
            if (resets.contains(HistoryResetReason.WORLD_CHANGE)) resets.remove(HistoryResetReason.FIRST_FRAME);
            if (previousSize != null && !previousSize.equals(frame.output().size())) {
                resets.add(HistoryResetReason.RESIZE);
            }
            Candidate next = new Candidate(frame, environment.nativeTarget(), timing, Set.copyOf(resets));
            try (var ignored = owner.presentation().saveState()) {
                owner.algorithm().prepare(frame, timing, next.reasons);
            }
            if (session == owner && current()) candidate = next;
        } catch (RuntimeException | Error failure) {
            fail(owner.selection(), "preparing world inputs", failure);
        }
    }

    boolean beginNativeHand(Framebuffer main) {
        if (candidate == null || candidate.hudless != 0 || !current()) return false;
        Session owner = session;
        try {
            if (!canPresent(candidate, main)) return false;
            if (hand == null) hand = new NativeHandMotion();
            hand.begin(!candidate.reasons.isEmpty());
            candidate.capturingHand = true;
            return true;
        } catch (RuntimeException | Error failure) {
            fail(owner.selection(), "starting native hand capture", failure);
            return false;
        }
    }

    void endNativeHand(Framebuffer main) {
        if (candidate == null || !candidate.capturingHand || !current()) return;
        Session owner = session;
        try {
            if (canPresent(candidate, main)) {
                hand.finish(main);
                candidate.capturingHand = false;
                candidate.hand = new NativeHandFrame(hand.vectors(), hand.depthTexture());
            }
        } catch (RuntimeException | Error failure) {
            fail(owner.selection(), "reconstructing native hand motion", failure);
        }
    }

    void capture(Framebuffer main) {
        if (candidate == null || candidate.hudless != 0 || !current()) return;
        Session owner = session;
        try {
            if (!canPresent(candidate, main)) return;
            if (candidate.capturingHand) {
                invalidate(HistoryResetReason.INTERRUPTED);
                return;
            }
            candidate.hudless = owner.presentation().capture(main);
        } catch (RuntimeException | Error failure) {
            fail(owner.selection(), "capturing the HUD-free scene", failure);
        }
    }

    boolean acceptsUi() {
        Candidate frame = candidate;
        return frame != null && Thread.currentThread() == frame.thread && frame.hudless != 0 && frame.ui == null;
    }

    void submitUi(int texture) {
        if (texture <= 0) throw new IllegalArgumentException("The UI texture id must be positive");
        if (!acceptsUi()) throw new IllegalStateException("No captured frame is waiting for a UI texture");
        if (texture == candidate.complete || texture == candidate.hudless || aliasesHand(candidate.hand, texture)) {
            throw new IllegalArgumentException("The UI layer must use a separate texture");
        }
        candidate.ui = texture;
    }

    void present(Framebuffer main) {
        if (pendingDisplay != null) return;
        Candidate frame = candidate;
        if (frame == null || frame.hudless == 0) {
            if (awaitingDisplay) skip();
            return;
        }
        candidate = null;
        if (!current()) return;
        Session owner = session;
        try {
            FramePresentation presentation = owner.presentation();
            presentation.endCapture();
            if (!canPresent(frame, main)) return;
            RenderSize size = frame.output.size();
            Integer ui = frame.ui;
            if (ui == null) ui = presentation.uiTexture(main);
            else presentation.validateUi(ui, size);
            PresentationFrame input = new PresentationFrame(frame.hudless, frame.complete, ui, frame.timing,
                size, frame.reasons, frame.hand);
            List<GeneratedFrame> images;
            try (var ignored = presentation.saveState()) {
                images = List.copyOf(owner.algorithm().generate(input));
            }
            if (session != owner || !current() || !canPresent(frame, main)) return;
            // Reset frames seed the provider's history but have no preceding image to interpolate from.
            if (frame.reasons.isEmpty() && !presentBatch(images, input, presentation)) {
                invalidate(HistoryResetReason.RESIZE);
                return;
            }
            pendingDisplay = frame;
        } catch (Exception | Error failure) {
            // LWJGL 2 can propagate a checked LWJGLException through the common swap method.
            fail(owner.selection(), "presenting generated frames", failure);
        }
    }

    boolean hasExternalSwap() {
        return output != null && pendingDisplay != null && !pendingDisplay.swapped;
    }

    /** Called by GLSM after pumping input, before the original GL window would swap. */
    boolean swapReal() {
        if (!hasExternalSwap() || !current()) return false;
        Candidate frame = pendingDisplay;
        Session owner = session;
        try {
            if (!canPresent(frame, environment.nativeTarget())) return false;
            try (var ignored = owner.presentation().saveState()) {
                frame.swapped = output.present(frame.complete, frame.output.size());
            }
            if (!frame.swapped) invalidate(HistoryResetReason.RESIZE);
            return frame.swapped;
        } catch (RuntimeException | Error failure) {
            fail(owner.selection(), "presenting the real image", failure);
            return frame.swapped;
        }
    }

    /** A real frame becomes eligible for interpolation only after Minecraft completes its window swap. */
    void displayed() {
        if (pendingDisplay == null || !current()) return;
        if (hasExternalSwap()) {
            reject(session.selection(), CloseReason.UNSUPPORTED, "The host bypassed the requested display swap");
            return;
        }
        Candidate frame = pendingDisplay;
        pendingDisplay = null;
        previousSize = frame.output.size();
        resets.clear();
        awaitingDisplay = false;
        Session owner = session;
        try (var ignored = owner.presentation().saveState()) {
            if (hand != null) {
                if (frame.hand != null) hand.commit();
                else hand.reset();
            }
            owner.algorithm().displayed(frame.timing);
        } catch (RuntimeException | Error failure) {
            fail(owner.selection(), "confirming the real frame swap", failure);
        }
    }

    private boolean presentBatch(List<GeneratedFrame> images, PresentationFrame input,
                                 FramePresentation presentation) {
        for (GeneratedFrame image : images) {
            if (!image.size().equals(input.size())) {
                throw new IllegalArgumentException("Generated images must match the native render size");
            }
            if (image.texture() == input.completeTexture() || image.texture() == input.hudlessTexture()
                || Objects.equals(input.transparentUiTexture(), image.texture())
                || aliasesHand(input.nativeHand(), image.texture())) {
                throw new IllegalArgumentException("A generated image must use a provider-owned output texture");
            }
            presentation.validate(image.texture(), image.size());
        }
        for (int i = 0; i < images.size(); i++) {
            GeneratedFrame image = images.get(i);
            if (output == null) {
                presentation.present(image, i, images.size());
            } else {
                try (var ignored = presentation.saveState()) {
                    if (!FramePacer.swapGenerated(i, images.size(), () -> output.present(image.texture(), image.size()))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static boolean aliasesHand(NativeHandFrame hand, int texture) {
        return hand != null && (texture == hand.depthTexture() || texture == hand.motionVectors().texture()
            || texture == hand.motionVectors().coverageMaskTexture());
    }

    private boolean canPresent(Candidate frame, Framebuffer main) {
        if (!frame.matches(main)) {
            invalidate(HistoryResetReason.RESIZE);
            return false;
        }
        if (session.presentation().suppressed()) {
            invalidate(HistoryResetReason.INTERRUPTED);
            return false;
        }
        return true;
    }

    void skip() {
        if (session == null) return;
        Selection<FrameGenerationProvider> requested = registrations.selection();
        if (session.selection() != requested) {
            close(requested.releaseReason());
        } else {
            invalidate(HistoryResetReason.INTERRUPTED);
        }
    }

    private void invalidate(HistoryResetReason reason) {
        if (hand != null) hand.reset();
        Candidate previous = candidate;
        candidate = null;
        pendingDisplay = null;
        awaitingDisplay = false;
        resets.add(reason);
        if ((output != null || previous != null && previous.hudless != 0) && current()) {
            Session owner = session;
            try {
                if (previous != null && previous.hudless != 0) owner.presentation().endCapture();
                if (output != null) output.hide();
            } catch (RuntimeException | Error failure) {
                fail(owner.selection(), "discarding the incomplete display frame", failure);
            }
        }
    }

    void worldChanged() {
        if (session != null) {
            close(CloseReason.WORLD_CHANGE);
            resets.add(HistoryResetReason.WORLD_CHANGE);
        }
    }

    void shutdown() {
        registrations.shutdown();
        if (session != null) close(CloseReason.SHUTDOWN);
    }

    private boolean current() {
        if (session == null) return false;
        if (session.context() == environment.contextHandle()) return true;
        reject(session.selection(), CloseReason.DEVICE_LOST, "The original OpenGL context was lost");
        return false;
    }

    private void reject(Selection<FrameGenerationProvider> selection, CloseReason reason, String message) {
        LOGGER.warn("Frame generation provider {}: {}", selection.entry().id(), message);
        registrations.reject(selection);
        if (session != null) close(reason);
    }

    private void fail(Selection<FrameGenerationProvider> selection, String stage, Throwable failure) {
        LOGGER.error("Frame generation provider {} failed while {}", selection.entry().id(), stage, failure);
        registrations.reject(selection);
        if (session != null && session.selection() == selection) close(CloseReason.FAILED);
        WorldFrameDispatch.propagateFatal(failure);
    }

    private void close(CloseReason reason) {
        Session owner = session;
        session = null;
        candidate = null;
        pendingDisplay = null;
        awaitingDisplay = false;
        previousSize = null;
        resets.clear();

        String id = owner.selection().entry().id();
        if (output != null) {
            FrameOutput owned = output;
            output = null;
            WorldFrameDispatch.cleanup(id, "closing the presentation surface", owned::close);
        }
        if (hand != null) {
            NativeHandMotion owned = hand;
            hand = null;
            WorldFrameDispatch.cleanup(id, "releasing native hand inputs",
                environment.contextHandle() == owner.context() ? owned::close : owned::abandon);
        }
        if (environment.contextHandle() != owner.context()) {
            WorldFrameDispatch.cleanup(id, "forgetting lost presentation images", owner.presentation()::abandon);
            WorldFrameDispatch.cleanup(id, "discarding the lost session",
                () -> owner.algorithm().close(CloseReason.DEVICE_LOST));
            return;
        }
        WorldFrameDispatch.cleanup(id, "ending UI capture", owner.presentation()::endCapture);
        WorldFrameDispatch.cleanup(id, "closing the frame generation session", () -> {
            try (var ignored = owner.presentation().saveState()) {
                owner.algorithm().close(reason);
            }
        });
        if (environment.contextHandle() == owner.context()) {
            WorldFrameDispatch.cleanup(id, "releasing presentation images", owner.presentation()::close);
        } else {
            WorldFrameDispatch.cleanup(id, "forgetting lost presentation images", owner.presentation()::abandon);
        }
    }

    private record Session(Selection<FrameGenerationProvider> selection, long context,
                           FrameGenerationSession algorithm, FramePresentation presentation) {}

    /** Only the native output survives prepare. World color, depth and motion vectors are borrowed in that callback. */
    private static final class Candidate {
        private final Thread thread = Thread.currentThread();
        private final Framebuffer target;
        private final int colorVersion;
        private final WorldRenderTarget output;
        private final int complete;
        private final FrameTiming timing;
        private final Set<HistoryResetReason> reasons;
        private int hudless;
        private Integer ui;
        private NativeHandFrame hand;
        private boolean capturingHand;
        private boolean swapped;

        Candidate(WorldRenderFrame frame, Framebuffer target, FrameTiming timing, Set<HistoryResetReason> reasons) {
            this.target = target;
            this.colorVersion = ((IRenderTargetExt) target).iris$getColorBufferVersion();
            this.output = frame.output();
            this.complete = frame.openGl().outputColorTexture();
            this.timing = timing;
            this.reasons = reasons;
        }

        boolean matches(Framebuffer main) {
            return main == target && ((IRenderTargetExt) main).iris$getColorBufferVersion() == colorVersion
                && main.framebufferObject > 0 && main.framebufferTexture == complete
                && main.framebufferWidth == output.size().width() && main.framebufferHeight == output.size().height()
                && main.framebufferTextureWidth == output.textureSize().width()
                && main.framebufferTextureHeight == output.textureSize().height();
        }
    }
}
