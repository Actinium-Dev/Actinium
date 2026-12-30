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

/** Preserves scoped buffer, workgroup and image operations across HLSL generation. */
final class HlslAtomics {
    private static final int STORAGE = Spv.SpvMemorySemanticsUniformMemoryMask
        | Spv.SpvMemorySemanticsWorkgroupMemoryMask | Spv.SpvMemorySemanticsImageMemoryMask;

    private final IntBuffer words;
    private final BitSet pointers;
    private final BitSet readOnly;
    private final int[] definitions;
    private final IntArrayList declarations = new IntArrayList();
    private final IntArrayList body = new IntArrayList();
    private int nextId;
    private int firstFunction;

    private HlslAtomics(IntBuffer words, BitSet buffers, BitSet readOnly) {
        this.words = words;
        this.pointers = buffers;
        this.readOnly = readOnly;
        this.nextId = words.get(SpirvWords.BOUND_WORD);
        this.definitions = new int[nextId];
    }

    /** The caller releases the returned module only when a transformation allocated a copy. */
    static ByteBuffer lower(ByteBuffer module, int stage) {
        boolean compute = stage == GL43.GL_COMPUTE_SHADER;
        IntBuffer words = module.asIntBuffer();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            int opcode = SpirvWords.opcode(words, i);
            if (opcode != Spv.SpvOpAtomicLoad && !(compute && opcode == Spv.SpvOpAtomicStore)) continue;
            BitSet readOnly = new BitSet();
            BitSet buffers = SpirvReflector.withSpvc(module, null, (compiler, resources, stack) -> {
                if (!compute) DxbcCrossCompile.markReadOnlyGraphicsBuffers(compiler, resources, words, stack);
                BitSet ids = new BitSet();
                SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack, (index, block) -> {
                    if (SpirvReflector.isStorageBufferReadOnly(compiler, block.id(), stack)) readOnly.set(block.id());
                    if (compute || readOnly.get(block.id())) ids.set(block.id());
                });
                return ids;
            });
            if (buffers == null) throw new IllegalArgumentException("Cannot inspect atomic storage buffers");
            if (!compute && buffers.isEmpty()) return module;
            return new HlslAtomics(words, buffers, readOnly).rewrite(module, compute);
        }
        return module;
    }

    private ByteBuffer rewrite(ByteBuffer module, boolean compute) {
        int start = 0;
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            int opcode = SpirvWords.opcode(words, i);
            switch (opcode) {
                case Spv.SpvOpTypePointer, Spv.SpvOpTypeInt -> definitions[words.get(i + 1)] = i;
                case Spv.SpvOpConstant, Spv.SpvOpConstantNull -> definitions[words.get(i + 2)] = i;
                case Spv.SpvOpFunction -> {
                    if (firstFunction == 0) firstFunction = i;
                }
                case Spv.SpvOpVariable, Spv.SpvOpImageTexelPointer -> {
                    if (!compute || opcode == Spv.SpvOpVariable && words.get(i + 3) != Spv.SpvStorageClassWorkgroup) continue;
                    int pointer = words.get(i + 2);
                    pointers.set(pointer);
                    definitions[pointer] = i;
                }
                case Spv.SpvOpAccessChain, Spv.SpvOpInBoundsAccessChain, Spv.SpvOpPtrAccessChain,
                    Spv.SpvOpInBoundsPtrAccessChain, Spv.SpvOpCopyObject -> {
                    int base = words.get(i + 3);
                    if (!pointers.get(base)) continue;
                    int pointer = words.get(i + 2);
                    pointers.set(pointer);
                    if (readOnly.get(base)) readOnly.set(pointer);
                    definitions[pointer] = i;
                }
                case Spv.SpvOpAtomicLoad -> {
                    int pointer = words.get(i + 3);
                    if (wordType(pointer) == 0) continue;
                    int semantics = words.get(i + 5);
                    int mask = semanticsMask(semantics);
                    boolean acquire = compute && (mask & Spv.SpvMemorySemanticsAcquireMask) != 0 && (mask & STORAGE) != 0;
                    if (!readOnly.get(pointer) && !acquire) continue;
                    int end = SpirvWords.next(words, i);
                    if (readOnly.get(pointer)) {
                        // SDL's SRV cannot have concurrent writers. A naturally aligned word can be loaded directly.
                        copy(start, i);
                        boolean isVolatile = (mask & Spv.SpvMemorySemanticsVolatileMask) != 0;
                        body.add((isVolatile ? 5 : 4) << 16 | Spv.SpvOpLoad);
                        copy(i + 1, i + 4);
                        if (isVolatile) body.add(Spv.SpvMemoryAccessVolatileMask);
                    } else {
                        copy(start, end);
                    }
                    if (acquire) barrier(words.get(i + 4), semantics, mask);
                    start = end;
                }
                case Spv.SpvOpAtomicStore -> {
                    int type = wordType(words.get(i + 1));
                    if (type == 0) continue;
                    copy(start, i);
                    int semantics = words.get(i + 3);
                    int mask = semanticsMask(semantics);
                    if ((mask & Spv.SpvMemorySemanticsReleaseMask) != 0 && (mask & STORAGE) != 0) {
                        barrier(words.get(i + 2), semantics, mask);
                    }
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

    private int wordType(int pointer) {
        if (!pointers.get(pointer)) return 0;
        int pointerType = words.get(definitions[pointer] + 1);
        int type = words.get(definitions[pointerType] + 3);
        int declaration = definitions[type];
        return declaration != 0 && SpirvWords.opcode(words, declaration) == Spv.SpvOpTypeInt
            && words.get(declaration + 2) == 32 ? type : 0;
    }

    private int semanticsMask(int semantics) {
        int definition = definitions[semantics];
        if (definition == 0) throw new IllegalArgumentException("Expected constant atomic memory semantics");
        return SpirvWords.opcode(words, definition) == Spv.SpvOpConstantNull ? 0 : words.get(definition + 3);
    }

    /** Interlocked operations alone do not order accesses to other addresses in HLSL. */
    private void barrier(int scope, int semantics, int mask) {
        if ((mask & Spv.SpvMemorySemanticsVolatileMask) != 0) {
            int definition = definitions[semantics];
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
