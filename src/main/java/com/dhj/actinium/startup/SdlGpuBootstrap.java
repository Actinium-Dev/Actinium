package com.dhj.actinium.startup;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.config.SystemProperties;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions.Choice;
import com.gtnewhorizons.angelica.glsm.backend.BackendStartGuard;
import com.gtnewhorizons.angelica.glsm.backend.MacVulkanDriver;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier;
import com.gtnewhorizons.angelica.glsm.loading.DependencyVerifier.Check;
import com.gtnewhorizons.angelica.gpu.display.DisplayBridge;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.vulkan.VulkanGate;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions;
import dhj.embeddedt.embeddium.impl.gui.SodiumGameOptions.MacVulkanDriverChoice;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.LWJGLException;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.Drawable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.PixelFormat;
import org.lwjgl.opengl.SharedDrawable;

import java.io.File;
import java.io.IOException;
import java.util.List;

/** Reads the renderer choice before window creation and isolates optional host APIs. */
public final class SdlGpuBootstrap {
    private static final Logger LOGGER = LogManager.getLogger("Actinium");
    private static final Check MISSING_HOST_REQUIREMENT = DependencyVerifier.firstMissing(SdlGpuBootstrap.class, List.of(
        new Check("/net/minecraftforge/client/render/RenderBackendSelection.class", "Host render backend API"),
        new Check("/org/lwjgl/opengl/DisplayEvents.class", "Window lifecycle callbacks"),
        new Check("/org/lwjgl/MainThread.class", "Main-thread API")
    ));
    private static boolean initialized;
    private static boolean requested;
    private static boolean firstFrameShown;
    private static volatile StartupSettings startupSettings;

    private SdlGpuBootstrap() {}

    public static boolean isSupported() {
        return MISSING_HOST_REQUIREMENT == null;
    }

    /** Reports the first missing dependency without registering the backend or creating a device. */
    public static String missingRequirement() {
        return isSupported() ? Outlands.missingRequirement() : MISSING_HOST_REQUIREMENT.errorMessage();
    }

    public static String vulkanProblem() {
        return isSupported() ? VulkanGate.problem() : MISSING_HOST_REQUIREMENT.errorMessage();
    }

    public static boolean vulkanAvailable() { return isSupported() && VulkanGate.isAvailable(); }
    public static boolean vulkanActive() { return isSupported() && VulkanGate.isActive(); }

    /** Compares the applied renderer settings with those consumed before window creation. */
    public static boolean restartRequired(SodiumGameOptions.AdvancedSettings current) {
        StartupSettings startup = startupSettings;
        return startup != null && startup.differsFrom(current);
    }

    public static synchronized void initialize() {
        if (initialized) return;
        initialized = true;
        var options = ActiniumRuntime.options();
        var advanced = options.advanced;
        String guardDriver = BackendOptions.sdlGpuDriver(advanced.renderBackendDriver);
        if (MacVulkanDriver.MACOS) guardDriver += "/" + advanced.macVulkanDriver.name();
        File dir = new File("config/actinium");
        boolean vulkanReset = BackendStartGuard.VULKAN.beginUntilFirstScreen(dir, advanced.renderBackend == Choice.VULKAN,
            SystemProperties.VULKAN_OVERRIDE != null);
        boolean sdlReset = BackendStartGuard.SDL_GPU.beginUntilVerified(dir, advanced.renderBackend != Choice.OPENGL,
            SystemProperties.SDL_GPU_OVERRIDE != null, SDLGPUGate.REQUIREMENTS_REVISION, guardDriver);
        if (vulkanReset || sdlReset) {
            advanced.renderBackend = Choice.OPENGL;
            try {
                SodiumGameOptions.writeToDisk(options);
            } catch (IOException failure) {
                LOGGER.error("Could not save the OpenGL selection after repeated renderer startup failures", failure);
            }
        }
        BackendOptions.latch(advanced.renderBackend, advanced.renderBackendDriver, advanced.macVulkanDriver.driver(),
            advanced.glVersion, advanced.sdlGpuPrecisePosition, advanced.metalPresenter);
        GLSMConfig.sdlGpuDebug = options.debug.enableLwjglDebug();
        GLSMConfig.sdlGpuFramesInFlight = advanced.sdlGpuFramesInFlight;
        GLSMConfig.sdlGpuPresenterThread = advanced.sdlGpuPresenterThread;
        GLSMConfig.sdlGpuInitializeFragmentOutputs = advanced.sdlGpuInitializeFragmentOutputs;
        requested = BackendOptions.sdlGpuRequested() || BackendOptions.vulkanRequested();
        startupSettings = StartupSettings.capture(advanced);
        if (!requested) return;
        if (isSupported()) {
            Outlands.initialize();
        } else {
            LOGGER.warn("Using OpenGL for this launch because the host lacks {}", MISSING_HOST_REQUIREMENT.errorMessage());
        }
    }

    public static boolean isActive() { return requested && isSupported() && Outlands.isActive(); }

    public static void ensureDrawableInstalled() {
        if (isActive()) Outlands.ensureDrawableInstalled();
    }

    /** A custom title screen or a direct world join can skip GuiMainMenu entirely. */
    public static void onFrameDisplayed() {
        if (firstFrameShown) return;
        firstFrameShown = true;
        if (!isActive()) return;
        if (vulkanActive()) BackendStartGuard.VULKAN.latch();
        else BackendStartGuard.SDL_GPU.latch();
    }

    public static boolean createDisplay(PixelFormat format) {
        initialize();
        if (!requested || !isSupported()) return false;
        if (!Outlands.isSelected()) {
            VulkanGate.cancelStart();
            return false;
        }
        try {
            Display.create(format);
        } catch (RuntimeException | Error failure) {
            VulkanGate.onCreationFailure(failure);
            throw failure;
        }
        return true;
    }

    public static boolean isSharedDrawable(Object drawable) {
        return isActive() && Outlands.isSharedDrawable(drawable);
    }

    public static void makeCurrent(Drawable drawable) throws LWJGLException { Outlands.makeCurrent(drawable); }
    public static void releaseContext(Drawable drawable) throws LWJGLException { Outlands.releaseContext(drawable); }
    public static boolean isCurrent(Drawable drawable) { return Outlands.isCurrent(drawable); }
    public static void destroySharedDrawable(SharedDrawable drawable) throws LWJGLException { Outlands.destroySharedDrawable(drawable); }
    public static void present() { Outlands.present(); }
    public static void setSwapInterval(int interval) { Outlands.setSwapInterval(interval); }
    public static String adapter() { return Outlands.adapter(); }
    public static String version() { return Outlands.version(); }
    public static void checkGLError() { GLStateManager.checkGLError(); }
    public static void initContext(float red, float green, float blue) {
        GLStateManager.glClearColor(red, green, blue, 0.0f);
        GLStateManager.glClear(GL11.GL_COLOR_BUFFER_BIT);
    }

    record StartupSettings(Choice backend, String driver, MacVulkanDriverChoice macVulkanDriver, int glVersion,
                           int framesInFlight, boolean presenterThread, boolean initializeFragmentOutputs,
                           boolean precisePosition, boolean metalPresenter) {
        static StartupSettings capture(SodiumGameOptions.AdvancedSettings options) {
            return new StartupSettings(options.renderBackend, options.renderBackendDriver, options.macVulkanDriver,
                options.glVersion, options.sdlGpuFramesInFlight, options.sdlGpuPresenterThread, options.sdlGpuInitializeFragmentOutputs,
                options.sdlGpuPrecisePosition, options.metalPresenter);
        }

        boolean differsFrom(SodiumGameOptions.AdvancedSettings current) {
            return !this.equals(capture(current));
        }
    }

    private static final class Outlands {
        private static String missingRequirement() { return SDLGPUGate.missingRequirement(); }
        private static void initialize() {
            if (BackendOptions.vulkanRequested()) {
                if (VulkanGate.registerBackend()) return;
                LOGGER.warn("Vulkan is unavailable: {}", VulkanGate.problem());
            }
            if (BackendOptions.sdlGpuRequested()) SDLGPUGate.registerBackend();
        }
        private static boolean isActive() { return VulkanGate.isActive() || SDLGPUGate.isActive(); }
        private static boolean isSelected() { return VulkanGate.isSelected() || SDLGPUGate.isSelected(); }
        private static boolean isSharedDrawable(Object drawable) { return DisplayBridge.isSharedDrawable(drawable); }
        private static void ensureDrawableInstalled() { DisplayBridge.ensureDrawableInstalled(); }
        private static void makeCurrent(Drawable drawable) throws LWJGLException { DisplayBridge.makeCurrent(drawable); }
        private static void releaseContext(Drawable drawable) throws LWJGLException { DisplayBridge.releaseContext(drawable); }
        private static boolean isCurrent(Drawable drawable) { return DisplayBridge.isCurrent(drawable); }
        private static void destroySharedDrawable(SharedDrawable drawable) throws LWJGLException { DisplayBridge.destroySharedDrawable(drawable); }
        private static void present() { DisplayBridge.present(); }
        private static void setSwapInterval(int interval) { DisplayBridge.setSwapInterval(interval); }
        private static String adapter() { return DisplayBridge.adapter(); }
        private static String version() { return DisplayBridge.version(); }
    }
}
