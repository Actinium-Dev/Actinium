package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;

class NativeComparisonLodTest extends MipSamplingFixture {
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
