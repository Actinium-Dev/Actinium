package net.coderbot.iris.uniforms;

import dhj.embeddedt.embeddium.api.shader.ShaderProviderHolder;
import dhj.embeddedt.embeddium.impl.render.chunk.RenderPassConfiguration;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.celeritas.IrisCeleritasShaderProvider;
import net.coderbot.iris.uniforms.custom.CustomUniformFixedInputUniformsHolder;
import net.minecraft.launchwrapper.Launch;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextureFilteringUniformsTest {
    @Test
    void followsTerrainSamplingAndFadeAfterRendererRebuild() {
        if (Launch.blackboard == null) {
            Launch.blackboard = new HashMap<>();
            Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
        }
        var inputs = new CustomUniformFixedInputUniformsHolder.Builder();
        CommonUniforms.addTerrainUniforms(inputs);
        var uniforms = inputs.build();
        var previous = ShaderProviderHolder.getProvider();
        var provider = new IrisCeleritasShaderProvider();
        ShaderProviderHolder.setProvider(provider);
        try {
            assertSampling(uniforms, 0, 0);
            int terrainAnisotropy = 8;
            provider.setRenderPassConfiguration(configuration(terrainAnisotropy, 500));
            assertSampling(uniforms, terrainAnisotropy, 2);
            FunctionReturn result = new FunctionReturn();
            uniforms.getUniform("chunkFadeTimeInv").writeTo(result);
            assertEquals(0.25f, 125 * result.floatReturn);

            provider.setRenderPassConfiguration(configuration(1, 0));
            assertSampling(uniforms, 0, 0);
            uniforms.getUniform("chunkFadeTimeInv").writeTo(result);
            assertTrue(result.floatReturn > 0 && Float.isInfinite(result.floatReturn));
        } finally {
            ShaderProviderHolder.setProvider(previous);
        }
    }

    private static RenderPassConfiguration<?> configuration(int anisotropy, int fadeMillis) {
        TerrainRenderPass pass = TerrainRenderPass.builder().name("test-atlas")
                .chunkFadeInDurationMs(fadeMillis)
                .vertexType(ChunkMeshFormats.COMPACT).primitiveType(QuadPrimitiveType.TRIANGULATED)
                .pipelineState(new TerrainRenderPass.PipelineState() {
                    @Override public void setup() { }
                    @Override public void clear() { }
                    @Override public int atlasAnisotropy() { return anisotropy; }
                }).build();
        Material solid = new Material(pass, AlphaCutoffParameter.ZERO, true);
        return new RenderPassConfiguration<>(Map.of(), Map.of(), solid, solid, solid);
    }

    private static void assertSampling(CustomUniformFixedInputUniformsHolder uniforms, int anisotropy, int mode) {
        uniforms.updateAll();
        FunctionReturn result = new FunctionReturn();
        uniforms.getUniform("anisotropicFiltering").writeTo(result);
        assertEquals(anisotropy, result.intReturn);
        uniforms.getUniform("textureFilteringMode").writeTo(result);
        assertEquals(mode, result.intReturn);
    }
}
