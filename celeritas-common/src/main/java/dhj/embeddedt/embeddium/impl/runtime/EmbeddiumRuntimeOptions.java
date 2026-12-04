package dhj.embeddedt.embeddium.impl.runtime;

import dhj.embeddedt.embeddium.impl.render.chunk.MultiDrawMode;

import java.util.function.Supplier;

public final class EmbeddiumRuntimeOptions {
    private static volatile Supplier<MultiDrawMode> chunkMultiDrawMode = () -> MultiDrawMode.DIRECT;
    private static volatile boolean reuseIndirectTerrainBuffers = true;

    private EmbeddiumRuntimeOptions() {
    }

    public static MultiDrawMode chunkMultiDrawMode() {
        return chunkMultiDrawMode.get();
    }

    public static void setChunkMultiDrawMode(Supplier<MultiDrawMode> supplier) {
        chunkMultiDrawMode = supplier != null ? supplier : () -> MultiDrawMode.DIRECT;
    }

    public static boolean reuseIndirectTerrainBuffers() {
        return reuseIndirectTerrainBuffers;
    }

    /** Sets the effective policy before any terrain storage is created. */
    public static void setReuseIndirectTerrainBuffers(boolean enabled) {
        reuseIndirectTerrainBuffers = enabled;
    }
}
