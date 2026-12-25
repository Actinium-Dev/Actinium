package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.HandMatrices;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.gtnewhorizons.angelica.compat.mojang.InteractionHand;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import net.coderbot.iris.Iris;
import net.coderbot.iris.pipeline.HandRenderer;
import net.coderbot.iris.shadows.ShadowRenderingState;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumHandSide;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.nio.FloatBuffer;
import java.util.Set;
import java.util.function.Supplier;

/** Captures temporal matrices on the render thread and publishes them only after presentation. */
public final class WorldFrameHistory {
    private static View view = new View();

    /** Projection hooks run sequentially, but each view retains its own candidate until the real swap. */
    static final class View {
        private final TemporalFrameHistory history = new TemporalFrameHistory();
        private Candidate candidate;

        void run(Runnable action) {
            View previous = view;
            view = this;
            try {
                action.run();
            } finally {
                view = previous;
            }
        }
    }

    private static TemporalProjection worldProjection;
    private static TemporalProjection backgroundProjection;
    // Forge listeners can recurse after presentation has already cleared worldProjection.
    private static long projectionPassId;
    private static long projectionContext;

    private WorldFrameHistory() {
    }

    public static Set<HistoryResetReason> prepare(RenderSize input, RenderSize output) {
        Minecraft mc = Minecraft.getMinecraft();
        Entity camera = mc.getRenderViewEntity();
        int shaderRevision = Iris.enabled ? Iris.getPipelineManager().getVersionCounterForSodiumShaderReload() : -1;
        return view.history.prepare(new TemporalFrameHistory.Context(mc.world, mc.world.provider.getDimension(), camera,
            mc.gameSettings.thirdPersonView, input, output, shaderRevision, camera.posX, camera.posY, camera.posZ));
    }

    public static void begin(ProjectionJitter jitter, RenderSize input) {
        long passId = RenderWorldRecursionGuard.outerPassId();
        if (passId == 0 || view.candidate != null) {
            throw new IllegalStateException("Temporal capture requires a new outer world pass");
        }
        view.history.begin(input);
        view.candidate = new Candidate(passId, jitter, input);
    }

    public static CameraMatrices camera() {
        return view.history.camera(requireCamera());
    }

    public static HandMatrices hands() {
        requireCamera();
        return view.history.hands(view.candidate.handFrame());
    }

    public static ProjectionJitter appliedJitter() {
        return view.candidate != null ? view.candidate.appliedJitter : ProjectionJitter.ZERO;
    }

    public static void commit() {
        view.history.commit(requireCamera(), view.candidate.handFrame());
        view.candidate = null;
    }

    public static void reset() {
        view.candidate = null;
        view.history.reset();
    }

    /** Discards frame captures and continuity data for the departing world. */
    public static void worldChanged() {
        view.candidate = null;
        view.history.worldChanged();
    }

    public static void captureActiveRenderInfo(FloatBuffer projection, FloatBuffer modelView) {
        RenderingState rendering = RenderingState.INSTANCE;
        rendering.setProjectionMatrix(projection);
        rendering.setModelViewMatrix(modelView);
    }

    /** Captures the projection after ActiveRenderInfo has computed the stable camera orientation. */
    public static void captureCamera(float partialTicks) {
        Candidate frame = activeCandidate();
        if (frame == null) {
            return;
        }
        if (frame.camera != null) {
            throw new IllegalStateException("Temporal frame already captured a camera");
        }

        RenderingState rendering = RenderingState.INSTANCE;
        Matrix4f stable = new Matrix4f(rendering.getProjectionMatrix());
        Matrix4f modelView = rendering.getModelViewMatrix();
        Matrix4f inverse = new Matrix4f(modelView).invert();
        Entity view = Minecraft.getMinecraft().getRenderViewEntity();
        double x = interpolate(view.lastTickPosX, view.posX, partialTicks);
        double y = interpolate(view.lastTickPosY, view.posY, partialTicks);
        double z = interpolate(view.lastTickPosZ, view.posZ, partialTicks);
        projectionContext = WorldFrameSupport.currentContext();
        worldProjection = TemporalProjection.create(stable, frame.jitter, frame.input);
        projectionPassId = frame.passId;
        if (worldProjection.shifted()) {
            TemporalProjection.load(worldProjection.actual());
            rendering.setProjectionMatrix(worldProjection.actual());
            frame.appliedJitter = frame.jitter;
        }
        frame.camera = new CameraMatrices.Frame(stable.get(new float[16]), worldProjection.actual().get(new float[16]),
            modelView.get(new float[16]), new CameraMatrices.Position(x + inverse.m30(), y + inverse.m31(), z + inverse.m32()),
            new CameraMatrices.Position(x, y, z), stable.perspectiveNear(), stable.perspectiveFar());
    }

    /** Applies the same input-pixel offset to a newly built sky or cloud projection. */
    public static void applyBackgroundJitter() {
        Candidate frame = activeCandidate();
        if (frame != null && worldProjection != null && worldProjection.shifted()) {
            backgroundProjection = TemporalProjection.create(TemporalProjection.read(GL11.GL_PROJECTION_MATRIX),
                frame.jitter, frame.input);
            TemporalProjection.load(backgroundProjection.actual());
        }
    }

    /** Reinstalls the exact world projection after a temporary sky or cloud projection. */
    public static void restoreWorldProjection() {
        if (isOuterProjection()) {
            TemporalProjection.load(worldProjection.actual());
            backgroundProjection = null;
        }
    }

    /** Runs a player frustum capture using the unshifted world projection. */
    public static void captureFrustum(Runnable capture) {
        if (!isOuterProjection() || ShadowRenderingState.areShadowsCurrentlyBeingRendered()) {
            capture.run();
            return;
        }
        worldProjection.withStableProjection(capture);
    }

    /** Supplies the stable matrix only for the main projection whose offset Actinium installed. */
    public static Matrix4f stableProjection(Matrix4f actual) {
        return isOuterProjection() && worldProjection.shifted() && worldProjection.matches(actual)
            ? new Matrix4f(worldProjection.stable()) : actual;
    }

    /** Restores the native projection before Forge and native-sized overlays. */
    public static void finishProjection() {
        if (isOuterProjection()) {
            clearProjection();
        }
    }

    /** Restores the outer projection after a recursive view and clears it on outer-pass exit. */
    public static void renderWorldPass(Runnable draw) {
        if (projectionPassId != 0) {
            withIsolatedMatrices(draw);
        } else {
            try {
                draw.run();
            } finally {
                projectionPassId = 0;
                if (worldProjection != null) {
                    clearProjection();
                }
            }
        }
    }

    /** Restores both GLSM and the captured camera after a portal or an auxiliary view. */
    static void withIsolatedMatrices(Runnable draw) {
        RenderingState rendering = RenderingState.INSTANCE;
        int matrixMode = GLSMMatrices.getMatrixMode().getMode();
        int projectionDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix());
        int modelViewDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getModelViewMatrix());
        Matrix4f projection = TemporalProjection.read(GL11.GL_PROJECTION_MATRIX);
        Matrix4f modelView = TemporalProjection.read(GL11.GL_MODELVIEW_MATRIX);
        Matrix4f capturedProjection = new Matrix4f(rendering.getProjectionMatrix());
        Matrix4f capturedView = new Matrix4f(rendering.getModelViewMatrix());
        try {
            Matrix4f stable = unshift(projection, view.candidate == null ? null : view.candidate.handProjection);
            if (stable != projection) {
                TemporalProjection.load(stable);
            }
            rendering.setProjectionMatrix(unshift(capturedProjection, null));
            draw.run();
        } finally {
            restoreMatrix(GL11.GL_PROJECTION, projectionDepth, projection);
            restoreMatrix(GL11.GL_MODELVIEW, modelViewDepth, modelView);
            GLSMMatrices.glMatrixMode(matrixMode);
            rendering.setProjectionMatrix(capturedProjection);
            rendering.setModelViewMatrix(capturedView);
        }
    }

    private static void restoreMatrix(int mode, int depth, Matrix4f saved) {
        GLSMMatrices.glMatrixMode(mode);
        int extra = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getMatrixStack()) - depth;
        for (int i = 0; i < extra; i++) GLSMMatrices.glPopMatrix();
        TemporalProjection.load(mode, saved);
    }

    private static Matrix4f unshift(Matrix4f matrix, TemporalProjection hand) {
        if (hand != null && hand.matches(matrix)) {
            return hand.stable();
        }
        if (backgroundProjection != null && backgroundProjection.matches(matrix)) {
            return backgroundProjection.stable();
        }
        return worldProjection != null && worldProjection.matches(matrix) ? worldProjection.stable() : matrix;
    }

    private static boolean isOuterProjection() {
        return worldProjection != null && projectionPassId == RenderWorldRecursionGuard.outerPassId();
    }

    private static void clearProjection() {
        Matrix4f stable = worldProjection.stable();
        worldProjection = null;
        backgroundProjection = null;
        RenderingState.INSTANCE.setProjectionMatrix(stable);
        if (WorldFrameSupport.currentContext() == projectionContext) {
            TemporalProjection.load(stable);
        }
    }

    /** Applies the world frame's jitter to the hand projection used by Forge and vanilla draws. */
    public static void applyHandJitter() {
        Candidate frame = activeCandidate();
        if (frame == null) {
            return;
        }

        Matrix4f projection = TemporalProjection.read(GL11.GL_PROJECTION_MATRIX);
        if (frame.handProjection != null && frame.handProjection.matches(projection)) {
            return;
        }
        frame.handProjection = TemporalProjection.create(projection, frame.jitter, frame.input);
        if (!frame.handProjection.matches(projection)) {
            TemporalProjection.load(frame.handProjection.actual());
        }
    }

    /** A true result skips both the event and vanilla draw in the other hand's Iris pass. */
    public static boolean renderSpecificHand(EnumHand hand, Supplier<Boolean> event) {
        HandRenderer renderer = HandRenderer.INSTANCE;
        if (renderer.isActive()) {
            InteractionHand side = hand == EnumHand.MAIN_HAND ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            if (renderer.isRenderingSolid() == renderer.isHandTranslucent(side)) return true;
        }
        return renderHand(hand, event);
    }

    /** The Forge event can draw its own geometry and cancel the subsequent item draw. */
    public static <T> T renderHand(EnumHand hand, Supplier<T> draw) {
        if (!HandRenderer.INSTANCE.isActive()) {
            int scope = DynamicMotion.beginNativeHand(hand);
            try {
                return draw.get();
            } finally {
                DynamicMotion.endObject(scope);
            }
        }
        Candidate frame = activeCandidate();
        if (frame == null || frame.handProjection == null) {
            return draw.get();
        }

        EnumHand previous = frame.renderingHand;
        int scope = DynamicMotion.beginHand(hand, frame.handProjection);
        frame.renderingHand = hand;
        try {
            return draw.get();
        } finally {
            frame.renderingHand = previous;
            DynamicMotion.endObject(scope);
        }
    }

    public static void captureHandItem() {
        Candidate frame = activeCandidate();
        if (frame != null && frame.renderingHand != null) {
            if (frame.renderingHand == EnumHand.MAIN_HAND) {
                frame.mainHand = frame.captureHandTransform();
            } else {
                frame.offHand = frame.captureHandTransform();
            }
        }
    }

    public static void captureArm(EnumHandSide side) {
        Candidate frame = activeCandidate();
        if (frame != null && frame.renderingHand != null) {
            if (Minecraft.getMinecraft().player.getPrimaryHand() == side) {
                frame.bareArm = frame.captureHandTransform();
            } else {
                frame.offArm = frame.captureHandTransform();
            }
        }
    }

    private static Candidate activeCandidate() {
        Candidate candidate = view.candidate;
        return candidate != null && candidate.passId == RenderWorldRecursionGuard.outerPassId()
            && !ShadowRenderingState.areShadowsCurrentlyBeingRendered() ? candidate : null;
    }

    private static CameraMatrices.Frame requireCamera() {
        Candidate candidate = view.candidate;
        if (candidate == null || candidate.camera == null) {
            throw new IllegalStateException("Temporal world frame did not capture a camera");
        }
        return candidate.camera;
    }

    private static double interpolate(double previous, double current, float partialTicks) {
        return previous + (current - previous) * partialTicks;
    }

    private static final class Candidate {
        private final long passId;
        private final ProjectionJitter jitter;
        private final RenderSize input;
        private ProjectionJitter appliedJitter = ProjectionJitter.ZERO;
        private CameraMatrices.Frame camera;
        private TemporalProjection handProjection;
        private EnumHand renderingHand;
        private HandMatrices.Transform mainHand;
        private HandMatrices.Transform offHand;
        private HandMatrices.Transform bareArm;
        private HandMatrices.Transform offArm;

        private Candidate(long passId, ProjectionJitter jitter, RenderSize input) {
            this.passId = passId;
            this.jitter = jitter;
            this.input = input;
        }

        private HandMatrices.Frame handFrame() {
            return new HandMatrices.Frame(mainHand, offHand, bareArm, offArm);
        }

        private HandMatrices.Transform captureHandTransform() {
            Matrix4f actual = TemporalProjection.read(GL11.GL_PROJECTION_MATRIX);
            Matrix4f stable = handProjection.matches(actual) ? handProjection.stable() : actual;
            Matrix4f modelView = TemporalProjection.read(GL11.GL_MODELVIEW_MATRIX);
            return new HandMatrices.Transform(stable.get(new float[16]), actual.get(new float[16]),
                modelView.get(new float[16]), HandRenderer.DEPTH);
        }
    }
}
