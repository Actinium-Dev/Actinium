package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.util.BitSet;

/** Selects compute execution when the vertex shader writes storage that SDL graphics can only read. */
final class VertexStorage {
    private VertexStorage() {}

    static boolean writes(ByteBuffer module, ShaderManager.GraphicsBindingMap bindings) {
        if (bindings.roSsboGlSlots().length == 0 && bindings.rwStorageTextureGlSlots().length == 0) return false;
        var words = module.asIntBuffer();
        var storage = new BitSet();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            int op = SpirvWords.opcode(words, i);
            switch (op) {
                case Spv.SpvOpVariable -> {
                    int kind = words.get(i + 3);
                    // SPIR-V 1.0 represents SSBOs as Uniform variables with BufferBlock decoration.
                    if (kind == Spv.SpvStorageClassUniform || kind == Spv.SpvStorageClassStorageBuffer)
                        storage.set(words.get(i + 2));
                }
                case Spv.SpvOpAccessChain, Spv.SpvOpInBoundsAccessChain, Spv.SpvOpPtrAccessChain,
                     Spv.SpvOpInBoundsPtrAccessChain, Spv.SpvOpCopyObject -> {
                    if (storage.get(words.get(i + 3))) storage.set(words.get(i + 2));
                }
                case Spv.SpvOpStore, Spv.SpvOpCopyMemory, Spv.SpvOpCopyMemorySized -> {
                    if (storage.get(words.get(i + 1))) return true;
                }
                case Spv.SpvOpImageWrite, Spv.SpvOpAtomicFlagTestAndSet, Spv.SpvOpAtomicFlagClear,
                     Spv.SpvOpAtomicFAddEXT, Spv.SpvOpAtomicFMinEXT, Spv.SpvOpAtomicFMaxEXT -> { return true; }
                default -> {
                    if (op >= Spv.SpvOpAtomicStore && op <= Spv.SpvOpAtomicXor) return true;
                }
            }
        }
        return false;
    }
}
