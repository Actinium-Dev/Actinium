package com.gtnewhorizons.angelica.sdlgpu;

import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderParser;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeDisplayColorTest extends MipSamplingFixture {
    @ParameterizedTest
    @CsvSource({
        "DCI_P3,     204,111,73, 108,185,245",
        "DISPLAY_P3, 195, 90,50,  82,177,230",
        "REC2020,    167, 84,35, 107,166,226",
        "ADOBE_RGB,  184, 83,42, 102,179,232"
    })
    void convertsTheDisplayTextureAndCopiesBothRowsBack(String space, int r0, int g0, int b0, int r1, int g1, int b1) {
        backend.activeTexture(GL13.GL_TEXTURE0);
        int input = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, 1, 2);
        backend.texParameteri(TARGET, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        var pixels = BufferUtils.createByteBuffer(8);
        pixels.put((byte) 210).put((byte) 82).put((byte) 34).put((byte) 93);
        pixels.put((byte) 12).put((byte) 180).put((byte) 235).put((byte) 211);
        backend.textureSubImage2D(input, 0, 0, 0, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels.flip());
        int output = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, 1, 2);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, output, 0);
        backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        backend.viewport(0, 0, 1, 2);
        backend.disableVertexAttribArray(0);

        int program = backend.createProgram();
        var defines = ShaderConstants.builder().add(space).build();
        attach(program, GL20.GL_VERTEX_SHADER, ShaderLoader.getShaderSource("actinium:fullscreen.vert"));
        attach(program, GL20.GL_FRAGMENT_SHADER, ShaderParser.parseShader(
            ShaderLoader.getShaderSource("actinium:display_color.frag"), ShaderLoader::getShaderSource, defines));
        use(program);
        backend.uniform1i(backend.getUniformLocation(program, "inputColor"), 0);
        backend.bindTexture(TARGET, input);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        backend.copyTexSubImage2D(TARGET, 0, 0, 0, 0, 0, 1, 2);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, input, 0);
        var result = BufferUtils.createByteBuffer(8);
        backend.readPixels(0, 0, 1, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
        int[] expected = {r0, g0, b0, 93, r1, g1, b1, 211};
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], Byte.toUnsignedInt(result.get(i)), i % 4 == 3 ? 0.0 : 1.0, "Component " + i);
        }
    }
}
