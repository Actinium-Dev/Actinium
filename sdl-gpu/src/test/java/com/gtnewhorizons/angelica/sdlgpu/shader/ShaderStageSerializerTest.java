package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;

import java.util.Map;
import java.util.Set;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ShaderStageSerializerTest {
    @Test
    void cachedVertexStagePreservesExplicitMatrixSlotsAndBlockLayout() {
        final String source = """
            #version 460 core
            layout(location = 4) in mat2 basis[2];
            in vec2 position;
            layout(std140, binding = 15) readonly buffer AngelicaPerFrame { vec2 shift; };
            layout(std140, binding = 0) uniform Draw { float weights[2]; };
            void main() { gl_Position = vec4(basis[1] * position + shift, weights[1], 1.0); }
            """;
        final var result = SpirvCompiler.compile(source, Shaderc.shaderc_vertex_shader, "cached_vertex",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        final var spirv = result.spirv();
        assertNotNull(spirv, result.error());
        final var program = new ShaderManager.ProgramObject();
        try {
            final var bindings = ShaderManager.remapSpirvForSDLGPU(spirv, GL20.GL_VERTEX_SHADER);
            final var reflection = SpirvReflector.reflect(spirv, true, 0, Set.of("basis"));
            final var bytes = ShaderStageSerializer.encode(new ShaderStageSerializer.Stage(
                ShaderCacheIO.toHeap(spirv), reflection, bindings, Set.of(), Map.of(), source));
            final var stage = ShaderStageSerializer.decode(bytes);
            assertNotNull(stage);
            assertArrayEquals(ShaderCacheIO.toHeap(spirv), stage.spirv());
            assertArrayEquals(new int[]{15}, stage.bindingMap().roSsboGlSlots());
            program.vertex.spirv = ShaderCacheIO.toNative(stage.spirv());
            program.attribLocationBindings.put("basis", 0);
            program.attribLocationBindings.put("position", 2);
            ProgramLinker.applyAttribLocationsAndInputMask(program, stage.reflection());
            ProgramLinker.applyUboMembers(program, stage.reflection(), ShaderType.VERTEX);
            ProgramLinker.applyBlockMembers(program, stage.reflection());
            program.buildUniformSlotArrays();

            assertEquals(4, program.resolvedAttribLocations.getInt("basis"));
            assertEquals(2, program.resolvedAttribLocations.getInt("position"));
            assertEquals(5, Integer.bitCount(program.vertexInputMask));
            for (int slot = 4; slot < 8; slot++) assertEquals("basis", program.vertexInputName[slot]);
            final int shift = program.nameToLocation.getInt("shift");
            assertNotNull(program.blockInfoBySlot[PerFrameBlockInjector.BLOCK_PER_FRAME][shift]);
            final int weights = program.nameToLocation.getInt("weights");
            assertEquals(16, program.vsInfoBySlot[weights + 1].offset());
        } finally {
            if (program.vertex.spirv != null) memFree(program.vertex.spirv);
            memFree(spirv);
        }
    }
}
