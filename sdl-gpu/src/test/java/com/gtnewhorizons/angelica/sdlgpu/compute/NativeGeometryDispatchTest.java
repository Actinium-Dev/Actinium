package com.gtnewhorizons.angelica.sdlgpu.compute;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.pipeline.PipelineApplier;
import com.gtnewhorizons.angelica.sdlgpu.resource.FBOClearTracker;
import com.gtnewhorizons.angelica.sdlgpu.resource.PersistentMapping;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryPrimitives;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryPrimitives.Batch;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.RecordLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL44;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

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
        var compute = new ComputeBinder(frames, resources, shaders, new SamplerBinder(device, resources));
        dispatcher = new GeometryDispatcher(frames, resources, shaders, uniforms, compute);
        frames.setBufferReadback(this::readBuffer);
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
        bindProgram(id);
    }

    private void bindProgram(int id) {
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
        var data = MemoryUtilities.memAlloc(count * Integer.BYTES);
        try {
            readBuffer(resources.getBufferHandle(id), 0, data.remaining(), data);
            int[] result = new int[count];
            data.flip().asIntBuffer().get(result);
            return result;
        } finally {
            MemoryUtilities.memFree(data);
        }
    }

    @Test
    void geometryLengthsUseTheUserRangeWhileTheStageBorrowsAnotherBinding() {
        link("void main(){ gl_Position = vec4(7,0,0,1); }", """
            layout(points) in;
            layout(points,max_vertices=1) out;
            layout(std430,binding=4) readonly buffer Inputs { int src[]; };
            layout(std430,binding=6) buffer Result { int count, position; };
            void main(){
                count = src.length();
                position = int(gl_in[0].gl_Position.x);
                gl_Position = gl_in[0].gl_Position; EmitVertex();
            }
            """);
        var geometry = state.boundProgramObj.geometry;
        int internal = geometry.bindings().inputBinding();
        int source = storage(1, 2, 3, 4);
        int result = storage(-1, -1);
        state.rasterizerDiscard = true;
        state.boundSsboByIndex[internal] = source;
        state.ssboRangeOffset[internal] = 4;
        state.ssboRangeSize[internal] = 1;
        state.boundSsboByIndex[4] = source;
        state.boundSsboByIndex[6] = result;
        for (int bytes : new int[]{3, 12, 1}) {
            state.ssboRangeSize[4] = bytes;
            dispatcher.dispatch(state, geometry, new Batch(new int[]{0}, new int[]{0}),
                1, 0, 0, 0, (count, elements) -> fail("Discarded draw reached raster"));
            assertArrayEquals(new int[]{bytes / Integer.BYTES, 7}, read(result, 2));
            assertEquals(source, state.boundSsboByIndex[internal]);
            assertEquals(4, state.ssboRangeOffset[internal]);
            assertEquals(1, state.ssboRangeSize[internal]);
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
                1, 0, 0, 0, (count, elements) -> fail("Discarded draw reached raster"));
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
            1, 0, 0, 0, (count, elements) -> fail("Discarded draw reached raster"));
        assertArrayEquals(new int[]{12, 28, 204}, read(result, 3));
        initial[128] = 16;
        initial[192] = 28;
        assertArrayEquals(initial, read(shared, initial.length));
    }

    @Test
    void geometryReadsSeparateRangesOfOneMappedUniformBuffer() {
        link("void main(){ gl_Position=vec4(0,0,0,1); }", """
            layout(points) in;
            layout(points,max_vertices=1) out;
            layout(std140,binding=3) uniform Factors { ivec4 factors; };
            layout(std140,binding=4) uniform Offset { ivec4 offset; };
            layout(std430,binding=1) buffer Result { ivec2 values; };
            void main(){
                values=ivec2(factors.x,offset.y);
                gl_Position=gl_in[0].gl_Position; EmitVertex();
            }
            """);
        int result = storage(0, 0);
        state.boundSsboByIndex[1] = result;
        state.rasterizerDiscard = true;
        int size = 512 + 16;
        int buffer = storage(new int[size / Integer.BYTES]);
        var data = MemoryUtilities.memCalloc(size);
        assertTrue(resources.putPersistentMappingIfAbsent(buffer, new PersistentMapping(data, 0, size,
            GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT)));
        state.boundUboByIndex[3] = state.boundUboByIndex[4] = buffer;
        state.uboRangeOffset[3] = 256;
        state.uboRangeOffset[4] = 512;
        state.uboRangeSize[3] = state.uboRangeSize[4] = 16;
        for (int value : new int[]{9, 13}) {
            data.putInt(256, value).putInt(512 + Integer.BYTES, -value);
            dispatcher.dispatch(state, state.boundProgramObj.geometry, new Batch(new int[]{0}, new int[]{0}),
                1, 0, 0, 0, (slots, elements) -> fail("Discarded draw reached raster"));
            assertArrayEquals(new int[]{value, -value}, read(result, 2));
        }
    }

    @Test
    void geometryChecksAllExecutingStagesBeforeVertexSideEffects() {
        int id = shaders.createProgram();
        attach(id, GL20.GL_VERTEX_SHADER, """
            layout(std430,binding=1) buffer Result { int vertices; };
            void main(){ atomicAdd(vertices, 1); gl_Position=vec4(0,0,0,1); }
            """);
        attach(id, GL32.GL_GEOMETRY_SHADER, """
            layout(points) in;
            layout(points,max_vertices=1) out;
            layout(std140,binding=3) uniform Movement { vec4 offset; };
            void main(){ gl_Position=gl_in[0].gl_Position + offset; EmitVertex(); }
            """);
        attach(id, GL20.GL_FRAGMENT_SHADER, """
            layout(std140,binding=4) uniform Paint { vec4 tint; };
            layout(location=0) out vec4 pixel;
            void main(){ pixel=tint; }
            """);
        bindProgram(id);
        var geometry = state.boundProgramObj.geometry;
        var point = new Batch(new int[]{0}, new int[]{0});
        int counter = storage(0);
        state.boundSsboByIndex[1] = counter;
        state.boundUboByIndex[3] = storage(0, 0, 0, 0);
        dispatcher.dispatch(state, geometry, point, 1, 0, 0, 0, (n, elements) -> fail("Missing fragment block"));
        assertEquals(0, read(counter, 1)[0]);
        state.rasterizerDiscard = true;
        state.uboRangeSize[3] = Integer.BYTES;
        dispatcher.dispatch(state, geometry, point, 1, 0, 0, 0, (n, elements) -> fail("Incomplete geometry block"));
        assertEquals(0, read(counter, 1)[0]);
        state.uboRangeSize[3] = 0;
        dispatcher.dispatch(state, geometry, point, 1, 0, 0, 0, (n, elements) -> fail("Discarded draw reached raster"));
        assertEquals(1, read(counter, 1)[0]);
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
                1, 0, 0, 0, (count, elements) -> fail("Discarded draw reached raster"));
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
            dispatcher.dispatch(state, owner.geometry, batch, 2, 5, -1, 7, (slots, elements) -> {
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
            state.bindTexture(unit, GL11.GL_TEXTURE_2D, texture);
            state.bindTexture(unit, GL30.GL_TEXTURE_2D_ARRAY, resources.genTexture());
            dispatcher.dispatch(state, owner.geometry, new Batch(new int[]{0}, new int[]{0}),
                1, 0, 0, 0, (slots, elements) -> fail("Discarded draw reached raster"));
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
            dispatcher.dispatch(state, geometry, new Batch(new int[]{1}, new int[]{0}), 1, 0, 0, 0, (count, elements) -> {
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
            new Batch(new int[]{0}, new int[count]), 1, 0, 0, 0, (slots, elements) -> fail("Discarded draw reached raster"));
        dispatcher.dispatch(state, state.boundProgramObj.geometry,
            new Batch(new int[]{0}, new int[]{0}), count, 0, 0, 0, (slots, elements) -> fail("Discarded draw reached raster"));
        assertArrayEquals(new int[]{1, 1}, read(result, 2));
    }

    private static int wordOffset(RecordLayout layout, String field) {
        return layout.fields().stream().filter(f -> f.source().equals(field)).findFirst().orElseThrow().offset() / Integer.BYTES;
    }

    private GeometryDispatcher smallDispatcher(int range) {
        var compute = new ComputeBinder(frames, resources, shaders, new SamplerBinder(device, resources));
        var limited = new GeometryDispatcher(frames, resources, shaders, uniforms, compute, range);
        return limited;
    }

    @Test
    void vertexPagesRetainStripAndFanOrderDrawParametersAndSingleVertexWrites() {
        link("""
            layout(location=0) in int material;
            layout(location=1) in int instanceValue;
            layout(std430,binding=0) buffer Visits { uint visited[]; };
            flat out ivec4 id;
            void main() {
                atomicAdd(visited[gl_VertexID], 1u);
                id = ivec4(gl_VertexID, gl_InstanceID, material + instanceValue, gl_BaseInstance + gl_DrawID + gl_BaseVertex);
                gl_Position = vec4(0,0,0,1);
            }
            """, """
            layout(triangles) in;
            layout(points,max_vertices=1) out;
            flat in ivec4 id[];
            flat out ivec4 order;
            flat out ivec4 attributes;
            void main() {
                order = ivec4(id[0].x, id[1].x, id[2].x, gl_PrimitiveIDIn);
                attributes = id[0];
                gl_Position = gl_in[0].gl_Position;
                EmitVertex();
            }
            """);
        int[] values = new int[2600];
        for (int i = 0; i < values.length; i++) values[i] = 3 * i;
        int vbo = storage(values);
        var vao = state.currentVao;
        for (int loc = 0; loc < 2; loc++) {
            vao.attribEnabled[loc] = vao.attribIsInteger[loc] = true;
            vao.attribSize[loc] = 1;
            vao.attribType[loc] = GL11.GL_INT;
            vao.bindingBuffer[loc] = vbo;
            vao.bindingStride[loc] = Integer.BYTES;
        }
        int instanceStart = 2500;
        vao.bindingOffset[1] = instanceStart * Integer.BYTES;
        vao.bindingDivisor[1] = 2;
        int visits = storage(new int[values.length]);
        state.boundSsboByIndex[0] = visits;
        int vertexCount = 163;
        int instances = 3, baseInstance = 7, baseVertex = -4, drawId = 11;
        var geometry = state.boundProgramObj.geometry;
        var layout = geometry.plan().outputRecord();
        int stride = layout.stride() / Integer.BYTES;
        int order = wordOffset(layout, "order");
        int attributes = wordOffset(layout, "attributes");
        int range = 4096;
        int[] expected = new int[values.length];
        try (var limited = smallDispatcher(range)) {
            for (int mode : new int[]{GL11.GL_TRIANGLE_STRIP, GL11.GL_TRIANGLE_FAN}) {
                var batch = GeometryPrimitives.arrays(mode, 5, vertexCount);
                batch.vertexIds()[1] = 2200;
                int[] drawn = {0};
                limited.dispatch(state, geometry, batch, instances, baseInstance, baseVertex, drawId, (count, elements) -> {
                    int output = state.boundSsboByIndex[geometry.bindings().vertexBinding()];
                    assertTrue(resources.getBufferSize(output) <= range);
                    int[] records = read(output, count * stride);
                    for (int i = 0; i < count; i++) {
                        int instance = drawn[0] / (vertexCount - 2);
                        int primitive = drawn[0]++ % (vertexCount - 2);
                        int from = i * stride;
                        for (int j = 0; j < 3; j++) {
                            int source = batch.corners()[primitive * 3 + j];
                            assertEquals(batch.vertexIds()[source], records[from + order + j]);
                        }
                        assertEquals(primitive, records[from + order + 3]);
                        int first = records[from + order];
                        assertEquals(instance, records[from + attributes + 1]);
                        assertEquals(values[first] + values[instanceStart + baseInstance + instance / 2], records[from + attributes + 2]);
                        assertEquals(baseInstance + baseVertex + drawId, records[from + attributes + 3]);
                    }
                });
                assertEquals(instances * (vertexCount - 2), drawn[0]);
                for (int id : batch.vertexIds()) expected[id] += instances;
            }
        }
        assertArrayEquals(expected, read(visits, expected.length));
    }

    @Test
    void scratchGrowthRespectsTheBoundRangeAndLeavesUserStorageIntact() {
        link("void main() { gl_Position = vec4(0,0,0,1); }", """
            layout(points) in;
            layout(points,max_vertices=1) out;
            layout(std430,binding=0) buffer Stats { int counts[]; };
            void main() {
                atomicAdd(counts[counts.length() - 1], 1);
                gl_Position = gl_in[0].gl_Position;
                EmitVertex();
            }
            """);
        int range = 4096;
        int[] expected = new int[range / Integer.BYTES + 33];
        int stats = storage(expected);
        state.boundSsboByIndex[0] = stats;
        var geometry = state.boundProgramObj.geometry;
        int maximum = range / geometry.plan().outputRecord().stride();
        try (var limited = smallDispatcher(range)) {
            for (int size : new int[]{maximum * 3 / 4, maximum, maximum + 1}) {
                var batch = new Batch(new int[]{0}, new int[size]);
                limited.dispatch(state, geometry, batch, 1, 0, 0, 0, (count, elements) -> {
                    int output = state.boundSsboByIndex[geometry.bindings().vertexBinding()];
                    assertTrue(resources.getBufferSize(output) <= range);
                });
                expected[expected.length - 1] += size;
                assertArrayEquals(expected, read(stats, expected.length));
            }
        }
    }

    @Test
    void patchIndicesSpanSeveralWindowsWithoutReplayingSharedVertices() {
        int id = shaders.createProgram();
        attach(id, GL20.GL_VERTEX_SHADER, """
            layout(std430,binding=0) buffer Visits { uint visits[]; };
            flat out ivec2 source;
            void main() {
                source = ivec2(gl_VertexID, gl_InstanceID);
                atomicAdd(visits[gl_VertexID], 1u);
                gl_Position = vec4(0,0,0,1);
            }
            """);
        attach(id, GL40.GL_TESS_EVALUATION_SHADER, """
            layout(triangles,equal_spacing,ccw) in;
            flat in ivec2 source[];
            layout(std430,binding=0) buffer Visits { uint visits[]; };
            void main() {
                int row = 3 + 2 * gl_PrimitiveID + source[0].y;
                int order = 100 * source[0].x + 10 * source[1].x + source[2].x;
                atomicAdd(visits[row], uint(order));
                gl_Position = gl_in[0].gl_Position;
            }
            """);
        attach(id, GL20.GL_FRAGMENT_SHADER, "layout(location=0) out vec4 c; void main(){ c = vec4(1); }");
        bindProgram(id);
        int patches = 351, instances = 2;
        int[] expected = new int[3 + patches * instances];
        int visits = storage(expected);
        state.boundSsboByIndex[0] = visits;
        state.rasterizerDiscard = true;
        int[] corners = new int[patches * state.patchVertices];
        for (int i = 0; i < corners.length; i++) corners[i] = (i + i / 3) % 3;
        var batch = new Batch(new int[]{2, 0, 1}, corners);
        try (var limited = smallDispatcher(4096)) {
            limited.dispatch(state, state.boundProgramObj.geometry, batch, instances, 0, 0, 0,
                (count, elements) -> fail("Discarded draw reached raster"));
        }
        for (int vertex : batch.vertexIds()) expected[vertex] = instances;
        int[] order = {201, 12, 120};
        for (int i = 0; i < patches * instances; i++) expected[3 + i] = 3 * order[(i / instances) % 3];
        assertArrayEquals(expected, read(visits, expected.length));
    }

    @Test
    void tessellationPagesRetainPatchIdsAndDoNotRepeatControlOrEvaluation() {
        int id = shaders.createProgram();
        attach(id, GL20.GL_VERTEX_SHADER, """
            flat out int instance;
            void main() { instance = gl_InstanceID; gl_Position = vec4(0,0,0,1); }
            """);
        attach(id, GL40.GL_TESS_CONTROL_SHADER, """
            layout(vertices=32) out;
            flat in int instance[];
            flat out ivec4 source[];
            layout(std430,binding=0) buffer Stats { uvec4 counts[]; };
            void main() {
                source[gl_InvocationID] = ivec4(gl_PrimitiveID, instance[0], gl_InvocationID, gl_PatchVerticesIn);
                gl_out[gl_InvocationID].gl_Position = gl_in[0].gl_Position;
                int row = gl_PrimitiveID * 2 + instance[0];
                atomicAdd(counts[row].x, 1u);
                if (gl_InvocationID == 0) {
                    gl_TessLevelInner[0] = 2;
                    for (int i = 0; i < 3; i++) gl_TessLevelOuter[i] = 2;
                }
            }
            """);
        attach(id, GL40.GL_TESS_EVALUATION_SHADER, """
            layout(triangles,equal_spacing,ccw) in;
            flat in ivec4 source[];
            flat out int item;
            layout(std430,binding=0) buffer Stats { uvec4 counts[]; };
            void main() {
                item = gl_PrimitiveID * 2 + source[31].y;
                atomicAdd(counts[item].y, 1u);
                if (source[31].x != gl_PrimitiveID || source[31].z != 31) atomicAdd(counts[item].w, 1u);
                gl_Position = vec4(gl_TessCoord,1);
            }
            """);
        attach(id, GL32.GL_GEOMETRY_SHADER, """
            layout(triangles) in;
            layout(triangle_strip,max_vertices=12) out;
            flat in int item[];
            layout(std430,binding=0) buffer Stats { uvec4 counts[]; };
            void main() {
                atomicAdd(counts[item[0]].z, 1u);
                if (gl_PrimitiveIDIn != item[0] / 2) atomicAdd(counts[item[0]].w, 1u);
                for (int i = 0; i < 3; i++) { gl_Position = gl_in[i].gl_Position; EmitVertex(); }
            }
            """);
        attach(id, GL20.GL_FRAGMENT_SHADER, "layout(location=0) out vec4 c; void main(){ c = vec4(1); }");
        bindProgram(id);
        int patches = 11, instances = 2;
        int words = 4 * patches * instances;
        int stats = storage(new int[words]);
        state.boundSsboByIndex[0] = stats;
        var batch = GeometryPrimitives.arrays(GL40.GL_PATCHES, 0, patches * state.patchVertices);
        var geometry = state.boundProgramObj.geometry;
        var layout = geometry.plan().outputRecord();
        int position = wordOffset(layout, "gl_Position");
        var reference = new ArrayList<Integer>();
        var split = new ArrayList<Integer>();
        try (var limited = smallDispatcher(4096)) {
            for (var current : List.of(dispatcher, limited)) {
                var positions = current == dispatcher ? reference : split;
                current.dispatch(state, geometry, batch, instances, 0, 0, 0, (count, elements) -> {
                    int output = state.boundSsboByIndex[geometry.bindings().vertexBinding()];
                    int[] data = read(output, count * layout.stride() / Integer.BYTES);
                    for (int slot = 0; slot < count; slot++) {
                        int start = slot * layout.stride() / Integer.BYTES;
                        if (data[start] == 0) continue;
                        for (int axis = 0; axis < 3; axis++) positions.add(data[start + position + axis]);
                    }
                });
            }
        }
        assertEquals(patches * instances * 6 * 3 * 3, reference.size());
        assertEquals(reference, split);
        int[] expected = new int[words];
        for (int row = 0; row < words; row += 4) {
            expected[row] = 2 * 32;
            expected[row + 1] = 2 * 7;
            expected[row + 2] = 2 * 6;
        }
        assertArrayEquals(expected, read(stats, words));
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
