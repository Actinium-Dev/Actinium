package com.dhj.actinium.debug;

import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import java.util.List;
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
import com.gtnewhorizons.angelica.debugger.cpu.LocalRenderProfilerImpl;
import com.gtnewhorizons.angelica.glsm.profiling.RenderProfiling;
import com.gtnewhorizons.angelica.debugger.gl.GlDiagnosticsImpl;
import com.dhj.actinium.runtime.ActiniumRuntime;
import net.minecraft.client.Minecraft;

/** Supplies the diagnostic behavior belonging to this build variant. */
public final class DebugEntrypoint {
    private DebugEntrypoint() {}

    public static boolean isAvailable() {
        return true;
    }

    public static void initializeEarly() {
        DebugCapabilities.install(true);
    }

    public static void initialize() {
        RenderProfiling.install(new LocalRenderProfilerImpl(
            () -> ActiniumRuntime.options().debug.enableActiniumPerfDebug(), System::nanoTime, new CpuProfileLogImpl()));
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

    public static void addPages(List<OptionPage> pages) {
        pages.add(DebugOptionPage.create());
    }

    public static void shutdown() {
        GpuTimings.closeCurrentContext();
        GlFlightRecording.closeNormally();
    }
}
