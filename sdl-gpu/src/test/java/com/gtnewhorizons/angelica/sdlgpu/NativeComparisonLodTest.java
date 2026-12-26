package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

class NativeComparisonLodTest extends MipSamplingFixture {
    @Test
    void linearShadowFilterInterpolatesComparisonResults() {
        backend.activeTexture(GL13.GL_TEXTURE0);
        int depth = texture(TARGET);
        var pixels = BufferUtils.createByteBuffer(2 * Float.BYTES);
        pixels.putFloat(.25f).putFloat(.75f).flip();
        backend.texImage2D(TARGET, 0, GL30.GL_DEPTH_COMPONENT32F, 2, 1, 0, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, pixels);
        backend.texParameteri(TARGET, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        backend.texParameteri(TARGET, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        backend.texParameteri(TARGET, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
        backend.texParameteri(TARGET, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LEQUAL);
        colorTarget();
        backend.bindTexture(TARGET, depth);
        int program = sampledProgram(Stage.FRAGMENT, "uniform sampler2DShadow src;",
            "vec4(texture(src,vec3(.25,.5,.5)), texture(src,vec3(.5,.5,.5)),"
            + "texture(src,vec3(.75,.5,.5)), texture(src,vec3(.25,.5,.25)))");
        backend.uniform1i(backend.getUniformLocation(program, "src"), 0);
        assertSample(Stage.FRAGMENT, 0, .5f, 1, 1);
    }

    @ParameterizedTest @EnumSource(Stage.class)
    void explicitComparisonLodUsesTheSelectedDepthLevel(Stage stage) {
        images(GL30.GL_DEPTH32F_STENCIL8);
        backend.texParameteri(TARGET, GL14.GL_TEXTURE_COMPARE_MODE, GL30.GL_COMPARE_REF_TO_TEXTURE);
        backend.texParameteri(TARGET, GL14.GL_TEXTURE_COMPARE_FUNC, GL11.GL_LESS);
        int prog = sampledProgram(stage, "uniform sampler2DShadow src; uniform float level;",
            "vec4(textureLod(src,vec3(.5,.5,.5),level),textureLod(src,vec3(.5,.5,.5),level+1),"
            + "textureLod(src,vec3(.5,.5,.5),0),textureLod(src,vec3(.5,.5,.5),6))");
        backend.uniform1i(backend.getUniformLocation(prog, "src"), 0);
        backend.uniform1f(backend.getUniformLocation(prog, "level"), 1f);
        assertSample(stage, 0, 1, 1, 0);
    }
}
