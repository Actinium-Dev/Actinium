package com.gtnewhorizons.angelica.spirv.link;

import org.lwjgl.util.spvc.Spvc;

public record UniformMemberInfo(
    int offset, int size, int arrayStride, boolean isVertex,
    int vectorSize, int columns, int baseType, int arrayLen
) {
    public int wordsPerElement() {
        return vectorSize * columns * (baseType == Spvc.SPVC_BASETYPE_FP64 ? 2 : 1);
    }

    public UniformMemberInfo element(int i) {
        return new UniformMemberInfo(offset + i * arrayStride, size - i * arrayStride, arrayStride, isVertex,
            vectorSize, columns, baseType, arrayLen - i);
    }
}
