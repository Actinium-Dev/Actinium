package com.gtnewhorizons.angelica.sdlgpu.shader.dxbc;

import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import org.lwjgl.util.spvc.Spv;

import java.nio.IntBuffer;
import java.util.BitSet;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAllocInt;

/** HLSL packoffset applies only to top-level cbuffer fields. Preserve nested std140 gaps with scalar fields. */
final class HlslUniformLayout {
    private static final int REGISTER_BYTES = 16;

    private static final class Struct {
        final int[] offsets;
        final BitSet rowMajor = new BitSet();
        int[] indices;
        int occupied = -1;

        Struct(int count) {
            offsets = new int[count];
        }
    }

    private final IntBuffer words;
    private final int[] definitions;
    private final Int2ObjectOpenHashMap<Struct> structs = new Int2ObjectOpenHashMap<>();
    private final IntArrayList constants = new IntArrayList();
    private final Long2IntOpenHashMap constantIds = new Long2IntOpenHashMap();
    private int nextId;
    private boolean changed;

    private HlslUniformLayout(IntBuffer words) {
        this.words = words;
        nextId = words.get(SpirvWords.BOUND_WORD);
        definitions = new int[nextId];
    }

    static IntBuffer pad(IntBuffer words) {
        var layout = new HlslUniformLayout(words);
        layout.index();
        return layout.changed ? layout.rewrite() : words;
    }

    private void index() {
        BitSet blocks = new BitSet();
        for (int at = SpirvWords.HEADER_WORDS; at < words.limit(); at = SpirvWords.next(words, at)) {
            int op = SpirvWords.opcode(words, at);
            if (op == Spv.SpvOpFunction) break;
            if (op >= Spv.SpvOpTypeVoid && op <= Spv.SpvOpTypeForwardPointer) {
                int id = words.get(at + 1);
                definitions[id] = at;
                if (op == Spv.SpvOpTypeStruct) structs.put(id, new Struct(SpirvWords.length(words.get(at)) - 2));
            } else if (op == Spv.SpvOpConstant || op == Spv.SpvOpVariable) {
                definitions[words.get(at + 2)] = at;
            } else if (op == Spv.SpvOpDecorate && words.get(at + 2) == Spv.SpvDecorationBlock) {
                blocks.set(words.get(at + 1));
            }
        }
        if (blocks.isEmpty()) return;

        for (int at = SpirvWords.HEADER_WORDS; at < words.limit(); at = SpirvWords.next(words, at)) {
            int op = SpirvWords.opcode(words, at);
            if (op == Spv.SpvOpFunction) break;
            if (op == Spv.SpvOpMemberDecorate) {
                Struct s = structs.get(words.get(at + 1));
                int index = words.get(at + 2);
                switch (words.get(at + 3)) {
                    case Spv.SpvDecorationOffset -> s.offsets[index] = words.get(at + 4);
                    case Spv.SpvDecorationRowMajor -> s.rowMajor.set(index);
                }
            } else if (op == Spv.SpvOpVariable && words.get(at + 3) == Spv.SpvStorageClassUniform) {
                int pointee = words.get(definitions[words.get(at + 1)] + 3);
                int block = element(pointee);
                if (!blocks.get(block)) continue;
                // Arrays use ConstantBuffer<T>, whose outer struct also lacks packoffset.
                if (pointee != block) {
                    plan(block);
                    continue;
                }
                int type = definitions[block];
                for (int i = type + 2; i < SpirvWords.next(words, type); i++) {
                    int member = element(words.get(i));
                    if (structs.containsKey(member)) plan(member);
                }
            }
        }
    }

    private int element(int type) {
        while (SpirvWords.opcode(words, definitions[type]) == Spv.SpvOpTypeArray) type = words.get(definitions[type] + 2);
        return type;
    }

    private int scalar(int type) {
        int at = definitions[type];
        return SpirvWords.opcode(words, at) == Spv.SpvOpTypeVector ? words.get(at + 2) : type;
    }

    private int width(int scalar) {
        return words.get(definitions[scalar] + 2) / Byte.SIZE;
    }

    // Return the number of bytes occupied in the last partial cbuffer register.
    private int plan(int type) {
        Struct s = structs.get(type);
        if (s.occupied >= 0) return s.occupied;
        int cursor = 0;
        int added = 0;
        int[] indices = new int[s.offsets.length];
        for (int i = 0; i < indices.length; i++) {
            int field = words.get(definitions[type] + 2 + i);
            int base = element(field);
            int at = definitions[base];
            int op = SpirvWords.opcode(words, at);
            if (op == Spv.SpvOpTypeStruct) {
                cursor = plan(base);
            } else {
                boolean matrix = op == Spv.SpvOpTypeMatrix;
                int vector = matrix ? words.get(at + 2) : base;
                int component = scalar(vector);
                int lanes = component == vector ? 1 : words.get(definitions[vector] + 3);
                if (matrix && s.rowMajor.get(i)) lanes = words.get(at + 3);
                int bytes = width(component);
                int size = lanes * bytes;
                // Aggregates start on a register boundary. HLSL can reuse the last element's spare lanes.
                if (field == base && !matrix) {
                    cursor = (cursor + bytes - 1) & -bytes;
                    if (cursor + size <= REGISTER_BYTES) {
                        int gap = (s.offsets[i] - cursor) & (REGISTER_BYTES - 1);
                        added += gap / bytes;
                    }
                }
                cursor = (s.offsets[i] + size) % REGISTER_BYTES;
            }
            indices[i] = i + added;
        }
        if (added > 0) {
            s.indices = indices;
            changed = true;
        }
        return s.occupied = cursor;
    }

    private int[] indices(int type) {
        Struct s = structs.get(type);
        return s == null ? null : s.indices;
    }

    private int constant(int type, int value) {
        long key = (long) type << 32 | value;
        int id = constantIds.get(key);
        if (id != 0) return id;
        id = nextId++;
        constantIds.put(key, id);
        constants.add(value == 0 ? 3 << 16 | Spv.SpvOpConstantNull : 4 << 16 | Spv.SpvOpConstant);
        constants.add(type);
        constants.add(id);
        if (value != 0) constants.add(value);
        return id;
    }

    private IntBuffer rewrite() {
        var out = new IntArrayList(words.limit());
        for (int i = 0; i < SpirvWords.HEADER_WORDS; i++) out.add(words.get(i));
        int firstFunction = -1;
        for (int at = SpirvWords.HEADER_WORDS; at < words.limit(); at = SpirvWords.next(words, at)) {
            int op = SpirvWords.opcode(words, at);
            int start = out.size();
            int end = SpirvWords.next(words, at);
            if (op == Spv.SpvOpFunction && firstFunction < 0) firstFunction = start;
            if (op == Spv.SpvOpTypeStruct || op == Spv.SpvOpCompositeConstruct
                || op == Spv.SpvOpConstantComposite || op == Spv.SpvOpSpecConstantComposite) {
                int type = words.get(at + 1);
                if (op != Spv.SpvOpTypeStruct) definitions[words.get(at + 2)] = at;
                int[] remap = indices(type);
                if (remap != null) {
                    emitStruct(out, at, type, remap);
                    // Global composite initializers need their padding constants before the first use.
                    if (firstFunction < 0 && !constants.isEmpty()) {
                        out.addElements(start, constants.elements(), 0, constants.size());
                        constants.clear();
                    }
                    continue;
                }
            }
            for (int i = at; i < end; i++) out.add(words.get(i));
            switch (op) {
                case Spv.SpvOpMemberName, Spv.SpvOpMemberDecorate -> {
                    int id = words.get(at + 1);
                    int[] remap = indices(id);
                    if (remap == null) continue;
                    int index = words.get(at + 2);
                    out.set(start + 2, remap[index]);
                    if (op == Spv.SpvOpMemberDecorate && words.get(at + 3) == Spv.SpvDecorationOffset) {
                        for (int pad = remap[index] - 1; pad > (index == 0 ? -1 : remap[index - 1]); pad--) {
                            out.add(5 << 16 | Spv.SpvOpMemberDecorate);
                            out.add(id);
                            out.add(pad);
                            out.add(Spv.SpvDecorationOffset);
                            int component = scalar(words.get(definitions[id] + 2 + index));
                            out.add(words.get(at + 4) - width(component) * (remap[index] - pad));
                        }
                    }
                }
                case Spv.SpvOpAccessChain, Spv.SpvOpInBoundsAccessChain, Spv.SpvOpCompositeExtract,
                    Spv.SpvOpCompositeInsert, Spv.SpvOpSpecConstantOp -> {
                    definitions[words.get(at + 2)] = at;
                    int base = at + 3;
                    if (op == Spv.SpvOpSpecConstantOp) {
                        op = words.get(base++);
                        if (op != Spv.SpvOpCompositeExtract && op != Spv.SpvOpCompositeInsert) continue;
                    }
                    if (op == Spv.SpvOpCompositeInsert) base++;
                    rewriteChain(out, at, start, base, op == Spv.SpvOpCompositeExtract || op == Spv.SpvOpCompositeInsert);
                }
                case Spv.SpvOpLoad, Spv.SpvOpCopyObject, Spv.SpvOpCopyLogical, Spv.SpvOpFunctionParameter,
                    Spv.SpvOpFunctionCall, Spv.SpvOpVariable, Spv.SpvOpPhi, Spv.SpvOpSelect, Spv.SpvOpUndef,
                    Spv.SpvOpConstantNull -> definitions[words.get(at + 2)] = at;
            }
        }
        out.addElements(firstFunction, constants.elements(), 0, constants.size());
        out.set(SpirvWords.BOUND_WORD, nextId);
        return memAllocInt(out.size()).put(out.elements(), 0, out.size()).flip();
    }

    private void emitStruct(IntArrayList out, int at, int type, int[] remap) {
        int op = SpirvWords.opcode(words, at);
        boolean declaration = op == Spv.SpvOpTypeStruct;
        int header = declaration ? 2 : 3;
        int members = out.size() + header;
        out.add((header + remap[remap.length - 1] + 1) << 16 | op);
        out.add(type);
        if (!declaration) out.add(words.get(at + 2));
        for (int i = 0; i < remap.length; i++) {
            while (out.size() < members + remap[i]) {
                int component = scalar(words.get(definitions[type] + 2 + i));
                out.add(declaration ? component : constant(component, 0));
            }
            out.add(words.get(at + header + i));
        }
    }

    private int memberIndex(int operand) {
        int at = definitions[operand];
        return SpirvWords.opcode(words, at) == Spv.SpvOpConstantNull ? 0 : words.get(at + 3);
    }

    // Access chains use constant IDs for struct members. Composite instructions use literal indices.
    private void rewriteChain(IntArrayList out, int at, int start, int base, boolean literal) {
        int definition = definitions[words.get(base)];
        if (definition == 0) return;
        int type = words.get(definition + 1);
        if (!literal) type = words.get(definitions[type] + 3);
        for (int i = base + 1; i < SpirvWords.next(words, at); i++) {
            int field = definitions[type];
            int op = SpirvWords.opcode(words, field);
            if (op == Spv.SpvOpTypeArray || op == Spv.SpvOpTypeRuntimeArray) {
                type = words.get(field + 2);
            } else if (op == Spv.SpvOpTypeStruct) {
                int operand = words.get(i);
                int index = literal ? operand : memberIndex(operand);
                int[] remap = indices(type);
                if (remap != null && remap[index] != index) {
                    int value = remap[index];
                    if (!literal) value = constant(words.get(definitions[operand] + 1), value);
                    out.set(start + i - at, value);
                }
                type = words.get(field + 2 + index);
            } else return;
        }
    }
}
