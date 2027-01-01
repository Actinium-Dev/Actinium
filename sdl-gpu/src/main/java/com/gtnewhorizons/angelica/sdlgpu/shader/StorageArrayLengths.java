package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.ComputeBindingMap;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.GraphicsBindingMap;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memAlloc;

/** D3D12 raw views expose at least one word, even when a GL store or range contains fewer bytes. */
record StorageArrayLengths(int slots, int firstFunction, List<Query> queries) {
    private record Query(int offset, int slotBit) {}
    static final StorageArrayLengths NONE = new StorageArrayLengths(0, 0, List.of());

    static StorageArrayLengths compute(ByteBuffer module, ComputeBindingMap map) {
        return inspect(module, map.samplerGlSlots().length + map.roStorageTextureGlSlots().length,
            map.roSsboGlSlots(), map.rwStorageTextureGlSlots().length, map.rwSsboGlSlots());
    }

    static StorageArrayLengths graphics(ByteBuffer module, GraphicsBindingMap map, int samplers) {
        return inspect(module, samplers + map.roStorageTextureGlSlots().length, map.roSsboGlSlots(), 0, null);
    }

    private static StorageArrayLengths inspect(ByteBuffer module, int readBase, int[] readers, int writeBase, int[] writers) {
        if (readers.length == 0 && (writers == null || writers.length == 0)) return NONE;
        IntBuffer words = module.asIntBuffer();
        int functions = 0;
        int slots = 0;
        int[] bindings = null;
        boolean[] writable = null;
        List<Query> queries = null;
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            int op = SpirvWords.opcode(words, i);
            if (op == Spv.SpvOpFunction && functions == 0) functions = i;
            if (op != Spv.SpvOpArrayLength) continue;
            if (bindings == null) {
                bindings = new int[words.get(SpirvWords.BOUND_WORD)];
                writable = new boolean[bindings.length];
                storageBindings(words, functions, bindings, writable);
                queries = new ArrayList<>();
            }
            int id = words.get(i + 3);
            int slot = writable[id] ? writers[bindings[id] - writeBase] : readers[bindings[id] - readBase];
            if (slot < 0 || slot >= ContextState.MAX_INDEXED_BUFFERS) continue;
            slots |= 1 << slot;
            queries.add(new Query(i, 1 << slot));
        }
        return slots == 0 ? NONE : new StorageArrayLengths(slots, functions, List.copyOf(queries));
    }

    private static void storageBindings(IntBuffer words, int functions, int[] bindings, boolean[] writable) {
        for (int i = SpirvWords.HEADER_WORDS; i < functions; i = SpirvWords.next(words, i)) {
            if (SpirvWords.opcode(words, i) != Spv.SpvOpDecorate) continue;
            int id = words.get(i + 1);
            switch (words.get(i + 2)) {
                case Spv.SpvDecorationBinding -> bindings[id] = words.get(i + 3);
                // Compute writes use set 1. Graphics SSBOs are read-only, in set 0 (VS) or 2 (FS).
                case Spv.SpvDecorationDescriptorSet -> writable[id] = words.get(i + 3) == 1;
            }
        }
    }

    /** Preserve each result ID and move its zero constant into the module's declaration section. */
    ByteBuffer specialize(ByteBuffer module, int emptySlots) {
        IntBuffer words = module.asIntBuffer();
        ByteBuffer result = memAlloc(module.remaining());
        IntBuffer out = result.asIntBuffer();
        out.put(words.slice(0, firstFunction));
        for (Query query : queries) {
            if ((query.slotBit & emptySlots) == 0) continue;
            int i = query.offset;
            out.put(4 << 16 | Spv.SpvOpConstant).put(words.get(i + 1)).put(words.get(i + 2)).put(0);
        }
        int start = firstFunction;
        for (Query query : queries) {
            if ((query.slotBit & emptySlots) == 0) continue;
            int i = query.offset;
            out.put(words.slice(start, i - start));
            start = SpirvWords.next(words, i);
        }
        out.put(words.position(start));
        return result.limit(out.position() * Integer.BYTES);
    }
}
