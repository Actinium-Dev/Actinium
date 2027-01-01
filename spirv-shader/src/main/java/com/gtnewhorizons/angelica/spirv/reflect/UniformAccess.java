package com.gtnewhorizons.angelica.spirv.reflect;

import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

/** SPIRV-Cross reports buffer activity per top-level member. GL exposes individual structure fields. */
record UniformAccess(List<int[]> reads, int depth) {
    private static final UniformAccess WHOLE_VALUE = new UniformAccess(List.of(), -1);
    private static final int DYNAMIC = -1;

    static UniformAccess scan(ByteBuffer module, int block) {
        var words = module.asIntBuffer();
        var pointers = new Int2ObjectOpenHashMap<int[]>();
        pointers.put(block, new int[0]);
        var constants = new int[words.get(SpirvWords.BOUND_WORD)];
        Arrays.fill(constants, DYNAMIC);
        var reads = new ObjectArrayList<int[]>();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            int op = SpirvWords.opcode(words, i);
            switch (op) {
                case Spv.SpvOpConstant -> constants[words.get(i + 2)] = words.get(i + 3);
                case Spv.SpvOpConstantNull -> constants[words.get(i + 2)] = 0;
                case Spv.SpvOpAccessChain, Spv.SpvOpInBoundsAccessChain -> {
                    int[] base = pointers.get(words.get(i + 3));
                    if (base == null) continue;
                    int count = SpirvWords.length(words.get(i)) - 4;
                    int[] path = Arrays.copyOf(base, base.length + count);
                    for (int j = 0; j < count; j++) path[base.length + j] = constants[words.get(i + 4 + j)];
                    pointers.put(words.get(i + 2), path);
                }
                case Spv.SpvOpCopyObject -> {
                    int[] base = pointers.get(words.get(i + 3));
                    if (base != null) pointers.put(words.get(i + 2), base);
                }
                case Spv.SpvOpLoad, Spv.SpvOpCopyMemory, Spv.SpvOpCopyMemorySized -> {
                    int[] path = pointers.get(words.get(i + (op == Spv.SpvOpLoad ? 3 : 2)));
                    if (path != null) reads.add(path);
                }
            }
        }
        return new UniformAccess(reads, 0);
    }

    /** A dynamic array index reaches every element, with subsequent field selectors still in effect. */
    @Nullable UniformAccess child(int index) {
        if (this == WHOLE_VALUE) return this;
        ObjectArrayList<int[]> matching = null;
        for (int[] read : reads) {
            if (depth == read.length) return WHOLE_VALUE;
            if (read[depth] != DYNAMIC && read[depth] != index) continue;
            if (matching == null) matching = new ObjectArrayList<>();
            matching.add(read);
        }
        return matching == null ? null : new UniformAccess(matching, depth + 1);
    }
}
