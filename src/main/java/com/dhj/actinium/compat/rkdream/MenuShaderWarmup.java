package com.dhj.actinium.compat.rkdream;

import com.gtnewhorizons.angelica.glsm.CompatShaderTransformer;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.threading.AngelicaWorkers;
import net.minecraftforge.fml.common.Loader;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** RKDream prepares its ESC relief on the first world frame, even if the menu stays closed. */
public final class MenuShaderWarmup {
    private static final Logger LOGGER = LogManager.getLogger("Actinium");
    private static final int MAX_SOURCE_BYTES = 65536;

    private MenuShaderWarmup() {}

    /** Called once from client initialization after the shader cache has selected its generation. */
    public static void start() {
        if (!Loader.isModLoaded("rkdream_core") || !ShaderManager.isEnabled()
                || BackendManager.RENDER_BACKEND.isSDLGPU()) return;
        try {
            AngelicaWorkers.run(() -> {
                boolean vertex = prepare("vert", false);
                boolean fragment = prepare("frag", true);
                if (vertex && fragment) LOGGER.info("Prepared RKDream ESC relief shader sources");
            }).whenComplete((ignored, error) -> {
                if (error != null) LOGGER.warn("ESC relief preparation failed, leaving compilation to the renderer", error);
            });
        } catch (RuntimeException e) {
            LOGGER.warn("Could not schedule ESC relief preparation, leaving compilation to the renderer", e);
        }
    }

    private static boolean prepare(String extension, boolean fragment) {
        // Match EscRelief.read, including its size bound. A different source gets its own cache key.
        String name = "/assets/rkdream_core/nativeui/esc/relief." + extension;
        try (InputStream stream = MenuShaderWarmup.class.getResourceAsStream(name)) {
            if (stream == null) return false;
            byte[] bytes = new byte[MAX_SOURCE_BYTES + 1];
            int length = stream.readNBytes(bytes, 0, bytes.length);
            if (length > MAX_SOURCE_BYTES) return false;
            return CompatShaderTransformer.prewarm(new String(bytes, 0, length, StandardCharsets.UTF_8), fragment);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not prepare {}, leaving its original load path intact", name, e);
            return false;
        }
    }
}
