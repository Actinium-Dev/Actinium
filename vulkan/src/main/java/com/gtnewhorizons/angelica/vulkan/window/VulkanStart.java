package com.gtnewhorizons.angelica.vulkan.window;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendStartGuard;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.backend.WindowBackends;
import com.gtnewhorizons.angelica.gpu.compat.Lwjgl3GLCapabilitiesShim;
import com.gtnewhorizons.angelica.gpu.display.DisplayBridge;
import com.gtnewhorizons.angelica.vulkan.device.VulkanDevice;
import com.gtnewhorizons.angelica.vulkan.device.VulkanInstance;
import com.gtnewhorizons.angelica.vulkan.device.VulkanProbe;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanCapabilityNames;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanLWJGLService;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanRenderBackend;
import com.gtnewhorizons.angelica.vulkan.gl.VulkanSession;
import com.gtnewhorizons.angelica.vulkan.present.PresentLimits;
import net.minecraftforge.client.render.RenderBackend;
import net.minecraftforge.client.render.RenderBackendSelection;
import net.minecraftforge.client.render.RenderBackends;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.MainThread;
import org.lwjgl.Sys;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayEvents;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GLCapabilitiesOverride;
import org.lwjgl.sdl.SDLVideo;

import java.util.Set;

/** Owns the Vulkan device until Outlands closes the SDL window or selects another backend. */
public final class VulkanStart implements RenderBackend {
    private static final Logger LOG = LogManager.getLogger("Actinium/Vulkan");

    private VulkanInstance instance;
    private VulkanDevice device;
    private VulkanSession session;
    private String problem;
    private volatile boolean active;
    private boolean published;
    private boolean closed;

    public String problem() { return problem; }
    public boolean isActive() { return active; }
    public boolean isSelected() { return RenderBackendSelection.get() == this; }

    public boolean probe() {
        try {
            Sys.initialize();
            BackendStartGuard.VULKAN.arm();
            MainThread.runOnMainThread(this::createDevice);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            problem = failure.toString();
            LOG.error("The Vulkan device could not be created", failure);
            BackendStartGuard.VULKAN.disarm();
            return false;
        }
    }

    private void createDevice() {
        VulkanProbe.Result found = VulkanProbe.run(VulkanInstance.Loader.SDL);
        try {
            device = VulkanDevice.create(found.instance(), found.physicalDevice(), found.caps());
        } finally {
            if (device == null) found.instance().destroy();
        }
        instance = found.instance();
    }

    public void register() {
        try {
            RenderBackends.register(this);
            RenderBackendSelection.register(new RenderBackendSelection.Candidate(this, () -> device != null, 200));
            DisplayEvents.addPreSwapchainInvalidatingChangeListener(change -> {
                if (active) BackendManager.RENDER_BACKEND.onPreSwapchainInvalidatingChange(change);
            });
        } catch (RuntimeException | Error failure) {
            cancelStart();
            throw failure;
        }
    }

    @Override public String id() { return "actinium-vulkan"; }
    @Override public long sdlWindowFlags() { return SDLVideo.SDL_WINDOW_VULKAN; }
    @Override public Object nativeContext() { return device == null ? null : device.handle(); }

    // Outlands #103 added these callbacks after the minimum supported loader version.
    public void present() { DisplayBridge.present(); }
    public void setSwapInterval(int interval) { DisplayBridge.setSwapInterval(interval); }
    public String glString(int name) { return BackendManager.RENDER_BACKEND.getString(name); }
    public int glLimit(int name) { return BackendManager.RENDER_BACKEND.getInteger(name); }
    public int maxTextureSize() { return glLimit(GL11.GL_MAX_TEXTURE_SIZE); }

    @Override
    public void init(long window) {
        WindowBackends.useSdl();
        session = VulkanSession.engage(instance, device, PresentLimits.GAME);
        MainThread.runOnMainThread(() -> session.openWindow(new OutlandsWindow(), window));
        GLCapabilitiesOverride.set(VulkanCapabilityNames.all(session.caps));
        published = true;
        VulkanLWJGLService.bind();
        RenderBackendCandidates.register(VulkanRenderBackend::new);
        if (!(BackendManager.RENDER_BACKEND instanceof VulkanRenderBackend)) {
            throw new IllegalStateException("Outlands selected Vulkan but GLSM selected " + BackendManager.RENDER_BACKEND.getName());
        }
        active = true;
        Display.setDrawable(new VulkanDrawable(session));
    }

    /** Outlands can force OpenGL even when a Vulkan device was successfully probed. */
    public void cancelStart() {
        close();
        BackendStartGuard.VULKAN.disarm();
    }

    @Override
    public void close() {
        if (closed || instance == null) return;
        closed = true;
        try {
            if (active) BackendManager.shutdown();
            if (session != null) {
                if (!session.shutdown()) {
                    throw new IllegalStateException("The Vulkan driver did not finish pending work during shutdown");
                }
                session = null;
                device = null;
            }
            MainThread.runOnMainThread(this::destroyInstance);
        } catch (RuntimeException | Error failure) {
            LOG.error("Vulkan shutdown failed", failure);
            throw failure;
        } finally {
            boolean wasActive = active;
            active = false;
            if (published) {
                VulkanLWJGLService.unbind();
                GLCapabilitiesOverride.set(Set.of());
                if (wasActive) Lwjgl3GLCapabilitiesShim.clearOnCurrentThread();
            }
        }
    }

    private void destroyInstance() {
        if (device != null) device.destroy();
        device = null;
        instance.destroy();
        instance = null;
    }
}
