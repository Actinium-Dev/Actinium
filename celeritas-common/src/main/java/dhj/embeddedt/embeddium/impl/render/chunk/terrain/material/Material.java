package dhj.embeddedt.embeddium.impl.render.chunk.terrain.material;

import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.MaterialParameters;

import java.util.Objects;

/**
 * A material provides the full configuration about how a geometry element should render. It corresponds to the vanilla
 * RenderType configured for a block. Material configuration is encoded alongside the rest of the vertex data, which
 * allows for multiple vanilla RenderTypes to be consolidated into a single terrain render pass on the CPU for greater
 * efficiency. The material configuration is recovered on the GPU within the render pass.
 */
public final class Material {
    public final TerrainRenderPass pass;
    public final int packed;

    public final AlphaCutoffParameter alphaCutoff;
    public final boolean mipped;

    /**
     * @param alphaCutoff the alpha level below which fragments should be discarded
     * @param mipped whether mipmapping should be enabled on geometry rendered with this material
     */
    public Material(TerrainRenderPass pass, AlphaCutoffParameter alphaCutoff, boolean mipped) {
        this(pass, alphaCutoff, mipped, 0);
    }

    /** Keeps depth, draw order and the mip policy of the source cutout pass. */
    public static Material coverageCutout(TerrainRenderPass pass) {
        return new Material(pass, AlphaCutoffParameter.HALF, false, MaterialParameters.CUTOUT_COVERAGE);
    }

    /** The bloom pass uses the existing coverage bit without changing its mip or fallback cutoff. */
    public static Material coverageBloom(TerrainRenderPass pass) {
        return new Material(pass, AlphaCutoffParameter.HALF, true, MaterialParameters.CUTOUT_COVERAGE);
    }

    /** Lava shares the solid batch and its depth policy, but keeps the atlas's original mip selection. */
    public static Material solidFluid(TerrainRenderPass pass) {
        return new Material(pass, AlphaCutoffParameter.ZERO, true, MaterialParameters.SOLID_FLUID);
    }

    private Material(TerrainRenderPass pass, AlphaCutoffParameter alphaCutoff, boolean mipped, int flags) {
        if (alphaCutoff != AlphaCutoffParameter.ZERO && !pass.supportsFragmentDiscard()) {
            throw new IllegalArgumentException("Pass does not support fragment discard");
        }

        this.pass = pass;
        this.packed = MaterialParameters.pack(alphaCutoff, mipped) | flags;

        this.alphaCutoff = alphaCutoff;
        this.mipped = mipped;
    }

    /**
     * {@return the packed representation of this Material to be encoded in vertex data}
     */
    public int bits() {
        return this.packed;
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        Material material = (Material) o;
        return packed == material.packed && pass.equals(material.pass);
    }

    @Override
    public int hashCode() {
        return Objects.hash(pass, packed);
    }

    @Override
    public String toString() {
        return "Material{" +
                "pass=" + pass +
                ", alphaCutoff=" + alphaCutoff +
                ", mipped=" + mipped +
                '}';
    }
}
