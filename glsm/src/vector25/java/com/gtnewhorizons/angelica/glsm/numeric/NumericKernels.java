package com.gtnewhorizons.angelica.glsm.numeric;

/** Selects optional kernels only when the user has resolved the Vector module on Java 25 through 27. */
public final class NumericKernels {
    private static final int JAVA_FEATURE = Runtime.version().feature();
    private static final boolean VECTOR = JAVA_FEATURE >= 25 && JAVA_FEATURE <= 27
        && ClassLoader.getSystemResource("jdk/incubator/vector/FloatVector.class") != null;
    private static final VertexKernel VERTICES = VECTOR ? new VectorVertexKernelImpl() : new ScalarVertexKernelImpl();
    private static final PixelKernel PIXELS = VECTOR ? new VectorPixelKernelImpl() : new ScalarPixelKernelImpl();

    private NumericKernels() {}

    /** Returns the vertex writer selected once for this runtime. */
    public static VertexKernel vertices() { return VERTICES; }

    /** Returns the pixel converter selected once for this runtime. */
    public static PixelKernel pixels() { return PIXELS; }

    /** Creates a view holder owned and released with one reusable buffer. */
    public static NumericBuffer buffer() { return new NumericBuffer(); }

    /** Reports whether the selected implementations use the optional Vector module. */
    public static boolean isVectorized() { return VECTOR; }

    /** Returns zero for scalar kernels or the selected hardware vector width. */
    public static int vectorBits() { return VECTOR ? VectorPixelKernelImpl.vectorBits() : 0; }
}
