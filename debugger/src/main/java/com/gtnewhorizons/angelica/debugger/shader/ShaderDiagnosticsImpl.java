package com.gtnewhorizons.angelica.debugger.shader;

import com.gtnewhorizons.angelica.glsm.debug.ShaderDiagnostics;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import org.apache.logging.log4j.Level;

/** Counts shader regression observations by state and emits every enabled occurrence. */
public final class ShaderDiagnosticsImpl implements ShaderDiagnostics {
    private final BooleanSupplier enabled;
    private final DiagnosticOutput output;
    private final Map<Object, Long> counts = new ConcurrentHashMap<>();

    public ShaderDiagnosticsImpl(BooleanSupplier enabled, DiagnosticOutput output) {
        this.enabled = Objects.requireNonNull(enabled);
        this.output = Objects.requireNonNull(output);
    }

    @Override public boolean isEnabled() { return enabled.getAsBoolean(); }

    @Override
    public void entityColor(String stage, String entity, Color color, int hurtTime, int deathTime, RenderState state) {
        if (!isEnabled()) return;
        long count = count(new EntityColorKey(stage, entity));
        output.log(Level.INFO,
            "entity-color stage={} entity={} count={} color=[{},{},{},{}] hurtTime={} deathTime={} phase={} renderedEntity={} renderedItem={}",
            null, stage, entity, count, color.r(), color.g(), color.b(), color.a(), hurtTime, deathTime,
            state.phase(), state.entity(), state.item());
    }

    @Override
    public void entityPhase(String stage, String entity, String renderer, String previousPhase, boolean began, RenderState state) {
        if (!isEnabled()) return;
        long count = count(new EntityPhaseKey(stage, entity, renderer, previousPhase, began));
        output.log(Level.INFO,
            "entity-phase stage={} entity={} renderer={} count={} previousPhase={} beganEntityPhase={} currentPhase={} renderedEntity={} renderedItem={}",
            null, stage, entity, renderer, count, previousPhase, began, state.phase(), state.entity(), state.item());
    }

    @Override
    public void itemState(String stage, String item, Color color, RenderState state) {
        if (!isEnabled()) return;
        boolean tinted = Math.abs(color.a()) > 0.0001F || Math.abs(color.r()) > 0.0001F
            || Math.abs(color.g()) > 0.0001F || Math.abs(color.b()) > 0.0001F;
        long count = count(new ItemKey(stage, tinted));
        output.log(Level.INFO,
            "item-state stage={} item={} count={} entityColor=[{},{},{},{}] phase={} renderedEntity={} renderedItem={}",
            null, stage, item, count, color.r(), color.g(), color.b(), color.a(), state.phase(), state.entity(), state.item());
    }

    @Override
    public void terrainState(String stage, String block, Position position, String layer, BlockIds ids, short renderType, byte light) {
        if (!isEnabled()) return;
        long count = count(new TerrainKey(stage, block, layer, ids, renderType));
        output.log(Level.INFO,
            "terrain-state stage={} block={} count={} pos=[{},{},{}] layer={} metadata={} shaderMetadata={} vanillaBlockId={} shaderBlockId={} renderType={} lightValue={}",
            null, stage, block, count, position.x(), position.y(), position.z(), layer, ids.metadata(), ids.shaderMetadata(),
            ids.vanilla(), ids.shader(), renderType, light);
    }

    @Override
    public void terrainIdResolution(String block, Position position, int metadata, int shaderMetadata, ResolvedIds ids) {
        if (!isEnabled()) return;
        long count = count(new ResolutionKey(block, metadata, shaderMetadata, ids));
        output.log(Level.INFO,
            "terrain-id-resolve block={} count={} pos=[{},{},{}] metadata={} shaderMetadata={} providerId={} actualStateId={} nbtId={} resolvedId={}",
            null, block, count, position.x(), position.y(), position.z(), metadata, shaderMetadata,
            ids.provider(), ids.actualState(), ids.nbt(), ids.resolved());
    }

    @Override
    public void blockMetaMap(String label, String block, boolean present, List<MetadataSample> samples) {
        if (!isEnabled()) return;
        StringJoiner formatted = new StringJoiner(", ");
        for (MetadataSample sample : samples) {
            formatted.add(sample.metadata() + "->" + sample.direct() + "/" + sample.resolved());
        }
        output.log(Level.INFO, "block-meta-map label={} block={} present={} samples=[{}]", null, label, block, present, formatted.toString());
    }

    private long count(Object key) { return counts.merge(key, 1L, Long::sum); }

    private record EntityColorKey(String stage, String entity) {}
    private record EntityPhaseKey(String stage, String entity, String renderer, String previousPhase, boolean began) {}
    private record ItemKey(String stage, boolean tinted) {}
    private record TerrainKey(String stage, String block, String layer, BlockIds ids, short renderType) {}
    private record ResolutionKey(String block, int metadata, int shaderMetadata, ResolvedIds ids) {}
}
