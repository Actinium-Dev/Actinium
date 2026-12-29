package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERFORMAT_SPIRV;
import static org.lwjgl.sdl.SDLGPU.SDL_GetGPUDeviceDriver;
import static org.lwjgl.sdl.SDLGPU.SDL_GetGPUShaderFormats;

class NativeShaderPackMacrosTest extends MipSamplingFixture {
    @Test
    void conditionalDrawUsesTheCreatedDeviceAfterDriverSelection() {
        long device = SDLGPUGate.device().getDevice();
        String driver = SDL_GetGPUDeviceDriver(device);
        boolean nativeSpirv = (SDL_GetGPUShaderFormats(device) & SDL_GPU_SHADERFORMAT_SPIRV) != 0;
        int color = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, color, 0);
        backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        int program = backend.createProgram();
        var header = new StringBuilder("#version 430 core\n");
        for (String macro : backend.shaderPackMacros()) header.append("#define ").append(macro).append('\n');
        attach(program, GL20.GL_VERTEX_SHADER, header + """
            #ifdef MC_GL_ARB_shader_draw_parameters
            #extension GL_ARB_shader_draw_parameters : require
            #endif
            layout(location = 0) in vec2 position;
            flat out float drawParameters;
            void main() {
                gl_Position = vec4(position, 0.0, 1.0);
                #ifdef MC_GL_ARB_shader_draw_parameters
                drawParameters = gl_DrawIDARB == 0 && gl_BaseInstanceARB == 0 ? 1.0 : 0.0;
                #else
                drawParameters = 0.0;
                #endif
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, header + """
            flat in float drawParameters;
            layout(location = 0) out vec4 color;
            void main() {
                #if !defined(IS_ANGELICA_SDLGPU)
                color = vec4(0.0);
                #elif defined(IRIS_VULKAN) && defined(MC_GL_ARB_shader_image_load_store) && defined(MC_GL_ARB_shading_language_packing)
                color = vec4(unpackHalf2x16(packHalf2x16(vec2(1, 0))), drawParameters, 1);
                #else
                color = vec4(0, 1, drawParameters, 1);
                #endif
            }
            """);
        use(program);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixel = BufferUtils.createByteBuffer(4);
        backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        boolean vulkan = "vulkan".equalsIgnoreCase(driver) && nativeSpirv;
        assertEquals(vulkan ? 255 : 0, Byte.toUnsignedInt(pixel.get(0)), driver);
        assertEquals(vulkan ? 0 : 255, Byte.toUnsignedInt(pixel.get(1)), driver);
        assertEquals(vulkan && SDLGPUGate.device().hasShaderDrawParameters() ? 255 : 0, Byte.toUnsignedInt(pixel.get(2)), driver);
    }
}
