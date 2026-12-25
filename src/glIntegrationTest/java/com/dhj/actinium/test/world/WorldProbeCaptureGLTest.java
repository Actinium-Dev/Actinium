package com.dhj.actinium.test.world;

import com.dhj.actinium.api.render.framegeneration.NativeHandFrame;
import com.dhj.actinium.api.render.framegeneration.PresentationFrame;
import com.dhj.actinium.api.render.interop.OpenGlFrame;
import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.ColorSpace;
import com.dhj.actinium.api.render.world.Coverage;
import com.dhj.actinium.api.render.world.FrameTiming;
import com.dhj.actinium.api.render.world.MotionVectorFrame;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.api.render.world.TemporalInputs;
import com.dhj.actinium.api.render.world.WorldRenderFrame;
import com.dhj.actinium.api.render.world.WorldRenderTarget;
import com.dhj.actinium.test.world.WorldRenderingClientProbe.Snapshot;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class WorldProbeCaptureGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void bind() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("WorldProbeCaptureGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @Test
    void commitsOnlyTheDisplayedCaptureAfterAnInterruptedFrame(@TempDir Path root) throws IOException {
        var closed = new AtomicBoolean();
        var session = new Snapshot(root, () -> closed.set(true));
        var size = new RenderSize(2, 1);
        var target = new WorldRenderTarget(size, size, GL11.GL_RGBA8);
        int motion = texture(GL30.GL_RG16F, GL30.GL_RG, 1, 0, 0, -1);
        int mask = texture(GL30.GL_R8, GL11.GL_RED, 1, 0);
        int depth = texture(GL30.GL_R32F, GL11.GL_RED, 0.25f, 1);
        int world = texture(GL11.GL_RGBA8, GL11.GL_RGBA, 1, 0, 0, 1, 0, 0, 1, 1);
        int ui = texture(GL11.GL_RGBA8, GL11.GL_RGBA, 0, 0.5f, 0, 0.5f, 0, 0, 0, 0);
        int complete = texture(GL11.GL_RGBA8, GL11.GL_RGBA, 0.5f, 0.5f, 0, 1, 0, 0, 1, 1);
        try {
            var inputs = new TemporalInputs(new MotionVectorFrame(motion, size, Coverage.CAMERA), ColorSpace.SRGB,
                null, mask, null);
            var frame = new WorldRenderFrame(target, target, new OpenGlFrame(world, depth, complete, 0),
                null, null, ProjectionJitter.ZERO, inputs);
            var first = new FrameTiming(0, 0, 0);
            var reset = Set.of(HistoryResetReason.FIRST_FRAME);
            session.prepare(frame, first, reset);
            assertTrue(session.generate(new PresentationFrame(world, complete, ui, first, size, reset)).isEmpty());
            session.displayed(first);
            try (var entries = Files.list(root)) {
                assertEquals(0, entries.count());
            }
            var skipped = new FrameTiming(1, 16_000_000, 0.25f);
            session.prepare(frame, skipped, Set.of());
            session.prepare(frame, skipped, Set.of(HistoryResetReason.INTERRUPTED));
            session.displayed(skipped);
            assertFalse(closed.get());

            var ready = new FrameTiming(2, 17_000_000, 0.75f);
            var hand = new NativeHandFrame(new MotionVectorFrame(motion, size, Coverage.DYNAMIC_OBJECTS, mask), depth);
            session.prepare(frame, ready, Set.of());
            assertTrue(session.generate(new PresentationFrame(world, complete, ui, ready, size, Set.of(), hand)).isEmpty());
            assertFalse(closed.get());
            session.displayed(ready);
            assertTrue(closed.get());
            try (var entries = Files.list(root)) {
                var reports = entries.filter(dir -> Files.exists(dir.resolve("frame.txt"))).toList();
                assertEquals(1, reports.size());
                var folder = reports.getFirst();
                var properties = new Properties();
                try (var reader = Files.newBufferedReader(folder.resolve("frame.txt"))) {
                    properties.load(reader);
                }
                assertEquals(ready.frameIndex(), Long.parseLong(properties.getProperty("frame")));
                assertEquals(ready.deltaNanos(), Long.parseLong(properties.getProperty("deltaNanos")));
                assertEquals(0xffff0000, ImageIO.read(folder.resolve("hudless.png").toFile()).getRGB(0, 0));
                assertEquals(0xff808000, ImageIO.read(folder.resolve("complete.png").toFile()).getRGB(0, 0));
                assertEquals(0x8000ff00, ImageIO.read(folder.resolve("ui.png").toFile()).getRGB(0, 0));
                assertEquals(0xff404040, ImageIO.read(folder.resolve("hand-depth.png").toFile()).getRGB(0, 0));
                assertFalse(Files.exists(folder.resolve("transparency.png")));
            }
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            session.close(CloseReason.UNREGISTERED);
            for (int texture : new int[]{motion, mask, depth, world, ui, complete}) GLSMTextures.glDeleteTextures(texture);
        }
    }

    private static int texture(int internal, int format, float... data) {
        int name = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, name);
        var pixels = BufferUtils.createByteBuffer(data.length * Float.BYTES);
        pixels.asFloatBuffer().put(data);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internal, 2, 1, 0, format, GL11.GL_FLOAT, pixels);
        return name;
    }
}
