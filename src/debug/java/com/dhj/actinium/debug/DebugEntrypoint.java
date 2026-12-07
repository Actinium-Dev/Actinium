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
import com.gtnewhorizons.angelica.debugger.gpu.GpuTimingErrorsImpl;
import com.gtnewhorizons.angelica.debugger.gpu.OpenGlGpuProfilerImpl;
import com.gtnewhorizons.angelica.debugger.cpu.JgdtCpuProfileOutputImpl;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerTool;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerTools;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerToolsImpl;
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
import com.gtnewhorizons.angelica.debugger.jfr.RecordingExports;
import com.gtnewhorizons.angelica.debugger.jfr.RecordingExportsImpl;
import java.time.Duration;
import net.minecraft.launchwrapper.LaunchClassLoader;
import com.gtnewhorizons.angelica.debugger.capture.FrameCapture;
import com.gtnewhorizons.angelica.debugger.capture.FrameCaptureImpl;
import com.gtnewhorizons.angelica.glsm.profiling.RenderFrames;
import com.gtnewhorizons.angelica.debugger.gpu.TracyGpuTimelineImpl;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.BackendCaptureStateSourceImpl;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.util.Map;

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
    private static final RecordingExports RECORDINGS = new RecordingExportsImpl(Path.of("diagnostics", "jfr"));
    private static final CaptureSession SCENE = CaptureSession.create(Path.of("diagnostics", "render"),
        new BackendCaptureStateSourceImpl());
    private static final RenderProfiler CPU = new JgdtRenderProfilerImpl(
        DebugEntrypoint::cpuEnabled, System::nanoTime, new JgdtCpuProfileOutputImpl());
    private static final MinecraftFrameDiagnostics FRAMES =
        new MinecraftFrameDiagnostics(new CpuStageRecorderImpl(CPU, System::nanoTime));

    private DebugEntrypoint() {}

    public static boolean isAvailable() {
        return true;
    }

    public static void initializeEarly() {
        DebugCapabilities.install(true);
        CAPTURE.initialize(ActiniumStartupDebugConfig.enableRenderDoc(), ActiniumStartupDebugConfig.renderDocPath(),
            ActiniumStartupDebugConfig.enableRenderDocVulkanLayer());
    }

    public static void initialize() {
        RenderCaptures.install(SCENE);
        configureScene();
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
            JgdtCpuProfileOutputImpl::workload));
        GLSMPerfDebug.install(new GlPerfDiagnosticsImpl(cpu, DebugCapabilities::isAvailable, System::nanoTime,
            GLSMPerfDebugHooks::getExtraStats, JgdtCpuProfileOutputImpl::metrics));
        GpuTimings.install(new OpenGlGpuProfilerImpl.Builder(new BackendGpuQueryAccessImpl(),
            DebugEntrypoint::tracyGpuEnabled, new GpuTimingErrorsImpl())
            .timeline(new TracyGpuTimelineImpl(DebugEntrypoint::tracyGpuEnabled)).build());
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

    public static void registerKeyBindings() {
        DiagnosticKeyBindings.register();
    }

    public static void addPages(List<OptionPage> pages) {
        pages.add(DebugOptionPage.create());
    }

    public static MinecraftFrameDiagnostics frameDiagnostics() {
        return FRAMES;
    }

    public static void endFrame(boolean successful) {
        try {
            FRAMES.finishGameLoopTiming();
            IrisGlDebug.pollTimings(false);
        } finally { SCENE.endFrame(successful); }
    }

    public static void beginFrame() {
        var settings = ActiniumRuntime.options().debug;
        Set<ProfilerTool> selected = EnumSet.noneOf(ProfilerTool.class);
        if (settings.profilerTracy) selected.add(ProfilerTool.TRACY);
        if (settings.jfrRecording) selected.add(ProfilerTool.JFR);
        TOOLS.configure(selected, settings.profilerJvmMetrics);
        GLSMPerfDebugHooks.setConfiguredEnabled(cpuEnabled());
        CAPTURE.beginFrame(RenderFrames.current());
        RECORDINGS.configure(settings.jfrRecording, settings.jfrHistoryMiB * 1024L * 1024,
            Duration.ofSeconds(settings.jfrHistorySeconds));
        if (SCENE.needsFrame()) {
            Minecraft minecraft = Minecraft.getMinecraft();
            if (minecraft.world == null || minecraft.player == null) SCENE.stop("world_exit");
            else if (SCENE.isActive() || minecraft.currentScreen == null) {
                SCENE.beginFrame(RenderFrames.current(), () -> Map.of(
                    "backend", BackendManager.RENDER_BACKEND.getName(),
                    "minecraft", "1.12.2",
                    "java", System.getProperty("java.version"),
                    "os", System.getProperty("os.name"),
                    "dimension", minecraft.world.provider.getDimension(),
                    "displayWidth", minecraft.displayWidth,
                    "displayHeight", minecraft.displayHeight));
            }
        }
    }

    /** Applies saved choices without starting a recording. Invalid external edits remain visible in the log. */
    public static boolean configureScene() {
        var settings = ActiniumRuntime.options().debug;
        if (!settings.enableSceneCapture()) {
            SCENE.configure(CaptureOptions.disabled());
            return true;
        }
        try {
            CaptureFilter filter = CaptureFilter.parse(RenderSubject.Kind.valueOf(settings.sceneCaptureKind), settings.sceneCaptureFilter);
            Set<CaptureEvidence> evidence = EnumSet.noneOf(CaptureEvidence.class);
            if (settings.sceneCaptureState) evidence.add(CaptureEvidence.STATE);
            if (settings.sceneCaptureChanges) evidence.add(CaptureEvidence.STATE_CHANGES);
            if (settings.sceneCaptureStacks) evidence.add(CaptureEvidence.STACKS);
            if (settings.sceneCaptureResources) evidence.add(CaptureEvidence.RESOURCES);
            if (settings.sceneCapturePixels) evidence.add(CaptureEvidence.PIXELS);
            SCENE.configure(new CaptureOptions(true, filter, evidence));
            return true;
        } catch (IllegalArgumentException | NullPointerException failure) {
            LogManager.getLogger("Actinium diagnostics").error("Invalid render capture configuration", failure);
            SCENE.configure(CaptureOptions.disabled());
            return false;
        }
    }

    /** Rejects manual capture outside a loaded world and applies the latest saved selection. */
    public static boolean requestScene(CaptureSession.Mode mode) {
        Minecraft minecraft = Minecraft.getMinecraft();
        return minecraft.world != null && minecraft.player != null && configureScene() && SCENE.request(mode);
    }

    public static CaptureSession scene() { return SCENE; }

    public static RecordingExports recordings() { return RECORDINGS; }
    public static FrameCapture capture() { return CAPTURE; }

    public static ProfilerTools profilerTools() { return TOOLS; }

    private static boolean cpuEnabled() {
        return ActiniumRuntime.options().debug.collectCpuProfiles()
            && (TOOLS.isActive(ProfilerTool.TRACY) || TOOLS.isActive(ProfilerTool.JFR));
    }

    private static boolean tracyGpuEnabled() {
        return ActiniumRuntime.options().debug.collectGpuProfiles()
            && TOOLS.isActive(ProfilerTool.TRACY);
    }

    public static void shutdown() {
        cleanup("renderCapture", SCENE::close);
        cleanup("frameCapture", CAPTURE::close);
        cleanup("shaderTimings", () -> IrisGlDebug.pollTimings(true));
        cleanup("cpu", () -> RenderProfiling.poll(true));
        cleanup("gpu", GpuTimings::closeCurrentContext);
        cleanup("flightRecording", GlFlightRecording::closeNormally);
        cleanup("jfr", RECORDINGS::close);
        cleanup("profilerTools", TOOLS::close);
    }

    private static void cleanup(String resource, Runnable close) {
        try { close.run(); }
        catch (RuntimeException | LinkageError failure) {
            LogManager.getLogger("Actinium diagnostics").error("Shutdown failed: resource={}", resource, failure);
        }
    }
}
