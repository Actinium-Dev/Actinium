package dhj.embeddedt.embeddium.impl.render.chunk.compile;

import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureContext;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderSection;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.tasks.ChunkBuilderTask;
import dhj.embeddedt.embeddium.impl.gl.device.MultiDrawBatch;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.data.SectionRenderDataStorage;
import dhj.embeddedt.embeddium.impl.render.culling.GpuCulledMultiDrawBatch;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;

/** Copies terrain submission identity through worker execution and upload ownership. */
public final class TerrainCapture {
    private TerrainCapture() {}

    /** Copies material and vertex inputs before the encoder consumes reusable quad storage. */
    public static void quad(String source, Material material, ChunkVertexEncoder.Vertex[] vertices,
                            Supplier<Map<String, ?>> identity) {
        RenderCaptures.event(CaptureEvidence.RESOURCES, "terrain_quad", () -> {
            Map<String, Object> data = new LinkedHashMap<>(identity.get());
            data.put("source", source);
            data.put("phase", "encoder_input");
            data.put("pass", material.pass.name());
            data.put("material", material.bits());
            data.put("positionSpace", "section_local");
            List<Map<String, ?>> copied = new ArrayList<>(vertices.length);
            for (ChunkVertexEncoder.Vertex vertex : vertices) {
                copied.add(Map.of("position", new float[]{vertex.x, vertex.y, vertex.z},
                    "uv", new float[]{vertex.u, vertex.v}, "color", vertex.color, "light", vertex.light,
                    "vanillaNormal", vertex.vanillaNormal, "trueNormal", vertex.trueNormal));
            }
            data.put("vertices", copied);
            return data;
        }, CaptureStackSite.DETECTION);
    }

    /** Allocates a distinct submission operation before the task crosses threads. */
    public static CaptureContext submit(ChunkBuilderTask<?> task, String kind) {
        if (!RenderCaptures.isActive()) return null;
        CaptureContext parent = task.captureParent();
        try (CaptureScope binding = RenderCaptures.bind(parent)) {
            RenderSection section = task.captureSection();
            if (section == null) {
                if (parent == null) return null;
                try (CaptureScope ignored = RenderCaptures.open(parent.subject(), "terrain_submit_" + kind, 0, false)) {
                    event("submitted", Map.of("kind", kind));
                    return RenderCaptures.context();
                }
            }
            try (CaptureScope ignored = RenderCaptures.open(section.captureSubject(), "terrain_submit_" + kind, 0, false)) {
                event("submitted", Map.of("sectionId", section.captureId(), "kind", kind));
                return RenderCaptures.context();
            }
        }
    }

    /** Records the observed task outcome within its submitted section selection. */
    public static void event(String stage, Map<String, ?> values) {
        if (!RenderCaptures.wants(CaptureEvidence.STATE)) return;
        RenderCaptures.event(CaptureEvidence.STATE, "terrain_" + stage, values, CaptureStackSite.DETECTION);
    }

    /** Records the installed generation even if this mesh is replaced before its first draw. */
    public static void installed(RenderSection section, SectionRenderDataStorage storage, String pass, boolean indicesOnly) {
        if (!RenderCaptures.isActive()) return;
        TerrainMesh mesh = storage.captureMesh(section.getSectionIndex());
        if (mesh == null) return;
        try (CaptureScope ignored = RenderCaptures.open(section.captureSubject(), "terrain_install", 0, false)) {
            CaptureEvidence evidence = RenderCaptures.wants(CaptureEvidence.RESOURCES) ? CaptureEvidence.RESOURCES : CaptureEvidence.STATE;
            if (RenderCaptures.wants(evidence)) {
                RenderCaptures.event(evidence, "terrain_mesh_installed", Map.of("sectionId", section.captureId(),
                    "pass", pass, "indicesOnly", indicesOnly, "mesh", mesh.evidence()), CaptureStackSite.DETECTION);
            }
        }
    }

    /** Opens shared draw work using the sections whose nonempty commands were assembled. */
    public static CaptureScope batch(MultiDrawBatch batch, RenderRegion region, SectionRenderDataStorage storage,
                                     String pass, String mode, float offsetX, float offsetY, float offsetZ) {
        if (!RenderCaptures.isActive() || batch.isEmpty()) return CaptureScope.INACTIVE;
        var commands = batch.sectionCommands();
        List<RenderSubject> members = new ArrayList<>();
        for (var command : commands) {
            RenderSection section = region.getSection(command.sectionIndex());
            if (section != null) members.add(section.captureSubject());
        }
        long context = BackendManager.RENDER_BACKEND.hasContextOnThread()
            ? RenderCaptures.graphicsContext(GLStateManager.getBoundContextToken()) : 0;
        CaptureScope scope = RenderCaptures.openRelated(new RenderSubject(RenderSubject.Kind.PASS, Map.of("name", pass)),
            "terrain_batch", context, members);
        try {
            CaptureEvidence evidence = RenderCaptures.wants(CaptureEvidence.RESOURCES) ? CaptureEvidence.RESOURCES : CaptureEvidence.STATE;
            if (RenderCaptures.wants(evidence)) {
                List<Map<String, ?>> draws = new ArrayList<>();
                for (var command : commands) {
                    Map<String, Object> draw = new LinkedHashMap<>();
                    draw.put("sectionIndex", command.sectionIndex());
                    draw.put("firstCommand", command.firstCommand());
                    draw.put("commandCount", command.commandCount());
                    RenderSection section = region.getSection(command.sectionIndex());
                    if (section != null) {
                        draw.put("sectionId", section.captureId());
                        draw.put("section", section.captureSubject().attributes());
                    }
                    TerrainMesh mesh = storage.captureMesh(command.sectionIndex());
                    if (mesh != null) draw.put("mesh", mesh.evidence());
                    draws.add(draw);
                }
                RenderCaptures.event(evidence, "terrain_draw_batch", Map.of("pass", pass, "mode", mode,
                    "commandCount", batch.size(), "members", draws, "stateScope", "shared_batch",
                    "commandMembership", batch instanceof GpuCulledMultiDrawBatch ? "gpu_output_slots" : "nonempty_cpu_commands",
                    "animationOffset", List.of(offsetX, offsetY, offsetZ)), CaptureStackSite.ENTRY);
            }
            return scope;
        } catch (RuntimeException | Error failure) {
            scope.close();
            throw failure;
        }
    }
}
