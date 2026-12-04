package com.gtnewhorizons.angelica.sdlgpu.shader;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/** Resource uses in the remapped compute module. Set 1 begins with writable image descriptors. */
public final class ComputeImageAccess {
    public static final int READ = 1;
    public static final int WRITE = 2;

    private final int[] access;
    private final int[] root;

    ComputeImageAccess(ByteBuffer module, int writers) {
        final IntBuffer words = module.asIntBuffer();
        final int count = words.get(3);
        access = new int[writers];
        root = new int[count];
        final Int2IntOpenHashMap sets = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap bindings = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap writable = new Int2IntOpenHashMap();
        writable.defaultReturnValue(-1);
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            final int n = words.get(o) >>> 16;
            switch (words.get(o) & 0xffff) {
                case Spv.SpvOpDecorate -> {
                    if (words.get(o + 2) == Spv.SpvDecorationDescriptorSet) sets.put(words.get(o + 1), words.get(o + 3));
                    if (words.get(o + 2) == Spv.SpvDecorationBinding) bindings.put(words.get(o + 1), words.get(o + 3));
                }
                case Spv.SpvOpVariable -> {
                    final int id = words.get(o + 2);
                    if (!bindings.containsKey(id) || words.get(o + 3) != Spv.SpvStorageClassUniformConstant) break;
                    final int binding = bindings.get(id);
                    root[id] = id;
                    if (sets.get(id) == 1 && binding < writers) {
                        writable.put(id, binding);
                    }
                }
                case Spv.SpvOpLoad, Spv.SpvOpImage, Spv.SpvOpCopyObject, Spv.SpvOpAccessChain ->
                    root[words.get(o + 2)] = root[words.get(o + 3)];
                case Spv.SpvOpImageRead -> note(writable, words.get(o + 3), READ);
                case Spv.SpvOpImageWrite -> note(writable, words.get(o + 1), WRITE);
                case Spv.SpvOpImageTexelPointer -> note(writable, words.get(o + 3), READ | WRITE);
                case Spv.SpvOpFunctionCall -> {
                    for (int i = 4; i < n; i++) note(writable, words.get(o + i), READ | WRITE);
                }
                default -> { }
            }
        }
    }

    private void note(Int2IntOpenHashMap writable, int value, int flags) {
        final int slot = writable.get(root[value]);
        if (slot >= 0) access[slot] |= flags;
    }

    public int access(int writeBinding) {
        return access[writeBinding];
    }

}
