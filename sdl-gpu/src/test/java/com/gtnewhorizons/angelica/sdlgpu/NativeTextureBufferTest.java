package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.opengl.GL31.GL_TEXTURE_BUFFER;

class NativeTextureBufferTest extends MipSamplingFixture {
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
