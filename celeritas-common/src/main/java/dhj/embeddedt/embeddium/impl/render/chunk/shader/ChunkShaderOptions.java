package dhj.embeddedt.embeddium.impl.render.chunk.shader;

import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling.TerrainSampling;

import java.util.List;

public record ChunkShaderOptions(List<ChunkShaderComponent.Factory<?>> components, TerrainRenderPass pass,
                                 TerrainSampling sampling) {
    private static final String RDH_FACTOR_ATTRIBUTE = "a_RdhFactor";

    public ChunkShaderOptions(List<ChunkShaderComponent.Factory<?>> components, TerrainRenderPass pass) {
        this(components, pass, TerrainSampling.NATIVE);
    }

    public ShaderConstants constants() {
        return this.constants(true);
    }

    /**
     * Builds shader defines, optionally omitting core-only features for the legacy GLSL downgrade path.
     */
    public ShaderConstants constants(boolean includeBilinearCorrection) {
        ShaderConstants.Builder constants = ShaderConstants.builder();
        for (var component : components) {
            constants.addAll(component.getDefines());
        }

        if (this.pass.supportsFragmentDiscard()) {
            constants.add("USE_FRAGMENT_DISCARD");
        }

        if (this.pass.hasNoLightmap()) {
            constants.add("CELERITAS_NO_LIGHTMAP");
        }

        var vertexType = pass.vertexType();
        var vertexDefines = vertexType.getDefines();
        if (includeBilinearCorrection && (vertexDefines.containsKey("VERT_QUAD_RDH_FACTOR")
                || vertexType.getVertexFormat().getAttributes().stream()
                        .anyMatch(attribute -> RDH_FACTOR_ATTRIBUTE.equals(attribute.getName())))) {
            constants.add("USE_BILINEAR_CORRECTION");
        }

        if (this.pass.chunkFadeInDurationMs() > 0) {
            constants.add("USE_CHUNK_FADE_IN");
        }

        if (includeBilinearCorrection) {
            this.sampling.addDefines(constants);
        }

        constants.addAll(pass.extraDefines());

        var primitiveType = pass.primitiveType();

        vertexDefines.forEach(constants::add);
        constants.addAll(primitiveType.getDefines());

        return constants.build();
    }
}
