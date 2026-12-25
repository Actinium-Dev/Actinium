package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.ColorSpace;
import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.HandMatrices;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.TemporalInputs;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import net.coderbot.iris.rendertarget.ShaderFrame;
import net.minecraft.client.shader.Framebuffer;
import org.apache.logging.log4j.LogManager;
import org.joml.Matrix4f;

/** Owns motion and mask history shared by upscaling and frame generation in one GL context. */
final class TemporalFrameInputs implements AutoCloseable {
    private CameraMotionVectors camera;
    private DynamicMotion dynamic;
    private MotionLayers layers;
    private TemporalMasks masks;
    private boolean captureMotion;
    private boolean captureMasks;
    private ProjectionJitter previousJitter = ProjectionJitter.ZERO;
    private ProjectionJitter currentJitter = ProjectionJitter.ZERO;

    void begin(boolean motionRequested, boolean masksRequested, boolean resetHistory) {
        captureMotion = motionRequested;
        captureMasks = masksRequested;
        if (captureMotion) {
            if (dynamic == null) dynamic = new DynamicMotion();
            dynamic.begin(resetHistory);
        } else if (dynamic != null) {
            releaseMotion();
        }
        if (captureMasks) {
            if (masks == null) masks = new TemporalMasks();
            masks.begin();
        } else if (masks != null) {
            masks.close();
            masks = null;
        }
    }

    void captureOpaque(Framebuffer target) {
        if (!captureMasks) return;
        try {
            masks.capture(target);
        } catch (RuntimeException | Error failure) {
            maskFailure(failure);
        }
    }

    int layeredFramebuffer(int target) {
        if (!captureMasks) return target;
        try {
            return masks.layeredFramebuffer(target);
        } catch (RuntimeException | Error failure) {
            maskFailure(failure);
            return target;
        }
    }

    private void maskFailure(Throwable failure) {
        WorldFrameDispatch.propagateFatal(failure);
        LogManager.getLogger("Actinium/WorldRendering").error("Could not capture temporal masks for this frame", failure);
        captureMasks = false;
        masks.close();
        masks = null;
    }

    WorldRenderFrame resolve(WorldRenderFrame raw, ShaderFrame shader) {
        if (captureMotion) dynamic.finishCapture();
        RenderSize size = raw.source().size();
        currentJitter = shaderJitter(shader);
        CameraMatrices cameraMatrices = correctedCamera(raw.camera(), size);
        HandMatrices hands = correctedHands(raw.hands(), size);
        ProjectionJitter jitter = raw.appliedJitter();
        if (!currentJitter.equals(ProjectionJitter.ZERO)) {
            jitter = new ProjectionJitter(jitter.x() + currentJitter.x(), jitter.y() + currentJitter.y());
        }

        TemporalInputs pack = shaderInputs(shader, size);
        WorldRenderFrame frame = new WorldRenderFrame(raw.source(), raw.output(), raw.openGl(), cameraMatrices,
            hands, jitter, pack);
        TemporalInputs provided = TemporalInputSources.resolve(frame);
        TemporalInputs inputs = combine(provided, pack);
        if (captureMotion) {
            inputs = inputs.withMotionVectors(motion(provided.motionVectors(), frame, raw.camera(), shader));
        }
        if (captureMasks) {
            inputs = masks.resolve(inputs, frame, shader == null ? 0 : shader.depthBeforeTranslucentsTexture());
        }
        return new WorldRenderFrame(frame.source(), frame.output(), frame.openGl(), cameraMatrices, frame.hands(),
            jitter, inputs);
    }

    private MotionVectorFrame motion(MotionVectorFrame addon, WorldRenderFrame frame, CameraMatrices raw,
                                     ShaderFrame shader) {
        int depth = frame.openGl().sourceDepthTexture();
        if (frame.camera().previous() == null) return cameraMotion(frame);
        MotionVectorFrame pack = frame.temporalInputs().motionVectors();
        if (covers(addon, Coverage.CAMERA_AND_DYNAMIC_OBJECTS)) return addon;
        if (covers(pack, Coverage.CAMERA_AND_DYNAMIC_OBJECTS) && !covers(addon, Coverage.CAMERA)) {
            // The original texture remains the pack's history. Only the masked addon pixels may change.
            return addon == null ? pack : layers().overlay(layers().copy(pack), addon);
        }
        MotionVectorFrame base;
        if (covers(addon, Coverage.CAMERA)) base = layers().copy(addon);
        else if (covers(pack, Coverage.CAMERA)) base = layers().copy(pack);
        else base = cameraMotion(frame);
        if (shader != null && shader.depthBeforeHandTexture() > 0 && shader.depthBeforeTranslucentsTexture() > 0) {
            layers().excludeHand(base, shader.depthBeforeHandTexture(), shader.depthBeforeTranslucentsTexture());
        }
        base = dynamic.overlay(base, depth, raw, currentJitter);
        if (covers(pack, Coverage.DYNAMIC_OBJECTS)) base = layers().overlay(base, pack);
        if (covers(addon, Coverage.DYNAMIC_OBJECTS)) base = layers().overlay(base, addon);
        return base;
    }

    private static boolean covers(MotionVectorFrame input, Coverage coverage) {
        return input != null && input.coverage() == coverage;
    }

    private MotionVectorFrame cameraMotion(WorldRenderFrame frame) {
        if (camera == null) camera = new CameraMotionVectors();
        return camera.render(frame.source().size(), frame.openGl().sourceDepthTexture(), frame.camera());
    }

    private MotionLayers layers() {
        if (layers == null) layers = new MotionLayers();
        return layers;
    }

    private CameraMatrices correctedCamera(CameraMatrices original, RenderSize size) {
        if (currentJitter.equals(ProjectionJitter.ZERO) && previousJitter.equals(ProjectionJitter.ZERO)) return original;
        return new CameraMatrices(shift(original.current(), currentJitter, size),
            shift(original.previous(), previousJitter, size));
    }

    static ProjectionJitter shaderJitter(ShaderFrame shader) {
        return shader == null ? ProjectionJitter.ZERO : new ProjectionJitter(shader.jitterX(), shader.jitterY());
    }

    private HandMatrices correctedHands(HandMatrices original, RenderSize size) {
        if (original == null || currentJitter.equals(ProjectionJitter.ZERO) && previousJitter.equals(ProjectionJitter.ZERO)) {
            return original;
        }
        return new HandMatrices(shift(original.current(), currentJitter, size), shift(original.previous(), previousJitter, size));
    }

    private static HandMatrices.Frame shift(HandMatrices.Frame frame, ProjectionJitter offset, RenderSize size) {
        if (frame == null || offset.equals(ProjectionJitter.ZERO)) return frame;
        return new HandMatrices.Frame(shift(frame.mainHand(), offset, size), shift(frame.offHand(), offset, size),
            shift(frame.bareArm(), offset, size), shift(frame.offArm(), offset, size));
    }

    private static HandMatrices.Transform shift(HandMatrices.Transform pose, ProjectionJitter offset, RenderSize size) {
        if (pose == null) return null;
        return new HandMatrices.Transform(pose.stableProjection(), shift(pose.actualProjection(), offset, size),
            pose.modelView(), pose.depthScale());
    }

    private static CameraMatrices.Frame shift(CameraMatrices.Frame frame, ProjectionJitter offset, RenderSize size) {
        if (frame == null || offset.equals(ProjectionJitter.ZERO)) return frame;
        return new CameraMatrices.Frame(frame.stableProjection(), shift(frame.actualProjection(), offset, size), frame.modelView(),
            frame.cameraPosition(), frame.renderOrigin(), frame.near(), frame.far());
    }

    private static float[] shift(float[] projection, ProjectionJitter offset, RenderSize size) {
        return TemporalProjection.create(new Matrix4f().set(projection), offset, size).actual().get(projection);
    }

    static TemporalInputs shaderInputs(ShaderFrame shader, RenderSize size) {
        if (shader == null) return TemporalInputs.EMPTY;
        if (shader.width() != size.width() || shader.height() != size.height()) {
            throw new IllegalArgumentException("Shader inputs must match the world resolution");
        }
        MotionVectorFrame vectors = shader.motionTexture() == 0 ? null
            : new MotionVectorFrame(shader.motionTexture(), size, Coverage.valueOf(shader.coverage().name()),
                optional(shader.motionMaskTexture()));
        return new TemporalInputs(vectors, ColorSpace.valueOf(shader.colorSpace().name()),
            optional(shader.exposureTexture()), optional(shader.reactiveMaskTexture()),
            optional(shader.transparencyMaskTexture()));
    }

    private static Integer optional(int texture) {
        return texture == 0 ? null : texture;
    }

    static TemporalInputs combine(TemporalInputs provided, TemporalInputs pack) {
        if (provided == TemporalInputs.EMPTY) return pack;
        if (pack == TemporalInputs.EMPTY) return provided;
        return new TemporalInputs(provided.motionVectors() == null ? pack.motionVectors() : provided.motionVectors(),
            provided.colorSpace() == ColorSpace.UNKNOWN ? pack.colorSpace() : provided.colorSpace(),
            provided.exposureTexture() == null ? pack.exposureTexture() : provided.exposureTexture(),
            provided.reactiveMaskTexture() == null ? pack.reactiveMaskTexture() : provided.reactiveMaskTexture(),
            provided.transparencyMaskTexture() == null ? pack.transparencyMaskTexture() : provided.transparencyMaskTexture());
    }

    void commit() {
        if (captureMotion) dynamic.commit();
        previousJitter = currentJitter;
        captureMotion = captureMasks = false;
    }

    void reset() {
        if (dynamic != null) dynamic.reset();
        if (masks != null) masks.reset();
        previousJitter = currentJitter = ProjectionJitter.ZERO;
        captureMotion = captureMasks = false;
    }

    void abandon() {
        if (dynamic != null) dynamic.abandon();
        if (camera != null) camera.abandon();
        if (layers != null) layers.abandon();
        if (masks != null) masks.abandon();
    }

    private void releaseMotion() {
        if (dynamic != null) dynamic.close();
        if (camera != null) camera.close();
        if (layers != null) layers.close();
        dynamic = null;
        camera = null;
        layers = null;
    }

    @Override
    public void close() {
        releaseMotion();
        if (masks != null) masks.close();
        masks = null;
    }
}
