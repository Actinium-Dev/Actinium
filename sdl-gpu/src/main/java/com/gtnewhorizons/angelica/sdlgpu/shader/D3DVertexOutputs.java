package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.spirv.link.StageProgram;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.BitSet;

/** D3D packs the stage signatures in register order, including the slot for SV_Position. */
final class D3DVertexOutputs {
    private D3DVertexOutputs() {}

    private static BitSet unusedLocations(StageReflection reflection, StageProgram fragment) {
        // The linker writes the resolved locations into the module, leaving the shared reflection unchanged.
        IntBuffer inputs = fragment.spirv.asIntBuffer();
        BitSet used = new BitSet();
        for (var input : fragment.reflection.inputs()) {
            if (!input.active()) continue;
            int location = inputs.get(input.binaryOffset());
            used.set(location, location + input.locationCount());
        }
        BitSet unused = new BitSet();
        for (var output : reflection.outputs()) {
            int first = used.nextSetBit(output.location());
            if (first < 0 || first >= output.location() + output.locationCount()) unused.set(output.location());
        }
        return unused;
    }

    /** Retains vertex-only values as private variables and replaces the owned buffer when necessary. */
    static ByteBuffer link(ByteBuffer vertex, StageReflection reflection, StageProgram fragment) {
        if (reflection.outputs().isEmpty()) return vertex;
        BitSet unused = unusedLocations(reflection, fragment);
        if (unused.isEmpty()) return vertex;

        IntBuffer words = vertex.asIntBuffer();
        BitSet candidates = new BitSet();
        BitSet pointers = new BitSet();
        var types = new Int2IntOpenHashMap();
        int bound = words.get(SpirvWords.BOUND_WORD);
        for (int o = SpirvWords.HEADER_WORDS; o < words.limit(); o = SpirvWords.next(words, o)) {
            int op = SpirvWords.opcode(words, o);
            if (op == Spv.SpvOpDecorate && words.get(o + 2) == Spv.SpvDecorationLocation) {
                if (unused.get(words.get(o + 3))) candidates.set(words.get(o + 1));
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
                if (!types.containsKey(type)) types.put(type, bound++);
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
            if (op == Spv.SpvOpTypePointer && types.containsKey(words.get(o + 1))) {
                out.add(words.get(o));
                out.add(types.get(words.get(o + 1)));
                out.add(Spv.SpvStorageClassPrivate);
                out.add(words.get(o + 3));
            }
        }
        ByteBuffer result = MemoryUtilities.memAlloc(out.size() * Integer.BYTES);
        result.asIntBuffer().put(out.elements(), 0, out.size());
        MemoryUtilities.memFree(vertex);
        return result;
    }
}
