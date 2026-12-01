package com.gtnewhorizons.angelica.glsm.numeric;

/** Supplies scalar kernels on the base runtime; the Java 25 release supplies optional SIMD kernels. */
public final class NumericKernels {
    private static final VertexKernel VERTICES = new ScalarVertexKernelImpl();
    private static final PixelKernel PIXELS = new ScalarPixelKernelImpl();

    private NumericKernels() {}

    /** Returns the vertex writer selected once for this runtime. */
    public static VertexKernel vertices() { return VERTICES; }

    /** Returns the pixel converter selected once for this runtime. */
    public static PixelKernel pixels() { return PIXELS; }

    /** Creates a view holder owned and released with one reusable buffer. */
    public static NumericBuffer buffer() { return new NumericBuffer(); }

    /** Reports whether the selected implementations use the optional Vector module. */
    public static boolean isVectorized() { return false; }

    /** Returns zero for scalar kernels or the selected hardware vector width. */
    public static int vectorBits() { return 0; }
}
