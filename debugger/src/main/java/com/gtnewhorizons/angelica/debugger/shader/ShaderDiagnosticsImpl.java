package com.gtnewhorizons.angelica.debugger.shader;

import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureStackSite;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCapture;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Preserves shader observations under the selected entity, pass or terrain operation. */
public final class ShaderDiagnosticsImpl implements ShaderDiagnostics {
    private final RenderCapture capture;

    public ShaderDiagnosticsImpl(RenderCapture capture) {
        this.capture = Objects.requireNonNull(capture);
    }

    @Override public boolean isEnabled() { return capture.wants(CaptureEvidence.STATE); }

    @Override
    public void entityColor(String stage, String entity, Color color, int hurtTime, int deathTime, RenderState state) {
        if (!isEnabled()) return;
        emit("entity_color", Map.of("stage", stage, "entity", entity, "color", color(color),
            "hurtTime", hurtTime, "deathTime", deathTime, "renderState", state(state)));
    }

    @Override
    public void entityPhase(String stage, String entity, String renderer, String previousPhase, boolean began, RenderState state) {
        if (!isEnabled()) return;
        emit("entity_phase", Map.of("stage", stage, "entity", entity, "renderer", renderer,
            "previousPhase", previousPhase, "beganEntityPhase", began, "renderState", state(state)));
    }

    @Override
    public void itemState(String stage, String item, Color color, RenderState state) {
        if (!isEnabled()) return;
        emit("item_state", Map.of("stage", stage, "item", item, "entityColor", color(color), "renderState", state(state)));
    }

    @Override
    public void terrainState(String stage, String block, Position position, String layer, BlockIds ids, short renderType, byte light) {
        if (!isEnabled()) return;
        emit("terrain_material", Map.of("stage", stage, "block", block, "position", position(position), "layer", layer,
            "metadata", ids.metadata(), "shaderMetadata", ids.shaderMetadata(), "vanillaBlockId", ids.vanilla(),
            "shaderBlockId", ids.shader(), "renderType", renderType, "lightValue", light));
    }

    @Override
    public void terrainIdResolution(String block, Position position, int metadata, int shaderMetadata, ResolvedIds ids) {
        if (!isEnabled()) return;
        emit("terrain_id_resolution", Map.of("block", block, "position", position(position), "metadata", metadata,
            "shaderMetadata", shaderMetadata, "providerId", ids.provider(), "actualStateId", ids.actualState(),
            "nbtId", ids.nbt(), "resolvedId", ids.resolved()));
    }

    @Override
    public void blockMetaMap(String label, String block, boolean present, List<MetadataSample> samples) {
        if (!isEnabled()) return;
        emit("block_metadata_map", Map.of("label", label, "block", block, "present", present,
            "samples", samples.stream().map(sample -> Map.of("metadata", sample.metadata(),
                "direct", sample.direct(), "resolved", sample.resolved())).toList()));
    }

    private void emit(String type, Map<String, ?> data) {
        capture.event(CaptureEvidence.STATE, type, data, CaptureStackSite.DETECTION);
    }

    private static List<Float> color(Color value) { return List.of(value.r(), value.g(), value.b(), value.a()); }
    private static List<Integer> position(Position value) { return List.of(value.x(), value.y(), value.z()); }
    private static Map<String, ?> state(RenderState value) {
        return Map.of("phase", value.phase(), "renderedEntity", value.entity(), "renderedItem", value.item());
    }
}
