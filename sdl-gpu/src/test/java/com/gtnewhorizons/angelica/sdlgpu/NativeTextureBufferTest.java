package com.gtnewhorizons.angelica.sdlgpu;

import dhj.embeddedt.embeddium.impl.render.chunk.compile.sorting.QuadPrimitiveType;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkMeshFormats;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchGenerator;
import dhj.embeddedt.embeddium.impl.render.chunk.vertex.format.VertexFetchMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL40;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lwjgl.opengl.GL31.GL_TEXTURE_BUFFER;

class NativeTextureBufferTest extends MipSamplingFixture {
    @Test
    void pulledTerrainUsesBaseVertexAndTheCurrentGeometryPage() {
        assumeTrue(SDLGPUGate.device().isVulkan());
        var layout = ChunkMeshFormats.QUAD_RELATIVE.getLayout();
        var mode = VertexFetchMode.select(layout);
        assertEquals(VertexFetchMode.PULLED, mode);
        colorTarget();
        int program = backend.createProgram();
        String fetch = VertexFetchGenerator.generate(layout, 4, mode, false);
        attach(program, GL20.GL_VERTEX_SHADER, "#version 430 core\n" + fetch + """
            flat out vec4 tint;
            void main() {
                _vert_fetch();
                float left = float(a_QuadData.x >> 24u) - 1.0;
                float x = _vert_corner == 1 || _vert_corner == 2 ? left + 1.0 : left;
                gl_Position = vec4(x, _vert_corner >= 2 ? 1.0 : -1.0, 0.0, 1.0);
                tint = a_Color;
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            flat in vec4 tint;
            layout(location=0) out vec4 color;
            void main() { color = tint; }
            """);
        use(program);
        int unit = VertexFetchGenerator.VERTEX_DATA_TEXTURE_UNIT;
        backend.uniform1i(backend.getUniformLocation(program, VertexFetchGenerator.VERTEX_DATA_SAMPLER), unit);
        int vao = backend.genVertexArrays();
        int indices = backend.genBuffers();
        int commands = backend.genBuffers();
        int[] pages = {backend.genBuffers(), backend.genBuffers()};
        int[] textures = {backend.genTextures(), backend.genTextures()};
        try {
            backend.bindVertexArray(vao);
            backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
            backend.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[]{0, 1, 2, 2, 3, 0}, GL15.GL_STATIC_DRAW);
            backend.bindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
            backend.bufferData(GL40.GL_DRAW_INDIRECT_BUFFER, new int[]{6, 1, 0, 4, 0}, GL15.GL_STATIC_DRAW);

            // Only the second quad carries color. Its section index selects the target pixel.
            int stride = layout.bytesPerPrimitive(QuadPrimitiveType.TRIANGULATED);
            int colors = stride + layout.header().format().getStride() + layout.vertex().getAttribute("a_Color").getPointer();
            backend.activeTexture(GL13.GL_TEXTURE0 + unit);
            for (int page = 0; page < pages.length; page++) {
                var data = BufferUtils.createByteBuffer(2 * stride);
                data.putInt(stride, page << 24);
                for (int i = 0; i < 4; i++) {
                    data.putInt(colors + i * layout.vertex().getStride(), page == 0 ? 0xff0000ff : 0xff00ff00);
                }
                backend.bindBuffer(GL15.GL_ARRAY_BUFFER, pages[page]);
                backend.bufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW);
                backend.bindTexture(GL_TEXTURE_BUFFER, textures[page]);
                backend.texBuffer(GL_TEXTURE_BUFFER, GL30.GL_R32UI, pages[page]);
            }
            backend.bindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            backend.clearColor(0, 0, 0, 0);
            backend.clear(GL11.GL_COLOR_BUFFER_BIT);
            for (int texture : textures) {
                backend.activeTexture(GL13.GL_TEXTURE0 + unit);
                backend.bindTexture(GL_TEXTURE_BUFFER, texture);
                backend.activeTexture(GL13.GL_TEXTURE0);
                backend.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 0, 1, 0);
            }
            var pixels = BufferUtils.createFloatBuffer(8);
            backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
            float[] actual = new float[8];
            pixels.rewind().get(actual);
            assertArrayEquals(new float[]{1, 0, 0, 1, 0, 1, 0, 1}, actual);
        } finally {
            backend.activeTexture(GL13.GL_TEXTURE0);
            for (int texture : textures) backend.deleteTextures(texture);
            for (int page : pages) backend.deleteBuffers(page);
            backend.deleteBuffers(commands);
            backend.deleteBuffers(indices);
            backend.deleteVertexArrays(vao);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void modelTableFollowsPartialWritesAndStoreReplacement(Stage stage) {
        colorTarget();
        int program = sampledProgram(stage, "uniform usamplerBuffer uModelQuadTable;",
            "vec4(texelFetch(uModelQuadTable, 1).xyz, textureSize(uModelQuadTable))");
        int location = backend.getUniformLocation(program, "uModelQuadTable");
        assertTrue(location >= 0);
        backend.uniform1i(location, 5);
        int buffer = backend.genBuffers();
        int texture = backend.genTextures();
        try {
            backend.bindBuffer(GL_TEXTURE_BUFFER, buffer);
            backend.bufferData(GL_TEXTURE_BUFFER, 32L, GL15.GL_STATIC_DRAW);
            backend.bindBuffer(GL_TEXTURE_BUFFER, 0);
            backend.activeTexture(GL13.GL_TEXTURE5);
            backend.bindTexture(GL_TEXTURE_BUFFER, texture);
            backend.texBuffer(GL_TEXTURE_BUFFER, GL30.GL_RGBA32UI, buffer);
            assertEquals(texture, backend.getInteger(GL31.GL_TEXTURE_BINDING_BUFFER));
            backend.activeTexture(GL13.GL_TEXTURE0);
            backend.bindBuffer(GL_TEXTURE_BUFFER, buffer);
            backend.bufferSubData(GL_TEXTURE_BUFFER, 16, BufferUtils.createByteBuffer(16).putInt(11).putInt(23).putInt(5).putInt(1).flip());
            assertSample(stage, 11, 23, 5, 2);
            backend.bufferSubData(GL_TEXTURE_BUFFER, 20, BufferUtils.createByteBuffer(4).putInt(42).flip());
            assertSample(stage, 11, 42, 5, 2);
            backend.bufferData(GL_TEXTURE_BUFFER, new int[]{1,2,3,4,5,6,7,8,9,10,11,12}, GL15.GL_DYNAMIC_DRAW);
            assertSample(stage, 5, 6, 7, 3);
        } finally {
            backend.activeTexture(GL13.GL_TEXTURE0);
            backend.deleteBuffers(buffer);
            backend.deleteTextures(texture);
        }
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void packedAndSignedTexelsUseIndependentViews(Stage stage) {
        images(GL30.GL_R32F);
        sampledProgram(stage, "uniform samplerBuffer colors; layout(binding=1) uniform isamplerBuffer offsets; uniform sampler2D atlas;",
            "vec4(texelFetch(colors, 0).rg, texelFetch(offsets, 0).b, texelFetch(atlas, ivec2(0), 0).r)");
        int buffer = backend.genBuffers();
        int colors = backend.genTextures();
        int offsets = backend.genTextures();
        try {
            backend.bindBuffer(GL_TEXTURE_BUFFER, buffer);
            backend.bufferData(GL_TEXTURE_BUFFER, new int[]{0x01fe8040}, GL15.GL_STATIC_DRAW);
            backend.bindTexture(GL_TEXTURE_BUFFER, colors);
            backend.texBuffer(GL_TEXTURE_BUFFER, GL11.GL_RGBA8, buffer);
            backend.activeTexture(GL13.GL_TEXTURE1);
            backend.bindTexture(GL_TEXTURE_BUFFER, offsets);
            backend.texBuffer(GL_TEXTURE_BUFFER, GL30.GL_RGBA8I, buffer);
            backend.activeTexture(GL13.GL_TEXTURE0);
            assertSample(stage, 64f / 255, 128f / 255, -2, .875f);
        } finally {
            backend.activeTexture(GL13.GL_TEXTURE0);
            backend.deleteTextures(colors);
            backend.deleteTextures(offsets);
            backend.deleteBuffers(buffer);
        }
    }
}
