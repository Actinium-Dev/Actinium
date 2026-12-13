package dhj.embeddedt.embeddium.impl.render.chunk;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.states.PixelStoreState;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.gl.shader.GlShader;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderType;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.fog.FogService;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkFogMode;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderComponent;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderEnvironment;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.DefaultChunkShaderInterface;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling.AtlasEdgeMask;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.sampling.TerrainSampling;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class TerrainSamplingGLTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void compilesRgssAndCutoutTerrainPrograms(boolean anisotropic) {
        AtlasEdgeMask mask = AtlasEdgeMask.create(64, 32, 4, new int[] { 0, 0, 32, 16, 32, 0, 16, 16 });
        TerrainSampling sampling = new TerrainSampling.EdgeMasked(mask, anisotropic);
        var rgssPass = TerrainRenderPass.builder()
                .name("rgss")
                .vertexType(ChunkMeshFormats.VANILLA_LIKE)
                .primitiveType(QuadPrimitiveType.TRIANGULATED)
                .fragmentDiscard(false)
                .build();
        var cutoutPass = TerrainRenderPass.builder()
                .name("rgss_cutout")
                .vertexType(ChunkMeshFormats.VANILLA_LIKE)
                .primitiveType(QuadPrimitiveType.TRIANGULATED)
                .fragmentDiscard(true)
                .build();

        try {
            assertCompiles(rgssPass, sampling);
            assertCompiles(cutoutPass, sampling);
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            sampling.delete();
        }
    }

    @Test
    void atlasMaskUploadRestoresPixelUnpackState() {
        var original = GLStateManager.getPixelUnpackState();
        int activeUnit = GLStateManager.getActiveTextureUnit();
        int previousTexture = GLStateManager.getTextures().getTextureUnitBindings(activeUnit).getBinding();
        AtlasEdgeMask mask = Objects.requireNonNull(
                AtlasEdgeMask.create(32, 16, 2, new int[] { 0, 0, 16, 8 }));
        var testState = new PixelStoreState(8, 17, 2, 1,
                original.imageHeight(), original.skipImages(), original.swapBytes(), original.lsbFirst());

        try {
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, mask.handle());
            GLStateManager.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, testState.alignment());
            GLStateManager.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, testState.rowLength());
            GLStateManager.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, testState.skipRows());
            GLStateManager.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, testState.skipPixels());
            mask.upload();

            assertEquals(testState, GLStateManager.getPixelUnpackState());
            assertEquals(testState.alignment(), GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT));
            assertEquals(testState.rowLength(), GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH));
            assertEquals(testState.skipRows(), GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS));
            assertEquals(testState.skipPixels(), GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            GLStateManager.restorePixelUnpackState(testState);
            GLStateManager.glBindTexture(GL11.GL_TEXTURE_2D, previousTexture);
            GLStateManager.glActiveTexture(GL13.GL_TEXTURE0 + activeUnit);
            mask.delete();
        }
    }

    private static void assertCompiles(TerrainRenderPass pass, TerrainSampling sampling) {
        var options = new ChunkShaderOptions(List.of(ChunkFogMode.NONE), pass, sampling);
        var mode = pass.vertexFetchMode();
        Map<String, String> sources = mode.isPulled()
                ? VertexFetchGenerator.sources(pass.vertexType().getLayout(), 4, mode, false)
                : Map.of(VertexFetchGenerator.IMPORT_NAME, "");
        var vertex = ShaderLoader.loadShader(ShaderType.VERTEX, "actinium:blocks/block_layer_opaque.vsh",
                options.constants(), sources, VertexFetchGenerator.requiredExtensions(mode));
        var fragment = ShaderLoader.loadShader(ShaderType.FRAGMENT, "actinium:blocks/block_layer_opaque.fsh",
                options.constants());
        try {
            var builder = GlProgram.builder("terrain_sampling_test").attachShader(vertex).attachShader(fragment);
            int index = 0;
            for (var attribute : pass.vertexType().getVertexFormat().getAttributes()) {
                builder.bindAttribute(attribute.getName(), index++);
            }
            var program = builder.link(context -> new DefaultChunkShaderInterface(context, options,
                    new ChunkShaderEnvironment(new TestFog())));
            try {
                assertNotEquals(0, program.handle());
            } finally {
                program.delete();
            }
        } finally {
            vertex.delete();
            fragment.delete();
        }
    }

    private static final class TestFog implements FogService {
        @Override public float getFogEnd() { return 32.0f; }
        @Override public float getFogStart() { return 16.0f; }
        @Override public float getFogDensity() { return 0.0f; }
        @Override public int getFogShapeIndex() { return FOG_SHAPE_SPHERICAL; }
        @Override public float getFogCutoff() { return getFogEnd(); }
        @Override public float[] getFogColor() { return new float[] { 0, 0, 1, 1 }; }
        @Override public ChunkShaderComponent.Factory<?> getFogMode() {
            return ChunkFogMode.NONE;
        }
    }

}
