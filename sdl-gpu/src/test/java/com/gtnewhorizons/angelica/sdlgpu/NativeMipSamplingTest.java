package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

class NativeMipSamplingTest extends MipSamplingFixture {
    @ParameterizedTest @EnumSource(Stage.class)
    void samplesColorRelativeToBaseAndClampsToMax(Stage stage) {
        images(GL30.GL_R32F);
        assertMipRange(stage, "sampler2D", .125f, .625f, .875f);
    }

    @ParameterizedTest @EnumSource(Stage.class)
    void samplesDepthRelativeToBaseAndClampsToMax(Stage stage) {
        images(GL30.GL_DEPTH32F_STENCIL8);
        assertMipRange(stage, "sampler2D", .125f, .625f, .875f);
    }

    @ParameterizedTest @EnumSource(value = Stage.class, names = {"VERTEX", "FRAGMENT"})
    void samplerMovedToStorageKeepsItsRelativeMipAndSeesWrites(Stage stage) {
        int id = images(GL30.GL_R32F);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_BASE_LEVEL, 1);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 2);
        StringBuilder samplers = new StringBuilder("uniform sampler2D fetched;\n");
        StringBuilder sum = new StringBuilder("0.0");
        for (int i = 0; i < 16; i++) {
            samplers.append("uniform sampler2D filtered").append(i).append(";\n");
            sum.append("+textureLod(filtered").append(i).append(",vec2(.5),0).r");
        }
        sampledProgram(stage, samplers.toString(), "vec4(texelFetch(fetched,ivec2(0),1).r,"
            + "textureSize(fetched,0).x,textureSize(fetched,1).x," + sum + ")");
        assertSample(stage, .625f, 4, 2, 2);
        var changed = BufferUtils.createByteBuffer(4).putFloat(.75f).flip();
        backend.textureSubImage2D(id, 2, 0, 0, 1, 1, GL11.GL_RED, GL11.GL_FLOAT, changed);
        assertSample(stage, .75f, 4, 2, 2);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_BASE_LEVEL, 0);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 1000);
        assertSample(stage, .125f, 8, 4, 14);
    }

    @ParameterizedTest @EnumSource(Stage.class)
    void comparisonLodIsRelativeToTheBase(Stage stage) {
        images(GL30.GL_DEPTH32F_STENCIL8);
        backend.texParameteri(TARGET, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
        backend.texParameteri(TARGET, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LESS);
        int prog = sampledProgram(stage, "uniform sampler2DShadow src; uniform float level;",
            "vec4(textureLod(src,vec3(.5,.5,.5),level),textureLod(src,vec3(.5,.5,.5),level+1),"
            + "textureLod(src,vec3(.5,.5,.5),0),textureLod(src,vec3(.5,.5,.5),6))");
        backend.uniform1i(backend.getUniformLocation(prog, "src"), 0);
        backend.uniform1f(backend.getUniformLocation(prog, "level"), 1f);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_BASE_LEVEL, 1);
        backend.texParameteri(TARGET, GL12.GL_TEXTURE_MAX_LEVEL, 2);
        assertSample(stage, 1, 1, 0, 1);
    }
}
