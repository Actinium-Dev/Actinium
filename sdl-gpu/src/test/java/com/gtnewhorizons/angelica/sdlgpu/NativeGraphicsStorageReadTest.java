package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import static org.lwjgl.opengl.GL43.GL_SHADER_STORAGE_BUFFER;

class NativeGraphicsStorageReadTest extends MipSamplingFixture {
    @Test
    void unqualifiedBlocksSupplyVertexAndFragmentDataForImplicitLod() {
        images(GL30.GL_R32F);
        int buffer = backend.genBuffers();
        try {
            backend.bindBuffer(GL_SHADER_STORAGE_BUFFER, buffer);
            backend.bufferData(GL_SHADER_STORAGE_BUFFER, new float[]{.25f, .5f, .75f, 1f}, GL15.GL_STATIC_DRAW);
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, buffer);
            int program = backend.createProgram();
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 430 core
                layout(location=0) in vec2 position;
                layout(std430,binding=4) buffer Waves { vec2 offsets[]; };
                flat out vec2 origin;
                void main() {
                    gl_Position = vec4(position, 0, 1);
                    origin = offsets[0];
                }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                layout(location=0) out vec4 color;
                layout(std430,binding=4) buffer Waves { vec2 offsets[]; };
                uniform sampler2D source;
                uniform float scale;
                flat in vec2 origin;
                void main() {
                    vec2 uv = gl_FragCoord.xy - offsets[1];
                    float wave = texture(source, uv * scale).r;
                    color = vec4(origin, offsets[1].x, wave);
                }
                """);
            use(program);
            backend.uniform1i(backend.getUniformLocation(program, "source"), 0);
            int scale = backend.getUniformLocation(program, "scale");
            backend.uniform1f(scale, .25f);
            assertSample(Stage.FRAGMENT, .25f, .5f, .75f, .125f);
            backend.uniform1f(scale, .5f);
            assertSample(Stage.FRAGMENT, .25f, .5f, .75f, .625f);
        } finally {
            backend.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, 0);
            backend.deleteBuffers(buffer);
        }
    }
}
