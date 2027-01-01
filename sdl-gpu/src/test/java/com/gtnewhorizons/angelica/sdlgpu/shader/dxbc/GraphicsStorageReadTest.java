package com.gtnewhorizons.angelica.sdlgpu.shader.dxbc;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;
import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.util.HashMap;
import java.util.Map;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class GraphicsStorageReadTest {
    @Test
    void infersAccessPerBlockWithoutChangingStoredOrAtomicTargets() {
        var compiled = SpirvCompiler.compile("""
            #version 460 core
            #extension GL_KHR_memory_scope_semantics : require
            struct Entry { uint index; uint value; };
            layout(std430, binding=0) buffer Inputs { Entry records[]; };
            layout(std430, binding=1) buffer History { Entry previous[]; };
            layout(std430, binding=2) buffer Counters { uint counts[]; };
            layout(std430, binding=3) buffer Sizes { float factors[]; };
            layout(location=0) out vec4 result;
            void main() {
                uint i = records[0].index;
                uint value = atomicLoad(records[i].value, gl_ScopeDevice, gl_StorageSemanticsBuffer, gl_SemanticsAcquire);
                uint old = previous[i].value;
                previous[i].value = value;
                uint count = atomicLoad(counts[i], gl_ScopeDevice, gl_StorageSemanticsNone, gl_SemanticsRelaxed);
                atomicAdd(counts[i], value);
                result = vec4(value, old, count, factors.length());
            }
            """, Shaderc.shaderc_fragment_shader, "storage-reads.frag", SpirvCompiler.Options.vulkanForced460Core(), false);
        var module = compiled.spirv();
        assertNotNull(module, compiled::error);
        try {
            var access = SpirvReflector.withSpvc(module, null, (compiler, resources, stack) -> {
                DxbcCrossCompile.markReadOnlyGraphicsBuffers(compiler, resources, module.asIntBuffer(), stack);
                var byBinding = new HashMap<Integer, Boolean>();
                SpirvReflector.forEachResource(resources, Spvc.SPVC_RESOURCE_TYPE_STORAGE_BUFFER, stack, (index, block) -> {
                    int binding = Spvc.spvc_compiler_get_decoration(compiler, block.id(), Spv.SpvDecorationBinding);
                    byBinding.put(binding, SpirvReflector.isStorageBufferReadOnly(compiler, block.id(), stack));
                });
                return byBinding;
            });
            assertEquals(Map.of(0, true, 1, false, 2, false, 3, true), access);
        } finally {
            memFree(module);
        }
    }
}
