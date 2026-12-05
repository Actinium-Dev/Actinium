package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineApplier;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.IndirectReadbackSnapshots;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryPrimitives.Batch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.sdl.SDLInit.*;

@Tag("sdl-gpu-device")
class NativeGeometryDispatchTest {
    private final Device device = new Device();
    private final ContextState state = new ContextState();
    private FrameManager frames;
    private ResourceManager resources;
    private ShaderManager shaders;
    private PipelineApplier uniforms;
    private ComputeBinder compute;
    private GeometryDispatcher dispatcher;

    @BeforeEach
    void start() {
        assertTrue(SDL_InitSubSystem(SDL_INIT_VIDEO), SDLError::SDL_GetError);
        assertTrue(device.createDevice(), SDLError::SDL_GetError);
        frames = new FrameManager(device);
        resources = new ResourceManager(device, frames);
        frames.setResourceManager(resources);
        shaders = new ShaderManager(device);
        shaders.setUniformReleaseListener(state::releaseUniformStaging);
        uniforms = new PipelineApplier(frames, resources, shaders, null, null, null, null, null, null, null);
        compute = new ComputeBinder(frames, resources, shaders, new SamplerBinder(device, resources, shaders));
        dispatcher = new GeometryDispatcher(frames, resources, shaders, uniforms, compute);
        dispatcher.setBufferReadback(this::readBuffer);
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
    }

    private void attach(int program, int stage, String source) {
        int shader = shaders.createShader(stage);
        try {
            shaders.shaderSource(shader, "#version 460 core\n" + source);
            shaders.compileShader(shader);
            shaders.attachShader(program, shader);
        } finally {
            shaders.deleteShader(shader);
        }
    }

    private void link(String vs, String gs) {
        int id = shaders.createProgram();
        attach(id, GL20.GL_VERTEX_SHADER, vs);
        attach(id, GL32.GL_GEOMETRY_SHADER, gs);
        attach(id, GL20.GL_FRAGMENT_SHADER, "layout(location=0) out vec4 pixel; void main(){ pixel=vec4(1); }");
        shaders.linkProgram(id);
        state.boundProgram = id;
        state.boundProgramObj = shaders.getProgram(id);
        assertTrue(state.boundProgramObj.linked, state.boundProgramObj.infoLog);
    }

    private int storage(int... words) {
        int id = resources.genBuffer();
        long handle = resources.createBuffer(id, SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ
            | SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE, words.length * Integer.BYTES);
        assertNotEquals(0, handle);
        try (var stack = MemoryStack.stackPush()) {
            var bytes = stack.malloc(words.length * Integer.BYTES);
            bytes.asIntBuffer().put(words);
            resources.uploadToBuffer(frames.ensureCopyPass(), bytes, handle, 0, false);
        }
        return id;
    }

    private void readBuffer(long handle, int offset, int size, ByteBuffer destination) {
        frames.submitMidFrame();
        long command = SDL_AcquireGPUCommandBuffer(device.getDevice());
        assertNotEquals(0, command, SDLError::SDL_GetError);
        resources.downloadFromBuffer(command, handle, offset, size, destination);
    }

    private int[] read(int id, int count) {
        try (var stack = MemoryStack.stackPush()) {
            var data = stack.malloc(count * Integer.BYTES);
            readBuffer(resources.getBufferHandle(id), 0, data.remaining(), data);
            int[] result = new int[count];
            data.flip().asIntBuffer().get(result);
            return result;
        }
    }

    @Test
    void capturedComputeBindingsInvalidateTheWrittenSnapshotAfterGlRebinding() {
        int target = storage(7);
        int rebound = storage(99);
        int id = shaders.createProgram();
        attach(id, GL43.GL_COMPUTE_SHADER, """
            layout(local_size_x=1) in;
            layout(std430, binding=3) buffer Data { int value; };
            void main() { value += 5; }
            """);
        shaders.linkProgram(id);
        state.boundProgram = id;
        state.boundProgramObj = shaders.getProgram(id);
        assertTrue(state.boundProgramObj.linked, state.boundProgramObj.infoLog);
        state.boundSsboByIndex[3] = rebound;
        long targetHandle = resources.getBufferHandle(target);
        long reboundHandle = resources.getBufferHandle(rebound);
        long[] overrides = new long[ContextState.MAX_INDEXED_BUFFERS];
        overrides[3] = targetHandle;
        compute.setReadWriteStorageBufferOverrides(overrides);
        AtomicInteger downloads = new AtomicInteger();
        try (var snapshots = new IndirectReadbackSnapshots((handle, offset, size, out) -> {
            downloads.incrementAndGet();
            readBuffer(handle, offset, size, out);
        }); var stack = MemoryStack.stackPush()) {
            compute.setBufferWrittenListener(snapshots::invalidateHandle);
            ByteBuffer result = stack.malloc(4);
            snapshots.read(target, targetHandle, 4, 0, result);
            assertEquals(7, result.getInt(0));
            snapshots.read(rebound, reboundHandle, 4, 0, result.clear());
            assertEquals(99, result.getInt(0));
            for (int update = 1; update <= 2; update++) {
                compute.executeComputeDispatch(state, 1, 1, 1, 0, false);
                snapshots.read(target, targetHandle, 4, 0, result.clear());
                assertEquals(7 + 5 * update, result.getInt(0));
                snapshots.read(rebound, reboundHandle, 4, 0, result.clear());
                assertEquals(99, result.getInt(0));
                assertEquals(2 + update, downloads.get());
            }
        }
    }

    @Test
    void geometryStorageRangesObserveOrderedAliasWritesAndTheirOwnArrayLengths() {
        link("void main(){ gl_Position = vec4(0,0,0,1); }", """
            layout(points) in;
            layout(points,max_vertices=1) out;
            layout(std430,binding=4) coherent readonly buffer Inputs { ivec4 header; int src[]; };
            layout(std430,binding=5) coherent buffer Outputs { uvec2 dst[]; };
            layout(std430,binding=6) buffer Result { int observed, inputLength, outputLength; };
            uniform int readIndex;
            void main(){
                dst[2].x = uint(header.x + 7);
                memoryBarrierBuffer();
                observed = src[readIndex];
                inputLength = src.length();
                outputLength = dst.length();
                gl_Position=gl_in[0].gl_Position; EmitVertex();
            }
            """);
        var owner = state.boundProgramObj;
        int location = shaders.getUniformLocation(state.boundProgram, "readIndex");
        int result = storage(0, 0, 0);
        state.rasterizerDiscard = true;
        state.boundSsboByIndex[6] = result;
        for (int offset : new int[]{0, 256, 512}) {
            int[] initial = new int[257];
            initial[0] = 11;
            initial[4] = 73;
            initial[256] = 91;
            int buffer = storage(initial);
            state.boundSsboByIndex[4] = buffer;
            state.boundSsboByIndex[5] = buffer;
            state.ssboRangeOffset[4] = 0;
            state.ssboRangeSize[4] = 512;
            state.ssboRangeOffset[5] = offset;
            state.ssboRangeSize[5] = offset == 0 ? 512 : 384;
            int writeWord = offset / 4 + 4;
            int index = offset == 512 ? 0 : writeWord - 4;
            uniforms.putUniform(state, location, new float[]{Float.intBitsToFloat(index)});
            dispatcher.dispatch(state, owner.geometry, new Batch(new int[]{0}, new int[]{0}),
                1, 0, 0, 0, count -> fail("Discarded draw reached raster"));
            initial[writeWord] = 18;
            assertArrayEquals(initial, read(buffer, initial.length));
            assertArrayEquals(new int[]{initial[4 + index], 124, (int) state.ssboRangeSize[5] / 8}, read(result, 3));
        }
    }

    @Test
    void vertexAtomicsShareTransitivelyOverlappingStorageRanges() {
        link("""
            layout(std430,binding=4) coherent buffer First { int a[]; };
            layout(std430,binding=5) coherent buffer Middle { int b[]; };
            layout(std430,binding=6) coherent readonly buffer Last { int c[]; };
            layout(std430,binding=7) buffer Result { int prev, tail, total; };
            void main(){
                atomicAdd(a[64], 9);
                memoryBarrierBuffer();
                prev = atomicAdd(b[0], 4);
                b[64] = prev + a[64];
                memoryBarrierBuffer();
                tail = c[0];
                total = a.length() + b.length() + c.length();
                gl_Position=vec4(0,0,0,1);
            }
            """, """
            layout(points) in;
            layout(points,max_vertices=1) out;
            void main(){ gl_Position=gl_in[0].gl_Position; EmitVertex(); }
            """);
        int[] initial = new int[261];
        initial[128] = 3;
        initial[260] = 91;
        int shared = storage(initial);
        int result = storage(0, 0, 0);
        for (int i = 0; i < 3; i++) {
            int slot = 4 + i;
            state.boundSsboByIndex[slot] = shared;
            state.ssboRangeOffset[slot] = 256L * (i + 1);
            state.ssboRangeSize[slot] = 272;
        }
        state.boundSsboByIndex[7] = result;
        state.rasterizerDiscard = true;
        dispatcher.dispatch(state, state.boundProgramObj.geometry, new Batch(new int[]{0}, new int[]{0}),
            1, 0, 0, 0, count -> fail("Discarded draw reached raster"));
        assertArrayEquals(new int[]{12, 28, 204}, read(result, 3));
        initial[128] = 16;
        initial[192] = 28;
        assertArrayEquals(initial, read(shared, initial.length));
    }

    @Test
    void ssboWritesReachGpuBackedUniformBlocksAndCpuBackedStorageRanges() {
        link("""
            layout(std430,binding=0) buffer GpuStore { int value; };
            layout(std430,binding=1) buffer CpuStore { int counter; };
            void main(){ value = atomicAdd(counter, 2); gl_Position=vec4(0,0,0,1); }
            """, """
            layout(points) in;
            layout(points,max_vertices=1) out;
            layout(std140,binding=3) uniform Factors { int previous; };
            layout(std430,binding=1) buffer CpuStore { int counter; };
            void main(){ atomicAdd(counter, previous); gl_Position=gl_in[0].gl_Position; EmitVertex(); }
            """);
        int gpu = storage(11, 0, 0, 0, 0);
        int cpu = resources.genBuffer();
        resources.recordBufferSizeOnly(cpu, 12);
        ByteBuffer shadow = resources.getOrAllocUboShadow(cpu, 12);
        shadow.asIntBuffer().put(new int[]{100, 3, 101});
        state.boundSsboByIndex[0] = gpu;
        state.ssboRangeOffset[0] = 4;
        state.ssboRangeSize[0] = 16;
        state.boundUboByIndex[3] = gpu;
        state.uboRangeOffset[3] = 4;
        state.uboRangeSize[3] = 16;
        state.boundSsboByIndex[1] = cpu;
        state.ssboRangeOffset[1] = 4;
        state.ssboRangeSize[1] = 4;
        state.rasterizerDiscard = true;
        for (int result : new int[]{8, 18}) {
            dispatcher.dispatch(state, state.boundProgramObj.geometry, new Batch(new int[]{0}, new int[]{0}),
                1, 0, 0, 0, count -> fail("Discarded draw reached raster"));
            int[] values = new int[3];
            shadow.asIntBuffer().get(values);
            assertArrayEquals(new int[]{100, result, 101}, values);
        }
        assertArrayEquals(new int[]{11, 8}, read(gpu, 2));
    }

    @Test
    void consecutiveDrawsPreserveRangeLengthUniformsAndVertexSideEffects() {
        link("""
            flat out int value;
            layout(std430,binding=0) buffer Counter { uint visits; };
            uniform int bias;
            void main() {
                atomicAdd(visits, 1u);
                value=gl_VertexID + gl_InstanceID*10 + gl_BaseInstance + gl_DrawID + gl_BaseVertex + bias;
                gl_Position=vec4(0,0,0,1);
            }
            """, """
            layout(points) in;
            layout(points,max_vertices=1) out;
            flat in int value[];
            layout(std430,binding=1) buffer Result { int data[]; };
            void main() {
                atomicAdd(data[gl_PrimitiveIDIn], value[0]);
                atomicAdd(data[3], data.length());
                gl_Position=gl_in[0].gl_Position;
                EmitVertex();
            }
            """);
        int counter = storage(0);
        int result = storage(11, 0, 0, 0, 0, 22);
        state.boundSsboByIndex[0] = counter;
        state.boundSsboByIndex[1] = result;
        state.ssboRangeOffset[1] = 4;
        state.ssboRangeSize[1] = 16;
        var owner = state.boundProgramObj;
        var batch = new Batch(new int[]{2, 4}, new int[]{0, 1, 0});
        int[] bindings = state.boundSsboByIndex.clone();
        int bias = shaders.getUniformLocation(state.boundProgram, "bias");
        assertTrue(bias >= 0);
        for (int delta : new int[]{1, 3}) {
            uniforms.putUniform(state, bias, new float[]{Float.intBitsToFloat(delta)});
            dispatcher.dispatch(state, owner.geometry, batch, 2, 5, -1, 7, slots -> {
                assertSame(owner, state.boundProgramObj);
                assertEquals(6, slots);
            });
            assertArrayEquals(bindings, state.boundSsboByIndex);
            assertEquals(4, state.ssboRangeOffset[1]);
            assertEquals(16, state.ssboRangeSize[1]);
        }
        assertArrayEquals(new int[]{8}, read(counter, 1));
        assertArrayEquals(new int[]{11, 80, 88, 80, 48, 22}, read(result, 6));
    }

    @Test
    void vertexSamplerAndGeometryImageObserveClearsRebindingAndUniformBlockRange() {
        link("""
            uniform sampler2D sourceCell;
            layout(r32f) writeonly uniform image2D stageCell;
            void main(){
                imageStore(stageCell, ivec2(0), texelFetch(sourceCell,ivec2(0),0));
                gl_Position=vec4(0,0,0,1);
            }
            """, """
            layout(points) in;
            layout(points,max_vertices=1) out;
            layout(r32f) readonly uniform image2D stageCell;
            layout(std140,binding=3) uniform Factors { int factor; };
            layout(std430,binding=1) buffer Result { int sum; };
            void main(){
                atomicAdd(sum, int(imageLoad(stageCell,ivec2(0)).r) * factor);
                gl_Position=gl_in[0].gl_Position; EmitVertex();
            }
            """);
        int result = storage(0);
        state.boundSsboByIndex[1] = result;
        int factors = resources.genBuffer();
        resources.recordBufferSizeOnly(factors, 32);
        resources.getOrAllocUboShadow(factors, 32).putInt(16, 3);
        state.boundUboByIndex[3] = factors;
        state.uboRangeOffset[3] = 16;
        state.uboRangeSize[3] = 16;
        var owner = state.boundProgramObj;
        int stageTexture = 45;
        assertNotEquals(0, resources.createTexture(stageTexture, GL11.GL_TEXTURE_2D, GL30.GL_R32F, 1, 1, 1, 1));
        owner.imageTextureUnits.put("stageCell", 4);
        state.boundStorageTextureByUnit[4] = stageTexture;
        state.boundStorageTextureAccess[4] = GL15.GL_READ_WRITE;
        state.boundStorageTextureFormat[4] = GL30.GL_R32F;
        state.rasterizerDiscard = true;
        for (int unit : new int[]{2, 7}) {
            int texture = 100 + unit;
            long handle = resources.createTexture(texture, GL11.GL_TEXTURE_2D, GL30.GL_R32F, 1, 1, 1, 1);
            assertNotEquals(0, handle);
            FBOClearTracker.recordPendingColorClear(state, handle, unit, 0, 0, 1);
            owner.samplerTextureUnits.put("sourceCell", unit);
            state.boundTextures[unit] = texture;
            dispatcher.dispatch(state, owner.geometry, new Batch(new int[]{0}, new int[]{0}),
                1, 0, 0, 0, slots -> fail("Discarded draw reached raster"));
        }
        assertArrayEquals(new int[]{27}, read(result, 1));
    }

    @Test
    void provokingConventionChangesBetweenDrawsUsingTheSameOutputBuffer() {
        link("void main(){gl_Position=vec4(0,0,0,1);}", """
            layout(points) in;
            layout(triangle_strip,max_vertices=3) out;
            flat out int label;
            void main(){
                for(int i=0;i<3;i++){
                    label=i+1;
                    gl_Position=gl_in[0].gl_Position;
                    EmitVertex();
                }
            }
            """);
        var geometry = state.boundProgramObj.geometry;
        var layout = geometry.plan().outputRecord();
        int labelOffset = layout.fields().stream().filter(field -> field.source().equals("label"))
            .findFirst().orElseThrow().offset();
        int result = storage(0, 0);
        int slot = geometry.bindings().vertexBinding();
        int saved = storage(7);
        state.boundSsboByIndex[slot] = saved;
        long dst = resources.getBufferHandle(result);
        for (int i = 0; i < 2; i++) {
            state.firstProvoking = i == 1;
            int offset = i * Integer.BYTES;
            dispatcher.dispatch(state, geometry, new Batch(new int[]{1}, new int[]{0}), 1, 0, 0, 0, count -> {
                assertEquals(3, count);
                long src = resources.getBufferHandle(state.boundSsboByIndex[slot]);
                try (var stack = MemoryStack.stackPush()) {
                    SDL_CopyGPUBufferToBuffer(frames.ensureCopyPass(),
                        SDL_GPUBufferLocation.calloc(stack).buffer(src).offset(labelOffset),
                        SDL_GPUBufferLocation.calloc(stack).buffer(dst).offset(offset), Integer.BYTES, false);
                }
            });
            assertEquals(saved, state.boundSsboByIndex[slot]);
        }
        assertArrayEquals(new int[]{3, 1}, read(result, 2));
    }

    @Test
    void gsTilesRetainGlobalPrimitiveAndInstanceOrdinals() {
        link("""
            flat out int instance;
            void main(){ instance=gl_InstanceID; gl_Position=vec4(0,0,0,1); }
            """, """
            layout(points) in;
            layout(points,max_vertices=1) out;
            flat in int instance[];
            layout(std430,binding=1) buffer Result { uint edges[2]; };
            void main() {
                if (gl_PrimitiveIDIn==65535) atomicAdd(edges[0], 1u);
                if (instance[0]==65535) atomicAdd(edges[1], 1u);
                gl_Position=gl_in[0].gl_Position; EmitVertex();
            }
            """);
        int result = storage(0, 0);
        state.boundSsboByIndex[1] = result;
        state.rasterizerDiscard = true;
        int count = InvocationDispatch.MAX_GROUPS_PER_DISPATCH + 1;
        dispatcher.dispatch(state, state.boundProgramObj.geometry,
            new Batch(new int[]{0}, new int[count]), 1, 0, 0, 0, slots -> fail("Discarded draw reached raster"));
        dispatcher.dispatch(state, state.boundProgramObj.geometry,
            new Batch(new int[]{0}, new int[]{0}), count, 0, 0, 0, slots -> fail("Discarded draw reached raster"));
        assertArrayEquals(new int[]{1, 1}, read(result, 2));
    }

    @AfterEach
    void close() {
        if (frames != null) {
            dispatcher.close();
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
