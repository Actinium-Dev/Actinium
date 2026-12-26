package com.gtnewhorizons.angelica.sdlgpu.resource;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.glsm.streaming.GpuModelPoseLayout;
import com.gtnewhorizons.angelica.glsm.streaming.ModelPoseSource;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.compute.ComputeBinder;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.ContextState;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.sampler.SamplerBinder;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUBufferLocation;
import org.lwjgl.sdl.SDL_GPUBufferRegion;
import org.lwjgl.sdl.SDL_GPUTransferBufferCreateInfo;
import org.lwjgl.sdl.SDL_GPUTransferBufferLocation;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO;
import static org.lwjgl.sdl.SDLInit.SDL_InitSubSystem;
import static org.lwjgl.sdl.SDLInit.SDL_QuitSubSystem;

/** Executes the production incremental processor with native SDL resources and compute passes. */
@Tag("sdl-gpu-device")
class NativeModelPoseAppendTest {
    @Test
    void appendsPreserveParentsAcrossGrowthAndClearWhileEarlierOutputsRemainEncoded() {
        assertTrue(SDL_InitSubSystem(SDL_INIT_VIDEO), SDLError::SDL_GetError);
        final Device device = new Device();
        final Source source = new Source();
        final Source other = new Source();
        final int partBytes = 5 * GpuCubeLayout.PART_STRIDE;
        final ByteBuffer input = MemoryUtilities.memAlloc(partBytes);
        final ByteBuffer expected = MemoryUtilities.memAlloc(75 * partBytes);
        FrameManager frames = null;
        ResourceManager resources = null;
        ShaderManager shaders = null;
        SdlGpuModelPoseTransformsImpl transforms = null;
        ByteBuffer actual = null;
        try {
            assertTrue(device.createDevice(), SDLError::SDL_GetError);
            frames = new FrameManager(device);
            resources = new ResourceManager(device, frames);
            frames.setResourceManager(resources);
            shaders = new ShaderManager(device);
            final ContextState state = new ContextState();
            final NativeBackend backend = new NativeBackend(resources, frames, shaders, state);
            final ComputeBinder compute = new ComputeBinder(frames, resources, shaders, new SamplerBinder(device, resources));
            transforms = new SdlGpuModelPoseTransformsImpl(backend, compute, resources, () -> state,
                resources::markBufferContentsDefined, resources::deleteBuffer);
            final int output = resources.genBuffer();
            final long outputHandle = resources.createBuffer(output,
                SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ | SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE, expected.capacity());
            assertNotEquals(0L, outputHandle, SDLError::SDL_GetError);
            final int external = resources.genBuffer();
            assertNotEquals(0L, resources.createBuffer(external,
                SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ | SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE, 768));
            for (int slot = 0; slot < 5; slot++) backend.bindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, slot, external, 256, 256);
            state.boundSSBO = external;
            state.boundCopyReadBuffer = external;
            state.boundCopyWriteBuffer = external;
            final Matrix4f rootPose = new Matrix4f().translate(3, -7, 11).rotateXYZ(.2f, -.3f, .4f).scale(.7f, -1.3f, 2);
            final int root = source.root(rootPose);
            final int first = source.node(-1, root, .1f);
            final int child = source.node(first, root, .2f);
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            int offset = 0;
            submit(transforms, source, new int[] {first, child, first, child, -1}, resources, outputHandle, output,
                external, state, input, expected, offset);
            offset += partBytes;
            assertEquals(source.nodeCount(), transforms.evaluatedNodes());
            final int sentinelProgram = compileSentinel(backend);
            backend.useProgram(sentinelProgram);
            backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, external);
            backend.bindBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 3, external, 0, 256);
            backend.bindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 4, external);
            backend.bindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, output);
            final long stableEvaluations = transforms.evaluatedNodes();
            final long stableUploads = transforms.uploadedBytes();
            final int stableOrders = source.orderBuilds;
            submit(transforms, source, new int[] {child, first, child, first, -1}, resources, outputHandle, output,
                external, state, input, expected, offset);
            offset += partBytes;
            assertEquals(stableEvaluations, transforms.evaluatedNodes());
            assertEquals(stableUploads, transforms.uploadedBytes());
            assertEquals(stableOrders, source.orderBuilds);
            final long sentinelPass = compute.beginBatchedComputeDispatch(state, false);
            assertNotEquals(0L, sentinelPass, SDLError::SDL_GetError);
            try {
                compute.dispatchInBatch(sentinelPass, 1, 1, 1);
            } finally {
                compute.endBatchedComputeDispatch(sentinelPass);
            }
            for (int batch = 0; batch < 70; batch++) {
                final int rootsBefore = source.rootCount();
                final int nodesBefore = source.nodeCount();
                final long evaluationsBefore = transforms.evaluatedNodes();
                final long uploadsBefore = transforms.uploadedBytes();
                final int ordersBefore = source.orderBuilds;
                final int newRoot = source.root(new Matrix4f(rootPose).translate(batch * .01f, .25f, -.5f));
                final int parent = source.node(-1, newRoot, -.15f);
                final int newChild = source.node(parent, newRoot, .35f);
                final int oldParentChild = source.node(child, root, batch * .001f);
                submit(transforms, source, new int[] {first, child, newChild, oldParentChild, -1}, resources,
                    outputHandle, output, external, state, input, expected, offset);
                offset += partBytes;
                assertEquals(source.nodeCount() - nodesBefore, transforms.evaluatedNodes() - evaluationsBefore);
                assertEquals(ordersBefore, source.orderBuilds);
                assertEquals((long) (source.rootCount() - rootsBefore) * GpuModelPoseLayout.ROOT_STRIDE
                    + (long) (source.nodeCount() - nodesBefore) * GpuModelPoseLayout.NODE_STRIDE
                    + (long) (source.nodeCount() - nodesBefore) * Integer.BYTES, transforms.uploadedBytes() - uploadsBefore);
            }
            assertTrue(transforms.copiedBytes() > 0);
            final int sameNodes = source.nodeCount();
            source.clear();
            final int replacement = source.root(new Matrix4f().translate(-101, 203, -307).rotateY(.2f));
            int last = -1;
            for (int node = 0; node < sameNodes; node++) last = source.node(-1, replacement, node * .001f);
            long evaluationsBefore = transforms.evaluatedNodes();
            submit(transforms, source, new int[] {0, 1, last, last, -1}, resources, outputHandle, output,
                external, state, input, expected, offset);
            offset += partBytes;
            assertEquals(sameNodes, transforms.evaluatedNodes() - evaluationsBefore);
            final int otherRoot = other.root(new Matrix4f().translate(401, -409, 419).scale(1.3f, .5f, -2));
            final int otherNode = other.node(-1, otherRoot, .75f);
            evaluationsBefore = transforms.evaluatedNodes();
            submit(transforms, other, new int[] {otherNode, otherNode, otherNode, otherNode, -1}, resources,
                outputHandle, output, external, state, input, expected, offset);
            offset += partBytes;
            assertEquals(other.nodeCount(), transforms.evaluatedNodes() - evaluationsBefore);
            evaluationsBefore = transforms.evaluatedNodes();
            submit(transforms, source, new int[] {0, 1, last, last, -1}, resources, outputHandle, output,
                external, state, input, expected, offset);
            offset += partBytes;
            assertEquals(source.nodeCount(), transforms.evaluatedNodes() - evaluationsBefore);
            assertEquals(expected.capacity(), offset);
            frames.endFrame();
            actual = download(device, outputHandle, expected.capacity());
            final ByteBuffer sentinel = download(device, resources.getBufferHandle(external), 768);
            try {
                assertEquals(0x12345678, sentinel.getInt(0));
            } finally {
                MemoryUtilities.memFree(sentinel);
            }
            for (int part = 0; part < offset / GpuCubeLayout.PART_STRIDE; part++) {
                final int start = part * GpuCubeLayout.PART_STRIDE;
                for (int field = 0; field < 48; field += Float.BYTES) {
                    assertEquals(expected.getFloat(start + field), actual.getFloat(start + field), .0001f,
                        "part=" + part + " field=" + field);
                }
                for (int field = 48; field < GpuCubeLayout.PART_STRIDE; field++) {
                    assertEquals(expected.get(start + field), actual.get(start + field));
                }
            }
        } finally {
            if (device.getDevice() != 0) {
                if (frames != null && frames.isFrameActive()) frames.endFrame();
                SDL_WaitForGPUIdle(device.getDevice());
                if (transforms != null) transforms.destroy();
                if (shaders != null) shaders.shutdown();
                if (frames != null) frames.releaseAllRegisteredFrames();
                if (resources != null) resources.shutdown();
                device.shutdown();
            }
            source.close();
            other.close();
            MemoryUtilities.memFree(input);
            MemoryUtilities.memFree(expected);
            MemoryUtilities.memFree(actual);
            SDL_QuitSubSystem(SDL_INIT_VIDEO);
        }
    }

    private static void submit(SdlGpuModelPoseTransformsImpl transforms, Source source, int[] selected,
                               ResourceManager resources, long handle, int output, int external, ContextState state,
                               ByteBuffer input, ByteBuffer expected, int offset) {
        final Matrix4f cpu = new Matrix4f().translate(17, -19, 23);
        for (int part = 0; part < selected.length; part++) {
            final int first = part * GpuCubeLayout.PART_STRIDE;
            final int node = selected[part];
            GpuCubeLayout.writePart(MemoryUtilities.memAddress(input) + first, cpu, 0x00D000F0,
                0xA1B2C3D4, 0x12345678, 0x1122334455667788L, .0625f);
            if (node >= 0) GpuCubeLayout.writeLocalPart(MemoryUtilities.memAddress(input) + first, node,
                0x00D000F0, 0xA1B2C3D4, 0x12345678, 0x1122334455667788L, .0625f);
            GpuCubeLayout.writePart(MemoryUtilities.memAddress(expected) + offset + first,
                node < 0 ? cpu : source.poses[node], 0x00D000F0, 0xA1B2C3D4, 0x12345678, 0x1122334455667788L, .0625f);
            expected.putInt(offset + first + GpuCubeLayout.PART_NODE, input.getInt(first + GpuCubeLayout.PART_NODE));
            expected.putInt(offset + first + GpuCubeLayout.PART_LOCAL_POSE, input.getInt(first + GpuCubeLayout.PART_LOCAL_POSE));
        }
        assertTrue(resources.arenaUpload(input, handle, offset, false));
        final int[] savedBuffers = Arrays.copyOf(state.boundSsboByIndex, 5);
        final long[] savedOffsets = Arrays.copyOf(state.ssboRangeOffset, 5);
        final long[] savedSizes = Arrays.copyOf(state.ssboRangeSize, 5);
        final int savedStorage = state.boundSSBO;
        final int savedProgram = state.boundProgram;
        transforms.apply(source, output, offset, selected.length);
        for (int slot = 0; slot < 5; slot++) {
            assertEquals(savedBuffers[slot], state.boundSsboByIndex[slot]);
            assertEquals(savedOffsets[slot], state.ssboRangeOffset[slot]);
            assertEquals(savedSizes[slot], state.ssboRangeSize[slot]);
        }
        assertEquals(savedStorage, state.boundSSBO);
        assertEquals(external, state.boundCopyReadBuffer);
        assertEquals(external, state.boundCopyWriteBuffer);
        assertEquals(savedProgram, state.boundProgram);
    }

    private static int compileSentinel(NativeBackend backend) {
        final int shader = backend.createShader(GL43.GL_COMPUTE_SHADER);
        final int program = backend.createProgram();
        try {
            backend.shaderSource(shader, """
                #version 430 core
                layout(local_size_x = 1) in;
                layout(std430, binding = 0) writeonly buffer Sentinel { uint value[]; };
                void main() { value[0] = 0x12345678u; }
                """);
            backend.compileShader(shader);
            assertEquals(1, backend.getShaderi(shader, GL20.GL_COMPILE_STATUS), backend.getShaderInfoLog(shader));
            backend.attachShader(program, shader);
            backend.linkProgram(program);
            assertEquals(1, backend.getProgrami(program, GL20.GL_LINK_STATUS), backend.getProgramInfoLog(program));
            return program;
        } finally {
            backend.deleteShader(shader);
        }
    }

    private static final class Source implements ModelPoseSource, AutoCloseable {
        private final ByteBuffer roots = MemoryUtilities.memAlloc(128 * GpuModelPoseLayout.ROOT_STRIDE);
        private final ByteBuffer nodes = MemoryUtilities.memAlloc(512 * GpuModelPoseLayout.NODE_STRIDE);
        private final ByteBuffer order = MemoryUtilities.memAlloc(512 * Integer.BYTES);
        private final Matrix4f[] rootMatrices = new Matrix4f[128];
        private final Matrix4f[] poses = new Matrix4f[512];
        private final int[] depths = new int[512];
        private final int[] starts = new int[3];
        private final int[] sizes = new int[3];
        private int rootCount;
        private int nodeCount;
        private int depthCount;
        private long version;
        private long generation;
        private int orderBuilds;

        int root(Matrix4f pose) {
            rootMatrices[rootCount] = new Matrix4f(pose);
            GpuModelPoseLayout.writeRoot(MemoryUtilities.memAddress0(roots) + (long) rootCount * GpuModelPoseLayout.ROOT_STRIDE, pose);
            version++;
            return rootCount++;
        }

        int node(int parent, int root, float offset) {
            final int node = nodeCount++;
            GpuModelPoseLayout.writeNode(MemoryUtilities.memAddress0(nodes) + (long) node * GpuModelPoseLayout.NODE_STRIDE,
                offset, -.2f, .3f, .4f, -.5f, .6f, .11f, -.22f, .33f, parent, root, false);
            poses[node] = new Matrix4f(parent < 0 ? rootMatrices[root] : poses[parent])
                .translate(offset, -.2f, .3f).translate(.4f, -.5f, .6f).rotateZ(.33f).rotateY(-.22f).rotateX(.11f);
            depths[node] = parent < 0 ? 0 : depths[parent] + 1;
            depthCount = Math.max(depthCount, depths[node] + 1);
            version++;
            return node;
        }

        void clear() {
            rootCount = nodeCount = depthCount = 0;
            generation++;
            version++;
        }

        @Override public long version() { return version; }
        @Override public long generation() { return generation; }
        @Override public int rootCount() { return rootCount; }
        @Override public int nodeCount() { return nodeCount; }
        @Override public int depthCount() { return depthCount; }
        @Override public int[] nodeDepths() { return depths; }
        @Override public ByteBuffer roots() { return roots.position(0).limit(rootCount * GpuModelPoseLayout.ROOT_STRIDE); }
        @Override public ByteBuffer nodes() { return nodes.position(0).limit(nodeCount * GpuModelPoseLayout.NODE_STRIDE); }
        @Override public int depthFirst(int depth) { return starts[depth]; }
        @Override public int depthSize(int depth) { return sizes[depth]; }
        @Override public ByteBuffer depthOrder() {
            orderBuilds++;
            order.clear();
            int next = 0;
            for (int depth = 0; depth < depthCount; depth++) {
                starts[depth] = next;
                for (int node = 0; node < nodeCount; node++) if (depths[node] == depth) order.putInt(next++ * Integer.BYTES, node);
                sizes[depth] = next - starts[depth];
            }
            return order.position(0).limit(nodeCount * Integer.BYTES);
        }
        @Override public void close() {
            MemoryUtilities.memFree(roots);
            MemoryUtilities.memFree(nodes);
            MemoryUtilities.memFree(order);
        }
    }

    /** Supplies real SDL compiler, bindings and copy commands to the processor without a game window. */
    private static final class NativeBackend extends SDLGPURenderBackend {
        private final ResourceManager resources;
        private final FrameManager frames;
        private final ShaderManager shaders;
        private final ContextState state;

        NativeBackend(ResourceManager resources, FrameManager frames, ShaderManager shaders, ContextState state) {
            this.resources = resources;
            this.frames = frames;
            this.shaders = shaders;
            this.state = state;
        }

        @Override public int createShader(int type) { return shaders.createShader(type); }
        @Override public int createProgram() { return shaders.createProgram(); }
        @Override public void shaderSource(int shader, CharSequence source) { shaders.shaderSource(shader, source.toString()); }
        @Override public void compileShader(int shader) { shaders.compileShader(shader); }
        @Override public void attachShader(int program, int shader) { shaders.attachShader(program, shader); }
        @Override public void linkProgram(int program) { shaders.linkProgram(program); }
        @Override public int getShaderi(int shader, int pname) {
            return pname == GL20.GL_COMPILE_STATUS ? (shaders.isCompiled(shader) ? 1 : 0) : shaders.getShaderInfoLog(shader).length();
        }
        @Override public int getProgrami(int program, int pname) {
            return pname == GL20.GL_LINK_STATUS ? (shaders.isLinked(program) ? 1 : 0) : shaders.getProgramInfoLog(program).length();
        }
        @Override public String getShaderInfoLog(int shader, int maxLength) { return shaders.getShaderInfoLog(shader); }
        @Override public String getProgramInfoLog(int program, int maxLength) { return shaders.getProgramInfoLog(program); }
        @Override public int getUniformLocation(int program, CharSequence name) { return shaders.getUniformLocation(program, name.toString()); }
        @Override public void deleteShader(int shader) { shaders.deleteShader(shader); }
        @Override public void deleteProgram(int program) {
            state.releaseUniformStaging(shaders.getProgram(program));
            shaders.releaseProgramFinal(program);
        }
        @Override public void useProgram(int program) { shaders.changeCurrentProgram(state, program); }
        @Override public void uniform1ui(int location, int value) {
            final ShaderManager.ProgramObject program = shaders.getProgram(state.boundProgram);
            final UniformMemberInfo member = ShaderManager.getMemberInfo(program, location, false);
            assertNotNull(member);
            state.uniformStaging(program).fsUniformBuf.putInt(member.offset(), value);
        }
        @Override public void bindBuffer(int target, int buffer) {
            switch (target) {
                case GL31.GL_COPY_READ_BUFFER -> state.boundCopyReadBuffer = buffer;
                case GL31.GL_COPY_WRITE_BUFFER -> state.boundCopyWriteBuffer = buffer;
                default -> state.boundSSBO = buffer;
            }
        }
        @Override public void bindBufferBase(int target, int slot, int buffer) { bindBufferRange(target, slot, buffer, 0, 0); }
        @Override public void bindBufferRange(int target, int slot, int buffer, long offset, long size) {
            state.boundSsboByIndex[slot] = buffer;
            state.ssboRangeOffset[slot] = offset;
            state.ssboRangeSize[slot] = size;
            state.boundSSBO = buffer;
        }
        @Override public void copyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                SDL_CopyGPUBufferToBuffer(frames.ensureCopyPass(),
                    SDL_GPUBufferLocation.calloc(stack).buffer(resources.getBufferHandle(state.boundCopyReadBuffer)).offset((int) readOffset),
                    SDL_GPUBufferLocation.calloc(stack).buffer(resources.getBufferHandle(state.boundCopyWriteBuffer)).offset((int) writeOffset),
                    (int) size, false);
            }
        }
    }

    private static ByteBuffer download(Device device, long buffer, int bytes) {
        final long handle = device.getDevice();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long transfer = SDL_CreateGPUTransferBuffer(handle, SDL_GPUTransferBufferCreateInfo.calloc(stack)
                .usage(SDL_GPU_TRANSFERBUFFERUSAGE_DOWNLOAD).size(bytes));
            assertNotEquals(0L, transfer, SDLError::SDL_GetError);
            try {
                final long command = SDL_AcquireGPUCommandBuffer(handle);
                final long pass = SDL_BeginGPUCopyPass(command);
                SDL_DownloadFromGPUBuffer(pass, SDL_GPUBufferRegion.calloc(stack).buffer(buffer).offset(0).size(bytes),
                    SDL_GPUTransferBufferLocation.calloc(stack).transfer_buffer(transfer).offset(0));
                SDL_EndGPUCopyPass(pass);
                final long fence = SDL_SubmitGPUCommandBufferAndAcquireFence(command);
                assertNotEquals(0L, fence, SDLError::SDL_GetError);
                try {
                    assertTrue(SDL_WaitForGPUFences(handle, true, stack.pointers(fence)), SDLError::SDL_GetError);
                } finally {
                    SDL_ReleaseGPUFence(handle, fence);
                }
                final ByteBuffer mapped = SDL_MapGPUTransferBuffer(handle, transfer, false, bytes);
                assertNotNull(mapped, SDLError::SDL_GetError);
                final ByteBuffer result = MemoryUtilities.memAlloc(bytes);
                MemoryUtilities.memCopy(mapped, result);
                SDL_UnmapGPUTransferBuffer(handle, transfer);
                return result;
            } finally {
                SDL_ReleaseGPUTransferBuffer(handle, transfer);
            }
        }
    }
}
