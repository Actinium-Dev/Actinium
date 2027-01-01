package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.BitSet;

/** D3D packs the stage signatures in register order, including the slot for SV_Position. */
final class D3DVertexOutputs {
    private D3DVertexOutputs() {}

    private static boolean collectUnusedLocations(StageReflection reflection, StageProgram fragment, BitSet unused) {
        // The linker writes the resolved locations into the module, leaving the shared reflection unchanged.
        IntBuffer inputs = fragment.spirv.asIntBuffer();
        BitSet used = new BitSet();
        for (var input : fragment.reflection.inputs()) {
            if (!input.active()) continue;
            int location = inputs.get(input.binaryOffset());
            used.set(location, location + input.locationCount());
        }
        boolean hasPrivateBlock = false;
        for (var output : reflection.outputs()) {
            int first = used.nextSetBit(output.location());
            if (first >= 0 && first < output.location() + output.locationCount()) continue;
            unused.set(output.location());
            if (output.baseType() == Spvc.SPVC_BASETYPE_STRUCT) hasPrivateBlock = true;
        }
        return hasPrivateBlock;
    }

    /** Retains vertex-only values as private variables and replaces the owned buffer when necessary. */
    static ByteBuffer link(ByteBuffer vertex, StageReflection reflection, StageProgram fragment) {
        if (reflection.outputs().isEmpty()) return vertex;
        BitSet unused = new BitSet();
        boolean hasPrivateBlock = collectUnusedLocations(reflection, fragment, unused);
        if (unused.isEmpty()) return vertex;

        IntBuffer words = vertex.asIntBuffer();
        BitSet candidates = new BitSet();
        BitSet pointers = new BitSet();
        var types = new Int2IntOpenHashMap();
        var blockElements = hasPrivateBlock ? new Int2IntOpenHashMap() : null;
        int bound = words.get(SpirvWords.BOUND_WORD);
        for (int o = SpirvWords.HEADER_WORDS; o < words.limit(); o = SpirvWords.next(words, o)) {
            int op = SpirvWords.opcode(words, o);
            if (op == Spv.SpvOpDecorate) {
                int decoration = words.get(o + 2);
                if (decoration == Spv.SpvDecorationLocation && unused.get(words.get(o + 3))) candidates.set(words.get(o + 1));
                if (blockElements != null && decoration == Spv.SpvDecorationBlock) blockElements.put(words.get(o + 1), 0);
                continue;
            }
            if (blockElements != null && (op == Spv.SpvOpTypeArray || op == Spv.SpvOpTypePointer)) {
                int element = words.get(o + (op == Spv.SpvOpTypeArray ? 2 : 3));
                if (blockElements.containsKey(element)) blockElements.put(words.get(o + 1), element);
                continue;
            }
            boolean vertexOnly = switch (op) {
                case Spv.SpvOpVariable -> words.get(o + 3) == Spv.SpvStorageClassOutput && candidates.get(words.get(o + 2));
                case Spv.SpvOpAccessChain, Spv.SpvOpInBoundsAccessChain, Spv.SpvOpCopyObject -> pointers.get(words.get(o + 3));
                default -> false;
            };
            if (vertexOnly) {
                pointers.set(words.get(o + 2));
                int type = words.get(o + 1);
                for (int id = type; id != 0 && !types.containsKey(id); id = blockElements == null ? 0 : blockElements.get(id)) {
                    types.put(id, bound++);
                }
                words.put(o + 1, types.get(type));
                if (op == Spv.SpvOpVariable) words.put(o + 3, Spv.SpvStorageClassPrivate);
            }
        }

        var out = new IntArrayList(words.limit() + types.size() * 4);
        for (int i = 0; i < SpirvWords.HEADER_WORDS; i++) out.add(words.get(i));
        out.set(SpirvWords.BOUND_WORD, bound);
        for (int o = SpirvWords.HEADER_WORDS; o < words.limit(); o = SpirvWords.next(words, o)) {
            int op = SpirvWords.opcode(words, o);
            int end = SpirvWords.next(words, o);
            if (op == Spv.SpvOpEntryPoint && words.get(1) < 0x00010400) {
                // Before SPIR-V 1.4 only Input and Output variables belong to the entry point.
                int start = out.size();
                int nameEnd = o + 3;
                while ((words.get(nameEnd) & 0xff000000) != 0) nameEnd++;
                for (int i = o; i < end; i++) if (i <= nameEnd || !pointers.get(words.get(i))) out.add(words.get(i));
                out.set(start, (out.size() - start) << 16 | op);
                continue;
            }
            if (op == Spv.SpvOpDecorate && pointers.get(words.get(o + 1))
                && words.get(o + 2) != Spv.SpvDecorationRelaxedPrecision) continue;
            for (int i = o; i < end; i++) out.add(words.get(i));
            if (op != Spv.SpvOpTypePointer && op != Spv.SpvOpTypeStruct && op != Spv.SpvOpTypeArray) continue;
            int replacement = types.get(words.get(o + 1));
            if (replacement == 0) continue;
            // SPIRV-Cross emits no HLSL definition for a private Block. Keep interface decorations on
            // the original type and give private pointers their own undecorated struct and arrays.
            out.add(words.get(o));
            out.add(replacement);
            switch (op) {
                case Spv.SpvOpTypePointer -> {
                    out.add(Spv.SpvStorageClassPrivate);
                    int pointee = words.get(o + 3);
                    out.add(types.getOrDefault(pointee, pointee));
                }
                case Spv.SpvOpTypeArray -> {
                    out.add(types.get(words.get(o + 2)));
                    out.add(words.get(o + 3));
                }
                case Spv.SpvOpTypeStruct -> {
                    for (int i = o + 2; i < end; i++) out.add(words.get(i));
                }
            }
        }
        ByteBuffer result = MemoryUtilities.memAlloc(out.size() * Integer.BYTES);
        result.asIntBuffer().put(out.elements(), 0, out.size());
        MemoryUtilities.memFree(vertex);
        return result;
    }
}
