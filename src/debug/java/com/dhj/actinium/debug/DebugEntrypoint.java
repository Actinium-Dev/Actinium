package com.dhj.actinium.debug;

import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import java.util.List;
import net.minecraft.launchwrapper.LaunchClassLoader;
import java.nio.file.Path;
import net.coderbot.iris.debug.flight.GlFlightRecording;
import net.coderbot.iris.debug.flight.GlFlightRecordingImpl;
import com.gtnewhorizons.angelica.glsm.debug.DebugCapabilities;
import com.gtnewhorizons.angelica.glsm.debug.GLSMDebug;
import com.gtnewhorizons.angelica.glsm.profiling.Presentations;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTimings;
import com.gtnewhorizons.angelica.debugger.gpu.BackendGpuQueryAccessImpl;
import com.gtnewhorizons.angelica.debugger.gpu.GpuTimingLogImpl;
import com.gtnewhorizons.angelica.debugger.gpu.OpenGlGpuProfilerImpl;
import com.gtnewhorizons.angelica.debugger.cpu.CpuProfileLogImpl;
import com.gtnewhorizons.angelica.debugger.cpu.JgdtRenderProfilerImpl;
import com.gtnewhorizons.angelica.debugger.cpu.GlPerfDiagnosticsImpl;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebugHooks;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiler;
import org.apache.logging.log4j.LogManager;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.debugger.gl.GlDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.gl.GlStateAccessImpl;
import com.gtnewhorizons.angelica.debugger.gl.RenderStateDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.gl.PixelAccessImpl;
import com.gtnewhorizons.angelica.debugger.gl.PixelReaderImpl;
import com.gtnewhorizons.angelica.debugger.gl.RenderPixelDiagnosticsImpl;
import com.dhj.actinium.runtime.ActiniumRuntime;
import net.minecraft.client.Minecraft;
import com.gtnewhorizons.angelica.debugger.shader.LogDiagnosticOutputImpl;
import com.gtnewhorizons.angelica.debugger.shader.PbrDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.shader.ShaderDiagnosticsImpl;
import net.coderbot.iris.debug.IrisDebugOptions;
import net.coderbot.iris.debug.PBRDebug;
import net.coderbot.iris.debug.IrisGlDebug;
import com.gtnewhorizons.angelica.debugger.cpu.RenderStageDiagnosticsImpl;
import com.gtnewhorizons.angelica.debugger.cpu.CpuStageRecorderImpl;
import com.gtnewhorizons.angelica.debugger.inventory.RenderInventoryFactoryImpl;
import com.gtnewhorizons.angelica.glsm.debug.RenderInventories;
import net.coderbot.iris.debug.ShaderRegressionDebug;

/** Supplies the diagnostic behavior belonging to this build variant. */
public final class DebugEntrypoint {
    static {
        if (DebugEntrypoint.class.getClassLoader() instanceof LaunchClassLoader loader) {
            loader.addTransformerExclusion("net.morphismmc.jgdt.");
            loader.addTransformerExclusion("com.gtnewhorizons.angelica.debugger.jfr.");
            loader.addClassLoaderExclusion("jdk.jfr.");
        }
    }
    private static final RenderProfiler CPU = new JgdtRenderProfilerImpl(
        () -> ActiniumRuntime.options().debug.enableActiniumPerfDebug(), System::nanoTime, new CpuProfileLogImpl());
    private static final MinecraftFrameDiagnostics FRAMES =
        new MinecraftFrameDiagnostics(new CpuStageRecorderImpl(CPU, System::nanoTime));

    private DebugEntrypoint() {}

    public static boolean isAvailable() {
        return true;
    }

    public static void initializeEarly() {
        DebugCapabilities.install(true);
    }

    public static void initialize() {
        RenderInventories.install(new RenderInventoryFactoryImpl());
        IrisGlDebug.installStateDiagnostics(new RenderStateDiagnosticsImpl(new GlStateAccessImpl(),
            IrisGlDebug::shouldCaptureGlState, IrisGlDebug::mainFramebufferSnapshot,
            new LogDiagnosticOutputImpl("ActiniumGLDebug")));
        var pixelOutput = new LogDiagnosticOutputImpl("ActiniumPixels");
        IrisGlDebug.installPixelDiagnostics(new RenderPixelDiagnosticsImpl(new GlStateAccessImpl(),
            new PixelReaderImpl(new PixelAccessImpl(), pixelOutput), IrisGlDebug::shouldCaptureGlState,
            IrisGlDebug::isCloudControlDebugEnabled, IrisGlDebug::mainFramebufferSnapshot, pixelOutput, System::nanoTime));
        PBRDebug.install(new PbrDiagnosticsImpl(IrisDebugOptions::pbrDebugEnabled,
            new LogDiagnosticOutputImpl("ActiniumPBR")));
        ShaderRegressionDebug.install(new ShaderDiagnosticsImpl(IrisDebugOptions::enableActiniumGlDebug,
            new LogDiagnosticOutputImpl("ActiniumShaderDebug")));
        RenderProfiler cpu = CPU;
        RenderProfiling.install(cpu);
        IrisGlDebug.installTimings(new RenderStageDiagnosticsImpl(cpu, System::nanoTime,
            workload -> LogManager.getLogger("Actinium CPU workload").info("{}", workload)));
        GLSMPerfDebug.install(new GlPerfDiagnosticsImpl(cpu, DebugCapabilities::isAvailable, System::nanoTime,
            GLSMPerfDebugHooks::getExtraStats, LogManager.getLogger("GLSMPerfDebug")::info));
        GpuTimings.install(new OpenGlGpuProfilerImpl.Builder(new BackendGpuQueryAccessImpl(),
            () -> ActiniumRuntime.options().debug.enableActiniumGpuPerfDebug(), new GpuTimingLogImpl()).build());
        GlFlightRecordingImpl recording = new GlFlightRecordingImpl(
            () -> ActiniumRuntime.options().debug.enableCrashRecording(), Path.of("diagnostics"));
        GlFlightRecording.install(recording);
        Presentations.install(recording);
        GLSMDebug.install(new GlDiagnosticsImpl(
            () -> ActiniumRuntime.options().debug.enableActiniumGlDebug,
            () -> Minecraft.getMinecraft().isCallingFromMinecraftThread() && Minecraft.getMinecraft().world != null));
    }

    public static List<String> mixinConfigs() {
        return List.of("mixins.actinium.debug.json");
    }

    public static void registerStartupActions() {
        AutoEnterRecentWorldDebug.registerIfEnabled();
    }

    public static void addPages(List<OptionPage> pages) {
        pages.add(DebugOptionPage.create());
    }

    public static MinecraftFrameDiagnostics frameDiagnostics() {
        return FRAMES;
    }

    public static void endFrame() {
        FRAMES.finishGameLoopTiming();
        IrisGlDebug.pollTimings(false);
    }

    public static void shutdown() {
        IrisGlDebug.pollTimings(true);
        GpuTimings.closeCurrentContext();
        GlFlightRecording.closeNormally();
    }
}
