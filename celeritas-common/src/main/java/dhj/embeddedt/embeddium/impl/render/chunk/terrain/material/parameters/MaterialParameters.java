package dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters;

public class MaterialParameters {
    public static final int OFFSET_USE_MIP = 0;
    public static final int OFFSET_ALPHA_CUTOFF = 1;
    // The compact vertex formats reserve only four material bits. Bits 1 and 2 hold the cutoff.
    public static final int CUTOUT_COVERAGE = 1 << 3;
    // Solid and cutout geometry never share a pass, so bit 3 can select native fluid LOD in SOLID.
    public static final int SOLID_FLUID = 1 << 3;

    public static int pack(AlphaCutoffParameter alphaCutoff, boolean useMipmaps) {
        return (((useMipmaps ? 1 : 0) << OFFSET_USE_MIP) |
                ((alphaCutoff.ordinal()) << OFFSET_ALPHA_CUTOFF));
    }
}
