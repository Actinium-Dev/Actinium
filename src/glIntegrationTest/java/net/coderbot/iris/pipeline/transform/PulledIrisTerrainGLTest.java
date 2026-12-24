package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import dhj.embeddedt.embeddium.api.shader.vertex.BlockRenderContext;
import dhj.embeddedt.embeddium.api.shader.vertex.ContextAwareChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.FallbackStagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBufferUsage;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlMutableBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.gl.shader.GlShader;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderType;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.TerrainVertexBufferBinding;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import net.coderbot.iris.celeritas.vertices.QuadRelativeIrisVertexType;
import net.coderbot.iris.celeritas.vertices.TerrainVertexFormatRequirements;
import net.coderbot.iris.gl.program.ProgramSamplers;
import net.coderbot.iris.gl.texture.TextureType;
import net.coderbot.iris.samplers.IrisSamplers;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;

import java.util.List;

import static com.mitchej123.lwjgl.LWJGLServiceProvider.LWJGL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PulledIrisTerrainGLTest extends GLStateManagerIntegrationFixture {
    @ParameterizedTest
    @EnumSource(value = VertexFetchMode.class, names = {"PULLED", "PULLED_STORAGE"})
    void readsIrisInputsBeforeEvaluatingGlobalInitializers(VertexFetchMode mode) {
        assumeTrue(GL.getCapabilities().OpenGL33 && VertexFetchMode.isPullingSupported());
        if (mode == VertexFetchMode.PULLED_STORAGE) assumeTrue(GL.getCapabilities().OpenGL43);
        int previousGlslVersion = TransformTestSupport.pinGlslVersion(330);
        try {
            draw(mode);
        } finally {
            TransformTestSupport.restoreGlslVersion(previousGlslVersion);
        }
    }

    private static void draw(VertexFetchMode mode) {
        var source = TransformPatcher.patchCeleritasTerrain("""
                #version 120
                attribute vec4 mc_Entity;
                attribute vec3 mc_midTexCoord;
                attribute vec3 at_midBlock;
                varying vec3 result;
                float material = mc_Entity.x;
                vec2 midpoint = gl_MultiTexCoord3.xy;
                void main() {
                    gl_Position = gl_Vertex;
                    result = vec3(material == 65000.0 && mc_Entity.y == 1.0 ? 1.0 : 0.0,
                            midpoint.x, at_midBlock.y / 128.0 + 0.5
                                + (gl_TextureMatrix[2] * gl_MultiTexCoord5).z);
                }
                """, null, """
                #version 120
                varying vec3 result;
                uniform sampler2D customTerrainTexture;
                void main() {
                    float sampled = texture2D(customTerrainTexture, vec2(0.0)).r;
                    gl_FragColor = vec4(result, 0.5 + 0.5 * sampled);
                }
                """);
        String vertex = source.get(PatchShaderType.VERTEX);
        var type = new QuadRelativeIrisVertexType(TerrainVertexFormatRequirements.analyze(List.of(vertex)));
        var pass = TerrainRenderPass.builder().name("iris_pulled_quad").vertexType(type)
                .primitiveType(QuadPrimitiveType.TRIANGULATED).build();
        String pulled = ShaderTransformer.useTerrainVertexPulling(vertex, type, pass.primitiveType(), mode);
        var device = RenderDevice.INSTANCE;
        device.makeActive();
        try (var commands = device.createCommandList()) {
            var program = compileProgram(pulled, source.get(PatchShaderType.FRAGMENT));
            var staging = new FallbackStagingBuffer(commands);
            var resources = new RenderRegion.DeviceResources(commands, staging, pass.bytesPerPrimitive());
            int vao = GL30.glGenVertexArrays();
            int indices = GL15.glGenBuffers();
            try {
                var data = BufferUtils.createByteBuffer(2 * pass.bytesPerPrimitive());
                var encoder = (ContextAwareChunkVertexEncoder) type.createEncoder();
                var material = new Material(pass, AlphaCutoffParameter.ZERO, false);
                var context = new BlockRenderContext();
                context.set(0, 0, 0, 5, (short) 0, (byte) 0);
                encoder.prepareToRenderVanilla(context);
                encoder.writePrimitive(LWJGL.memAddress(data), material, quad(0.0f), 0);
                context.set(0, 0, 0, 65000, (short) 1, (byte) 0);
                encoder.writePrimitive(LWJGL.memAddress(data) + pass.bytesPerPrimitive(), material, quad(0.25f), 0);
                encoder.finishRenderingBlock();
                commands.uploadData((GlMutableBuffer) resources.getVertexBuffer(), data, GlBufferUsage.STATIC_DRAW);

                GL30.glBindVertexArray(vao);
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[] {0, 1, 2, 2, 3, 0}, GL15.GL_STATIC_DRAW);
                program.bind();
                int lightmapMatrix = GL20.glGetUniformLocation(program.handle(), "iris_LightmapTextureMatrix");
                assertTrue(lightmapMatrix >= 0);
                GL20.glUniformMatrix4fv(lightmapMatrix, false, new float[] {
                    1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0.125f, 1
                });
                var samplerBuilder = ProgramSamplers.terrainBuilder(program.handle(), IrisSamplers.WORLD_RESERVED_TEXTURE_UNITS);
                assertTrue(samplerBuilder.addDynamicSampler(TextureType.TEXTURE_2D, () -> 0, "customTerrainTexture"));
                samplerBuilder.build().update();
                int vertexDataUnit = VertexFetchGenerator.VERTEX_DATA_TEXTURE_UNIT;
                int customLocation = GL20.glGetUniformLocation(program.handle(), "customTerrainTexture");
                assertEquals(mode == VertexFetchMode.PULLED ? vertexDataUnit + 1 : vertexDataUnit,
                        GL20.glGetUniformi(program.handle(), customLocation));
                GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
                GL11.glClearColor(0, 0, 0, 1);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                try (var binding = new TerrainVertexBufferBinding(mode, device, vertexDataUnit)) {
                    binding.bind(resources);
                    GL32.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, 4);
                }
                var pixel = BufferUtils.createByteBuffer(4);
                GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                assertEquals(255, Byte.toUnsignedInt(pixel.get(0)));
                assertEquals(64, Byte.toUnsignedInt(pixel.get(1)), 1);
                assertEquals(223, Byte.toUnsignedInt(pixel.get(2)), 2);
            } finally {
                ProgramSamplers.clearActiveSamplers();
                program.unbind();
                program.delete();
                GL30.glBindVertexArray(0);
                GL30.glDeleteVertexArrays(vao);
                GL15.glDeleteBuffers(indices);
                resources.delete(commands);
                staging.delete(commands);
            }
        } finally {
            device.makeInactive();
        }
    }

    private static GlProgram<Void> compileProgram(String vertex, String fragment) {
        var vertexShader = new GlShader(ShaderType.VERTEX, "iris_pulled_quad.vsh", vertex);
        try {
            var fragmentShader = new GlShader(ShaderType.FRAGMENT, "iris_pulled_quad.fsh", fragment);
            try {
                return GlProgram.builder("iris_pulled_quad").attachShader(vertexShader).attachShader(fragmentShader).link(context -> null);
            } finally {
                fragmentShader.delete();
            }
        } finally {
            vertexShader.delete();
        }
    }

    private static ChunkVertexEncoder.Vertex[] quad(float u) {
        var vertices = ChunkVertexEncoder.Vertex.uninitializedQuad();
        vertices[0].x = vertices[3].x = -0.75f;
        vertices[1].x = vertices[2].x = 0.75f;
        vertices[0].y = vertices[1].y = -0.75f;
        vertices[2].y = vertices[3].y = 0.75f;
        for (var vertex : vertices) vertex.u = u;
        return vertices;
    }
}
