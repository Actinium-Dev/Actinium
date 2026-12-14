package dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling;

import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.texture.TexelSampling;

/** Describes how the terrain shader samples the block atlas. */
public sealed interface TerrainSampling permits TerrainSampling.Native, TerrainSampling.EdgeMasked {
    TerrainSampling NATIVE = new Native();

    void addDefines(ShaderConstants.Builder constants);

    default void delete() {
    }

    record Native() implements TerrainSampling {
        @Override
        public void addDefines(ShaderConstants.Builder constants) {
        }
    }

    record EdgeMasked(AtlasEdgeMask mask, boolean anisotropic, boolean rgss, TexelSampling texelSampling)
            implements TerrainSampling {
        @Override
        public void addDefines(ShaderConstants.Builder constants) {
            constants.add("CELERITAS_ATLAS_SIZE",
                    "vec2(" + this.mask.atlasWidth() + ".0, " + this.mask.atlasHeight() + ".0)");
            constants.add("CELERITAS_ATLAS_EDGE_MASK");
            if (this.rgss) {
                constants.add("CELERITAS_TEX_FILTER_RGSS");
            }
            if (this.texelSampling == TexelSampling.LINEAR) {
                constants.add("CELERITAS_TEX_FILTER_LINEAR");
            }
            if (this.anisotropic) {
                constants.add("CELERITAS_ATLAS_ANISOTROPIC");
            }
            constants.add("CELERITAS_ATLAS_MAX_MIP", this.mask.mipLevels() + ".0");
            constants.add("CELERITAS_ATLAS_CELL_SIZE", this.mask.cellSize() + ".0");
            constants.add("CELERITAS_ATLAS_EDGE_MASK_CELLS",
                    "ivec2(" + this.mask.cellsX() + ", " + this.mask.cellsY() + ")");
        }

        @Override
        public void delete() {
            this.mask.delete();
        }
    }
}
