package com.dhj.actinium.render.fps;

import com.dhj.actinium.render.world.WorldRenderFrames;
import net.coderbot.iris.Iris;
import net.coderbot.iris.gui.option.DisplayColorSpace;
import net.coderbot.iris.gui.option.IrisVideoSettings;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.client.shader.ShaderGroup;

import java.util.Locale;

/** Owns the completed world image between display frames on the render thread. */
public final class GuiWorldFrames {
    private static Framebuffer displayTarget;
    private static WorldFrameCache cache;
    private static Scene saved;
    private static Scene rendering;
    private static long nextRender;
    private static int frameLimit;
    private static boolean reused;
    private static long frameStart;
    private static long sampleStart;
    private static int displays;
    private static int draws;
    private static int restores;
    private static long drawTime;
    private static long restoreTime;
    private static String sample;

    private GuiWorldFrames() {}

    public static boolean restoreIfReusable() {
        Minecraft mc = Minecraft.getMinecraft();
        if (!isDisplayTarget(mc.getFramebuffer())) return false;
        int limit = FpsReducer.guiWorldFrameLimit(mc);
        if (limit == 0) {
            discard();
            return false;
        }
        Scene scene = Scene.current(mc);
        long now = System.nanoTime();
        boolean continuous = limit == frameLimit && scene.equals(saved);
        if (continuous && now - nextRender < 0) {
            cache.restore(scene.target);
            if (scene.target != 0) mc.getFramebuffer().bindFramebuffer(true);
            WorldRenderFrames.skip();
            reused = true;
            return true;
        }
        saved = null;
        rendering = scene;
        frameLimit = limit;
        nextRender = nextDeadline(now, continuous ? nextRender : now, limit);
        return false;
    }

    static long nextDeadline(long now, long previous, int limit) {
        long period = 1_000_000_000L / limit;
        return (now - previous >= period ? now : previous) + period;
    }

    public static void finishWorldPass() {
        Minecraft mc = Minecraft.getMinecraft();
        // Reused images already contain the display transform and must not be converted a second time.
        if (!reused && Iris.enabled && isDisplayTarget(mc.getFramebuffer()) && OpenGlHelper.isFramebufferEnabled()
                && Iris.getPipelineManager().getPipelineNullable() instanceof DeferredWorldRenderingPipeline pipeline) {
            pipeline.finalizeGameRendering(mc.getFramebuffer());
        }
        if (rendering == null) return;
        Scene scene = rendering;
        rendering = null;
        if (mc.world == null || !scene.equals(Scene.current(mc))) return;
        if (cache == null || cache.width != scene.width || cache.height != scene.height) {
            if (cache != null) cache.close();
            cache = new WorldFrameCache(scene.width, scene.height);
        }
        cache.capture(scene.target);
        saved = scene;
    }

    public static void beginDisplayFrame() {
        rendering = null;
        reused = false;
        frameStart = Minecraft.getMinecraft().gameSettings.showDebugInfo ? System.nanoTime() : 0;
    }

    /** Identifies the framebuffer owned by the display render, before mods swap in view targets. */
    public static void setDisplayTarget(Framebuffer target) {
        displayTarget = target;
    }

    public static boolean isDisplayTarget(Framebuffer target) {
        return displayTarget != null && displayTarget == target;
    }

    public static void displayed() {
        if (cache == null) return;
        if (FpsReducer.guiWorldFrameLimit(Minecraft.getMinecraft()) == 0) {
            discard();
            return;
        }
        if (frameStart == 0) {
            sample = null;
            sampleStart = 0;
            return;
        }
        long now = System.nanoTime();
        if (sampleStart == 0) resetSample(frameStart);
        displays++;
        if (reused) {
            restores++;
            restoreTime += now - frameStart;
        } else {
            draws++;
            drawTime += now - frameStart;
        }
        long elapsed = now - sampleStart;
        if (elapsed >= 1_000_000_000L) {
            double seconds = elapsed / 1_000_000_000.0;
            sample = String.format(Locale.ROOT, "Display %.1f FPS | World %.1f FPS (%.2f ms) | Reuse %.1f FPS (%.2f ms)",
                displays / seconds, draws / seconds, averageMillis(drawTime, draws),
                restores / seconds, averageMillis(restoreTime, restores));
            resetSample(now);
        }
    }

    private static double averageMillis(long nanos, int count) {
        return count == 0 ? 0.0 : nanos / (count * 1_000_000.0);
    }

    private static void resetSample(long start) {
        sampleStart = start;
        displays = draws = restores = 0;
        drawTime = restoreTime = 0;
    }

    public static String debugSample() {
        return sample;
    }

    public static void discard() {
        if (cache != null) cache.close();
        cache = null;
        saved = null;
        rendering = null;
        sample = null;
        sampleStart = 0;
    }

    private record Scene(WorldClient world, int dimension, Framebuffer framebuffer, int target, int colorTexture,
                         int colorVersion, int width, int height, int displayWidth, int displayHeight,
                         boolean anaglyph, int shaderRevision, DisplayColorSpace colorSpace,
                         long worldRevision, ShaderGroup postProcessing) {
        static Scene current(Minecraft mc) {
            Framebuffer fb = mc.getFramebuffer();
            boolean offscreen = OpenGlHelper.isFramebufferEnabled();
            int version = fb instanceof IRenderTargetExt ext ? ext.iris$getColorBufferVersion() : 0;
            int revision = Iris.enabled ? Iris.getPipelineManager().getVersionCounterForSodiumShaderReload() : -1;
            return new Scene(mc.world, mc.world.provider.getDimension(), fb, offscreen ? fb.framebufferObject : 0,
                fb.framebufferTexture, version, offscreen ? fb.framebufferWidth : mc.displayWidth,
                offscreen ? fb.framebufferHeight : mc.displayHeight, mc.displayWidth, mc.displayHeight,
                mc.gameSettings.anaglyph, revision, IrisVideoSettings.colorSpace, WorldRenderFrames.revision(),
                mc.entityRenderer.getShaderGroup());
        }
    }
}
