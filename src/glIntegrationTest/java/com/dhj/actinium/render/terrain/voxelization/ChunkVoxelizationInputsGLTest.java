package com.dhj.actinium.render.terrain.voxelization;

import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexAttribute;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexAttributeFormat;
import dhj.embeddedt.embeddium.impl.gl.attribute.GlVertexFormat;
import net.coderbot.iris.celeritas.TerrainMatrices;
import net.coderbot.iris.celeritas.vertices.ChunkVoxelizationLayout;
import net.coderbot.iris.celeritas.vertices.ExtendedChunkVertexType;
import net.coderbot.iris.pipeline.transform.PatchShaderType;
import net.coderbot.iris.pipeline.transform.RwImageStoreExtractor;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ChunkVoxelizationInputsGLTest extends GLStateManagerIntegrationFixture {
    @Test
    void computeReceivesBothCameraTransformsAndTheirInverses() {
        assumeTrue(GL.getCapabilities().OpenGL43);
        int program = link(GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x = 1) in;
            uniform mat4 iris_ModelViewMatrix, iris_ModelViewMatrixInverse;
            uniform mat4 iris_ProjectionMatrix, iris_ProjectionMatrixInverse;
            uniform mat3 iris_NormalMatrix;
            layout(std430, binding = 0) buffer Result { vec4 point; };
            void main() {
                point = iris_ProjectionMatrix * iris_ModelViewMatrix * vec4(1)
                    + iris_ModelViewMatrixInverse * iris_ProjectionMatrixInverse * vec4(1)
                    + vec4(iris_NormalMatrix[0], 0);
            }
            """);
        try {
            GLSMPrograms.glUseProgram(program);
            var matrices = new TerrainMatrices(program);
            var projection = new Matrix4f().perspective(1.1f, 1.5f, 0.1f, 512f);
            var model = new Matrix4f().rotateY(0.7f).translate(-3, 5, 2).scale(2, 3, 4);
            matrices.setProjection(projection);
            matrices.setModelView(model);
            assertMatrix(program, "iris_ProjectionMatrix", projection.get(new float[16]));
            assertMatrix(program, "iris_ModelViewMatrix", model.get(new float[16]));
            assertMatrix(program, "iris_ProjectionMatrixInverse", projection.invert().get(new float[16]));
            assertMatrix(program, "iris_NormalMatrix", new Matrix3f(model).normal().get(new float[9]));
            assertMatrix(program, "iris_ModelViewMatrixInverse", model.invert().get(new float[16]));
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL20.glDeleteProgram(program);
        }
    }

    private static void assertMatrix(int program, String name, float[] expected) {
        var actual = new float[expected.length];
        GL20.glGetUniformfv(program, GL20.glGetUniformLocation(program, name), actual);
        assertArrayEquals(expected, actual, 1e-5f, name);
    }

    @ParameterizedTest
    @CsvSource({"vec3,at_midBlock,false", "vec4,at_midBlock,false", "vec4,sampleValue,false",
        "vec3,at_midBlock,true", "vec4,at_midBlock,true", "vec4,sampleValue,true"})
    void computeFetchMatchesTheVertexStageAcrossLayouts(String type, String name, boolean macros) {
        assumeTrue(GL.getCapabilities().OpenGL43 && GL11.glGetInteger(GL43.GL_MAX_SHADER_STORAGE_BUFFER_BINDINGS)
            > RwImageStoreExtractor.VG_RANGES_SSBO_BINDING);
        String source = """
            #version 430 core
            %s
            in %s %s;
            layout(rgba32f, binding = 0) uniform image2D resultImage;
            void main() {
                %s;
                gl_Position = vec4(0, 0, 0, 1);
            }
            """.formatted(macros ? """
                #define STORE_VOXEL(value) imageStore(resultImage, ivec2(0), value)
                #if 0
                in mat4 unusedMatrix;
                #endif
                """ : "", type, name,
                (macros ? "STORE_VOXEL(" : "imageStore(resultImage, ivec2(0), ")
                    + (type.equals("vec3") ? "vec4(vec3(2.0) + " + name + " / 64, 1.0)" : name) + ")");
        var extracted = RwImageStoreExtractor.tryExtract(source, PatchShaderType.VERTEX, "shadow", RwImageStoreExtractor.RwExtractMode.CHUNK);
        int compute = link(GL43.GL_COMPUTE_SHADER, extracted.computeSource());
        ChunkVoxelizationLayout layout = new ChunkVoxelizationLayout(compute, extracted.computeSource());
        int vertex = link(GL20.GL_VERTEX_SHADER, source);
        int vao = GL30.glGenVertexArrays();
        int geometry = GL15.glGenBuffers();
        int ranges = GL15.glGenBuffers();
        int image = GL11.glGenTextures();
        try {
            GL30.glBindVertexArray(vao);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, image);
            GL42.glTexStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_RGBA32F, 1, 1);
            GL42.glBindImageTexture(0, image, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RGBA32F);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, ranges);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, new int[]{1, 0}, GL15.GL_STATIC_DRAW);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, RwImageStoreExtractor.VG_RANGES_SSBO_BINDING, ranges);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, RwImageStoreExtractor.VG_VBUF_SSBO_BINDING, geometry);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, geometry);
            int location = GL20.glGetAttribLocation(vertex, name);
            GL20.glEnableVertexAttribArray(location);
            GL11.glEnable(GL30.GL_RASTERIZER_DISCARD);
            GlVertexFormat full = new ExtendedChunkVertexType().getVertexFormat();
            int midBlock = full.getAttribute("at_midBlock").getPointer();
            for (GlVertexFormat format : new GlVertexFormat[]{
                GlVertexFormat.builder(full.getStride()).addElement(name, midBlock, GlVertexAttributeFormat.BYTE, 4, false, false).build(),
                GlVertexFormat.builder(19).addElement(name, 3, GlVertexAttributeFormat.BYTE, 4, true, false).build(),
                GlVertexFormat.builder(24).addElement(name, 2, GlVertexAttributeFormat.UNSIGNED_SHORT, 3, false, false).build()
            }) {
                GlVertexAttribute attr = format.getAttribute(name);
                ByteBuffer data = BufferUtils.createByteBuffer(format.getStride() * 2);
                int offset = format.getStride() + attr.getPointer();
                data.putInt(offset, 0x117f0480);
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW);
                GL20.glVertexAttribPointer(location, attr.getCount(), attr.getFormat().typeId(), attr.isNormalized(),
                    format.getStride(), attr.getPointer());
                GLSMPrograms.glUseProgram(vertex);
                GL11.glDrawArrays(GL11.GL_POINTS, 1, 1);
                float[] expected = readImage();
                float[] sentinel = {-1000, -1000, -1000, -1000};
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, sentinel);
                GLSMPrograms.glUseProgram(compute);
                layout.bind(format);
                GL20.glUniform1i(GL20.glGetUniformLocation(compute, "_vg_rangeCount"), 1);
                GL20.glUniform1i(GL20.glGetUniformLocation(compute, "_vg_vertexTotal"), 1);
                GL43.glDispatchCompute(1, 1, 1);
                assertArrayEquals(expected, readImage(), 1e-6f);
            }
        } finally {
            GLSMPrograms.glUseProgram(0);
            GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GL11.glDeleteTextures(image);
            GL15.glDeleteBuffers(ranges);
            GL15.glDeleteBuffers(geometry);
            GL30.glDeleteVertexArrays(vao);
            GL20.glDeleteProgram(compute);
            GL20.glDeleteProgram(vertex);
        }
    }

    private static float[] readImage() {
        GL42.glMemoryBarrier(GL42.GL_TEXTURE_UPDATE_BARRIER_BIT);
        float[] result = new float[4];
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_FLOAT, result);
        return result;
    }

    private static int link(int stage, String source) {
        int shader = GL20.glCreateShader(stage);
        try {
            GL20.glShaderSource(shader, source);
            GL20.glCompileShader(shader);
            assertEquals(GL11.GL_TRUE, GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS), () -> GL20.glGetShaderInfoLog(shader));
            int program = GL20.glCreateProgram();
            GL20.glAttachShader(program, shader);
            GL20.glLinkProgram(program);
            assertEquals(GL11.GL_TRUE, GL20.glGetProgrami(program, GL20.GL_LINK_STATUS), () -> GL20.glGetProgramInfoLog(program));
            return program;
        } finally {
            GL20.glDeleteShader(shader);
        }
    }
}
