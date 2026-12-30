package com.dhj.actinium.render.terrain.voxelization;

import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.TerrainMesh;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Copies section contributions before voxelization merges adjacent vertex ranges for compute dispatch. */
final class VoxelizationCapture {
    private final List<RenderSubject> subjects = new ArrayList<>();
    private final List<Map<String, ?>> ranges = new ArrayList<>();
    private int regionIndex = -1;
    private int firstInvocation;

    /** Starts the invocation numbering used by one accepted region in the compute table. */
    void region() {
        regionIndex++;
        firstInvocation = 0;
    }

    /** Retains each section's contribution even when the packed table combines neighboring sections. */
    void range(RenderRegion region, SectionRenderDataStorage storage, int sectionIndex, int firstVertex, int count) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("regionIndex", regionIndex);
        data.put("regionId", region.getId());
        data.put("sectionIndex", sectionIndex);
        data.put("firstVertex", firstVertex);
        data.put("vertexCount", count);
        data.put("firstInvocation", firstInvocation);
        firstInvocation = Math.addExact(firstInvocation, count);
        RenderSection section = region.getSection(sectionIndex);
        if (section != null) {
            RenderSubject subject = section.captureSubject();
            subjects.add(subject);
            data.put("sectionId", section.captureId());
            data.put("section", subject.attributes());
        }
        TerrainMesh mesh = storage.captureMesh(sectionIndex);
        if (mesh != null) data.put("mesh", mesh.evidence());
        ranges.add(data);
    }

    /** Selects the actual shared compute submission by pass or any contributing section. */
    CaptureScope open(String pass, boolean shadow) {
        long context = BackendManager.RENDER_BACKEND.hasContextOnThread()
            ? RenderCaptures.graphicsContext(GLStateManager.getBoundContextToken()) : 0;
        CaptureScope scope = RenderCaptures.openRelated(
            new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", pass)),
            shadow ? "shadow_voxelization" : "terrain_voxelization", context, subjects);
        try {
            CaptureEvidence evidence = evidence();
            if (RenderCaptures.wants(evidence)) {
                RenderCaptures.event(evidence, "terrain_voxel_batch", Map.of("pass", pass, "inputRanges", ranges,
                    "regionCount", regionIndex + 1, "stateScope", "shared_batch"), CaptureStackSite.ENTRY);
            }
            return scope;
        } catch (RuntimeException | Error failure) {
            scope.close();
            throw failure;
        }
    }

    /** Records an accepted backend dispatch using the table's final range packing. */
    static void dispatched(VoxelRangeTable table, int region) {
        CaptureEvidence evidence = evidence();
        if (!RenderCaptures.wants(evidence)) return;
        RenderCaptures.event(evidence, "terrain_voxel_dispatch", Map.of(
            "regionIndex", region, "vertexBuffer", table.vertexBuffer(region),
            "rangeBase", table.rangeBase(region), "rangeCount", table.rangeCount(region),
            "vertexTotal", table.vertexTotal(region),
            "offset", List.of(table.offsetX(region), table.offsetY(region), table.offsetZ(region))), CaptureStackSite.DETECTION);
    }

    private static CaptureEvidence evidence() {
        return RenderCaptures.wants(CaptureEvidence.RESOURCES) ? CaptureEvidence.RESOURCES : CaptureEvidence.STATE;
    }
}
