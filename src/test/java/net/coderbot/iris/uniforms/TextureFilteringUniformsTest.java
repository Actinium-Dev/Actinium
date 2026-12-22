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

class TextureFilteringUniformsTest {
    @Test
    void followsPublishedTerrainSamplerAfterRendererRebuild() {
        if (Launch.blackboard == null) {
            Launch.blackboard = new HashMap<>();
            Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
        }
        var inputs = new CustomUniformFixedInputUniformsHolder.Builder();
        CommonUniforms.addTextureFilteringUniforms(inputs);
        var uniforms = inputs.build();
        var previous = ShaderProviderHolder.getProvider();
        var provider = new IrisCeleritasShaderProvider();
        ShaderProviderHolder.setProvider(provider);
        try {
            assertSampling(uniforms, 0, 0);
            int terrainAnisotropy = 8;
            provider.setRenderPassConfiguration(configurationWithAnisotropy(terrainAnisotropy));
            assertSampling(uniforms, terrainAnisotropy, 2);
            provider.setRenderPassConfiguration(configurationWithAnisotropy(1));
            assertSampling(uniforms, 0, 0);
        } finally {
            ShaderProviderHolder.setProvider(previous);
        }
    }

    private static RenderPassConfiguration<?> configurationWithAnisotropy(int anisotropy) {
        TerrainRenderPass pass = TerrainRenderPass.builder().name("test-atlas")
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
