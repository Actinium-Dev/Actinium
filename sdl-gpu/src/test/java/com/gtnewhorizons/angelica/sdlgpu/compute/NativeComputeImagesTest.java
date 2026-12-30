package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.FullscreenPass;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.MovedSamplerConversion;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineStore;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import com.gtnewhorizons.angelica.sdlgpu.sampler.MovedSamplerCopies;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SampledTextureViews;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.system.MemoryStack;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLGPU.SDL_AcquireGPUCommandBuffer;
import static org.lwjgl.sdl.SDLGPU.SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE;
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
    private SampledTextureViews sampledViews;
    private FullscreenPass fullscreen;
    private PipelineStore pipelines;
    private MovedSamplerCopies movedSamplerCopies;

    @BeforeEach
    void start() {
        assertTrue(SDL_InitSubSystem(SDL_INIT_VIDEO), SDLError::SDL_GetError);
        assertTrue(device.createDevice(), SDLError::SDL_GetError);
        frames = new FrameManager(device);
        resources = new ResourceManager(device, frames);
        frames.setResourceManager(resources);
        shaders = new ShaderManager(device);
        var samplers = new SamplerBinder(device, resources);
        sampledViews = new SampledTextureViews(resources, frames, new FBOClearTracker(frames, resources), null);
        samplers.setSampledViews(sampledViews);
        fullscreen = new FullscreenPass(shaders, device);
        pipelines = new PipelineStore(device);
        movedSamplerCopies = new MovedSamplerCopies(device, frames, resources,
            new MovedSamplerConversion(frames, pipelines, fullscreen), sampledViews);
        compute = new ComputeBinder(frames, resources, shaders, samplers, movedSamplerCopies);
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
    }

    private ShaderManager.ProgramObject program(String source) {
        return program(1, source);
    }

    private ShaderManager.ProgramObject program(int localX, String source) {
        int shader = shaders.createShader(GL43.GL_COMPUTE_SHADER);
        shaders.shaderSource(shader, "#version 460 core\nlayout(local_size_x=" + localX + ") in;\n" + source);
        shaders.compileShader(shader);
        int program = shaders.createProgram();
        shaders.attachShader(program, shader);
        shaders.linkProgram(program);
        if (shaders.isLinked(program)) shaders.changeCurrentProgram(state, program);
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
    void sameHelperReadsSampledAndWritableImagesAcrossNestedCalls() {
        var p = program("""
            #extension GL_EXT_shader_image_load_formatted : require
            layout(binding=0) readonly uniform image2D source[1];
            layout(binding=1) uniform image2D history;
            layout(binding=2, r32f) writeonly uniform image2D result;
            vec4 fetchValue(readonly image2D source, ivec2 pixel) {
                return imageLoad((source), pixel);
            }
            vec4 weighted(int x, readonly image2D a, readonly image2D b) {
                ivec2 pixel = ivec2(x, imageSize(a).y - 1);
                return 2.0 * fetchValue(a, pixel) + fetchValue(b, pixel);
            }
            void main() {
                int x = int(gl_GlobalInvocationID.x);
                vec4 a = weighted(x, (source)[0], history);
                vec4 b = weighted(x, history, source[0]);
                imageStore(history, ivec2(x, 0), a);
                imageStore(result, ivec2(x, 0), b);
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(21, 3f);
        texture(22, 11f);
        texture(23, 0f);
        bind(0, 21, 0);
        bind(1, 22, 0);
        bind(2, 23, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(22, 0, 17f, 23f);
        expect(23, 0, 25f, 31f);
    }

    @Test
    void textureAndImageOverloadsReadTheirOwnInputs() {
        var p = program("""
            #extension GL_EXT_shader_image_load_formatted : require
            #extension GL_EXT_samplerless_texture_functions : require
            layout(binding=0) readonly uniform image2D source;
            layout(binding=1) uniform texture2D tex;
            layout(binding=2, r32f) writeonly uniform image2D result;
            vec4 actinium_image_0(texture2D img, ivec2 p) { return vec4(p.x); }
            vec4 sampleAt(readonly image2D img, ivec2 p) { return imageLoad(img, p); }
            vec4 sampleAt(texture2D img, ivec2 p) { return texelFetch(img, p, 0) * 2.0; }
            void main() {
                ivec2 p = ivec2(gl_GlobalInvocationID.xy);
                imageStore(result, p, sampleAt(source, p) + sampleAt(tex, p) + actinium_image_0(tex, p));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(21, 3f);
        texture(22, 11f);
        texture(23, 0f);
        bind(0, 21, 0);
        bind(1, 22, 0);
        bind(2, 23, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(23, 0, 25f, 32f);
    }

    @Test
    void imageBuiltinOverloadsUseTheDeclaredCoordinateType() {
        var p = program("""
            #extension GL_EXT_shader_image_load_formatted : require
            layout(binding=0) readonly uniform image2D source[1];
            layout(binding=2, r32f) writeonly uniform image2D result;
            vec4 imageLoad(readonly image2D img, float x) {
                return imageLoad(img, ivec2(x, 0)) * 2.0;
            }
            vec4 imageSize(readonly image2D img, int x) {
                return imageLoad(img, float(x)) + vec4(imageSize(img).x);
            }
            void main() {
                int x = int(gl_GlobalInvocationID.x);
                imageStore(result, ivec2(x, 0), imageSize(source[0], x) + imageLoad(source[0], ivec2(x, 0)));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(21, 3f);
        texture(23, 0f);
        bind(0, 21, 0);
        bind(2, 23, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(23, 0, 11f, 17f);
    }

    @ParameterizedTest
    @CsvSource({"1, 5, 7", "2, 6, 17"})
    void wholeImageArrayArgumentsKeepTheirLengthAndEvaluateTheIndexOnce(int slots, float left, float right) {
        var p = program("""
            #extension GL_EXT_shader_image_load_formatted : require
            const int n = %d;
            layout(binding=0) readonly uniform image2D source[n];
            layout(binding=2, r32f) writeonly uniform image2D result;
            vec4 readValue(readonly image2D img, int x) {
                return imageLoad(img, ivec2(x, 0));
            }
            vec4 readValue(readonly image2D img[n], int x) {
                int i = x %% n;
                vec4 value = readValue((img)[i++], x);
                return value + vec4(i + (img).length());
            }
            vec4 forwardArray(readonly image2D[n] src, int x) { return readValue(src, x); }
            void main() {
                int x = int(gl_WorkGroupID.x);
                imageStore(result, ivec2(x, 0), forwardArray((source), x));
            }
            """.formatted(slots));
        assertTrue(p.linked, p.infoLog);
        texture(21, 3f);
        texture(22, 11f);
        texture(23, 0f);
        bind(0, 21, 0);
        bind(1, 22, 0);
        bind(2, 23, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(23, 0, left, right);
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
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 31);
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
    void nestedHelpersWriteScalarAndVectorImages() {
        var p = program("""
            layout(r32f, binding=1) writeonly uniform image2D scalarImage;
            layout(rgba32f, binding=2) writeonly uniform image2D vectorImage;
            void save(writeonly image2D dst, vec4 value) { imageStore(dst, ivec2(0), value); }
            void writePair(writeonly image2D a, writeonly image2D b) {
                save(a, vec4(9, 8, 7, 6));
                save(b, vec4(1, 2, 3, 4));
            }
            void main() { writePair(scalarImage, vectorImage); }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(61, 0f);
        assertNotEquals(0L, resources.createTexture(62, GL11.GL_TEXTURE_2D, GL30.GL_RGBA32F, 1, 1, 1, 1));
        bind(1, 61, 0);
        bind(2, 62, 0);
        state.boundStorageTextureFormat[2] = GL30.GL_RGBA32F;
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        expect(61, 0, 9f, 2f);
        try (var stack = MemoryStack.stackPush()) {
            var pixel = stack.malloc(4 * Float.BYTES);
            TextureTransfers.download(device, resources, 62, 0, 0, 1, 1, 1, pixel);
            float[] channels = new float[4];
            pixel.asFloatBuffer().get(channels);
            assertArrayEquals(new float[]{1, 2, 3, 4}, channels);
        }
    }

    @Test
    void filteredHelperReadsCurrentDispatchInput() {
        var p = program("""
            uniform sampler2D previous;
            layout(r32f) writeonly uniform image2D dst;
            vec4 readHistory(sampler2D src, vec2 uv) { return textureLod(src, uv, 0.0); }
            void saveHistory(writeonly image2D target, vec4 value) { imageStore(target, ivec2(0), value); }
            void main() {
                vec2 uv = vec2(gl_GlobalInvocationID.xy) + vec2(0.5);
                saveHistory(dst, readHistory(previous, uv) + vec4(2));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(51, 2f);
        var params = resources.getOrCreateTexSamplerState(51);
        params.minFilter = GL11.GL_LINEAR;
        params.magFilter = GL11.GL_LINEAR;
        params.maxLevel = 0;
        sampledViews.parametersChanged(51);
        state.computeBatchRequested = true;
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 51);
        bind(0, 51, 0);
        state.boundStorageTextureAccess[0] = GL15.GL_WRITE_ONLY;
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        compute.endBatchPassIfOpen(state);
        expect(51, 0, 6.5f, 4f);
    }

    @Test
    void overflowSamplerUsesExplicitUnitAndReadsTheLatestDispatchOutput() {
        var source = new StringBuilder("""
            layout(binding=19) uniform sampler2D history;
            layout(binding=2, r32f) readonly uniform image2D increment;
            layout(binding=3, r32f) writeonly uniform image2D outputField;
            """);
        for (int i = 0; i < ContextState.MAX_SAMPLERS; i++) {
            source.append("uniform sampler2D filtered").append(i).append(";\n");
        }
        source.append("""
            void main() {
                ivec2 pixel = ivec2(gl_GlobalInvocationID.xy);
                float value = texelFetch(history, pixel, 0).r + imageLoad(increment, pixel).r;
            """);
        for (int i = 0; i < ContextState.MAX_SAMPLERS; i++) {
            source.append("value += textureLod(filtered").append(i).append(", vec2(0.25, 0.5), 0.0).r;\n");
        }
        var p = program(source.append("imageStore(outputField, pixel, vec4(value));\n}").toString());
        assertTrue(p.linked, p.infoLog);
        assertTrue(p.nameToLocation.containsKey("history"));
        assertTrue(p.allSamplerNames.contains("history"));
        texture(71, 5f);
        texture(72, 0f);
        texture(73, 2f);
        texture(74, 10f);
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 72);
        state.bindTexture(19, GL11.GL_TEXTURE_2D, 71);
        state.bindTexture(19, GL30.GL_TEXTURE_2D_ARRAY, resources.genTexture());
        bind(2, 73, 0);
        bind(3, 71, 0);
        p.samplerTextureUnits.put("history", 4);
        state.bindTexture(4, GL11.GL_TEXTURE_2D, 74);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        p.samplerTextureUnits.removeInt("history");
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(71, 0, 16f, 24f);
    }

    @Test
    void multipleGroupsReprojectFilteredHistoryBeforeTheirFinalStore() {
        var p = program("""
            uniform sampler2D history;
            layout(r32f) writeonly uniform image2D dst;
            void main() {
                ivec2 pixel = ivec2(gl_GlobalInvocationID.xy);
                if (pixel.x < imageSize(dst).x) {
                    float previous = textureLod(history, vec2(0.5), 0.0).r;
                    imageStore(dst, pixel, vec4(previous + 2.0 + float(pixel.x)));
                }
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(51, 2f);
        var params = resources.getOrCreateTexSamplerState(51);
        params.minFilter = GL11.GL_LINEAR;
        params.magFilter = GL11.GL_LINEAR;
        sampledViews.parametersChanged(51);
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 51);
        bind(0, 51, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(51, 0, 5f, 6f);
    }

    @Test
    void multipleGroupsCanSampleInALoopBeforeCallingFinalStoreHelpers() {
        var p = program("""
            uniform sampler2D history;
            layout(r32f) writeonly uniform image2D dst;
            void storePixel(int x, float value) { imageStore(dst, ivec2(x, 0), vec4(value)); }
            void storeRight(float value) { storePixel(1, value + 4.0); }
            void main() {
                float sum = 0.0;
                for (uint i = 0u; i < gl_NumWorkGroups.x; ++i)
                    sum += textureLod(history, vec2(0.5), 0.0).r;
                if (gl_GlobalInvocationID.x == 0u) storePixel(0, sum);
                else storeRight(sum);
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(51, 2f);
        var params = resources.getOrCreateTexSamplerState(51);
        params.minFilter = GL11.GL_LINEAR;
        params.magFilter = GL11.GL_LINEAR;
        sampledViews.parametersChanged(51);
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 51);
        bind(0, 51, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(51, 0, 6f, 10f);
    }

    @Test
    void filteredReadAfterOneHelperCallExcludesAliasedDispatch() {
        var p = program("""
            uniform sampler2D history;
            layout(r32f) writeonly uniform image2D dst;
            void storePixel(int x, float value) { imageStore(dst, ivec2(x, 0), vec4(value)); }
            void updateRight() {
                storePixel(1, 11.0);
                storePixel(1, textureLod(history, vec2(0.5), 0.0).r + 6.0);
            }
            void main() {
                if (gl_GlobalInvocationID.x == 0u) storePixel(0, 7.0);
                else updateRight();
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(51, 2f);
        texture(52, 17f);
        var params = resources.getOrCreateTexSamplerState(51);
        params.minFilter = GL11.GL_LINEAR;
        params.magFilter = GL11.GL_LINEAR;
        sampledViews.parametersChanged(51);
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 51);
        bind(0, 51, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(51, 0, 2f, 4f);
        bind(0, 52, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(52, 0, 7f, 9f);
    }

    @Test
    void dynamicNeighbourFetchBeforeWorkgroupBarrierReadsBothOriginalTexels() {
        var p = program(2, """
            uniform sampler2D src;
            layout(r32f) writeonly uniform image2D dst;
            layout(binding=1, r32f) writeonly uniform image2D completion;
            vec4 readOther(sampler2D s, int x, int lod) { return texelFetch(s, ivec2(1-x, 0), lod); }
            void main() {
                int x = int(gl_LocalInvocationID.x);
                vec4 prior = readOther(src, x, int(gl_WorkGroupID.y));
                memoryBarrier();
                barrier();
                imageStore(dst, ivec2(x, 0), prior);
                if (x == 0) imageStore(completion, ivec2(gl_WorkGroupID.xy), vec4(gl_NumWorkGroups.x));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(52, 3f);
        texture(58, 17f);
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 52);
        bind(0, 52, 0);
        bind(1, 58, 0);
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        expect(52, 0, 5f, 3f);
        expect(58, 0, 1f, 19f);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(52, 0, 5f, 3f);
        expect(58, 0, 1f, 19f);
    }

    @Test
    void orderedFetchAtRelativeLodZeroReadsLiveBaseMip() {
        var p = program("""
            uniform sampler2D src;
            layout(r32f) coherent uniform image2D dst;
            void main() {
                imageStore(dst, ivec2(0), vec4(11));
                memoryBarrier();
                imageStore(dst, ivec2(0), texelFetch(src, ivec2(0), 0) + vec4(2));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(53, 5f);
        try (var stack = MemoryStack.stackPush()) {
            TextureTransfers.upload(device, frames, resources, 53, 1, 0, 0, 0, 1, 1, 1, stack.malloc(4).putFloat(3f).flip());
        }
        resources.getOrCreateTexSamplerState(53).baseLevel = 1;
        sampledViews.parametersChanged(53);
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 53);
        bind(0, 53, 1);
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        expect(53, 1, 13f);
        expect(53, 0, 5f, 7f);
    }

    @Test
    void filteredReadsAfterStoreAreSafeOnlyOutsideTheWritableRange() {
        var p = program("""
            uniform sampler2D src;
            layout(r32f) coherent uniform image2D dst;
            void writeFirst(ivec2 xy) { imageStore(dst, xy, vec4(11)); }
            void main() {
                ivec2 xy = ivec2(gl_GlobalInvocationID.xy);
                writeFirst(xy);
                memoryBarrier();
                imageStore(dst, xy, textureLod(src, vec2(0.5), float(xy.y)) + vec4(2));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(54, 1f);
        try (var stack = MemoryStack.stackPush()) {
            TextureTransfers.upload(device, frames, resources, 54, 1, 0, 0, 0, 1, 1, 1, stack.malloc(4).putFloat(7f).flip());
        }
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 54);
        bind(0, 54, 0);
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        expect(54, 0, 1f, 3f);
        resources.getOrCreateTexSamplerState(54).baseLevel = 1;
        sampledViews.parametersChanged(54);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(54, 0, 9f, 9f);
        expect(54, 1, 7f);
    }

    @Test
    void samplingBaseLevelThroughAHelperCanFollowAWriteToAnotherMip() {
        var p = program("""
            uniform sampler2D src;
            layout(r32f) coherent uniform image2D dst;
            vec4 readBase(sampler2D s, vec2 uv) {
                return textureLod(s, uv, float(gl_NumWorkGroups.x)) + texelFetch(s, ivec2(0), 0);
            }
            void main() {
                imageStore(dst, ivec2(0), vec4(11));
                memoryBarrier();
                imageStore(dst, ivec2(0), readBase(src, vec2(0.5)));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(56, 2f);
        var params = resources.getOrCreateTexSamplerState(56);
        params.minFilter = GL11.GL_LINEAR;
        params.magFilter = GL11.GL_LINEAR;
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 56);
        bind(0, 56, 1);
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        expect(56, 1, 5f);
        expect(56, 0, 2f, 4f);
    }

    @Test
    void fractionalLodCanOverlapEitherNeighbouringMip() {
        var p = program("""
            uniform sampler2D src;
            layout(r32f) coherent uniform image2D dst;
            void main() {
                imageStore(dst, ivec2(0), vec4(11));
                memoryBarrier();
                imageStore(dst, ivec2(0), textureLod(src, vec2(0.5), 0.5));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        assertNotEquals(0L, resources.createTexture(57, GL11.GL_TEXTURE_2D, GL30.GL_R32F, 4, 1, 1, 3));
        try (var stack = MemoryStack.stackPush()) {
            var base = stack.malloc(16);
            for (int x = 0; x < 4; x++) base.putFloat(2f);
            TextureTransfers.upload(device, frames, resources, 57, 0, 0, 0, 0, 4, 1, 1, base.flip());
            TextureTransfers.upload(device, frames, resources, 57, 1, 0, 0, 0, 2, 1, 1,
                stack.malloc(8).putFloat(6f).putFloat(6f).flip());
        }
        resources.getOrCreateTexSamplerState(57).minFilter = GL11.GL_LINEAR_MIPMAP_LINEAR;
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 57);
        bind(0, 57, 2);
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        expect(57, 2, 4f);
        bind(0, 57, 1);
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        expect(57, 1, 6f, 6f);
    }

    @Test
    void samplerReadsTheClearedTextureBeforeWritingAnIndependentImage() {
        var p = program("""
            uniform sampler2D src;
            layout(binding=1, r32f) writeonly uniform image2D dst;
            void main() { imageStore(dst, ivec2(0), texelFetch(src, ivec2(1, 0), 0)); }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(1, 1f);
        texture(2, 2f);
        assertNotEquals(0L, resources.createTexture(3, GL11.GL_TEXTURE_2D, GL30.GL_R32F, 1, 1, 1, 1));
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 1);
        state.bindTexture(4, GL11.GL_TEXTURE_2D, 2);
        state.bindTexture(4, GL30.GL_TEXTURE_2D_ARRAY, resources.genTexture());
        p.samplerTextureUnits.put("src", 4);
        bind(1, 3, 0);
        FBOClearTracker.recordPendingColorClear(state, resources.getTextureHandle(1), 5f, 0f, 0f, 0f);
        FBOClearTracker.recordPendingColorClear(state, resources.getTextureHandle(2), 7f, 0f, 0f, 0f);
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        assertTrue(state.pendingColorTextures.contains(resources.getTextureHandle(1)));
        assertTrue(resources.isTextureContentDefined(resources.getTextureHandle(3)));
        expect(3, 0, 7f);
    }

    @Test
    void samplerClearInterruptsAnOpenBatchOnlyWhenTheSamplerUsesIt() {
        var p = program("""
            uniform sampler2D src;
            layout(std430, binding=0) writeonly buffer Result { float value; };
            void main() { value = texelFetch(src, ivec2(0), 0).r; }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(1, 1f);
        texture(2, 2f);
        int result = resources.genBuffer();
        long handle = resources.createBuffer(result, SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE, Float.BYTES);
        state.boundSsboByIndex[0] = result;
        state.computeBatchRequested = true;
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 1);
        FBOClearTracker.recordPendingColorClear(state, resources.getTextureHandle(2), 7f, 0f, 0f, 0f);
        try {
            compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
            assertTrue(state.pendingColorTextures.contains(resources.getTextureHandle(2)));
            state.bindTexture(0, GL11.GL_TEXTURE_2D, 2);
            compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        } finally {
            compute.endBatchPassIfOpen(state);
        }
        frames.submitMidFrame();
        try (var stack = MemoryStack.stackPush()) {
            var data = stack.malloc(Float.BYTES);
            resources.downloadFromBuffer(SDL_AcquireGPUCommandBuffer(device.getDevice()), handle, 0, Float.BYTES, data);
            assertEquals(7f, data.getFloat(0));
        }
    }

    @Test
    void pendingClearPrecedesHistoryReadAndPartialWriteback() {
        var p = program("""
            uniform sampler2D src;
            layout(r32f) writeonly uniform image2D dst;
            void main() { imageStore(dst, ivec2(0), textureLod(src, vec2(0.5), 0.0) + vec4(2)); }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(55, 1f);
        FBOClearTracker.recordPendingColorClear(state, resources.getTextureHandle(55), 7f, 0f, 0f, 0f);
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 55);
        state.bindTexture(0, GL30.GL_TEXTURE_2D_ARRAY, resources.genTexture());
        bind(0, 55, 0);
        compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
        expect(55, 0, 9f, 7f);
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
        state.bindTexture(0, GL11.GL_TEXTURE_2D, 42);
        bind(0, 42, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(42, 0, 11f, 11f);
    }

    @Test
    void pingPongReadsBothWritableImagesThroughTheSameHelper() {
        Assumptions.assumeTrue(device.isVulkan());
        var p = program("""
            uniform sampler2D samplerA;
            uniform sampler2D samplerB;
            layout(binding=2) writeonly uniform image2D imageA;
            layout(binding=3) writeonly uniform image2D imageB;
            vec4 fetch(sampler2D s, ivec2 p) { return texelFetch(s, p, 0); }
            void main() {
                ivec2 p = ivec2(gl_GlobalInvocationID.xy);
                if (any(greaterThanEqual(p, textureSize(samplerA, 0)))) return;
                if (p.x == 0) {
                    imageStore(imageB, p, fetch(samplerA, p));
                    imageStore(imageA, p, vec4(10) - texelFetch(samplerA, p, 0));
                } else {
                    imageStore(imageA, p, fetch(samplerB, p));
                    imageStore(imageB, p, vec4(10) - texelFetch(samplerB, p, 0));
                }
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(11, 1f);
        texture(12, 4f);
        p.samplerTextureUnits.put("samplerA", 4);
        p.samplerTextureUnits.put("samplerB", 5);
        state.bindTexture(4, GL11.GL_TEXTURE_2D, 11);
        state.bindTexture(5, GL11.GL_TEXTURE_2D, 12);
        bind(2, 11, 0);
        bind(3, 12, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(11, 0, 9f, 6f);
        expect(12, 0, 1f, 4f);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(11, 0, 1f, 4f);
        expect(12, 0, 9f, 6f);
    }

    @Test
    void helperReadsFollowBothImageRebindingAndTheSelectedUniform() {
        Assumptions.assumeTrue(device.isVulkan());
        var p = program("""
            uniform sampler2D history;
            uniform sampler2D extra;
            layout(binding=2, r32f) coherent uniform image2D dst;
            vec4 fetch(sampler2D s, ivec2 p) { return texelFetch(s, p, 0); }
            void main() {
                ivec2 xy = ivec2(gl_GlobalInvocationID.xy);
                if (xy.x >= textureSize(history, 0).x) return;
                imageStore(dst, xy, vec4(11));
                memoryBarrierImage();
                imageStore(dst, xy, fetch(history, xy) + fetch(extra, xy));
            }
            """);
        assertTrue(p.linked, p.infoLog);
        texture(11, 1f);
        texture(12, 5f);
        texture(13, 20f);
        p.samplerTextureUnits.put("history", 4);
        p.samplerTextureUnits.put("extra", 5);
        state.bindTexture(4, GL11.GL_TEXTURE_2D, 11);
        state.bindTexture(5, GL11.GL_TEXTURE_2D, 12);
        bind(2, 11, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(11, 0, 16f, 18f);
        bind(2, 13, 0);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(13, 0, 21f, 25f);
        bind(3, 12, 0);
        p.imageTextureUnits.put("dst", 3);
        compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
        expect(12, 0, 27f, 29f);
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
    void relinkUpdatesIntegerSamplerTypesAndPreservesSampleValues() {
        int shader = shaders.createShader(GL43.GL_COMPUTE_SHADER);
        int program = shaders.createProgram();
        shaders.attachShader(program, shader);
        texture(84, 99f);
        bind(1, 84, 0);
        String[] types = {"isampler2D", "usampler2D", "sampler2D"};
        int[] formats = {GL30.GL_R32I, GL30.GL_R32UI, GL30.GL_R32F};
        float[] expected = {-7f, 19f, 3.5f};
        for (int iteration = 0; iteration < types.length; iteration++) {
            shaders.shaderSource(shader, """
                #version 460 core
                layout(local_size_x=1) in;
                layout(binding=0) uniform %s src;
                layout(binding=1,r32f) writeonly uniform image2D dst;
                void main() {
                    ivec2 xy = ivec2(gl_GlobalInvocationID.xy);
                    imageStore(dst, xy, vec4(float(texelFetch(src, xy, 0).r)));
                }
                """.formatted(types[iteration]));
            shaders.compileShader(shader);
            assertTrue(shaders.isCompiled(shader), shaders.getShaderInfoLog(shader));
            shaders.linkProgram(program);
            var linked = shaders.getProgram(program);
            assertTrue(linked.linked, linked.infoLog);
            assertEquals(iteration == 0 ? linked.computeIntegerSamplers : 0, linked.computeSignedIntegerSamplers);
            if (iteration < 2) assertNotEquals(0, linked.computeIntegerSamplers);
            else assertEquals(0, linked.computeIntegerSamplers);
            int input = 80 + iteration;
            assertNotEquals(0L, resources.createTexture(input, GL11.GL_TEXTURE_2D, formats[iteration], 2, 1, 1, 1));
            try (var stack = MemoryStack.stackPush()) {
                var bytes = stack.malloc(8);
                if (iteration == 2) bytes.putFloat(expected[iteration]).putFloat(expected[iteration]);
                else bytes.putInt((int) expected[iteration]).putInt((int) expected[iteration]);
                TextureTransfers.upload(device, frames, resources, input, 0, 0, 0, 0, 2, 1, 1, bytes.flip());
            }
            shaders.changeCurrentProgram(state, program);
            state.bindTexture(0, GL11.GL_TEXTURE_2D, input);
            compute.executeComputeDispatch(state, 2, 1, 1, 0, false);
            expect(84, 0, expected[iteration], expected[iteration]);
        }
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
            movedSamplerCopies.releaseAll();
            sampledViews.shutdown();
            pipelines.shutdown();
            fullscreen.shutdown();
            shaders.shutdown();
            resources.shutdown();
            device.shutdown();
        }
        MemoryUtilities.nmemFree(state.vboBindingsAddr);
        state.eboBinding.free();
        state.cachedViewport.free();
        state.cachedScissor.free();
        state.cachedBlendColor.free();
        state.fragSamplerBindings.free();
        state.vertSamplerBindings.free();
        SDL_QuitSubSystem(SDL_INIT_VIDEO);
    }
}
