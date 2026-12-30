package com.gtnewhorizons.angelica.sdlgpu.shader.dxbc;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.util.SpirvWords;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL43;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HlslBufferAtomicsTest {
    @Test
    void releaseOrdersEarlierWritesAndRelaxedStoresKeepTheirOriginalScope() {
        var result = SpirvCompiler.compile("""
            #version 460 core
            #extension GL_KHR_memory_scope_semantics : require
            layout(local_size_x=1) in;
            layout(std430,binding=0) writeonly buffer Data { int value; uint flags; };
            shared uint localValue;
            void main() {
                atomicStore(localValue, 7u, gl_ScopeWorkgroup, gl_StorageSemanticsShared, gl_SemanticsRelease);
                atomicStore(value, -3, gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsRelease);
                atomicStore(flags, 1u, gl_ScopeWorkgroup, gl_StorageSemanticsNone, gl_SemanticsRelaxed);
            }
            """, Shaderc.shaderc_compute_shader, "stores.comp", SpirvCompiler.Options.vulkanForced460Core(), false);
        var module = result.spirv();
        assertNotNull(module, result::error);
        try {
            var before = operations(module);
            var patched = HlslBufferAtomics.lower(module, GL43.GL_COMPUTE_SHADER);
            try {
                var after = operations(patched);
                assertEquals(before.get(0), after.get(0));
                assertEquals(Spv.SpvOpMemoryBarrier, SpirvWords.opcode(after.get(1), 0));
                assertEquals(before.get(1).slice(2, 2), after.get(1).slice(1, 2));
                assertEquals(4, after.size());
                int bound = module.asIntBuffer().get(SpirvWords.BOUND_WORD);
                for (int index = 2; index < after.size(); index++) {
                    var exchange = after.get(index);
                    assertEquals(Spv.SpvOpAtomicExchange, SpirvWords.opcode(exchange, 0));
                    assertEquals(before.get(index - 1).slice(1, 4), exchange.slice(3, 4));
                    assertTrue(exchange.get(2) >= bound);
                    bound = exchange.get(2) + 1;
                }
                assertTrue(patched.asIntBuffer().get(SpirvWords.BOUND_WORD) >= bound);
            } finally {
                if (patched != module) memFree(patched);
            }
        } finally {
            memFree(module);
        }
    }

    @Test
    void acquireKeepsAtomicReadsOnWritableComputeBuffers() {
        var result = SpirvCompiler.compile("""
            #version 460 core
            #extension GL_KHR_memory_scope_semantics : require
            layout(local_size_x=1) in;
            layout(std430,binding=0) readonly buffer Input { uint sampleWord; };
            layout(std430,binding=1) coherent buffer Output { uint flags; uint data; };
            void main() {
                uint n = atomicLoad(sampleWord, gl_ScopeDevice, gl_StorageSemanticsNone, gl_SemanticsRelaxed);
                uint f = atomicLoad(flags, gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsAcquire);
                data = f + n;
                atomicAdd(flags, 1u);
            }
            """, Shaderc.shaderc_compute_shader, "loads.comp", SpirvCompiler.Options.vulkanForced460Core(), false);
        var module = result.spirv();
        assertNotNull(module, result::error);
        try {
            var before = operations(module);
            var patched = HlslBufferAtomics.lower(module, GL43.GL_COMPUTE_SHADER);
            try {
                var after = operations(patched);
                assertEquals(before.get(1), after.get(0));
                assertEquals(Spv.SpvOpMemoryBarrier, SpirvWords.opcode(after.get(1), 0));
                assertEquals(before.get(1).slice(4, 2), after.get(1).slice(1, 2));
            } finally {
                if (patched != module) memFree(patched);
            }
        } finally {
            memFree(module);
        }
    }

    private static List<IntBuffer> operations(ByteBuffer module) {
        var words = module.asIntBuffer();
        var operations = new ArrayList<IntBuffer>();
        for (int i = SpirvWords.HEADER_WORDS; i < words.limit(); i = SpirvWords.next(words, i)) {
            switch (SpirvWords.opcode(words, i)) {
                case Spv.SpvOpAtomicStore, Spv.SpvOpAtomicExchange, Spv.SpvOpAtomicLoad, Spv.SpvOpMemoryBarrier ->
                    operations.add(words.slice(i, SpirvWords.next(words, i) - i));
            }
        }
        return operations;
    }
}
