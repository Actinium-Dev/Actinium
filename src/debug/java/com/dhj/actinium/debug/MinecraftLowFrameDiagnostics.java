package com.dhj.actinium.debug;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.Tags;
import com.gtnewhorizons.angelica.debugger.jfr.RecordingExports;
import com.gtnewhorizons.angelica.debugger.log.DiagnosticLog;
import com.gtnewhorizons.angelica.debugger.low.FrameSample;
import com.gtnewhorizons.angelica.debugger.low.LowFrameMonitor;
import com.gtnewhorizons.angelica.debugger.low.LowFrameSettings;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions.DebugSettings;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import net.coderbot.iris.Iris;
import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.common.Loader;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;

/** Supplies game state and environment data to the independent low-frame monitor. */
public final class MinecraftLowFrameDiagnostics {
    private final LowFrameMonitor monitor;
    private final RecordingExports recordings;
    private final DiagnosticLog log;
    private Map<String, String> platform;
    private Map<String, String> environment = Map.of();
    private EnvironmentKey key;
    private Object world;
    private long worldGeneration;

    public MinecraftLowFrameDiagnostics(LowFrameMonitor monitor, RecordingExports recordings, DiagnosticLog log) {
        this.monitor = monitor;
        this.recordings = recordings;
        this.log = log;
    }

    public void begin() {
        DebugSettings options = ActiniumRuntime.options().debug;
        recordings.configure(options.jfrRecording, options.jfrHistoryMiB * 1024L * 1024,
            Duration.ofSeconds(options.jfrHistorySeconds));
        if (!options.lowFrameMonitoring) {
            monitor.beginFrame(RenderFrames.current(), null, FrameSample.State.GUI, Map.of());
            log.close();
            return;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        LowFrameSettings settings = new LowFrameSettings(options.lowFrameSpikeMillis, options.lowFrameMillis,
            options.lowFrameRelativePercent, options.lowFrameWindowSeconds, options.lowFrameSustainedSeconds,
            options.lowFrameBeforeSeconds, options.lowFrameAfterSeconds, options.lowFrameCooldownSeconds,
            options.lowFrameWarmupSeconds, options.lowFrameHistoryMiB, options.lowFrameDiskMiB, options.lowFrameGpuWaitMillis);
        FrameSample.State state;
        if (minecraft.world == null || minecraft.player == null || minecraft.skipRenderWorld) state = FrameSample.State.LOADING;
        else if (!Display.isActive() || !Display.isVisible()) state = FrameSample.State.BACKGROUND;
        else if (minecraft.isGamePaused()) state = FrameSample.State.PAUSED;
        else if (minecraft.currentScreen != null) state = FrameSample.State.GUI;
        else state = FrameSample.State.GAMEPLAY;
        monitor.beginFrame(RenderFrames.current(), settings, state, environment(minecraft, options));
        try { log.configure(true); }
        catch (IOException failure) { throw new UncheckedIOException("Diagnostic log initialization failed", failure); }
    }

    private Map<String, String> environment(Minecraft minecraft, DebugSettings options) {
        if (platform == null) {
            Map<String, String> values = new LinkedHashMap<>();
            values.put("actinium", Tags.VERSION);
            values.put("java", System.getProperty("java.runtime.version"));
            values.put("os", System.getProperty("os.name"));
            values.put("arch", System.getProperty("os.arch"));
            values.put("backend", BackendManager.RENDER_BACKEND.getName());
            values.put("gpu", BackendManager.RENDER_BACKEND.getString(GL11.GL_RENDERER));
            values.put("driver", BackendManager.RENDER_BACKEND.getString(GL11.GL_VERSION));
            Loader.instance().getActiveModList().forEach(mod -> values.put("mod." + mod.getModId(), mod.getVersion()));
            platform = Map.copyOf(values);
        }
        if (world != minecraft.world) {
            world = minecraft.world;
            worldGeneration++;
        }
        EnvironmentKey next = new EnvironmentKey(worldGeneration,
            minecraft.world == null ? "none" : Integer.toString(minecraft.world.provider.getDimension()),
            String.valueOf(Iris.getCurrentPackName()), Iris.getShaderPackLoadId(), minecraft.gameSettings.renderDistanceChunks,
            minecraft.displayWidth, minecraft.displayHeight, minecraft.gameSettings.limitFramerate,
            minecraft.gameSettings.enableVsync, minecraft.gameSettings.fancyGraphics, minecraft.gameSettings.clouds,
            options.enableActiniumGpuPerfDebug, options.jfrRecording, options.profilerTracy, options.profilerItt,
            options.profilerJfr, options.profilerNvtx, options.profilerSignpost, options.profilerJvmMetrics,
            options.enableActiniumPerfDebug, options.enableActiniumGlDebug, options.enableCrashRecording);
        if (!next.equals(key)) {
            Map<String, String> values = new LinkedHashMap<>(platform);
            values.put("worldGeneration", Long.toString(next.worldGeneration));
            values.put("dimension", next.dimension);
            values.put("shader", next.shader);
            values.put("shaderLoad", Integer.toString(next.shaderLoad));
            values.put("renderDistance", Integer.toString(next.renderDistance));
            values.put("width", Integer.toString(next.width));
            values.put("height", Integer.toString(next.height));
            values.put("fpsLimit", Integer.toString(next.fpsLimit));
            values.put("vsync", Boolean.toString(next.vsync));
            values.put("fancyGraphics", Boolean.toString(next.fancy));
            values.put("clouds", Integer.toString(next.clouds));
            values.put("gpuTiming", Boolean.toString(next.gpu));
            values.put("jfrRecording", Boolean.toString(next.jfr));
            values.put("tracy", Boolean.toString(next.tracy));
            values.put("itt", Boolean.toString(next.itt));
            values.put("jfrEvents", Boolean.toString(next.jfrEvents || next.jfr));
            values.put("nvtx", Boolean.toString(next.nvtx));
            values.put("signpost", Boolean.toString(next.signpost));
            values.put("jvmMetrics", Boolean.toString(next.metrics));
            values.put("cpuLog", Boolean.toString(next.cpuLog));
            values.put("glDebug", Boolean.toString(next.gl));
            values.put("crashRecording", Boolean.toString(next.crash));
            environment = Map.copyOf(values);
            key = next;
        }
        return environment;
    }

    private record EnvironmentKey(long worldGeneration, String dimension, String shader, int shaderLoad,
                                  int renderDistance, int width, int height, int fpsLimit, boolean vsync,
                                  boolean fancy, int clouds, boolean gpu, boolean jfr, boolean tracy, boolean itt,
                                  boolean jfrEvents, boolean nvtx, boolean signpost, boolean metrics,
                                  boolean cpuLog, boolean gl, boolean crash) {}
}
