package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.system.MemoryStack;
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

    private void texture(int texture, float value) {
        assertNotEquals(0L, resources.createTexture(texture, GL11.GL_TEXTURE_2D, GL30.GL_R32F, 2, 1, 1, 2));
        try (var stack = MemoryStack.stackPush()) {
            TextureTransfers.upload(device, frames, resources, texture, 0, 0, 0, 0, 2, 1, 1,
                stack.malloc(8).putFloat(value).putFloat(value + 2).flip());
        }
    }

    private void bind(int unit, int texture, int level) {
        state.boundStorageTextureByUnit[unit] = texture;
        state.boundStorageTextureAccess[unit] = GL15.GL_READ_WRITE;
        state.boundStorageTextureLevel[unit] = level;
        state.boundStorageTextureFormat[unit] = GL30.GL_R32F;
    }

    private void expect(int texture, int level, float... expected) {
        expectLayer(texture, level, 0, expected);
    }

    private void expectLayer(int texture, int level, int layer, float... expected) {
        frames.submitMidFrame();
        try (var stack = MemoryStack.stackPush()) {
            var data = stack.malloc(expected.length * Float.BYTES);
            TextureTransfers.download(device, resources, texture, level, layer, expected.length, 1, 1, data);
            for (int x = 0; x < expected.length; x++) assertEquals(expected[x], data.getFloat(x * Float.BYTES));
        }
    }

    @Test
    void alternatingImagesRetainPromotedDataAndFollowRebinding() {
        var p = program("""
            layout(binding=2+1, r32f) readonly uniform image2D inputField;
            layout(r32f) writeonly uniform image2D outputField;
            void main() {
                ivec2 xy = ivec2(gl_GlobalInvocationID.xy);
                imageStore(outputField, xy, imageLoad(inputField, xy) + vec4(2.0));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(21, 3f);
        texture(22, 77f);
        state.computeBatchRequested = true;
        bind(3, 21, 0);
        bind(0, 22, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        p.imageTextureUnits.put("inputField", 0);
        p.imageTextureUnits.put("outputField", 3);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        compute.endBatchPassIfOpen(state);
        expect(21, 0, 7f, 9f);
        expect(22, 0, 5f, 7f);
    }

    @Test
    void textureFetchAndImageStoreUseCurrentHistoryAndRespectMip() {
        var p = program("""
            uniform sampler2D previous;
            layout(r32f) uniform image2D updated;
            void main() {
                ivec2 xy = ivec2(gl_GlobalInvocationID.xy);
                imageStore(updated, xy, mix(vec4(10), texelFetch(previous, xy, 0), 0.5));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(31, 2f);
        state.boundTextures[0] = 31;
        bind(0, 31, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(31, 0, 8f, 8.5f);
        bind(0, 31, 1);
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        expect(31, 1, 9f);
        expect(31, 0, 8f, 8.5f);
    }

    @Test
    void orderedImageReadSeesWriteInSameInvocation() {
        var p = program("""
            layout(r32f) coherent uniform image2D field;
            void main() {
                ivec2 xy = ivec2(gl_GlobalInvocationID.xy);
                imageStore(field, xy, vec4(7));
                memoryBarrierImage();
                imageStore(field, xy, imageLoad(field, xy) + vec4(2));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(41, 1f);
        bind(0, 41, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(41, 0, 9f, 9f);
    }

    @Test
    void orderedFetchUsesLiveImageAfterStoreAndBarrier() {
        var p = program("""
            uniform sampler2D reader;
            layout(r32f) coherent uniform image2D writer;
            void main() {
                ivec2 p = ivec2(gl_GlobalInvocationID.xy);
                imageStore(writer, p, vec4(4));
                memoryBarrier();
                imageStore(writer, p, texelFetch(reader, p, 0) + vec4(7));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(42, -3f);
        state.boundTextures[0] = 42;
        bind(0, 42, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(42, 0, 11f, 11f);
    }

    @Test
    void arrayLayerViewsReadAndWriteOnlyTheirBoundLayer() {
        var p = program("""
            layout(r32f, binding=1) readonly uniform image2D src;
            layout(r32f, binding=2) writeonly uniform image2D dst;
            void main() { imageStore(dst, ivec2(0), imageLoad(src, ivec2(0)) * 3.0); }
            """);
        assertTrue(p.linked, p.infoLog);
        assertNotEquals(0L, resources.createTexture(46, GL30.GL_TEXTURE_2D_ARRAY, GL30.GL_R32F, 1, 1, 2, 1));
        try (var stack = MemoryStack.stackPush()) {
            TextureTransfers.upload(device, frames, resources, 46, 0, 0, 0, 0, 1, 1, 2,
                stack.malloc(8).putFloat(2f).putFloat(5f).flip());
        }
        bind(1, 46, 0);
        bind(2, 46, 0);
        state.boundStorageTextureLayer[1] = 1;
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        expectLayer(46, 0, 0, 15f);
        expectLayer(46, 0, 1, 5f);
    }

    @Test
    void invalidUnitOrAccessPreservesOutputAndLaterRebindWorks() {
        var p = program("""
            layout(r32f, binding=4) writeonly uniform image2D dst;
            void main() { imageStore(dst, ivec2(gl_GlobalInvocationID.xy), vec4(12)); }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(48, 3f);
        bind(4, 48, 0);
        p.imageTextureUnits.put("dst", ContextState.MAX_IMAGE_UNITS);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(48, 0, 3f, 5f);
        p.imageTextureUnits.put("dst", 4);
        state.boundStorageTextureAccess[4] = GL15.GL_READ_ONLY;
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(48, 0, 3f, 5f);
        state.boundStorageTextureAccess[4] = GL15.GL_WRITE_ONLY;
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(48, 0, 12f, 12f);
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
