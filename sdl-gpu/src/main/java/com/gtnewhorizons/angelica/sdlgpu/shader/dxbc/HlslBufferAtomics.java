package com.gtnewhorizons.angelica.sdlgpu.shader.dxbc;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.BitSet;

/** Preserves scoped SSBO operations when SPIRV-Cross emits HLSL interlocked intrinsics. */
final class HlslBufferAtomics {
    private static final int STORAGE = Spv.SpvMemorySemanticsUniformMemoryMask
        | Spv.SpvMemorySemanticsWorkgroupMemoryMask | Spv.SpvMemorySemanticsImageMemoryMask;

    private final IntBuffer words;
    private final BitSet buffers;
    private final int[] definitions;
    private final IntArrayList declarations = new IntArrayList();
    private final IntArrayList body = new IntArrayList();
    private int nextId;
    private int firstFunction;

    private HlslBufferAtomics(IntBuffer words, BitSet buffers) {
        this.words = words;
        this.buffers = buffers;
        this.nextId = words.get(SpirvWords.BOUND_WORD);
        this.definitions = new int[nextId];
    }

    /** The caller releases the returned module only when a transformation allocated a copy. */
    static ByteBuffer lower(ByteBuffer module, int stage) {
        if (stage != GL43.GL_COMPUTE_SHADER) return module;
        IntBuffer words = module.asIntBuffer();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            if (SpirvWords.opcode(words, i) != Spv.SpvOpAtomicStore) continue;
            BitSet buffers = SpirvReflector.withSpvc(module, null, (compiler, resources, stack) -> {
                BitSet ids = new BitSet();
                SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack,
                    (index, block) -> ids.set(block.id()));
                return ids;
            });
            if (buffers == null) throw new IllegalArgumentException("Cannot inspect atomic storage buffers");
            return buffers.isEmpty() ? module : new HlslBufferAtomics(words, buffers).rewrite(module);
        }
        return module;
    }

    private ByteBuffer rewrite(ByteBuffer module) {
        int start = 0;
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            switch (SpirvWords.opcode(words, i)) {
                case Spv.SpvOpTypePointer, Spv.SpvOpTypeInt -> definitions[words.get(i + 1)] = i;
                case Spv.SpvOpConstant, Spv.SpvOpConstantNull -> definitions[words.get(i + 2)] = i;
                case Spv.SpvOpFunction -> {
                    if (firstFunction == 0) firstFunction = i;
                }
                case Spv.SpvOpAccessChain, Spv.SpvOpInBoundsAccessChain, Spv.SpvOpPtrAccessChain,
                    Spv.SpvOpInBoundsPtrAccessChain, Spv.SpvOpCopyObject -> {
                    if (!buffers.get(words.get(i + 3))) continue;
                    int pointer = words.get(i + 2);
                    buffers.set(pointer);
                    definitions[pointer] = i;
                }
                case Spv.SpvOpAtomicStore -> {
                    int type = bufferWordType(words.get(i + 1));
                    if (type == 0) continue;
                    copy(start, i);
                    barrier(words.get(i + 2), words.get(i + 3), Spv.SpvMemorySemanticsReleaseMask);
                    // A typed result survives HLSL regeneration when SPIRV-Cross adds a helper function.
                    body.add(7 << 16 | Spv.SpvOpAtomicExchange);
                    body.add(type);
                    body.add(nextId++);
                    start = SpirvWords.next(words, i);
                    copy(i + 1, start);
                }
            }
        }
        if (start == 0) return module;
        copy(start, words.limit());
        body.addElements(firstFunction, declarations.elements(), 0, declarations.size());
        body.set(SpirvWords.BOUND_WORD, nextId);
        ByteBuffer result = MemoryUtilities.memAlloc(body.size() * Integer.BYTES);
        result.asIntBuffer().put(body.elements(), 0, body.size());
        return result;
    }

    private int bufferWordType(int pointer) {
        if (!buffers.get(pointer)) return 0;
        int pointerType = words.get(definitions[pointer] + 1);
        int type = words.get(definitions[pointerType] + 3);
        int declaration = definitions[type];
        return declaration != 0 && SpirvWords.opcode(words, declaration) == Spv.SpvOpTypeInt
            && words.get(declaration + 2) == 32 ? type : 0;
    }

    /** Interlocked operations alone do not order accesses to other addresses in HLSL. */
    private void barrier(int scope, int semantics, int ordering) {
        int definition = definitions[semantics];
        if (definition == 0) throw new IllegalArgumentException("Expected constant atomic memory semantics");
        if (SpirvWords.opcode(words, definition) == Spv.SpvOpConstantNull) return;
        int mask = words.get(definition + 3);
        if ((mask & ordering) == 0 || (mask & STORAGE) == 0) return;
        if ((mask & Spv.SpvMemorySemanticsVolatileMask) != 0) {
            semantics = nextId++;
            declarations.add(4 << 16 | Spv.SpvOpConstant);
            declarations.add(words.get(definition + 1));
            declarations.add(semantics);
            declarations.add(mask & ~Spv.SpvMemorySemanticsVolatileMask);
        }
        body.add(3 << 16 | Spv.SpvOpMemoryBarrier);
        body.add(scope);
        body.add(semantics);
    }

    private void copy(int begin, int end) {
        for (int i = begin; i < end; i++) body.add(words.get(i));
    }
}
