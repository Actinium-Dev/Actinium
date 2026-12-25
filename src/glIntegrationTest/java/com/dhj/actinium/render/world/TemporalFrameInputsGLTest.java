package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.ColorSpace;
import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.HandMatrices;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.TemporalInputSource;
import com.dhj.actinium.api.render.world.TemporalInputs;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import com.dhj.actinium.api.render.world.WorldRenderTarget;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import net.coderbot.iris.rendertarget.ShaderFrame;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

final class TemporalFrameInputsGLTest extends GLStateManagerIntegrationFixture {
    private static final RenderSize SIZE = new RenderSize(4, 1);
    private static final WorldRenderTarget TARGET = new WorldRenderTarget(SIZE, SIZE, GL11.GL_RGBA8);
    private static final CameraMatrices.Position ORIGIN = new CameraMatrices.Position(0, 0, 0);
    private static final ProjectionJitter HOST = new ProjectionJitter(0.25f, 0.125f);

    private final List<Integer> textures = new ArrayList<>();
    private final TemporalFrameInputs inputs = new TemporalFrameInputs();
    private WorldRenderFrame frame;

    @BeforeAll
    static void enableGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("TemporalFrameInputsGLTest");
    }

    @BeforeEach
    void open() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        var stable = new Matrix4f();
        var actual = TemporalProjection.create(stable, HOST, SIZE).actual();
        var camera = new CameraMatrices.Frame(stable.get(new float[16]), actual.get(new float[16]),
            stable.get(new float[16]), ORIGIN, ORIGIN, 0.1f, 256);
        int depth = red(0.5f, 0.5f, 0.5f, 0.5f);
        var transform = new HandMatrices.Transform(camera.stableProjection(), camera.actualProjection(),
            new Matrix4f().translation(2, 1, 0).get(new float[16]), 0.125f);
        var hand = new HandMatrices.Frame(transform, null, null, transform);
        frame = new WorldRenderFrame(TARGET, TARGET, new OpenGlFrame(0, depth, 0, 0),
            new CameraMatrices(camera, camera), new HandMatrices(hand, hand), HOST);
    }

    @AfterEach
    void release() {
        inputs.close();
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        for (int texture : textures) GLSMTextures.glDeleteTextures(texture);
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void maskedExternalObjectsRetainUncoveredPackMotionIncludingStationaryPixels() {
        int base = motion(1, 2, 3, 4);
        int objects = motion(9, -2, 0, 9);
        int covered = red(0, 1, 1, 0);
        int exposure = red(1.25f);
        int reactive = red(1, 0, 1, 0);
        try (var source = TemporalInputSource.register(raw -> new TemporalInputs(
            new MotionVectorFrame(objects, SIZE, Coverage.DYNAMIC_OBJECTS, covered),
            ColorSpace.UNKNOWN, null, reactive, null))) {
            var pack = pack(base, ShaderFrame.Coverage.CAMERA_AND_DYNAMIC_OBJECTS, 0, exposure, 0, 0);
            inputs.begin(true, true, false);
            var resolved = inputs.resolve(frame, pack);
            var result = resolved.temporalInputs();
            assertEquals(ColorSpace.LINEAR, result.colorSpace());
            assertEquals(exposure, result.exposureTexture());
            assertEquals(reactive, result.reactiveMaskTexture());
            assertEquals(Coverage.CAMERA_AND_DYNAMIC_OBJECTS, result.motionVectors().coverage());
            assertNotEquals(base, result.motionVectors().texture());
            assertPixels(result.motionVectors().texture(), 1, -2, 0, 4);
            assertPixels(base, 1, 2, 3, 4);
            assertPixels(objects, 9, -2, 0, 9);
            assertEquals(new ProjectionJitter(0.5f, -0.125f), resolved.appliedJitter());
            assertEquals(0.25f, resolved.camera().current().actualProjection()[12]);
            assertEquals(0f, resolved.camera().current().stableProjection()[12]);
            assertArrayEquals(resolved.camera().current().actualProjection(), resolved.hands().current().mainHand().actualProjection());
            assertNull(resolved.hands().current().bareArm());
            assertArrayEquals(frame.hands().current().offArm().modelView(), resolved.hands().current().offArm().modelView());
            assertArrayEquals(frame.hands().current().offArm().stableProjection(),
                resolved.hands().current().offArm().stableProjection());
            inputs.commit();
            inputs.begin(true, false, false);
            var next = inputs.resolve(frame, null);
            assertEquals(0.25f, next.camera().previous().actualProjection()[12]);
            assertEquals(0.125f, next.camera().current().actualProjection()[12]);
            assertArrayEquals(resolved.hands().current().offArm().actualProjection(),
                next.hands().previous().offArm().actualProjection());
            assertArrayEquals(frame.hands().current().offArm().actualProjection(), next.hands().current().offArm().actualProjection());
            inputs.commit();
        }
    }

    @Test
    void copiedCameraExcludesHandDepthAndCompositesThePacksDynamicMask() {
        int camera = motion(4, 3, 2, 1);
        int before = red(1, 1, 1, 1);
        int after = red(1, 0.25f, 0.5f, 1);
        var shader = pack(motion(9, 8, 7, 6), ShaderFrame.Coverage.DYNAMIC_OBJECTS, red(0, 0, 1, 0),
            0, before, after);
        try (var source = TemporalInputSource.register(raw -> new TemporalInputs(
            new MotionVectorFrame(camera, SIZE, Coverage.CAMERA), ColorSpace.SRGB, null, null, null))) {
            inputs.begin(true, false, false);
            var resolved = inputs.resolve(frame, shader).temporalInputs();
            assertEquals(ColorSpace.SRGB, resolved.colorSpace());
            assertPixels(resolved.motionVectors().texture(), 4, 0, 7, 1);
            assertPixels(camera, 4, 3, 2, 1);
        }
    }

    @Test
    void zeroHistoryIgnoresStalePackVectorsAndPreservesTheDeclaredExposure() {
        var current = new WorldRenderFrame(TARGET, TARGET, frame.openGl(),
            new CameraMatrices(frame.camera().current(), null), null, HOST);
        int exposure = red(1);
        var shader = pack(motion(1, 2, 3, 4), ShaderFrame.Coverage.CAMERA_AND_DYNAMIC_OBJECTS, 0, exposure, 0, 0);
        inputs.begin(true, false, true);
        var resolved = inputs.resolve(current, shader);
        assertPixels(resolved.temporalInputs().motionVectors().texture(), 0, 0, 0, 0);
        assertEquals(exposure, resolved.temporalInputs().exposureTexture());
        assertNull(resolved.camera().previous());
    }

    @Test
    void integerMasksDisableOnlyTheFailingSourceAndRestoreItsDrawState() {
        int invalid = GLSMTextures.glGenTextures();
        textures.add(invalid);
        WorldFramebufferAttachments.defineTexture(invalid, SIZE, GL30.GL_R8UI, GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_BYTE);
        var calls = new AtomicInteger();
        var pack = pack(motion(1, 2, 3, 4), ShaderFrame.Coverage.CAMERA_AND_DYNAMIC_OBJECTS, 0, 0, 0, 0);
        try (var source = TemporalInputSource.register(raw -> {
            calls.incrementAndGet();
            GLSMRasterizer.glViewport(0, 0, 1, 1);
            return new TemporalInputs(null, ColorSpace.UNKNOWN, null, invalid, null);
        })) {
            GLSMRasterizer.glViewport(2, 3, 5, 6);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE3);
            for (int i = 0; i < 2; i++) {
                inputs.begin(true, false, false);
                var result = inputs.resolve(frame, pack).temporalInputs();
                assertEquals(pack.motionTexture(), result.motionVectors().texture());
                assertNull(result.reactiveMaskTexture());
                inputs.commit();
            }
            int[] viewport = new int[4];
            GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
            assertArrayEquals(new int[]{2, 3, 5, 6}, viewport);
            assertEquals(GL13.GL_TEXTURE3, GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE));
            assertEquals(1, calls.get());
        }
    }

    private static ShaderFrame pack(int texture, ShaderFrame.Coverage coverage, int mask, int exposure,
                                    int beforeHand, int afterHand) {
        return new ShaderFrame(0, 0, SIZE.width(), SIZE.height(), texture, coverage, exposure, 0, 0,
            ShaderFrame.ColorSpace.LINEAR, 0.25f, -0.25f, beforeHand, afterHand, mask);
    }

    private int motion(float... x) {
        float[] pixels = new float[x.length * 2];
        for (int i = 0; i < x.length; i++) pixels[2 * i] = x[i];
        return upload(GL30.GL_RG16F, GL30.GL_RG, x.length, pixels);
    }

    private int red(float... pixels) {
        return upload(GL30.GL_R32F, GL11.GL_RED, pixels.length, pixels);
    }

    private int upload(int storage, int format, int width, float[] pixels) {
        int texture = GLSMTextures.glGenTextures();
        textures.add(texture);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, storage, width, 1, 0, format, GL11.GL_FLOAT,
            BufferUtils.createFloatBuffer(pixels.length).put(pixels).flip());
        return texture;
    }

    private static void assertPixels(int texture, float... expected) {
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        var pixels = BufferUtils.createFloatBuffer(expected.length);
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RED, GL11.GL_FLOAT, pixels);
        float[] actual = new float[expected.length];
        pixels.get(actual);
        assertArrayEquals(expected, actual, 0.0001f);
    }
}
