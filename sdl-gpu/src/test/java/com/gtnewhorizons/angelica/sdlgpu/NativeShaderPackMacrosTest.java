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
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location = 0) in vec2 position;
            void main() { gl_Position = vec4(position, 0.0, 1.0); }
            """);
        var fragment = new StringBuilder("#version 430 core\n");
        for (String macro : backend.shaderPackMacros()) fragment.append("#define ").append(macro).append('\n');
        fragment.append("""
            layout(location = 0) out vec4 color;
            void main() {
                #if !defined(IS_ANGELICA_SDLGPU)
                color = vec4(0.0);
                #elif defined(IRIS_VULKAN)
                color = vec4(1, 0, 0, 1);
                #else
                color = vec4(0, 1, 0, 1);
                #endif
            }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, fragment.toString());
        use(program);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        var pixel = BufferUtils.createByteBuffer(4);
        backend.readPixels(0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        boolean vulkan = "vulkan".equalsIgnoreCase(driver) && nativeSpirv;
        assertEquals(vulkan ? 255 : 0, Byte.toUnsignedInt(pixel.get(0)), driver);
        assertEquals(vulkan ? 0 : 255, Byte.toUnsignedInt(pixel.get(1)), driver);
    }
}
