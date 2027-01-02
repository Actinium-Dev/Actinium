package com.dhj.actinium.config.hardware;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.LTWWorkaround;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.Vendor;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareDiscoveryBridge;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCulling;
import dhj.embeddedt.embeddium.impl.render.culling.MultiDrawModeResolver;
import org.lwjgl.opengl.GL11;

import java.util.Locale;

/**
 * Default {@link HardwareDiscovery} implementation. Enriches the early GLSM snapshot with
 * Celeritas multi-draw indirect and GPU culling compute capability checks, then publishes the
 * finalized snapshot back to {@link HardwareDiscoveryBridge}.
 */
public final class HardwareDiscoveryImpl implements HardwareDiscovery {
    @Override
    public HardwareSnapshot discover() {
        boolean supportsMdi = MultiDrawModeResolver.supportsMultiDrawIndirect();
        boolean supportsCompute = GpuCulling.hardwareAvailability() == GpuCulling.Availability.AVAILABLE
                || RenderSystem.supportsCompute();

        HardwareSnapshot existing = HardwareDiscoveryBridge.snapshot();
        HardwareSnapshot resolved;
        if (existing != null) {
            resolved = existing.toBuilder()
                    .supportsMultiDrawIndirect(supportsMdi)
                    .supportsCompute(supportsCompute)
                    .supportsSsbo(RenderSystem.supportsSSBO())
                    .supportsBufferStorage(RenderSystem.supportsBufferStorage())
                    .build();
        } else {
            String glVendor = safeGlString(GL11.GL_VENDOR);
            String glRenderer = safeGlString(GL11.GL_RENDERER);
            String glVersion = safeGlString(GL11.GL_VERSION);
            String pojavRenderer = System.getenv("POJAV_RENDERER");
            int[] parsedVersion = HardwareSnapshot.parseMajorMinor(glVersion);
            boolean isGles = RenderSystem.isGLES();
            String backend = BackendManager.RENDER_BACKEND.isOpenGL()
                    ? (isGles ? "gles" : "opengl")
                    : (BackendManager.RENDER_BACKEND.isSDLGPU() ? "sdl_gpu" : "vulkan");
            Vendor vendor = GLStateManager.getVENDOR() != null
                    ? GLStateManager.getVENDOR()
                    : Vendor.getVendor(glVendor.toLowerCase(Locale.ROOT));

            resolved = HardwareSnapshot.builder()
                    .osName(System.getProperty("os.name", ""))
                    .osArch(System.getProperty("os.arch", ""))
                    .backend(backend)
                    .glVendor(glVendor)
                    .glRenderer(glRenderer)
                    .glVersion(glVersion)
                    .vendor(vendor)
                    .glMajor(parsedVersion[0])
                    .glMinor(parsedVersion[1])
                    .gles(isGles)
                    .ltw(LTWWorkaround.isLtwVersionString(glVersion))
                    .mobileGlues(HardwareSnapshot.detectMobileGlues(glRenderer, glVersion, pojavRenderer))
                    .pojavRenderer(pojavRenderer)
                    .supportsMultiDrawIndirect(supportsMdi)
                    .supportsCompute(supportsCompute)
                    .supportsSsbo(RenderSystem.supportsSSBO())
                    .supportsBufferStorage(RenderSystem.supportsBufferStorage())
                    .build();
        }

        HardwareDiscoveryBridge.setSnapshot(resolved);
        return resolved;
    }

    private static String safeGlString(int pname) {
        try {
            String value = BackendManager.RENDER_BACKEND.getString(pname);
            return value == null ? "" : value;
        } catch (RuntimeException e) {
            return "";
        }
    }
}
