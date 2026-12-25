package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.HistoryResetReason;
import com.dhj.actinium.api.render.upscaling.ProjectionJitter;
import com.dhj.actinium.api.render.world.CameraMatrices;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.world.WorldFramebufferGLTest.NativeTarget;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMQueries;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.PendingProgramSelection;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import com.mojang.authlib.properties.PropertyMap;
import net.coderbot.iris.pipeline.PipelineManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfiguration;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.Session;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import org.joml.Matrix4f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.Proxy;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComparisonImagesGLTest extends GLStateManagerIntegrationFixture {
    @BeforeAll
    static void configureGlsm() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("ComparisonImagesGLTest");
    }

    @BeforeEach
    void bindGlsmContext() {
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
    }

    @Test
    void shaderlessPassRestoresThePipelineAndHooksWhenDrawingFails() {
        boolean previousConsumers = GLSMHooks.consumersActive;
        var previousPending = GLSMHooks.pendingProgramSelection;
        var previousFlush = BatchStateGuard.flush;
        int previousProgram = GLSMPrograms.getActiveProgram();
        try (NativeTarget main = new NativeTarget(new RenderSize(5, 4))) {
            int program = WorldFramebufferGLTest.linkProbeProgram();
            try {
                var manager = new PipelineManager(dimension -> {
                    throw new AssertionError("Comparison must not reload the pack");
                });
                var previousPipeline = manager.getPipelineNullable();
                GLSMPrograms.glUseProgram(program);
                PendingProgramSelection pending = () -> {
                    throw new AssertionError("Shaderless drawing resolved the shaded pass's pending program");
                };
                GLSMHooks.pendingProgramSelection = pending;
                GLSMHooks.consumersActive = true;
                BatchStateGuard.flush = GLSMHooks::resolvePendingProgram;

                var failure = new IllegalStateException("interrupted world pass");
                assertSame(failure, assertThrows(IllegalStateException.class, () -> manager.runWithoutShaders(
                        () -> ComparisonImages.drawView(main, () -> {
                            assertTrue(manager.isRenderingWithoutShaders());
                            assertSame(manager.getPipelineNullable(), manager.preparePipeline("overworld"));
                            assertEquals(0, GLSMPrograms.getActiveProgram());
                            assertNull(GLSMHooks.pendingProgramSelection);
                            assertFalse(GLSMHooks.consumersActive);
                            GLSMHooks.resolvePendingProgram();
                            throw failure;
                        }))));

                assertEquals(program, GLSMPrograms.getActiveProgram());
                assertSame(pending, GLSMHooks.pendingProgramSelection);
                assertTrue(GLSMHooks.consumersActive);
                assertFalse(manager.isRenderingWithoutShaders());
                assertSame(previousPipeline, manager.getPipelineNullable());
            } finally {
                BatchStateGuard.flush = previousFlush;
                GLSMHooks.pendingProgramSelection = null;
                GLSMHooks.consumersActive = false;
                try {
                    GLSMPrograms.glUseProgram(previousProgram);
                } finally {
                    GLSMPrograms.glDeleteProgram(program);
                }
            }
        } finally {
            GLSMHooks.pendingProgramSelection = previousPending;
            GLSMHooks.consumersActive = previousConsumers;
        }
    }

    @Test
    void interruptedViewsRestoreCameraStacksAndFramebufferSelections() {
        try (NativeTarget main = new NativeTarget(new RenderSize(5, 4))) {
            WorldFramebuffer.bindNative(main, true);
            GLSMFramebuffer.glReadBuffer(GL11.GL_NONE);
            GLSMFramebuffer.glDrawBuffer(GL11.GL_NONE);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            int mode = GLSMMatrices.getMatrixMode().getMode();
            int projectionDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix());
            int viewDepth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getModelViewMatrix());
            var projection = TemporalProjection.read(GL11.GL_PROJECTION_MATRIX);
            var view = TemporalProjection.read(GL11.GL_MODELVIEW_MATRIX);
            var failure = new IllegalStateException("interrupted view");
            assertSame(failure, assertThrows(IllegalStateException.class, () -> ComparisonImages.drawView(main, () -> {
                assertEquals(GL30.GL_COLOR_ATTACHMENT0, GL11.glGetInteger(GL11.GL_DRAW_BUFFER));
                assertEquals(GL30.GL_COLOR_ATTACHMENT0, GL11.glGetInteger(GL11.GL_READ_BUFFER));
                for (int stack : new int[]{GL11.GL_MODELVIEW, GL11.GL_PROJECTION}) {
                    GLSMMatrices.glMatrixMode(stack);
                    GLSMMatrices.glTranslatef(1, 2, 3);
                    GLSMMatrices.glPushMatrix();
                }
                throw failure;
            })));
            assertEquals(mode, GLSMMatrices.getMatrixMode().getMode());
            assertEquals(projectionDepth, GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getProjectionMatrix()));
            assertEquals(viewDepth, GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getModelViewMatrix()));
            assertEquals(projection, TemporalProjection.read(GL11.GL_PROJECTION_MATRIX));
            assertEquals(view, TemporalProjection.read(GL11.GL_MODELVIEW_MATRIX));
            assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(0, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, main.framebufferObject);
            assertEquals(GL11.GL_NONE, GL11.glGetInteger(GL11.GL_READ_BUFFER));
            assertEquals(GL11.GL_NONE, GL11.glGetInteger(GL11.GL_DRAW_BUFFER));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        }
    }

    @Test
    void interruptedAuxiliaryHistoryPreservesTheDisplayCandidate(@TempDir Path root) {
        initializeTemporalClient(root, null);
        var display = new WorldFrameHistory.View();
        var auxiliary = new WorldFrameHistory.View();
        var output = new RenderSize(128, 128);
        var auxiliaryInput = new RenderSize(64, 64);
        display.run(() -> WorldFrameHistory.withIsolatedMatrices(() -> {
            assertEquals(Set.of(HistoryResetReason.FIRST_FRAME), WorldFrameHistory.prepare(output, output));
            var displayCamera = captureTemporalCamera(output).current();

            var failure = new IllegalStateException("interrupted auxiliary view");
            assertSame(failure, assertThrows(IllegalStateException.class, () -> auxiliary.run(() -> {
                assertEquals(Set.of(HistoryResetReason.FIRST_FRAME), WorldFrameHistory.prepare(auxiliaryInput, output));
                assertNotSame(displayCamera, captureTemporalCamera(auxiliaryInput).current());
                throw failure;
            })));
            assertSame(displayCamera, WorldFrameHistory.camera().current());

            auxiliary.run(() -> {
                WorldFrameHistory.reset();
                assertThrows(IllegalStateException.class, WorldFrameHistory::camera);
            });
            assertSame(displayCamera, WorldFrameHistory.camera().current());
            WorldFrameHistory.commit();

            assertTrue(WorldFrameHistory.prepare(output, output).isEmpty());
            assertSame(displayCamera, captureTemporalCamera(output).previous());
        }));
    }

    @Test
    void capturesOnlyTheVisibleMainColorAndRestoresReadbackState() {
        try (NativeTarget main = new NativeTarget(new RenderSize(5, 4));
             NativeTarget other = new NativeTarget(new RenderSize(3, 2))) {
            WorldFramebuffer.bindNative(main, true);
            GLSMBlend.glColorMask(true, true, true, true);
            GLSMRasterizer.disableScissorTest();
            GLSMBlend.glClearColor(1, 0, 0, 0);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 1, 5, 3);
            GLSMBlend.glClearColor(0, 0, 1, 0.5f);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GLSMRasterizer.disableScissorTest();
            GLSMFramebuffer.glReadBuffer(GL11.GL_NONE);
            main.framebufferWidth = 3;
            main.framebufferHeight = 2;

            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, other.framebufferObject);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, 0);
            Map<Integer, Integer> pack = Map.of(GL11.GL_PACK_ALIGNMENT, 8, GL11.GL_PACK_ROW_LENGTH, 11,
                    GL11.GL_PACK_SKIP_ROWS, 3, GL11.GL_PACK_SKIP_PIXELS, 2);
            int pbo = GLSMBuffers.glGenBuffers();
            try {
                GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, pbo);
                IntBuffer pboData = BufferUtils.createIntBuffer(8);
                int marker = 0x4f37a1bc;
                pboData.put(0, marker);
                GLSMBuffers.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, pboData, GL15.GL_STREAM_READ);
                pack.forEach(GLSMTextures::glPixelStorei);

                BufferedImage captured = ComparisonImages.capture(main);

                assertEquals(3, captured.getWidth());
                assertEquals(2, captured.getHeight());
                assertFalse(captured.getColorModel().hasAlpha());
                for (int x = 0; x < captured.getWidth(); x++) {
                    assertEquals(0xff0000ff, captured.getRGB(x, 0));
                    assertEquals(0xffff0000, captured.getRGB(x, 1));
                }
                assertEquals(other.framebufferObject, GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING));
                assertEquals(other.framebufferObject, GLSMFramebuffer.getReadFramebuffer());
                assertEquals(0, GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(0, GLSMFramebuffer.getDrawFramebuffer());
                assertEquals(GL30.GL_COLOR_ATTACHMENT0, GL11.glGetInteger(GL11.GL_READ_BUFFER));
                assertEquals(pbo, GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
                assertEquals(pbo, GLSMQueries.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING));
                pboData.put(0, 0);
                GL15.glGetBufferSubData(GL21.GL_PIXEL_PACK_BUFFER, 0L, pboData);
                assertEquals(marker, pboData.get(0));
                pack.forEach((parameter, value) -> {
                    assertEquals(value.intValue(), GL11.glGetInteger(parameter));
                    assertEquals(value.intValue(), GLSMQueries.glGetInteger(parameter));
                });
                GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.framebufferObject);
                assertEquals(GL11.GL_NONE, GL11.glGetInteger(GL11.GL_READ_BUFFER));
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
            } finally {
                GLSMBuffers.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
                GLSMBuffers.glDeleteBuffers(pbo);
                pack.keySet().forEach(parameter -> GLSMTextures.glPixelStorei(parameter,
                        parameter == GL11.GL_PACK_ALIGNMENT ? 4 : 0));
            }
        }
    }

    @Test
    void savesEachVariantToItsOwnPngInAUniqueGroup(@TempDir Path root) throws IOException {
        Path screenshots = root.resolve("screenshots");
        BufferedImage nativeImage = pixel(0xffdd1100);
        BufferedImage upscaled = pixel(0xff00cc22);
        BufferedImage shaded = pixel(0xff3300bb);
        Path first = ComparisonImages.save(screenshots, nativeImage, upscaled, shaded);
        Path second = ComparisonImages.save(screenshots, shaded, upscaled, nativeImage);

        assertNotEquals(first, second);
        assertEquals(screenshots, first.getParent());
        assertEquals(screenshots, second.getParent());
        assertEquals(nativeImage.getRGB(0, 0), readPixel(first.resolve("native.png")));
        assertEquals(upscaled.getRGB(0, 0), readPixel(first.resolve("upscaled.png")));
        assertEquals(shaded.getRGB(0, 0), readPixel(first.resolve("shaded.png")));
        assertEquals(shaded.getRGB(0, 0), readPixel(second.resolve("native.png")));
    }

    @Test
    void removesTheFailedGroupAfterTheThirdImageFails(@TempDir Path screenshots) throws IOException {
        BufferedImage image = pixel(0xff127fea);
        Path saved = ComparisonImages.save(screenshots, image, image, image);

        assertThrows(IOException.class, () -> ComparisonImages.save(screenshots, image, image, null));

        try (var entries = Files.list(screenshots)) {
            assertEquals(List.of(saved), entries.toList());
        }
        assertEquals(image.getRGB(0, 0), readPixel(saved.resolve("shaded.png")));
    }

    static void initializeTemporalClient(Path root, Framebuffer main) {
        Bootstrap.register();
        var folder = root.toFile();
        new Minecraft(new GameConfiguration(
                new GameConfiguration.UserInformation(new Session("TemporalComparisonTest", "0", "", "legacy"),
                        new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY),
                new GameConfiguration.DisplayInformation(WINDOW_WIDTH, WINDOW_HEIGHT, false, false),
                new GameConfiguration.FolderInformation(folder, folder, folder, null),
                new GameConfiguration.GameInformation(false, "1.12.2", "release"),
                new GameConfiguration.ServerInformation(null, 0))) {
            private final Entity camera;

            {
                gameSettings = new GameSettings();
                world = new WorldClient(null, new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
                        0, EnumDifficulty.NORMAL, profiler);
                camera = new EntityArmorStand(world);
            }

            @Override
            public Entity getRenderViewEntity() {
                return camera;
            }

            @Override
            public Framebuffer getFramebuffer() {
                return main;
            }
        };
    }

    private static CameraMatrices captureTemporalCamera(RenderSize input) {
        renderWorldPass(() -> {
            WorldFrameHistory.begin(ProjectionJitter.ZERO, input);
            WorldFrameHistory.captureCamera(0.0f);
        });
        return WorldFrameHistory.camera();
    }

    static void renderWorldPass(Runnable draw) {
        RenderWorldRecursionGuard.enter();
        try {
            WorldFrameHistory.renderWorldPass(() -> {
                RenderingState.INSTANCE.setProjectionMatrix(new Matrix4f().perspective(1.0f, 1.0f, 0.05f, 128.0f));
                RenderingState.INSTANCE.setModelViewMatrix(new Matrix4f());
                draw.run();
            });
        } finally {
            RenderWorldRecursionGuard.exit();
        }
    }

    private static int readPixel(Path path) throws IOException {
        return ImageIO.read(path.toFile()).getRGB(0, 0);
    }

    private static BufferedImage pixel(int rgb) {
        BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, rgb);
        return image;
    }
}
