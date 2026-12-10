package com.dhj.actinium.debug;

import dhj.embeddedt.embeddium.api.options.structure.OptionPage;
import com.gtnewhorizons.angelica.debugger.capture.FrameCapture;
import com.gtnewhorizons.angelica.debugger.jfr.RecordingExports;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.tools.ProfilerTools;
import java.util.List;

/** Supplies the diagnostic behavior for the combined development variant. */
public final class DebugEntrypoint {
    private DebugEntrypoint() {}

    public static void markCorePluginLoaded() {}
    public static boolean isAvailable() { return true; }
    public static void initializeEarly() { DebuggerExtensionImpl.initializeEarly(); }
    public static void initialize() { DebuggerExtensionImpl.initialize(); }
    public static List<String> mixinConfigs() { return DebuggerExtensionImpl.mixinConfigs(); }
    public static void registerStartupActions() { DebuggerExtensionImpl.registerStartupActions(); }
    public static void registerKeyBindings() { DebuggerExtensionImpl.registerKeyBindings(); }
    public static void addPages(List<OptionPage> pages) { DebuggerExtensionImpl.addPages(pages); }
    public static MinecraftFrameDiagnostics frameDiagnostics() { return DebuggerExtensionImpl.frameDiagnostics(); }
    public static void endFrame(boolean successful) { DebuggerExtensionImpl.endFrame(successful); }
    public static void beginFrame() { DebuggerExtensionImpl.beginFrame(); }
    public static boolean configureScene() { return DebuggerExtensionImpl.configureScene(); }
    public static boolean requestScene(CaptureSession.Mode mode) {
        return DebuggerExtensionImpl.requestScene(mode);
    }
    public static CaptureSession scene() {
        return DebuggerExtensionImpl.scene();
    }
    public static RecordingExports recordings() {
        return DebuggerExtensionImpl.recordings();
    }
    public static FrameCapture capture() {
        return DebuggerExtensionImpl.capture();
    }
    public static ProfilerTools profilerTools() {
        return DebuggerExtensionImpl.profilerTools();
    }
    public static void shutdown() { DebuggerExtensionImpl.shutdown(); }
}
