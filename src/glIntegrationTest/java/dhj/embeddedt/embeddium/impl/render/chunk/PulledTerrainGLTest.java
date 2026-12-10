package dhj.embeddedt.embeddium.impl.render.chunk;

import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import dhj.embeddedt.embeddium.impl.gl.arena.staging.FallbackStagingBuffer;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlBufferUsage;
import dhj.embeddedt.embeddium.impl.gl.buffer.GlMutableBuffer;
import dhj.embeddedt.embeddium.impl.gl.device.RenderDevice;
import dhj.embeddedt.embeddium.impl.gl.shader.GlProgram;
import dhj.embeddedt.embeddium.impl.gl.shader.GlShader;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderType;
import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.region.RenderRegion;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.ChunkShaderOptions;
import dhj.embeddedt.embeddium.impl.render.chunk.shader.TerrainVertexBufferBinding;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.TerrainRenderPass;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.Material;
import dhj.embeddedt.embeddium.impl.render.chunk.terrain.material.parameters.AlphaCutoffParameter;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.impl.QuadRelativeChunkVertex;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class PulledTerrainGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void readsTheSecondQuadThroughABufferTexture() {
        assumeTrue(GL.getCapabilities().OpenGL33);
        drawSecondQuad(VertexFetchMode.PULLED);
    }

    @Test
    void readsTheSecondQuadThroughShaderStorage() {
        assumeTrue(GL.getCapabilities().OpenGL43);
        assumeTrue(VertexFetchMode.select(QuadRelativeChunkVertex.LAYOUT) == VertexFetchMode.PULLED_STORAGE);
        drawSecondQuad(VertexFetchMode.PULLED_STORAGE);
    }

    private static void drawSecondQuad(VertexFetchMode mode) {
        var device = RenderDevice.INSTANCE;
        device.makeActive();
        try (var commands = device.createCommandList()) {
            var type = new QuadRelativeChunkVertex();
            var pass = TerrainRenderPass.builder().name("pulled_quad").vertexType(type)
                    .primitiveType(QuadPrimitiveType.TRIANGULATED).hasNoLightmap(true).build();
            var constants = new ChunkShaderOptions(List.of(), pass).constants();
            var program = createProgram(mode, constants, type);
            int stride = pass.bytesPerPrimitive();
            var stagingBuffer = new FallbackStagingBuffer(commands);
            var resources = new RenderRegion.DeviceResources(commands, stagingBuffer, stride);
            int vao = GL30.glGenVertexArrays();
            int indices = GL15.glGenBuffers();
            try {
                var data = BufferUtils.createByteBuffer(2 * stride);
                var encoder = type.createEncoder();
                var material = new Material(pass, AlphaCutoffParameter.ZERO, false);
                long address = LWJGL.memAddress(data);
                encoder.writePrimitive(address, material, quad(0xFF0000FF), 0);
                encoder.writePrimitive(address + stride, material, quad(0xFF00FF00), 0);
                commands.uploadData((GlMutableBuffer) resources.getVertexBuffer(), data, GlBufferUsage.STATIC_DRAW);

                GL30.glBindVertexArray(vao);
                GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
                GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[] { 0, 1, 2, 2, 3, 0 }, GL15.GL_STATIC_DRAW);
                program.bind();
                float[] identity = new Matrix4f().get(new float[16]);
                GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program.handle(), "u_ModelViewMatrix"), false, identity);
                GL20.glUniformMatrix4fv(GL20.glGetUniformLocation(program.handle(), "u_ProjectionMatrix"), false, identity);
                if (mode == VertexFetchMode.PULLED) {
                    GL20.glUniform1i(GL20.glGetUniformLocation(program.handle(), VertexFetchGenerator.VERTEX_DATA_SAMPLER), 2);
                }
                GL11.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
                GL11.glClearColor(0, 0, 0, 1);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                try (var binding = new TerrainVertexBufferBinding(mode, device, 2)) {
                    binding.bind(resources);
                    GL32.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, 4);
                }
                var pixel = BufferUtils.createByteBuffer(4);
                GL11.glReadPixels(WINDOW_WIDTH / 2, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
                assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
                assertEquals(0, Byte.toUnsignedInt(pixel.get(0)));
                assertEquals(255, Byte.toUnsignedInt(pixel.get(1)));
                assertEquals(0, Byte.toUnsignedInt(pixel.get(2)));
            } finally {
                program.unbind();
                program.delete();
                GL30.glBindVertexArray(0);
                GL30.glDeleteVertexArrays(vao);
                GL15.glDeleteBuffers(indices);
                resources.delete(commands);
                stagingBuffer.delete(commands);
            }
        } finally {
            device.makeInactive();
        }
    }

    private static GlProgram<Void> createProgram(VertexFetchMode mode, ShaderConstants constants, QuadRelativeChunkVertex type) {
        var sources = VertexFetchGenerator.sources(type.getLayout(), 4, mode, false);
        var vertex = ShaderLoader.loadShader(ShaderType.VERTEX, "actinium:blocks/block_layer_opaque.vsh", constants, sources,
                VertexFetchGenerator.requiredExtensions(mode));
        var fragment = new GlShader(ShaderType.FRAGMENT, "pulled_quad.fsh", """
                #version 330 core
                in vec4 v_Color;
                out vec4 fragColor;
                void main() { fragColor = v_Color; }
                """);
        try {
            return GlProgram.builder("pulled_quad").attachShader(vertex).attachShader(fragment).link(context -> null);
        } finally {
            vertex.delete();
            fragment.delete();
        }
    }

    private static ChunkVertexEncoder.Vertex[] quad(int color) {
        var vertices = ChunkVertexEncoder.Vertex.uninitializedQuad();
        vertices[0].x = vertices[3].x = -0.75f;
        vertices[1].x = vertices[2].x = 0.75f;
        vertices[0].y = vertices[1].y = -0.75f;
        vertices[2].y = vertices[3].y = 0.75f;
        for (var vertex : vertices) {
            vertex.color = color;
        }
        return vertices;
    }
}
