package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderParser;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.shaderc.Shaderc;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

class TerrainFadeUniformTest {
    @Test
    void fitsEverySectionInTheVertexUniformRange() {
        var pass = TerrainRenderPass.builder().name("solid").vertexType(ChunkMeshFormats.COMPACT)
            .primitiveType(QuadPrimitiveType.TRIANGULATED).chunkFadeInDurationMs(500).build();
        var options = new ChunkShaderOptions(List.of(ChunkFogMode.SMOOTH), pass);
        String source = ShaderParser.parseShader(ShaderLoader.getShaderSource("actinium:blocks/block_layer_opaque.vsh"),
            path -> VertexFetchGenerator.IMPORT_NAME.equals(path) ? "" : ShaderLoader.getShaderSource(path),
            options.constants());
        var vertex = ShaderManager.applyPrewarmTransformsFull(source, GL20.GL_VERTEX_SHADER, null, null);
        var result = SpirvCompiler.compile(vertex.source(), Shaderc.shaderc_vertex_shader, "terrain-fade",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(result.spirv(), result::error);
        try {
            ShaderManager.remapSpirvForSDLGPU(result.spirv(), GL20.GL_VERTEX_SHADER);
            var stage = ShaderManager.reflectStage(result.spirv(), true);
            var fade = stage.uboMembers().stream().filter(member -> member.name().equals("celeritas_ChunkFade"))
                .findFirst().orElseThrow();
            assertEquals(RenderRegion.REGION_SIZE, fade.arrayLen() * fade.vectorSize());
            int limit = SDLGPURenderBackend.deviceLimit(GL20.GL_MAX_VERTEX_UNIFORM_COMPONENTS) * Float.BYTES;
            assertTrue(stage.uboSize() <= limit,
                () -> "Terrain vertex uniforms require " + stage.uboSize() + " bytes, SDL exposes " + limit);
        } finally {
            memFree(result.spirv());
        }
    }
}
