package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.sdlgpu.resource.BufferParams;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ComputeBindingMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;

/** Typed views of overlapping GL storage ranges sharing one writable SDL descriptor per interval. */
public final class ComputeStorageAliases {
    /** Offset is relative to the shared interval. A zero size keeps the descriptor's runtime length. */
    public record Range(int slot, int backingSlot, long offset, long size) {}
    private record Descriptor(int set, int binding, Range range) {}
    private record Block(int struct, int pointer, int newStruct, int newPointer, Descriptor descriptor) {}

    public final List<Range> ranges;
    public final int[] readers;
    public final int[] writers;
    private final Descriptor[][] descriptors = new Descriptor[2][];

    /** A read-only D3D12 view can return stale data after a write through a different view of the same GL slot. */
    static @Nullable ComputeStorageAliases sharedSlots(ComputeBindingMap map) {
        int[] readers = map.roSsboGlSlots();
        int[] writers = map.rwSsboGlSlots();
        if (writers.length == 0 || readers.length + writers.length < 2) return null;
        var seen = new IntOpenHashSet(readers);
        var shared = new ArrayList<Range>();
        for (int slot : writers) {
            if (!seen.add(slot)) shared.add(new Range(slot, slot, 0, 0));
        }
        return shared.isEmpty() ? null : new ComputeStorageAliases(map, shared);
    }

    public ComputeStorageAliases(ComputeBindingMap map, List<Range> ranges) {
        this.ranges = ranges.stream().distinct().sorted(Comparator.comparingInt(Range::slot)).toList();
        var bySlot = new Int2ObjectOpenHashMap<Range>();
        for (Range range : this.ranges) bySlot.put(range.slot, range);
        var ro = new IntArrayList();
        var rw = new IntArrayList();
        int readBase = map.samplerGlSlots().length + map.roStorageTextureGlSlots().length;
        int writeBase = map.rwStorageTextureGlSlots().length;
        for (int set = 0; set <= 1; set++) {
            int[] slots = set == 0 ? map.roSsboGlSlots() : map.rwSsboGlSlots();
            int base = set == 0 ? readBase : writeBase;
            Descriptor[] table = descriptors[set] = new Descriptor[base + slots.length];
            for (int i = 0; i < slots.length; i++) {
                int slot = slots[i];
                Range range = bySlot.get(slot);
                if (range == null) {
                    IntArrayList list = set == 0 ? ro : rw;
                    table[base + i] = new Descriptor(set, base + list.size(), null);
                    list.add(slot);
                } else {
                    int index = rw.indexOf(range.backingSlot);
                    if (index < 0) {
                        index = rw.size();
                        rw.add(range.backingSlot);
                    }
                    table[base + i] = new Descriptor(1, writeBase + index, range);
                }
            }
        }
        readers = ro.toIntArray();
        writers = rw.toIntArray();
    }

    /** Applies the byte displacement to each top-level member, preserving nested layout and typed memory operations. */
    ByteBuffer specialize(ByteBuffer module) {
        IntBuffer words = module.asIntBuffer();
        int bound = words.get(3);
        int[] types = new int[bound];
        int[] sets = new int[bound];
        int[] bindings = new int[bound];
        int[] strides = new int[bound];
        Block[] blocks = new Block[bound];
        var targets = new Int2ObjectOpenHashMap<Descriptor>();
        var clones = new Int2ObjectOpenHashMap<List<Block>>();
        int next = bound;
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            int op = words.get(o) & 0xffff;
            if (op == Spv.SpvOpDecorate) {
                int id = words.get(o + 1);
                switch (words.get(o + 2)) {
                    case Spv.SpvDecorationDescriptorSet -> sets[id] = words.get(o + 3);
                    case Spv.SpvDecorationBinding -> bindings[id] = words.get(o + 3);
                    case Spv.SpvDecorationArrayStride -> strides[id] = words.get(o + 3);
                }
            } else if (op == Spv.SpvOpTypePointer || op == Spv.SpvOpTypeStruct) {
                types[words.get(o + 1)] = o;
            } else if (op == Spv.SpvOpVariable) {
                int storage = words.get(o + 3);
                if (storage != Spv.SpvStorageClassUniform && storage != Spv.SpvStorageClassStorageBuffer) continue;
                int id = words.get(o + 2);
                int set = sets[id], binding = bindings[id];
                if (set > 1 || binding >= descriptors[set].length) continue;
                Descriptor dest = descriptors[set][binding];
                if (dest == null) continue;
                targets.put(id, dest);
                if (dest.range == null) continue;
                int pointer = words.get(o + 1);
                int struct = words.get(types[pointer] + 3);
                var block = new Block(struct, pointer, next++, next++, dest);
                blocks[id] = block;
                clones.computeIfAbsent(struct, ignored -> new ArrayList<>()).add(block);
            }
        }

        var output = new IntArrayList(words.limit());
        var constants = new IntArrayList();
        var offsets = new Int2ObjectOpenHashMap<int[]>();
        var lengths = new IntOpenHashSet();
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            int op = words.get(o) & 0xffff;
            if (op == Spv.SpvOpMemberDecorate && words.get(o + 3) == Spv.SpvDecorationOffset) {
                int struct = words.get(o + 1);
                if (clones.containsKey(struct)) {
                    int count = (words.get(types[struct]) >>> 16) - 2;
                    offsets.computeIfAbsent(struct, ignored -> new int[count])[words.get(o + 2)] = words.get(o + 4);
                }
            } else if (op == Spv.SpvOpArrayLength) {
                Block block = blocks[words.get(o + 3)];
                if (block == null || block.descriptor.range.size == 0) continue;
                int member = words.get(o + 4);
                int stride = strides[words.get(types[block.struct] + 2 + member)];
                long start = Integer.toUnsignedLong(offsets.get(block.struct)[member]);
                long size = Math.max(0L, block.descriptor.range.size - start);
                int[] constant = {4 << 16 | Spv.SpvOpConstant, words.get(o + 1), words.get(o + 2),
                    (int) (size / Integer.toUnsignedLong(stride))};
                lengths.add(o);
                constants.addElements(constants.size(), constant);
            }
        }

        for (int i = 0; i < 5; i++) output.add(words.get(i));
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            int op = words.get(o) & 0xffff;
            if (lengths.contains(o)) continue;
            if (op == Spv.SpvOpFunction && !constants.isEmpty()) {
                output.addAll(constants);
                constants.clear();
            }
            if (op == Spv.SpvOpVariable && blocks[words.get(o + 2)] != null) {
                Block block = blocks[words.get(o + 2)];
                int struct = append(output, words, types[block.struct]);
                output.set(struct + 1, block.newStruct);
                int pointer = append(output, words, types[block.pointer]);
                output.set(pointer + 1, block.newPointer);
                output.set(pointer + 3, block.newStruct);
                int var = append(output, words, o);
                output.set(var + 1, block.newPointer);
                continue;
            }
            if (op == Spv.SpvOpDecorate || op == Spv.SpvOpMemberDecorate) {
                int id = words.get(o + 1);
                int decoration = words.get(o + (op == Spv.SpvOpDecorate ? 2 : 3));
                Descriptor target = targets.get(id);
                if (target != null && op == Spv.SpvOpDecorate) {
                    if (target.range != null && (accessQualifier(decoration) || decoration == Spv.SpvDecorationAliased)) continue;
                    int pos = append(output, words, o);
                    if (decoration == Spv.SpvDecorationDescriptorSet) {
                        output.set(pos + 3, target.set);
                        if (target.range != null) {
                            output.add(3 << 16 | Spv.SpvOpDecorate);
                            output.add(id);
                            output.add(Spv.SpvDecorationAliased);
                        }
                    }
                    if (decoration == Spv.SpvDecorationBinding) output.set(pos + 3, target.binding);
                    continue;
                }
                List<Block> copies = clones.get(id);
                if (copies != null && !accessQualifier(decoration)) {
                    for (Block block : copies) {
                        int pos = append(output, words, o);
                        output.set(pos + 1, block.newStruct);
                        if (op == Spv.SpvOpMemberDecorate && decoration == Spv.SpvDecorationOffset)
                            output.set(pos + 4, BufferParams.sdlBytes(Integer.toUnsignedLong(words.get(o + 4))
                                + block.descriptor.range.offset));
                    }
                }
            }
            append(output, words, o);
        }
        output.set(3, next);
        ByteBuffer result = memAlloc(Math.multiplyExact(output.size(), Integer.BYTES));
        result.asIntBuffer().put(output.elements(), 0, output.size());
        return result;
    }

    private static boolean accessQualifier(int decoration) {
        return decoration == Spv.SpvDecorationNonReadable || decoration == Spv.SpvDecorationNonWritable
            || decoration == Spv.SpvDecorationRestrict;
    }

    private static int append(IntArrayList output, IntBuffer words, int o) {
        int start = output.size();
        for (int i = 0, n = words.get(o) >>> 16; i < n; i++) output.add(words.get(o + i));
        return start;
    }
}
