package com.gtnewhorizons.angelica.glsm.streaming;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.numeric.ScalarVertexKernelImpl;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.joml.Matrix4f;
import org.joml.Runtime;
import org.joml.Vector3f;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.PointerBuffer;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUBufferRegion;
import org.lwjgl.sdl.SDL_GPUStorageBufferReadWriteBinding;
import org.lwjgl.sdl.SDL_GPUTransferBufferCreateInfo;
import org.lwjgl.sdl.SDL_GPUTransferBufferLocation;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO;
import static org.lwjgl.sdl.SDLInit.SDL_InitSubSystem;
import static org.lwjgl.sdl.SDLInit.SDL_QuitSubSystem;

/** Compares the production compute kernel with scalar packed output through native SDL dispatch. */
@Tag("sdl-gpu-device")
class NativeSoftwareVertexTransformsTest {
    @Test
    void staticAndDynamicSourcesProduceTheExistingSoftwareVertexLayout() {
        verify(vertices(97), vertices(29), new Matrix4f[] {
            new Matrix4f().translation(0.75f, -1.25f, 3.5f).rotateXYZ(0.23f, -0.47f, 0.31f).scale(0.8f, 1.3f, 0.65f)
        });
    }

    @Test
    void normalBytesMatchJomlForEverySignedAxisAndRandomNonuniformTransforms() {
        verify(normalVertices(1792), normalVertices(1792), normalPoses());
    }

    @Test
    void zeroLengthUnderflowMatchesJavaSignedByteNarrowing() {
        verify(signedAxisVertices(), signedAxisVertices(), new Matrix4f[] {
            new Matrix4f().scale(0x1.0p-75f), new Matrix4f().scale(-0x1.0p-75f)
        });
    }

    @Test
    void positiveSubnormalLengthMatchesJomlForBothDirectionSigns() {
        verify(signedAxisVertices(), signedAxisVertices(), new Matrix4f[] {
            new Matrix4f().scale(0x1.0p-74f), new Matrix4f().scale(-0x1.0p-74f)
        });
    }

    @Test
    void tinyMixedDirectionsMatchEveryRoundedStageOfTheJomlLengthTree() {
        verify(normalVertices(1792), normalVertices(1792), tinyPoses());
    }

    private static Matrix4f[] tinyPoses() {
        return new Matrix4f[] {
            new Matrix4f().scale(0x1.8p-75f, -0x1.4p-74f, 0x1.cp-74f),
            new Matrix4f().scale(-0x1.8p-75f, 0x1.4p-74f, -0x1.cp-74f),
            new Matrix4f().rotateXYZ(.2f, -.3f, .4f).scale(0x1.0p-74f, -0x1.8p-74f, 0x1.4p-74f),
            new Matrix4f().scale(0x1.0p-70f, -0x1.8p-70f, 0x1.0p-71f),
            new Matrix4f().scale(0x1.0p-65f, 0x1.8p-65f, -0x1.4p-65f),
            new Matrix4f().scale(0x1.8p-64f, -0x1.4p-64f, 0x1.cp-64f),
            new Matrix4f().rotateXYZ(-.4f, .5f, -.2f).scale(0x1.8p-64f, -0x1.4p-64f, 0x1.cp-64f),
            new Matrix4f().scale(0, 0x1.0p-74f, 0)
        };
    }

    private static void verify(int[] stored, int[] borrowed, Matrix4f[] poses) {
        assertTrue(SDL_InitSubSystem(SDL_INIT_VIDEO), SDLError::SDL_GetError);
        final Device device = new Device();
        FrameManager frames = null;
        ResourceManager resources = null;
        ShaderManager shaders = null;
        final SoftwareVertexBatch batch = new SoftwareVertexBatch(InstanceUploadBuffer.DEFAULT_CAPACITY);
        final int staticVertices = stored.length / 8;
        final int dynamicVertices = borrowed.length / 8;
        final int totalVertices = (staticVertices + dynamicVertices) * poses.length;
        final int size = totalVertices * SoftwareVertexBatch.OUTPUT_STRIDE;
        final ByteBuffer expected = MemoryUtilities.memAlloc(size).order(ByteOrder.nativeOrder());
        ByteBuffer actual = null;
        try {
            assertTrue(device.createDevice(), SDLError::SDL_GetError);
            frames = new FrameManager(device);
            resources = new ResourceManager(device, frames);
            frames.setResourceManager(resources);
            shaders = new ShaderManager(device);
            System.out.printf("software-normal-codec backend=SDL joml=%s fma=%s normals=%d poses=%d%n",
                Vector3f.class.getResource("Math.class"), Runtime.HAS_Math_fma, staticVertices, poses.length);
            final Matrix4f texture = new Matrix4f().translation(0.125f, -0.25f, 0).scale(0.5f, 0.75f, 1);
            final int color = 0xA580D0F0;
            final int light = 0x00E000A0;
            final int handle = batch.register(new Object(), stored, staticVertices);
            batch.begin(totalVertices, poses.length * 2);
            final ScalarVertexKernelImpl scalar = new ScalarVertexKernelImpl();
            final Vector3f scratch = new Vector3f();
            int output = 0;
            for (Matrix4f pose : poses) {
                assertEquals(output, batch.addStatic(handle, pose, color, light, texture, true));
                scalar.writeBatchVertices(expected, output * SoftwareVertexBatch.OUTPUT_STRIDE,
                    stored, staticVertices, pose, scratch, color, light, texture, true);
                output += staticVertices;
                assertEquals(output, batch.addDynamic(borrowed, 0, dynamicVertices, pose, color, light, null, false));
                scalar.writeBatchVertices(expected, output * SoftwareVertexBatch.OUTPUT_STRIDE, borrowed,
                    dynamicVertices, pose, scratch, color, light, null, false);
                output += dynamicVertices;
            }
            batch.finish();
            // Dynamic submissions borrow only for the call; later mutation must not change GPU input.
            borrowed[0] = Float.floatToRawIntBits(500);
            final ByteBuffer[] inputs = {batch.staticData(), batch.dynamicData(), batch.commands(), batch.tiles()};
            final long[] buffers = new long[5];
            for (int i = 0; i < inputs.length; i++) {
                buffers[i] = upload(resources, frames, 100 + i, inputs[i]);
            }
            buffers[4] = resources.createBuffer(104,
                SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_WRITE | SDL_GPU_BUFFERUSAGE_VERTEX, size);
            assertNotEquals(0L, buffers[4], SDLError::SDL_GetError);
            final ShaderManager.ProgramObject program = program(shaders);
            frames.beginFrame();
            frames.frame().swapchainUnavailable = true;
            dispatch(frames.getCommandBuffer(), program, buffers, batch.tileCount());
            frames.endFrame();
            actual = download(device, buffers[4], size).order(ByteOrder.nativeOrder());
            for (int vertex = 0; vertex < totalVertices; vertex++) {
                for (int word = 0; word < 9; word++) {
                    final int offset = vertex * SoftwareVertexBatch.OUTPUT_STRIDE + word * Integer.BYTES;
                    if (word == 3 || word == 8) {
                        assertEquals(expected.getInt(offset), actual.getInt(offset), "vertex " + vertex + " word " + word);
                    } else {
                        final float value = expected.getFloat(offset);
                        assertEquals(value, actual.getFloat(offset), Math.ulp(value) * 2,
                            "vertex " + vertex + " word " + word);
                    }
                }
            }
        } finally {
            if (device.getDevice() != 0) {
                if (frames != null && frames.isFrameActive()) frames.endFrame();
                SDL_WaitForGPUIdle(device.getDevice());
                if (shaders != null) shaders.shutdown();
                if (frames != null) frames.releaseAllRegisteredFrames();
                if (resources != null) resources.shutdown();
                device.shutdown();
            }
            batch.destroy();
            MemoryUtilities.memFree(expected);
            MemoryUtilities.memFree(actual);
            SDL_QuitSubSystem(SDL_INIT_VIDEO);
        }
    }

    private static int[] normalVertices(int count) {
        final int[] packed = new int[count * 8];
        final Random random = new Random(0x4E4F524D);
        for (int vertex = 0; vertex < count; vertex++) {
            packed[vertex * 8 + 5] = -1;
            packed[vertex * 8 + 6] = vertex < 768
                ? ((vertex / 3 - 128) & 255) << ((vertex % 3) * 8) : random.nextInt(1 << 24);
        }
        return packed;
    }

    private static int[] signedAxisVertices() {
        final int[] normals = {0x00007F, 0x000081, 0x007F00, 0x008100, 0x7F0000, 0x810000};
        final int[] vertices = new int[normals.length * 8];
        for (int vertex = 0; vertex < normals.length; vertex++) {
            vertices[vertex * 8 + 5] = -1;
            vertices[vertex * 8 + 6] = normals[vertex];
        }
        return vertices;
    }

    private static Matrix4f[] normalPoses() {
        final Matrix4f[] poses = new Matrix4f[32];
        poses[0] = new Matrix4f().scale(.5f, .75f, 1);
        poses[1] = new Matrix4f();
        poses[2] = new Matrix4f().scale(.1f, -.2f, .3f);
        poses[3] = new Matrix4f().scale(0, .75f, -2);
        poses[4] = new Matrix4f().scale(0);
        poses[5] = new Matrix4f().scale(0x1.0p-12f, -0x1.0p-7f, 0x1.0p5f);
        final Random random = new Random(0x5343414C);
        for (int index = 6; index < poses.length; index++) {
            poses[index] = new Matrix4f().rotateXYZ(random.nextFloat() * 6 - 3,
                random.nextFloat() * 6 - 3, random.nextFloat() * 6 - 3)
                .scale(scale(random), scale(random), scale(random));
        }
        return poses;
    }

    private static float scale(Random random) {
        return Math.scalb((random.nextBoolean() ? 1 : -1) * (1 + random.nextFloat()), random.nextInt(21) - 10);
    }

    private static int[] vertices(int count) {
        final int[] packed = new int[count * 8];
        final int[] normals = {0, 0x00007F, 0x007F00, 0x7F0000, 0x7F7F00, 0xC04121, 0x2121C0};
        for (int vertex = 0; vertex < count; vertex++) {
            final int base = vertex * 8;
            packed[base] = Float.floatToRawIntBits(vertex * 0.03125f - 1.5f);
            packed[base + 1] = Float.floatToRawIntBits(vertex * -0.0625f + 0.75f);
            packed[base + 2] = Float.floatToRawIntBits(vertex * 0.015625f + 0.25f);
            packed[base + 3] = Float.floatToRawIntBits((vertex % 13) / 16.0f);
            packed[base + 4] = Float.floatToRawIntBits((vertex % 7) / 8.0f);
            packed[base + 5] = 0xD0A08040 + vertex * 257;
            packed[base + 6] = normals[vertex % normals.length];
            packed[base + 7] = ((vertex % 16) * 16 << 16) | ((vertex % 12) * 16);
        }
        return packed;
    }

    private static ShaderManager.ProgramObject program(ShaderManager shaders) {
        final int shader = shaders.createShader(GL43.GL_COMPUTE_SHADER);
        final int program = shaders.createProgram();
        shaders.shaderSource(shader, SoftwareVertexTransformProgram.source());
        shaders.compileShader(shader);
        shaders.attachShader(program, shader);
        shaders.linkProgram(program);
        final ShaderManager.ProgramObject linked = shaders.getProgram(program);
        assertTrue(linked.linked, () -> linked.infoLog);
        assertNotEquals(0L, linked.sdlComputePipeline, SDLError::SDL_GetError);
        return linked;
    }

    private static long upload(ResourceManager resources, FrameManager frames, int id, ByteBuffer bytes) {
        final long buffer = resources.createBuffer(id, SDL_GPU_BUFFERUSAGE_COMPUTE_STORAGE_READ, bytes.remaining());
        assertNotEquals(0L, buffer, SDLError::SDL_GetError);
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
        assertTrue(resources.arenaUpload(bytes, buffer, 0, false));
        resources.flushUploadArena();
        frames.endFrame();
        return buffer;
    }

    private static void dispatch(long command, ShaderManager.ProgramObject program, long[] buffers, int tiles) {
        final ShaderManager.ComputeBindingMap map = program.computeBindingMap;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final SDL_GPUStorageBufferReadWriteBinding.Buffer writes = SDL_GPUStorageBufferReadWriteBinding.calloc(
                map.rwSsboGlSlots().length, stack);
            for (int i = 0; i < writes.capacity(); i++) {
                writes.get(i).buffer(buffers[map.rwSsboGlSlots()[i]]).cycle(true);
            }
            final long pass = SDL_BeginGPUComputePass(command, null, writes);
            assertNotEquals(0L, pass, SDLError::SDL_GetError);
            final PointerBuffer reads = stack.mallocPointer(map.roSsboGlSlots().length);
            for (int slot : map.roSsboGlSlots()) reads.put(buffers[slot]);
            reads.flip();
            SDL_BindGPUComputePipeline(pass, program.sdlComputePipeline);
            SDL_BindGPUComputeStorageBuffers(pass, 0, reads);
            for (int i = 0; i < map.ubos().blocks().length; i++) {
                SDL_PushGPUComputeUniformData(command, i, stack.calloc(map.ubos().blocks()[i].size()));
            }
            SDL_DispatchGPUCompute(pass, tiles, 1, 1);
            SDL_EndGPUComputePass(pass);
        }
    }

    private static ByteBuffer download(Device device, long buffer, int size) {
        final long handle = device.getDevice();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final long transfer = SDL_CreateGPUTransferBuffer(handle, SDL_GPUTransferBufferCreateInfo.calloc(stack)
                .usage(SDL_GPU_TRANSFERBUFFERUSAGE_DOWNLOAD).size(size));
            assertNotEquals(0L, transfer, SDLError::SDL_GetError);
            try {
                final long command = SDL_AcquireGPUCommandBuffer(handle);
                assertNotEquals(0L, command, SDLError::SDL_GetError);
                final long pass = SDL_BeginGPUCopyPass(command);
                assertNotEquals(0L, pass, SDLError::SDL_GetError);
                SDL_DownloadFromGPUBuffer(pass, SDL_GPUBufferRegion.calloc(stack).buffer(buffer).offset(0).size(size),
                    SDL_GPUTransferBufferLocation.calloc(stack).transfer_buffer(transfer).offset(0));
                SDL_EndGPUCopyPass(pass);
                final long fence = SDL_SubmitGPUCommandBufferAndAcquireFence(command);
                assertNotEquals(0L, fence, SDLError::SDL_GetError);
                try {
                    assertTrue(SDL_WaitForGPUFences(handle, true, stack.pointers(fence)), SDLError::SDL_GetError);
                } finally {
                    SDL_ReleaseGPUFence(handle, fence);
                }
                final ByteBuffer mapped = SDL_MapGPUTransferBuffer(handle, transfer, false, size);
                assertNotNull(mapped, SDLError::SDL_GetError);
                try {
                    final ByteBuffer result = MemoryUtilities.memAlloc(size);
                    MemoryUtilities.memCopy(mapped, result);
                    return result;
                } finally {
                    SDL_UnmapGPUTransferBuffer(handle, transfer);
                }
            } finally {
                SDL_ReleaseGPUTransferBuffer(handle, transfer);
            }
        }
    }
}
