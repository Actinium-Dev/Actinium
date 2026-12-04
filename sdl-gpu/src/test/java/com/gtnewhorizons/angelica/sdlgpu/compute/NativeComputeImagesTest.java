package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.system.MemoryUtil;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLGPU.SDL_WaitForGPUIdle;
import static org.lwjgl.sdl.SDLInit.*;

@Tag("sdl-gpu-device")
class NativeComputeImagesTest {
    private final Device device = new Device();
    private final ContextState state = new ContextState();
    private FrameManager frames;
    private ResourceManager resources;
    private ShaderManager shaders;
    private ComputeBinder compute;

    @BeforeEach
    void start() {
        assertTrue(SDL_InitSubSystem(SDL_INIT_VIDEO), SDLError::SDL_GetError);
        assertTrue(device.createDevice(), SDLError::SDL_GetError);
        frames = new FrameManager(device);
        resources = new ResourceManager(device, frames);
        frames.setResourceManager(resources);
        shaders = new ShaderManager(device);
        compute = new ComputeBinder(frames, resources, shaders, new SamplerBinder(device, resources, shaders));
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
    }

    private ShaderManager.ProgramObject program(String source) {
        int shader = shaders.createShader(GL43.GL_COMPUTE_SHADER);
        shaders.shaderSource(shader, "#version 460 core\nlayout(local_size_x=1) in;\n" + source);
        shaders.compileShader(shader);
        int program = shaders.createProgram();
        shaders.attachShader(program, shader);
        shaders.linkProgram(program);
        state.boundProgram = program;
        return shaders.getProgram(program);
    }

    @Test
    void compilerDescriptorEightIsOneGlImage() {
        var declarations = new StringBuilder("uniform float weight;\n");
        var sum = new StringBuilder("vec4(weight)");
        for (int i = 0; i < 7; i++) {
            declarations.append("uniform sampler2D source").append(i).append(";\n");
            sum.append("+texelFetch(source").append(i).append(",ivec2(0),0)");
        }
        var p = program(declarations + "layout(r32f) uniform image2D outputCell;\n"
            + "void main(){ imageStore(outputCell, ivec2(0)," + sum + "); }");
        assertTrue(p.linked, p.infoLog);
        assertArrayEquals(new int[]{0}, p.computeBindingMap.rwStorageTextureGlSlots());
        assertArrayEquals(new int[7], p.computeBindingMap.samplerGlSlots());
    }

    @Test
    void excessiveWritableImagesFailBeforeNativePipelineCreation() {
        var source = new StringBuilder();
        var body = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            source.append("layout(binding=0,r32f) uniform image2D dst").append(i).append(";\n");
            body.append("imageStore(dst").append(i).append(",ivec2(0),vec4(1));\n");
        }
        var p = program(source + "void main(){" + body + "}");
        assertFalse(p.linked);
        assertNotEquals("", p.infoLog);
    }

    @AfterEach
    void close() {
        if (frames != null) {
            compute.endBatchPassIfOpen(state);
            frames.endFrame();
            SDL_WaitForGPUIdle(device.getDevice());
            frames.releaseAllRegisteredFrames();
            shaders.shutdown();
            resources.shutdown();
            device.shutdown();
        }
        MemoryUtil.nmemFree(state.vboBindingsAddr);
        state.eboBinding.free();
        state.cachedViewport.free();
        state.cachedScissor.free();
        state.cachedBlendColor.free();
        state.fragSamplerBindings.free();
        state.vertSamplerBindings.free();
        SDL_QuitSubSystem(SDL_INIT_VIDEO);
    }
}
