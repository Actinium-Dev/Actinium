package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizons.angelica.glsm.shader.ShaderCacheIO;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.spirv.link.ProgramLinker;
import com.gtnewhorizons.angelica.spirv.prewarm.PrewarmCache.Stage;
import com.gtnewhorizons.angelica.spirv.reflect.SpirvReflector;
import com.gtnewhorizons.angelica.spirv.transform.PerFrameBlockInjector;
import com.gtnewhorizons.angelica.spirv.transform.UscaledRetype.Attrib;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;
import static com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager.STAGE_STORE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SdlStageStoreTest {
    @BeforeEach
    void open(@TempDir Path directory) {
        ShaderDiskCache.configure(directory, "sdl-store");
    }

    @AfterEach
    void close() {
        ShaderDiskCache.resetForTesting();
    }

    @Test
    void cachedVertexStagePreservesExplicitMatrixSlotsAndBlockLayout() {
        final String source = """
            #version 460 core
            layout(location = 4) in mat2 basis[2];
            in vec2 position;
            in vec2 unused;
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
            final var attrib = new Attrib("position", 2, 2, 2, true);
            final var key = STAGE_STORE.variantKey(source, List.of(attrib), false);
            STAGE_STORE.save(key, new Stage<>(ShaderCacheIO.toHeap(spirv), reflection, bindings, Set.of(), Map.of(), source));
            final var unsigned = new Attrib("position", 2, 2, 2, false);
            assertNull(STAGE_STORE.loadVariant(STAGE_STORE.variantKey(source, List.of(unsigned), false)));
            final var stage = STAGE_STORE.loadVariant(key);
            assertNotNull(stage);
            assertArrayEquals(ShaderCacheIO.toHeap(spirv), stage.spirv());
            assertArrayEquals(new int[]{15}, stage.bindingMap().roSsboGlSlots());
            assertEquals(reflection.inputs(), stage.reflection().inputs());
            assertTrue(stage.reflection().inputs().stream().anyMatch(input -> input.name().equals("unused") && !input.active()));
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

    @Test
    void fragmentStagePreservesSamplerNamesStorageSlotsAndVaryings() {
        final String source = """
            #version 460 core
            layout(binding = 0) uniform sampler2D diffuse;
            layout(binding = 1) uniform sampler separateSampler;
            layout(binding = 2) uniform texture2D separateTexture;
            layout(binding = 3, rgba8) readonly uniform image2D inputImage;
            layout(binding = 4, rgba8) writeonly uniform image2D outputImage;
            layout(std430, binding = 5) readonly buffer Data { vec4 tint; };
            layout(location = 0) flat in vec2 uv;
            layout(location = 1) out vec4 color;
            void main() {
                color = texture(diffuse, uv) + texture(sampler2D(separateTexture, separateSampler), uv);
                imageStore(outputImage, ivec2(0), imageLoad(inputImage, ivec2(0)) * tint);
            }
            """;
        final var result = SpirvCompiler.compile(source, Shaderc.shaderc_fragment_shader, "cached_fragment",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        final var spirv = result.spirv();
        assertNotNull(spirv, result.error());
        try {
            final int type = GL20.GL_FRAGMENT_SHADER;
            final var bindings = ShaderManager.remapSpirvForSDLGPU(spirv, type);
            final var reflection = ShaderManager.reflectStage(spirv, false);
            final var key = STAGE_STORE.prewarmKey(source, type, null, null, false);
            STAGE_STORE.save(key, new Stage<>(ShaderCacheIO.toHeap(spirv), reflection, bindings, Set.of(), Map.of(), source));
            final var stage = STAGE_STORE.load(key, type);
            assertNotNull(stage);
            assertArrayEquals(ShaderCacheIO.toHeap(spirv), stage.spirv());
            assertEquals(source, stage.source());
            assertArrayEquals(new int[]{2, 3}, stage.bindingMap().roStorageTextureGlSlots());
            assertArrayEquals(new int[]{4}, stage.bindingMap().rwStorageTextureGlSlots());
            assertArrayEquals(new int[]{5}, stage.bindingMap().roSsboGlSlots());
            assertEquals(List.of("diffuse"), stage.reflection().samplerNames());
            assertEquals(List.of("separateSampler"), stage.reflection().extraUniformNames());
            assertEquals(reflection.storageImageNames(), stage.reflection().storageImageNames());
            assertEquals(reflection.counts(), stage.reflection().counts());
            assertEquals(reflection.inputs(), stage.reflection().inputs());
            assertEquals(reflection.outputs(), stage.reflection().outputs());
            assertTrue(stage.reflection().hasFlatInputs());
            assertEquals(1, stage.reflection().maxOutputLocation());
        } finally {
            memFree(spirv);
        }
    }
}
