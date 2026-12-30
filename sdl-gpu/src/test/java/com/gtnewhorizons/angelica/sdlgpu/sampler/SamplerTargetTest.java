package com.gtnewhorizons.angelica.sdlgpu.sampler;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import com.gtnewhorizons.angelica.glsm.texture.TextureTargets;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.util.shaderc.Shaderc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class SamplerTargetTest {
    @Test
    void samplerDimensionsFollowSpirvBindingsRatherThanDeclarationOrder() {
        final String source = """
            #version 450
            layout(binding = 4) uniform samplerCube cube;
            layout(binding = 1) uniform usampler2DArray arrayTexture;
            layout(binding = 5) uniform sampler3D volume;
            layout(binding = 0) uniform sampler2D surface;
            layout(binding = 2) uniform sampler2DMS multisampleTexture;
            layout(location = 0) out vec4 result;
            void main() {
                result = texture(cube, vec3(1, 0, 0))
                    + vec4(texelFetch(arrayTexture, ivec3(0), 0))
                    + texture(volume, vec3(0.5))
                    + texture(surface, vec2(0.5))
                    + texelFetch(multisampleTexture, ivec2(0), 0);
            }
            """;
        final var shader = SpirvCompiler.compile(source, Shaderc.shaderc_fragment_shader, "sampler-target.frag",
            SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(shader.spirv(), shader::error);
        final int[] targets;
        try {
            targets = SamplerLookup.samplerTargets(shader.spirv());
        } finally {
            MemoryUtilities.memFree(shader.spirv());
        }
        assertEquals(GL11.GL_TEXTURE_2D, TextureTargets.target(targets[0]));
        assertEquals(GL30.GL_TEXTURE_2D_ARRAY, TextureTargets.target(targets[1]));
        assertEquals(GL32.GL_TEXTURE_2D_MULTISAMPLE, TextureTargets.target(targets[2]));
        assertEquals(GL13.GL_TEXTURE_CUBE_MAP, TextureTargets.target(targets[4]));
        assertEquals(GL12.GL_TEXTURE_3D, TextureTargets.target(targets[5]));

        final ContextState state = new ContextState();
        try {
            final int unit = 3;
            state.bindTexture(unit, GL11.GL_TEXTURE_2D, 11);
            state.bindTexture(unit, GL30.GL_TEXTURE_2D_ARRAY, 12);
            state.bindTexture(unit, GL32.GL_TEXTURE_2D_MULTISAMPLE, 13);
            state.bindTexture(unit, GL13.GL_TEXTURE_CUBE_MAP, 14);
            state.bindTexture(unit, GL12.GL_TEXTURE_3D, 15);
            assertEquals(11, state.boundTextureAt(unit, targets[0]));
            assertEquals(12, state.boundTextureAt(unit, targets[1]));
            assertEquals(13, state.boundTextureAt(unit, targets[2]));
            assertEquals(14, state.boundTextureAt(unit, targets[4]));
            assertEquals(15, state.boundTextureAt(unit, targets[5]));

            state.forgetTexture(12);
            assertEquals(0, state.boundTextureAt(unit, targets[1]));
            assertEquals(14, state.boundTextureAt(unit, targets[4]));
            state.unbindTextureUnit(unit);
            assertEquals(0, state.boundTextureAt(unit, targets[0]));
            assertEquals(0, state.boundTextureAt(unit, targets[2]));
            assertEquals(0, state.boundTextureAt(unit, targets[4]));
            assertEquals(0, state.boundTextureAt(unit, targets[5]));
        } finally {
            state.fragSamplerBindings.free();
            state.vertSamplerBindings.free();
            MemoryUtilities.nmemFree(state.vboBindingsAddr);
            state.eboBinding.free();
            state.cachedViewport.free();
            state.cachedScissor.free();
            state.cachedBlendColor.free();
        }
    }
}
