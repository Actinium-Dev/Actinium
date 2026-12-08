package dhj.embeddedt.embeddium.impl.render.chunk.compile;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import java.util.LinkedHashMap;
import java.util.Map;

/** Retains primitive provenance for installed geometry and independently replaced indices. */
public record TerrainMesh(long generation, long indexGeneration, CaptureContext build, CaptureContext sort) {
    /** Serializes mesh identity and any recording that observed its construction. */
    public Map<String, ?> evidence() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("meshGeneration", generation);
        data.put("indexGeneration", indexGeneration);
        data.put("buildObserved", build != null);
        if (build != null) data.put("build", source(build));
        if (sort != null) data.put("sort", source(sort));
        return data;
    }

    private static Map<String, ?> source(CaptureContext context) {
        return Map.of("sessionId", context.sessionId(), "frameId", context.frameId(),
            "viewId", context.viewId(), "operationId", context.operationId());
    }
}
