package com.gtnewhorizons.angelica.sdlgpu;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_SHADERFORMAT_SPIRV;
import static org.lwjgl.sdl.SDLGPU.SDL_GetGPUDeviceDriver;
import static org.lwjgl.sdl.SDLGPU.SDL_GetGPUShaderFormats;

class NativeShaderPackMacrosTest extends MipSamplingFixture {
    private String packHeader() {
        var header = new StringBuilder("#version 430 core\n");
        for (String macro : backend.shaderPackMacros()) header.append("#define ").append(macro).append('\n');
        return header.toString();
    }

    @Test
    void sharedInitializersFollowTheEnabledVulkanFeatures() {
        int program = backend.createProgram();
        attach(program, GL43.GL_COMPUTE_SHADER, packHeader() + """
            #ifdef MC_GL_EXT_null_initializer
            #extension GL_EXT_null_initializer : require
            layout(local_size_x=8) in;
            struct Cell { vec4 color; int index[2]; };
            shared Cell cells[8] = {};
            Cell globalCell = {};
            layout(std430, binding=0) buffer Result { vec4 result; };
            vec4 lookup(int slot) {
                Cell temp[2] = {};
                temp[slot].color.w = 13.0;
                return temp[slot].color + temp[1-slot].color;
            }
            void main() {
                cells[gl_LocalInvocationIndex].color.x += 0.25;
                cells[gl_LocalInvocationIndex].index[1] += 24;
                barrier();
                if (gl_LocalInvocationIndex == 0)
                    result = cells[7].color + globalCell.color + lookup(1)
                        + vec4(0, cells[5].index[0], cells[2].index[1], 0);
            }
            #else
            layout(local_size_x=1) in;
            layout(std430, binding=0) buffer Result { vec4 result; };
            void main() { result = vec4(1); }
            #endif
            """);
        use(program);
        if (SDLGPUGate.device().hasZeroInitializeWorkgroupMemory()) assertSample(Stage.COMPUTE, .25f, 0, 24, 13);
        else assertSample(Stage.COMPUTE, 1, 1, 1, 1);
    }

    @Test
    void vulkanExtensionsSelectImageArithmeticAndConservativeDepth() {
        int image = images(GL30.GL_R32F);
        int depth = texture(TARGET);
        backend.texStorage2D(TARGET, 1, GL30.GL_DEPTH_COMPONENT32F, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, TARGET, depth, 0);
        backend.enable(GL11.GL_DEPTH_TEST);
        backend.depthMask(true);
        backend.clearDepth(1.0);
        backend.clear(GL11.GL_DEPTH_BUFFER_BIT);
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, packHeader() + """
            layout(location = 0) in vec2 position;
            void main() { gl_Position = vec4(position, 0, 1); }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, packHeader() + """
            #if defined(MC_GL_ARB_shader_image_size) && defined(MC_GL_EXT_shader_integer_mix) && \\
                defined(MC_GL_EXT_shader_explicit_arithmetic_types_int32) && defined(MC_GL_EXT_shader_explicit_arithmetic_types_float32) && \\
                defined(MC_GL_ARB_conservative_depth)
            #extension GL_ARB_shader_image_size : require
            #extension GL_EXT_shader_integer_mix : require
            #extension GL_EXT_shader_explicit_arithmetic_types_int32 : require
            #extension GL_EXT_shader_explicit_arithmetic_types_float32 : require
            #extension GL_ARB_conservative_depth : require
            layout(depth_less) out float gl_FragDepth;
            layout(binding = 0, r32f) uniform readonly image2D src;
            layout(location = 0) out vec4 color;
            void main() {
                i32vec2 size = imageSize(src);
                f32vec4 sampleColor = f32vec4(0);
                sampleColor.xy = f32vec2(mix(size, -size, bvec2(false, true)));
                sampleColor.z = imageLoad(src, ivec2(0)).r;
                gl_FragDepth = sampleColor.z * 0.5;
                color = sampleColor;
            }
            #else
            layout(location = 0) out vec4 color;
            void main() { color = vec4(1); }
            #endif
            """);
        use(program);
        backend.bindImageTexture(0, image, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
        try {
            boolean vulkan = SDLGPUGate.device().isVulkan() && SDLGPUGate.device().supportsSpirv();
            if (vulkan) assertSample(Stage.FRAGMENT, 8, -8, .875f, 0);
            else assertSample(Stage.FRAGMENT, 1, 1, 1, 1);
            var value = BufferUtils.createFloatBuffer(1);
            backend.readPixels(0, 0, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, value);
            assertEquals(vulkan ? .4375f : .5f, value.get(0), 1e-6f);
            assertEquals(GL11.GL_NO_ERROR, backend.getError());
        } finally {
            backend.bindImageTexture(0, 0, 0, false, 0, GL15.GL_READ_ONLY, GL30.GL_R32F);
            backend.disable(GL11.GL_DEPTH_TEST);
        }
    }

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
        String header = packHeader();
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
