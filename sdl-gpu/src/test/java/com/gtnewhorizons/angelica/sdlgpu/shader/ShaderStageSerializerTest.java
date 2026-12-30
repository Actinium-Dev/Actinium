package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.reflect.StageReflection.UniformDeclaration;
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
    void cachedStageDistinguishesComparisonSamplersFromOrdinaryDepthReads() {
        String source = """
            #version 460 core
            layout(binding = 0) uniform sampler2D rawDepth[1];
            layout(binding = 1) uniform sampler2DShadow filteredDepth;
            layout(location = 0) out vec4 result;
            void main() {
                result = texture(rawDepth[0], vec2(0.5)) + texture(filteredDepth, vec3(0.5));
            }
            """;
        var result = SpirvCompiler.compile(source, Shaderc.shaderc_fragment_shader, "cached_shadow",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        var spirv = result.spirv();
        assertNotNull(spirv, result.error());
        try {
            var bindings = ShaderManager.remapSpirvForSDLGPU(spirv, GL20.GL_FRAGMENT_SHADER);
            var reflection = SpirvReflector.reflect(spirv, false, 0);
            var stage = new ShaderStageSerializer.Stage(ShaderCacheIO.toHeap(spirv), reflection, bindings, Set.of(), Map.of(), source);
            var cached = ShaderStageSerializer.decode(ShaderStageSerializer.encode(stage));
            assertNotNull(cached);
            assertEquals(Set.of("rawDepth", "filteredDepth"), Set.copyOf(cached.reflection().samplerNames()));
            assertEquals(Set.of(new UniformDeclaration("rawDepth", "sampler2D", false, true),
                new UniformDeclaration("filteredDepth", "sampler2DShadow", false, false)), Set.copyOf(cached.reflection().declarations()));
        } finally {
            memFree(spirv);
        }
    }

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
            assertArrayEquals(bindings.blocks(), stage.bindingMap().blocks());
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
