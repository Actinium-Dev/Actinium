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

class HlslAtomicsTest {
    @Test
    void releaseOrdersEarlierWritesAndRelaxedStoresKeepTheirOriginalScope() {
        var result = SpirvCompiler.compile("""
            #version 460 core
            #extension GL_KHR_memory_scope_semantics : require
            layout(local_size_x=1) in;
            layout(std430,binding=0) writeonly buffer Data { int value; uint flags; };
            layout(r32i,binding=1) coherent uniform iimage2D image;
            shared uint localValue;
            void main() {
                atomicStore(localValue, 7u, gl_ScopeWorkgroup, gl_StorageSemanticsShared, gl_SemanticsRelease);
                imageAtomicStore(image, ivec2(0), -1, gl_ScopeDevice, gl_StorageSemanticsImage, gl_SemanticsRelease);
                atomicStore(value, -3, gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsRelease);
                atomicStore(flags, 1u, gl_ScopeWorkgroup, gl_StorageSemanticsNone, gl_SemanticsRelaxed);
            }
            """, Shaderc.shaderc_compute_shader, "stores.comp", SpirvCompiler.Options.vulkanForced460Core(), false);
        var module = result.spirv();
        assertNotNull(module, result::error);
        try {
            var before = operations(module);
            var patched = HlslAtomics.lower(module, GL43.GL_COMPUTE_SHADER);
            try {
                var after = operations(patched);
                int bound = module.asIntBuffer().get(SpirvWords.BOUND_WORD);
                int index = 0;
                for (int i = 0; i < before.size(); i++) {
                    var store = before.get(i);
                    if (i < before.size() - 1) {
                        var barrier = after.get(index++);
                        assertEquals(Spv.SpvOpMemoryBarrier, SpirvWords.opcode(barrier, 0));
                        assertEquals(store.slice(2, 2), barrier.slice(1, 2));
                    }
                    var exchange = after.get(index++);
                    assertEquals(Spv.SpvOpAtomicExchange, SpirvWords.opcode(exchange, 0));
                    assertEquals(store.slice(1, 4), exchange.slice(3, 4));
                    assertTrue(exchange.get(2) >= bound);
                    bound = exchange.get(2) + 1;
                }
                assertEquals(index, after.size());
                assertTrue(patched.asIntBuffer().get(SpirvWords.BOUND_WORD) >= bound);
            } finally {
                if (patched != module) memFree(patched);
            }
        } finally {
            memFree(module);
        }
    }

    @Test
    void acquireKeepsAtomicReadsOnWritableComputeResources() {
        var result = SpirvCompiler.compile("""
            #version 460 core
            #extension GL_KHR_memory_scope_semantics : require
            layout(local_size_x=1) in;
            layout(std430,binding=0) readonly buffer Input { uint sampleWord; };
            layout(std430,binding=1) coherent buffer Output { uint flags; uint data; };
            layout(r32ui,binding=2) coherent uniform uimage2D image;
            shared uint localValue;
            void main() {
                localValue = 7u;
                uint n = atomicLoad(sampleWord, gl_ScopeDevice, gl_StorageSemanticsNone, gl_SemanticsRelaxed);
                uint f = atomicLoad(flags, gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsAcquire);
                uint s = atomicLoad(localValue, gl_ScopeWorkgroup, gl_StorageSemanticsShared, gl_SemanticsAcquire);
                uint v = imageAtomicLoad(image, ivec2(0), gl_ScopeDevice, gl_StorageSemanticsImage, gl_SemanticsAcquire);
                data = f + n + s + v;
                atomicAdd(flags, 1u);
            }
            """, Shaderc.shaderc_compute_shader, "loads.comp", SpirvCompiler.Options.vulkanForced460Core(), false);
        var module = result.spirv();
        assertNotNull(module, result::error);
        try {
            var before = operations(module);
            var patched = HlslAtomics.lower(module, GL43.GL_COMPUTE_SHADER);
            try {
                var after = operations(patched);
                int index = 0;
                for (var load : before.subList(1, before.size())) {
                    assertEquals(load, after.get(index++));
                    var barrier = after.get(index++);
                    assertEquals(Spv.SpvOpMemoryBarrier, SpirvWords.opcode(barrier, 0));
                    assertEquals(load.slice(4, 2), barrier.slice(1, 2));
                }
                assertEquals(index, after.size());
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
