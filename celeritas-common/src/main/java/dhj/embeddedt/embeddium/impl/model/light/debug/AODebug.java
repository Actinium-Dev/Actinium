package dhj.embeddedt.embeddium.impl.model.light.debug;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import java.util.Map;

/** Records lighting decisions within the selected terrain build operation. */
public final class AODebug {
    private AODebug() {}

    public static boolean isEnabled() { return RenderCaptures.wants(CaptureEvidence.RESOURCES); }

    public static void logSettings(String stage, float aoLevel, boolean separateAo) {
        RenderCaptures.event(CaptureEvidence.RESOURCES, "ao_settings", () -> Map.of(
            "stage", stage, "aoLevel", aoLevel, "separateAo", separateAo), CaptureStackSite.DETECTION);
    }

    public static void logRenderDecision(String stage, int blockId, int x, int y, int z,
            boolean vanillaAoEnabled, int blockLight, boolean modelAo, boolean smooth, float aoLevel, boolean separateAo) {
        RenderCaptures.event(CaptureEvidence.RESOURCES, "ao_decision", () -> Map.of(
            "stage", stage, "blockId", blockId, "position", new int[]{x, y, z}, "positionSpace", "world",
            "vanillaAoEnabled", vanillaAoEnabled, "blockLight", blockLight, "modelAo", modelAo,
            "smooth", smooth, "aoLevel", aoLevel, "separateAo", separateAo), CaptureStackSite.DETECTION);
    }

    public static void logLightData(String stage, int blockId, int x, int y, int z, float vanillaAo,
            float aoLevel, float ao, int packed, int lightValue, boolean opaque, boolean fullCube, boolean fullOpaque) {
        RenderCaptures.event(CaptureEvidence.RESOURCES, "ao_light", () -> Map.of(
            "stage", stage, "blockId", blockId, "position", new int[]{x, y, z}, "positionSpace", "world",
            "vanillaAo", vanillaAo, "aoLevel", aoLevel, "ao", ao, "packed", packed, "lightValue", lightValue,
            "geometry", Map.of("opaque", opaque, "fullCube", fullCube, "fullOpaque", fullOpaque)), CaptureStackSite.DETECTION);
    }

    public static void logFaceData(String stage, int x, int y, int z, String direction,
            boolean offset, float[] corners, float[] result) {
        RenderCaptures.event(CaptureEvidence.RESOURCES, "ao_face", () -> Map.of(
            "stage", stage, "position", new int[]{x, y, z}, "positionSpace", "world", "direction", direction,
            "offset", offset, "corners", corners.clone(), "result", result.clone()), CaptureStackSite.DETECTION);
    }

    public static void logVertexBrightness(String stage, int x, int y, int z, String face,
            boolean shade, boolean depthBlend, float[] brightness) {
        RenderCaptures.event(CaptureEvidence.RESOURCES, "ao_brightness", () -> Map.of(
            "stage", stage, "position", new int[]{x, y, z}, "positionSpace", "world", "face", face,
            "shade", shade, "depthBlend", depthBlend, "brightness", brightness.clone()), CaptureStackSite.DETECTION);
    }

    public static void logVertexColor(String stage, int blockId, int x, int y, int z, int vertex,
            float ao, int colorBefore, int colorAfter, boolean separateAo) {
        RenderCaptures.event(CaptureEvidence.RESOURCES, "ao_color", () -> Map.of(
            "stage", stage, "blockId", blockId, "position", new int[]{x, y, z}, "positionSpace", "section_local",
            "vertex", vertex, "ao", ao, "colorBefore", colorBefore, "colorAfter", colorAfter,
            "separateAo", separateAo), CaptureStackSite.DETECTION);
    }
}
