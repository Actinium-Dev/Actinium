package com.gtnewhorizons.angelica.glsm.debug;

import java.util.List;

/** Receives copied shader state for regression diagnostics without depending on shader or game classes. */
public interface ShaderDiagnostics {
    /** Gates state extraction using the live GUI setting. */
    boolean isEnabled();
    /** Records the color applied to an entity together with damage and shader phase state. */
    void entityColor(String stage, String entity, Color color, int hurtTime, int deathTime, RenderState state);
    /** Records entry and exit of an entity render phase, including absent renderers. */
    void entityPhase(String stage, String entity, String renderer, String previousPhase, boolean began, RenderState state);
    /** Records the color and material IDs visible to an item draw. */
    void itemState(String stage, String item, Color color, RenderState state);
    /** Records terrain metadata and IDs used by the shader at a block position. */
    void terrainState(String stage, String block, Position position, String layer, BlockIds ids, short renderType, byte light);
    /** Records candidate IDs and the result of material lookup for a block. */
    void terrainIdResolution(String block, Position position, int metadata, int shaderMetadata, ResolvedIds ids);
    /** Records requested metadata lookups, preserving their supplied order. */
    void blockMetaMap(String label, String block, boolean present, List<MetadataSample> samples);

    /** Copies mutable shader color components at the call site. */
    record Color(float r, float g, float b, float a) {}
    /** Copies the current phase and material IDs before the shader state changes. */
    record RenderState(String phase, int entity, int item) {}
    /** Copies a possibly mutable block position used by a terrain worker. */
    record Position(int x, int y, int z) {}
    /** Relates original block metadata and identity to the values presented to the shader. */
    record BlockIds(int metadata, int shaderMetadata, int vanilla, int shader) {}
    /** Preserves each input to block ID resolution and its selected result. */
    record ResolvedIds(int provider, int actualState, int nbt, int resolved) {}
    /** Keeps direct and wildcard-resolved results for one requested metadata key. */
    record MetadataSample(int metadata, int direct, int resolved) {}
}
