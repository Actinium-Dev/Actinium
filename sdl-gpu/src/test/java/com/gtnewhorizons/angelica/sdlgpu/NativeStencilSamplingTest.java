package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NativeStencilSamplingTest extends MipSamplingFixture {
    @ParameterizedTest @EnumSource(Stage.class)
    void samplesStencilAsUnsignedIntegers(Stage stage) {
        images(GL30.GL_DEPTH24_STENCIL8);
        backend.texParameteri(TARGET, GL43.GL_DEPTH_STENCIL_TEXTURE_MODE, GL11.GL_STENCIL_INDEX);
        assertMipRange(stage, "usampler2D", 133, 109, 225);
        assertEquals(GL11.GL_STENCIL_INDEX, backend.getTexParameteri(TARGET, GL43.GL_DEPTH_STENCIL_TEXTURE_MODE));
        backend.texParameteri(TARGET, GL43.GL_DEPTH_STENCIL_TEXTURE_MODE, GL11.GL_DEPTH_COMPONENT);
        assertMipRange(stage, "sampler2D", .125f, .625f, .875f);
    }
}
