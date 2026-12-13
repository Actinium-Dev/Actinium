package dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling;

import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;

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

    record EdgeMasked(AtlasEdgeMask mask, boolean anisotropic) implements TerrainSampling {
        @Override
        public void addDefines(ShaderConstants.Builder constants) {
            addFilterDefines(constants, this.mask.atlasWidth(), this.mask.atlasHeight());
            constants.add("CELERITAS_ATLAS_EDGE_MASK");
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

    static void addFilterDefines(ShaderConstants.Builder constants, int atlasWidth, int atlasHeight) {
        constants.add("CELERITAS_TEX_FILTER_RGSS");
        constants.add("CELERITAS_ATLAS_SIZE", "vec2(" + atlasWidth + ".0, " + atlasHeight + ".0)");
    }
}
