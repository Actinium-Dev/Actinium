package com.dhj.actinium.debug;

import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import java.util.List;
import java.util.EnumSet;
import java.util.Set;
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
import com.gtnewhorizons.angelica.debugger.cpu.CpuProfileOutput;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerTool;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerTools;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerToolsImpl;
import com.gtnewhorizons.angelica.glsm.profiling.CpuTiming;
import com.gtnewhorizons.angelica.glsm.profiling.TaskEvent;
import com.gtnewhorizons.angelica.glsm.profiling.ProfileSnapshot;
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
import com.gtnewhorizons.angelica.debugger.low.LowFrameMonitor;
import com.gtnewhorizons.angelica.debugger.low.LowFrameMonitorImpl;
import com.gtnewhorizons.angelica.debugger.low.LowFrameReportsImpl;
import com.gtnewhorizons.angelica.debugger.low.LowFramePresentationsImpl;
import com.gtnewhorizons.angelica.debugger.jfr.RecordingExports;
import com.gtnewhorizons.angelica.debugger.jfr.RecordingExportsImpl;
import com.gtnewhorizons.angelica.debugger.log.DiagnosticLog;
import com.gtnewhorizons.angelica.debugger.log.DiagnosticLogImpl;
import com.gtnewhorizons.angelica.debugger.gpu.GpuTimingSink;
import com.gtnewhorizons.angelica.glsm.profiling.GpuTiming;
import java.io.IOException;
import java.io.UncheckedIOException;
import net.minecraft.launchwrapper.LaunchClassLoader;
import com.gtnewhorizons.angelica.debugger.capture.FrameCapture;
import com.gtnewhorizons.angelica.debugger.capture.FrameCaptureImpl;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.debugger.tools.JgdtBootstrap;
import com.gtnewhorizons.angelica.debugger.gpu.TracyGpuTimelineImpl;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;

/** Supplies the diagnostic behavior belonging to this build variant. */
public final class DebugEntrypoint {
    static {
        if (DebugEntrypoint.class.getClassLoader() instanceof LaunchClassLoader loader) {
            loader.addTransformerExclusion("net.morphismmc.jgdt.");
            loader.addTransformerExclusion("com.gtnewhorizons.angelica.debugger.jfr.");
            loader.addTransformerExclusion("com.gtnewhorizons.angelica.debugger.runtime.");
            loader.addClassLoaderExclusion("jdk.jfr.");
        }
    }

    private static final ProfilerTools TOOLS = ProfilerToolsImpl.create(() -> BackendManager.RENDER_BACKEND.getName());
    private static final FrameCapture CAPTURE = new FrameCaptureImpl(Path.of("diagnostics", "captures"));
    private static final DiagnosticLog LOG = new DiagnosticLogImpl(Path.of("diagnostics", "logs"));
    private static final RecordingExports RECORDINGS = new RecordingExportsImpl(Path.of("diagnostics", "jfr"));
    private static final LowFrameMonitor LOW = new LowFrameMonitorImpl(System::nanoTime,
        new LowFrameReportsImpl(Path.of("diagnostics", "reports"), RECORDINGS::snapshot, () -> {
            try { return LOG.snapshot(); }
            catch (IOException failure) { throw new UncheckedIOException(failure); }
        }));
    private static final MinecraftLowFrameDiagnostics LOW_FRAMES = new MinecraftLowFrameDiagnostics(LOW, RECORDINGS, LOG);
    private static final CpuProfileOutput CPU_LOG = new CpuProfileLogImpl();
    private static final RenderProfiler CPU = new JgdtRenderProfilerImpl(
        () -> ActiniumRuntime.options().debug.collectCpuProfiles(), System::nanoTime, new CpuProfileOutput() {
            @Override public boolean capturesTimings() {
                var settings = ActiniumRuntime.options().debug;
                return settings.lowFrameMonitoring || settings.enableActiniumPerfDebug();
            }
            @Override public void timing(CpuTiming timing) {
                LOW.cpu(timing);
                if (ActiniumRuntime.options().debug.enableActiniumPerfDebug()) CPU_LOG.timing(timing);
            }
            @Override public void task(TaskEvent event) {
                LOW.task(event);
                if (ActiniumRuntime.options().debug.enableActiniumPerfDebug()) CPU_LOG.task(event);
            }
            @Override public void snapshot(ProfileSnapshot snapshot) {
                LOW.metrics(snapshot);
                if (ActiniumRuntime.options().debug.enableActiniumPerfDebug()) CPU_LOG.snapshot(snapshot);
                TOOLS.metrics(snapshot);
            }
        });
    private static final MinecraftFrameDiagnostics FRAMES =
        new MinecraftFrameDiagnostics(new CpuStageRecorderImpl(CPU, System::nanoTime));

    private DebugEntrypoint() {}

    public static boolean isAvailable() {
        return true;
    }

    public static void initializeEarly() {
        DebugCapabilities.install(true);
        JgdtBootstrap.configureIttPath(ActiniumStartupDebugConfig.ittPath());
        CAPTURE.initialize(ActiniumStartupDebugConfig.enableRenderDoc(), ActiniumStartupDebugConfig.renderDocPath(),
            ActiniumStartupDebugConfig.enableRenderDocVulkanLayer());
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
        GpuTimingSink gpuLog = new GpuTimingLogImpl();
        GpuTimings.install(new OpenGlGpuProfilerImpl.Builder(new BackendGpuQueryAccessImpl(),
            () -> ActiniumRuntime.options().debug.enableActiniumGpuPerfDebug() || tracyGpuEnabled(), new GpuTimingSink() {
                @Override public void accept(GpuTiming timing) {
                    LOW.gpu(timing);
                    if (ActiniumRuntime.options().debug.enableActiniumGpuPerfDebug()) gpuLog.accept(timing);
                }
                @Override public void flush(boolean force) { gpuLog.flush(force); }
            }).timeline(new TracyGpuTimelineImpl(DebugEntrypoint::tracyGpuEnabled)).build());
        GlFlightRecordingImpl recording = new GlFlightRecordingImpl(
            () -> ActiniumRuntime.options().debug.enableCrashRecording(), Path.of("diagnostics"));
        GlFlightRecording.install(recording);
        Presentations.install(new LowFramePresentationsImpl(LOW, recording, System::nanoTime));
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

    public static void registerKeyBindings() {
        DiagnosticKeyBindings.register();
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

    public static void beginFrame() {
        var settings = ActiniumRuntime.options().debug;
        Set<ProfilerTool> selected = EnumSet.noneOf(ProfilerTool.class);
        if (settings.profilerTracy) selected.add(ProfilerTool.TRACY);
        if (settings.profilerItt) selected.add(ProfilerTool.ITT);
        if (settings.profilerJfr || settings.jfrRecording) selected.add(ProfilerTool.JFR);
        if (settings.profilerNvtx) selected.add(ProfilerTool.NVTX);
        if (settings.profilerSignpost) selected.add(ProfilerTool.SIGNPOST);
        TOOLS.configure(selected, settings.profilerJvmMetrics);
        CAPTURE.beginFrame(RenderFrames.current());
        try { LOW_FRAMES.begin(); }
        catch (RuntimeException failure) { LogManager.getLogger("Actinium diagnostics").error("Frame diagnostics start failed", failure); }
    }

    public static void completeFrame(boolean successful) {
        try { LOW.endFrame(successful); }
        catch (RuntimeException failure) { LogManager.getLogger("Actinium diagnostics").error("Frame diagnostics completion failed", failure); }
    }

    public static RecordingExports recordings() { return RECORDINGS; }
    public static FrameCapture capture() { return CAPTURE; }

    public static ProfilerTools profilerTools() { return TOOLS; }

    private static boolean tracyGpuEnabled() {
        return ActiniumRuntime.options().debug.profilerTracyGpu
            && TOOLS.isActive(ProfilerTool.TRACY);
    }

    public static void shutdown() {
        cleanup("frameCapture", CAPTURE::close);
        cleanup("shaderTimings", () -> IrisGlDebug.pollTimings(true));
        cleanup("cpu", () -> RenderProfiling.poll(true));
        cleanup("gpu", GpuTimings::closeCurrentContext);
        cleanup("flightRecording", GlFlightRecording::closeNormally);
        cleanup("lowFrame", LOW::close);
        cleanup("jfr", RECORDINGS::close);
        cleanup("profilerTools", TOOLS::close);
        cleanup("diagnosticLog", LOG::close);
    }

    private static void cleanup(String resource, Runnable close) {
        try { close.run(); }
        catch (RuntimeException | LinkageError failure) {
            LogManager.getLogger("Actinium diagnostics").error("Shutdown failed: resource={}", resource, failure);
        }
    }
}
