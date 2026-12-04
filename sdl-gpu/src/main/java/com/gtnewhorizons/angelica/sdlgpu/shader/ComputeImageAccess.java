package com.gtnewhorizons.angelica.sdlgpu.shader;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.List;

import static org.lwjgl.system.MemoryUtil.memAlloc;

/** Resource uses in the remapped compute module. Set 1 begins with writable image descriptors. */
public final class ComputeImageAccess {
    public static final int READ = 1;
    public static final int WRITE = 2;

    /** A texel fetch and a storage descriptor currently refer to the same GL texture. */
    public record Alias(int readBinding, int writeBinding, int writeMip) {}

    private final int[] access;
    private final int[] writeVariables;
    private final int[] imageTypes;
    private final int[] root;
    private final Int2IntOpenHashMap readBindings = new Int2IntOpenHashMap();
    private final Int2IntOpenHashMap constants = new Int2IntOpenHashMap();

    ComputeImageAccess(ByteBuffer module, int readers, int writers) {
        final IntBuffer words = module.asIntBuffer();
        final int count = words.get(3);
        access = new int[writers];
        writeVariables = new int[writers];
        imageTypes = new int[writers];
        root = new int[count];
        final Int2IntOpenHashMap sets = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap bindings = new Int2IntOpenHashMap();
        final Int2IntOpenHashMap writable = new Int2IntOpenHashMap();
        writable.defaultReturnValue(-1);
        readBindings.defaultReturnValue(-1);
        constants.defaultReturnValue(-1);
        final int[] pointee = new int[count];
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            final int n = words.get(o) >>> 16;
            switch (words.get(o) & 0xffff) {
                case Spv.SpvOpDecorate -> {
                    if (words.get(o + 2) == Spv.SpvDecorationDescriptorSet) sets.put(words.get(o + 1), words.get(o + 3));
                    if (words.get(o + 2) == Spv.SpvDecorationBinding) bindings.put(words.get(o + 1), words.get(o + 3));
                }
                case Spv.SpvOpConstant -> {
                    if (n == 4) constants.put(words.get(o + 2), words.get(o + 3));
                }
                case Spv.SpvOpTypePointer -> pointee[words.get(o + 1)] = words.get(o + 3);
                case Spv.SpvOpVariable -> {
                    final int id = words.get(o + 2);
                    if (!bindings.containsKey(id) || words.get(o + 3) != Spv.SpvStorageClassUniformConstant) break;
                    final int binding = bindings.get(id);
                    root[id] = id;
                    if (sets.get(id) == 1 && binding < writers) {
                        writable.put(id, binding);
                        writeVariables[binding] = id;
                        imageTypes[binding] = pointee[words.get(o + 1)];
                    }
                    if (sets.get(id) == 0 && binding < readers) readBindings.put(id, binding);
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

    /** Reads of the writable mip go through its live storage view, including reads after a shader barrier. */
    ByteBuffer specialize(ByteBuffer module, List<Alias> aliases) {
        final IntBuffer w = module.asIntBuffer();
        final IntArrayList out = new IntArrayList(w.limit());
        for (int i = 0; i < 5; i++) out.add(w.get(i));
        int next = w.get(3);
        for (int o = 5; o < w.limit(); o += w.get(o) >>> 16) {
            final int op = w.get(o) & 0xffff;
            final int n = w.get(o) >>> 16;
            if (op == Spv.SpvOpDecorate && w.get(o + 2) == Spv.SpvDecorationNonReadable) {
                final int id = w.get(o + 1);
                if (aliases.stream().anyMatch(a -> writeVariables[a.writeBinding()] == id)) continue;
            }
            if (op == Spv.SpvOpFunctionCall) {
                for (int i = 4; i < n; i++) {
                    if (hasAlias(aliases, w.get(o + i))) throw new IllegalArgumentException("Aliased sampled image passed to a function");
                }
            }
            if (op >= Spv.SpvOpImageSampleImplicitLod && op <= Spv.SpvOpImageRead) {
                final int source = w.get(o + 3);
                if (hasAlias(aliases, source)) {
                    if (op != Spv.SpvOpImageFetch || n != 7 || w.get(o + 5) != Spv.SpvImageOperandsLodMask
                        || !constants.containsKey(w.get(o + 6))) {
                        throw new IllegalArgumentException("Aliased texture access requires an unfiltered texel fetch with a known mip");
                    }
                    final int binding = readBindings.get(root[source]);
                    final int mip = constants.get(w.get(o + 6));
                    boolean replaced = false;
                    for (var a : aliases) {
                        if (a.readBinding() != binding || a.writeMip() != mip) continue;
                        out.add(4 << 16 | Spv.SpvOpLoad);
                        out.add(imageTypes[a.writeBinding()]);
                        out.add(next);
                        out.add(writeVariables[a.writeBinding()]);
                        out.add(5 << 16 | Spv.SpvOpImageRead);
                        out.add(w.get(o + 1));
                        out.add(w.get(o + 2));
                        out.add(next++);
                        out.add(w.get(o + 4));
                        replaced = true;
                        break;
                    }
                    if (replaced) continue;
                }
            }
            for (int i = 0; i < n; i++) out.add(w.get(o + i));
        }
        out.set(3, next);
        final ByteBuffer result = memAlloc(out.size() * Integer.BYTES);
        result.asIntBuffer().put(out.elements(), 0, out.size());
        return result;
    }

    private boolean hasAlias(List<Alias> aliases, int value) {
        final int binding = readBindings.get(root[value]);
        for (var a : aliases) if (a.readBinding() == binding) return true;
        return false;
    }
}
