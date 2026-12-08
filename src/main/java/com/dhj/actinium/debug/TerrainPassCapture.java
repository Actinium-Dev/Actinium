package com.dhj.actinium.debug;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import java.util.Locale;
import java.util.Map;
import net.minecraft.util.BlockRenderLayer;

/** Associates terrain and vanilla extension points with manual entry and exit snapshots. */
public final class TerrainPassCapture {
    private TerrainPassCapture() {}

    /** Avoids constructing layer metadata while capture is inactive. */
    public static CaptureScope open(BlockRenderLayer layer, int pass) {
        if (!RenderCaptures.isActive()) return CaptureScope.INACTIVE;
        return open("celeritas_" + layer.name().toLowerCase(Locale.ROOT), pass);
    }

    /** Names the actual invoked pass without attributing all extension hooks to one mod. */
    public static CaptureScope open(String name, int pass) {
        if (!RenderCaptures.isActive()) return CaptureScope.INACTIVE;
        return RenderCaptures.open(new RenderSubject(RenderSubject.Kind.PASS,
            Map.of("name", name, "pass", Integer.toString(pass))), "terrain_layer",
            RenderCaptures.graphicsContext(GLStateManager.getBoundContextToken()), false);
    }
}
