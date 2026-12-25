package com.dhj.actinium.render.world;

import com.dhj.actinium.api.render.upscaling.CloseReason;
import com.dhj.actinium.api.render.upscaling.WorldRenderProvider;
import com.dhj.actinium.api.render.world.RenderSize;
import com.dhj.actinium.render.RenderWorldRecursionGuard;
import com.dhj.actinium.render.fps.GuiWorldFrames;
import com.dhj.actinium.render.terrain.ActiniumWorldRenderer;
import com.dhj.actinium.render.world.WorldRenderRegistrations.Selection;
import net.coderbot.iris.Iris;
import net.coderbot.iris.apiimpl.IrisApiV0Impl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Captures two fixed-function passes before the ordinary shaded pass of the same display frame. */
public final class WorldComparison {
    private static final Logger LOGGER = LogManager.getLogger("Actinium/WorldComparison");
    private static final int WARMUP_FRAMES = 3;
    private static boolean requested;
    private static WorldComparison capture;
    private static CompletableFuture<Void> writing;

    private final Selection<WorldRenderProvider> selection;
    private final WorldFrameHistory.View history = new WorldFrameHistory.View();
    private final WorldFrameDispatch auxiliary;
    private final Framebuffer main;
    private final RenderSize output;
    private final int shaderRevision;
    private final int terrainRevision;
    private final Entity camera;
    private final int perspective;
    private int warmup;
    private boolean nativeView;
    private boolean nativeFinished;
    private boolean awaitingDisplay;
    private BufferedImage nativeImage;
    private BufferedImage upscaled;
    private BufferedImage shaded;

    private WorldComparison(Selection<WorldRenderProvider> selection, WorldFrameDispatch display,
                            WorldFrameDispatch.Environment support) {
        this.selection = selection;
        if (selection.entry() == null) throw new IllegalStateException("Enable a world upscaler first");
        String unsupported = support.unsupported(Set.of());
        if (unsupported != null) throw new IllegalStateException(unsupported);
        main = support.nativeTarget();
        output = new RenderSize(main.framebufferWidth, main.framebufferHeight);
        shaderRevision = Iris.getPipelineManager().getVersionCounterForSodiumShaderReload();
        terrainRevision = ActiniumWorldRenderer.getTerrainReloadCount();
        camera = Minecraft.getMinecraft().getRenderViewEntity();
        perspective = Minecraft.getMinecraft().gameSettings.thirdPersonView;
        warmup = display.usesTemporalSession() ? WARMUP_FRAMES : 0;
        auxiliary = display.comparison(selection);
    }

    static void request() {
        if (writing != null && !writing.isDone()) {
            ComparisonKey.failed("The previous comparison is still being saved");
            return;
        }
        requested = true;
    }

    public static boolean requested() {
        return requested && RenderWorldRecursionGuard.canStartMainView()
            && GuiWorldFrames.isDisplayTarget(Minecraft.getMinecraft().getFramebuffer());
    }

    /** Only the normal display pass may enqueue effects or advance external input history. */
    public static boolean isAuxiliaryView() {
        return capture != null && Iris.getPipelineManager().isRenderingWithoutShaders();
    }

    /** Keep the same meshes from native capture through the shaded pass. Warmup still updates the main view. */
    public static boolean deferChunkUpdates() {
        return capture != null && !capture.awaitingDisplay && (capture.nativeFinished || isAuxiliaryView());
    }

    static boolean nativeView() {
        return capture != null && capture.nativeView;
    }

    static void nativeFinished() {
        capture.nativeFinished = true;
    }

    static void render(Selection<WorldRenderProvider> selected, WorldFrameDispatch display,
                       WorldFrameDispatch.Environment support, Runnable draw) {
        try {
            if (!Iris.enabled || !IrisApiV0Impl.INSTANCE.isShaderPackInUse()) {
                throw new IllegalStateException("Enable a shader pack first");
            }
            if (capture == null) capture = new WorldComparison(selected, display, support);
            WorldComparison frame = capture;
            frame.checkView(display);
            frame.history.run(() -> WorldRenderFrames.drawComparison(frame.auxiliary, () -> frame.drawFixed(draw)));
        } catch (RuntimeException | Error failure) {
            fail(failure);
        }

        draw.run();
        if (capture == null) return;
        try {
            capture.checkView(display);
            requireMatchingInputs(capture.output, capture.auxiliary.reconstructedInput(), display.reconstructedInput());
            if (capture.warmup == 0) capture.shaded = ComparisonImages.capture(capture.main);
            capture.awaitingDisplay = true;
        } catch (RuntimeException | Error failure) {
            fail(failure);
        }
    }

    private void checkView(WorldFrameDispatch display) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!display.matchesSelection(selection) || main != mc.getFramebuffer() || camera != mc.getRenderViewEntity()
            || perspective != mc.gameSettings.thirdPersonView || terrainRevision != ActiniumWorldRenderer.getTerrainReloadCount()
            || output.width() != main.framebufferWidth || output.height() != main.framebufferHeight
            || shaderRevision != Iris.getPipelineManager().getVersionCounterForSodiumShaderReload()
            || !IrisApiV0Impl.INSTANCE.isShaderPackInUse() || awaitingDisplay) {
            throw new IllegalStateException("The display view changed during comparison");
        }
    }

    private void drawFixed(Runnable draw) {
        if (warmup == 0) {
            nativeView = true;
            try {
                drawWithoutShaders(draw);
                if (!nativeFinished) throw new IllegalStateException("The native world pass was skipped");
                nativeImage = ComparisonImages.capture(main);
            } finally {
                nativeView = false;
            }
        }
        drawWithoutShaders(draw);
        if (auxiliary.reconstructedInput() == null) {
            throw new IllegalStateException("The upscaler could not reconstruct a separate shaderless view");
        }
        if (warmup == 0) upscaled = ComparisonImages.capture(main);
    }

    private void drawWithoutShaders(Runnable draw) {
        Iris.getPipelineManager().runWithoutShaders(() -> ComparisonImages.drawView(main, draw));
    }

    static void requireMatchingInputs(RenderSize output, RenderSize plain, RenderSize shaded) {
        if (plain == null || !plain.equals(shaded)) {
            throw new IllegalStateException("Both views must use the same upscaling input size");
        }
        if (plain.equals(output) || plain.width() > output.width() || plain.height() > output.height()) {
            throw new IllegalStateException("Select an upscaling input smaller than the native resolution");
        }
    }

    static void beginDisplayFrame() {
        if (capture != null && capture.awaitingDisplay) interrupted();
    }

    static void interrupted() {
        if (requested) fail(new IllegalStateException("The display frame was skipped during comparison"));
    }

    static void displayed() {
        if (!requested) return;
        WorldComparison frame = capture;
        try {
            if (frame == null || !frame.awaitingDisplay) throw new IllegalStateException("No display world pass");
            frame.history.run(() -> {
                if (!frame.auxiliary.displayed()) throw new IllegalStateException("Comparison frame was interrupted");
            });
            frame.awaitingDisplay = false;
            if (frame.warmup > 0) {
                frame.warmup--;
                return;
            }
            cancel(CloseReason.DEACTIVATED);
            Path screenshots = Minecraft.getMinecraft().gameDir.toPath().resolve("screenshots");
            writing = CompletableFuture.runAsync(() -> save(screenshots, frame.nativeImage, frame.upscaled, frame.shaded));
        } catch (RuntimeException | Error failure) {
            fail(failure);
        }
    }

    private static void save(Path directory, BufferedImage nativeImage, BufferedImage upscaled, BufferedImage shaded) {
        try {
            ComparisonKey.saved(ComparisonImages.save(directory, nativeImage, upscaled, shaded));
        } catch (IOException | RuntimeException failure) {
            LOGGER.error("Could not save world comparison", failure);
            ComparisonKey.failed(failure.toString());
        }
    }

    private static void fail(Throwable failure) {
        WorldFrameDispatch.propagateFatal(failure);
        cancel(CloseReason.DEACTIVATED);
        LOGGER.error("Could not capture world comparison", failure);
        ComparisonKey.failed(failure.getMessage() == null ? failure.toString() : failure.getMessage());
    }

    static void cancel(CloseReason reason) {
        requested = false;
        WorldComparison frame = capture;
        capture = null;
        if (frame != null) frame.history.run(() -> frame.auxiliary.shutdown(reason));
        // Minecraft exits the JVM immediately after shutdown, even if the PNG encoder is still running.
        if (reason == CloseReason.SHUTDOWN && writing != null) writing.join();
    }
}
