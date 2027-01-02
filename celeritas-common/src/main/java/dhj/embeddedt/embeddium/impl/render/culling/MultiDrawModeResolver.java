package dhj.embeddedt.embeddium.impl.render.culling;

import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareDiscoveryBridge;
import com.gtnewhorizons.angelica.glsm.hardware.HardwareSnapshot;
import dhj.embeddedt.embeddium.impl.render.chunk.MultiDrawMode;
import dhj.embeddedt.embeddium.impl.runtime.EmbeddiumRuntimeOptions;
import org.jetbrains.annotations.Nullable;

import java.util.regex.Pattern;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;

/**
 * Selects the concrete batch format shared by the terrain renderer and GPU culling.
 */
public final class MultiDrawModeResolver {

    private static final String OVERRIDE_PROPERTY = "actinium.chunkMultiDrawMode";
    private static final Pattern AMD_VENDOR = Pattern.compile("\\b(?:AMD|ATI|Advanced Micro Devices)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RADEONSI = Pattern.compile("\\bradeonsi\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MESA_VERSION = Pattern.compile("\\bMesa \\d");
    private static volatile AutoPreference autoPreference;

    private MultiDrawModeResolver() {
    }

    public static MultiDrawMode resolve() {
        final String override = System.getProperty(OVERRIDE_PROPERTY, "").trim();
        return resolve(override.isEmpty() ? EmbeddiumRuntimeOptions.chunkMultiDrawMode() : MultiDrawMode.fromProperty(override));
    }

    /** Evaluates a specific choice on the current backend, independently of the system property. */
    public static MultiDrawMode resolve(MultiDrawMode requested) {
        boolean required = BackendManager.RENDER_BACKEND.isIndirectRequired();
        boolean supportsIndirect = required || ((requested == MultiDrawMode.AUTO || requested == MultiDrawMode.INDIRECT)
                && LWJGL.supportsMultiDrawIndirect());
        return resolve(requested, required, supportsIndirect, BackendManager.RENDER_BACKEND.prefersIndirectDraws(),
                HardwareDiscoveryBridge.snapshot());
    }

    static MultiDrawMode resolve(MultiDrawMode requested, boolean indirectRequired, boolean supportsIndirect,
                                 boolean backendPrefersIndirect, @Nullable HardwareSnapshot hardware) {
        if (indirectRequired) {
            return MultiDrawMode.INDIRECT;
        }
        return switch (requested) {
            case AUTO -> supportsIndirect && (backendPrefersIndirect || prefersIndirect(hardware))
                    ? MultiDrawMode.INDIRECT : MultiDrawMode.DIRECT;
            case INDIRECT -> supportsIndirect ? MultiDrawMode.INDIRECT : MultiDrawMode.DIRECT;
            case DIRECT, INDIVIDUAL -> requested;
        };
    }

    private static boolean prefersIndirect(@Nullable HardwareSnapshot hardware) {
        if (hardware == null) {
            return false;
        }
        AutoPreference cached = autoPreference;
        if (cached == null || cached.hardware() != hardware) {
            boolean preferred = "opengl".equals(hardware.backend()) && !hardware.isMobileGlues()
                    && MESA_VERSION.matcher(hardware.glVersion()).find()
                    && (AMD_VENDOR.matcher(hardware.glVendor()).find() || RADEONSI.matcher(hardware.glRenderer()).find());
            cached = new AutoPreference(hardware, preferred);
            autoPreference = cached;
        }
        return cached.indirect();
    }

    private record AutoPreference(HardwareSnapshot hardware, boolean indirect) {}

    /**
     * {@return whether the current context can execute indirect multidraw}
     */
    public static boolean supportsMultiDrawIndirect() {
        return BackendManager.RENDER_BACKEND.isIndirectRequired() || LWJGL.supportsMultiDrawIndirect();
    }
}
