package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.transform.UscaledRetype;
import com.gtnewhorizons.angelica.spirv.uniform.Std140Writer;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDL_GPUBufferBinding;
import org.lwjgl.sdl.SDL_GPUColorTargetDescription;
import org.lwjgl.sdl.SDL_GPUColorTargetInfo;
import org.lwjgl.sdl.SDL_GPUGraphicsPipelineCreateInfo;
import org.lwjgl.sdl.SDL_GPUVertexAttribute;
import org.lwjgl.sdl.SDL_GPUVertexBufferDescription;
import org.lwjgl.sdl.SDL_GPUViewport;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO;
import static org.lwjgl.sdl.SDLInit.SDL_InitSubSystem;
import static org.lwjgl.sdl.SDLInit.SDL_QuitSubSystem;

/** Compares the production shadow vertex program with CPU-expanded receivers on an SDL GPU device. */
@Tag("sdl-gpu-device")
class NativeShadowInstancingTest {
    private static final int SIZE = 64;
    private static final int VERTEX_STRIDE = 24;
    private static final long COLOR_TEXTURE_KEY = (1L << 12) | (1L << 16) | (1L << 18);
    private static final Matrix4f MVP = new Matrix4f().zero()
        .m00(0.75F).m10(0.125F).m30(0.0625F)
        .m11(0.25F).m21(0.75F).m31(-0.0625F)
        .m12(0.5F).m33(1.0F);
    private static final Receiver[] RECEIVERS = {
        new Receiver(-0.875F, 0.125F, -0.625F, -0.25F, 0.5F,
            0.125F, 0.25F, 0.75F, 0.875F, 0x9060C0FF),
        new Receiver(0.1875F, -0.25F, -0.5F, 0.8125F, 0.6875F,
            0.875F, 0.75F, 0.25F, 0.125F, 0xC0C04080)
    };
    private static final String FRAGMENT = """
        #version 330 core
        in vec4 v_Color;
        in vec4 v_TexCoord0;
        layout(location = 0) out vec4 color;
        void main() {
            color = vec4(v_TexCoord0.xy * v_Color.rg, v_Color.ba);
        }
        """;

    private Device device;
    private FrameManager frames;
    private ResourceManager resources;
    private ShaderManager shaders;
    private boolean videoInitialized;
    private int nextBufferId = 1;
    private final List<DrawProgram> programs = new ArrayList<>();

    @BeforeEach
    void createDevice() {
        videoInitialized = SDL_InitSubSystem(SDL_INIT_VIDEO);
        assertTrue(videoInitialized, SDLError::SDL_GetError);
        device = new Device();
        assertTrue(device.createDevice(), SDLError::SDL_GetError);
        frames = new FrameManager(device);
        resources = new ResourceManager(device, frames);
        frames.setResourceManager(resources);
        shaders = new ShaderManager(device);
        assertNotEquals(0L, resources.createTexture(1, GL11.GL_TEXTURE_2D, GL11.GL_RGBA8,
            SIZE, SIZE, 1, 1), SDLError::SDL_GetError);
    }

    @AfterEach
    void releaseDevice() {
        try {
            if (device != null && device.getDevice() != 0L) {
                if (frames != null && frames.isFrameActive()) frames.endFrame();
                SDL_WaitForGPUIdle(device.getDevice());
                if (frames != null) frames.releaseAllRegisteredFrames();
                for (DrawProgram program : programs) {
                    if (program.pipeline != 0L) SDL_ReleaseGPUGraphicsPipeline(device.getDevice(), program.pipeline);
                    if (program.vertex != 0L) SDL_ReleaseGPUShader(device.getDevice(), program.vertex);
                    if (program.fragment != 0L) SDL_ReleaseGPUShader(device.getDevice(), program.fragment);
                    if (program.uniforms != null) MemoryUtilities.memFree(program.uniforms);
                }
                if (shaders != null) shaders.shutdown();
                if (resources != null) resources.shutdown();
                device.shutdown();
            }
        } finally {
            if (videoInitialized) SDL_QuitSubSystem(SDL_INIT_VIDEO);
        }
    }

    @Test
    void shadowInstancesMatchCpuExpandedGeometryWithBothInstanceOffsets() {
        final DrawProgram shadow = program(Instancing.SHADOW);
        final DrawProgram expanded = program(Instancing.NONE);
        final ByteBuffer corners = MemoryUtilities.memAlloc(8 * Float.BYTES);
        final ByteBuffer instances = MemoryUtilities.memCalloc(3 * ShadowInstancedAttribs.STRIDE);
        final ByteBuffer vertices = MemoryUtilities.memAlloc(RECEIVERS.length * 6 * VERTEX_STRIDE);
        try {
            corners.putFloat(0).putFloat(0).putFloat(0).putFloat(1)
                .putFloat(1).putFloat(0).putFloat(1).putFloat(1).flip();
            ShadowInstancedAttribs.put(instances, 0, 4, 0, 4, 5, 5, 0, 0, 1, 1,
                0xFFFFFFFF, 0, 0, 0);
            for (int i = 0; i < RECEIVERS.length; i++) {
                final Receiver receiver = RECEIVERS[i];
                ShadowInstancedAttribs.put(instances, i + 1, receiver.minX, receiver.y, receiver.minZ,
                    receiver.maxX, receiver.maxZ, receiver.u0, receiver.v0, receiver.u1, receiver.v1,
                    receiver.color, 0, 0, 0);
                putExpandedReceiver(vertices, receiver);
            }
            vertices.flip();
            final long cornerBuffer = upload(corners);
            final long instanceBuffer = upload(instances);
            final long expandedBuffer = upload(vertices);
            final byte[] expected = draw(expanded, expandedBuffer, 0L, 0, 0, 6 * RECEIVERS.length, 1);
            assertTrue(hasColoredPixels(expected), "the CPU-expanded reference must draw the receivers");
            assertPixelsEqual(expected, draw(shadow, cornerBuffer, instanceBuffer, 0, 1, 4, RECEIVERS.length),
                "first_instance selects the receiver records after the unused record");
            assertPixelsEqual(expected, draw(shadow, cornerBuffer, instanceBuffer,
                ShadowInstancedAttribs.STRIDE, 0, 4, RECEIVERS.length),
                "the instance buffer byte offset selects the same receiver records");
        } finally {
            MemoryUtilities.memFree(corners);
            MemoryUtilities.memFree(instances);
            MemoryUtilities.memFree(vertices);
        }
    }

    private DrawProgram program(Instancing kind) {
        final DrawProgram result = new DrawProgram();
        programs.add(result);
        final int vertex = shaders.createShader(GL20.GL_VERTEX_SHADER);
        final int fragment = shaders.createShader(GL20.GL_FRAGMENT_SHADER);
        final int id = shaders.createProgram();
        try {
            final VertexKey key = VertexKey.fromPacked(VertexKey.withInstancing(COLOR_TEXTURE_KEY, kind));
            shaders.shaderSource(vertex, VertexShaderGenerator.generate(key));
            shaders.shaderSource(fragment, FRAGMENT);
            shaders.compileShader(vertex);
            shaders.compileShader(fragment);
            shaders.attachShader(id, vertex);
            shaders.attachShader(id, fragment);
            shaders.linkProgram(id);
            final ShaderManager.ProgramObject linked = shaders.getProgram(id);
            assertNotNull(linked);
            assertTrue(linked.linked, () -> linked.infoLog);
            ByteBuffer vertexSpirv = linked.vertexSpirv;
            if (kind == Instancing.SHADOW && (linked.vertexInputMask & (1 << InstancedAttribs.LOC_LIGHTMAP)) != 0) {
                final ShaderManager.VertexVariant variant = shaders.getOrBuildVertexVariant(id, linked, 1L,
                    List.of(new UscaledRetype.Attrib("a_InstLightmap", InstancedAttribs.LOC_LIGHTMAP, 2, 2, false)));
                assertNotNull(variant, "the production unsigned light attribute conversion must compile");
                vertexSpirv = variant.spirv;
            }
            result.vertex = shaders.createSDLShader(vertexSpirv, SDL_GPU_SHADERSTAGE_VERTEX,
                linked.vertexResources.numSamplers(), linked.vertexResources.numUBOs(),
                linked.vertexResources.numStorageBuffers(), linked.vertexResources.numStorageTextures());
            result.fragment = shaders.createSDLShader(linked.fragmentSpirv, SDL_GPU_SHADERSTAGE_FRAGMENT,
                linked.fragmentResources.numSamplers(), linked.fragmentResources.numUBOs(),
                linked.fragmentResources.numStorageBuffers(), linked.fragmentResources.numStorageTextures());
            assertNotEquals(0L, result.vertex, SDLError::SDL_GetError);
            assertNotEquals(0L, result.fragment, SDLError::SDL_GetError);
            result.uniforms = MemoryUtilities.memCalloc(linked.vertexUboSize);
            final UniformMemberInfo matrix = ShaderManager.getMemberInfo(linked,
                shaders.getUniformLocation(id, "u_MVPMatrix"), true);
            assertNotNull(matrix, "the generated vertex program must use its model-view-projection matrix");
            Std140Writer.write(result.uniforms.asFloatBuffer(), matrix, MVP.get(new float[16]), 1);
            result.pipeline = pipeline(result, linked.vertexInputMask, kind);
            return result;
        } finally {
            shaders.releaseProgramFinal(id);
            shaders.deleteShader(vertex);
            shaders.deleteShader(fragment);
        }
    }

    private long pipeline(DrawProgram program, int inputMask, Instancing kind) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final boolean shadow = kind == Instancing.SHADOW;
            final SDL_GPUGraphicsPipelineCreateInfo create = SDL_GPUGraphicsPipelineCreateInfo.calloc(stack)
                .vertex_shader(program.vertex).fragment_shader(program.fragment)
                .primitive_type(shadow ? SDL_GPU_PRIMITIVETYPE_TRIANGLESTRIP : SDL_GPU_PRIMITIVETYPE_TRIANGLELIST);
            create.rasterizer_state().cull_mode(SDL_GPU_CULLMODE_NONE)
                .front_face(SDL_GPU_FRONTFACE_COUNTER_CLOCKWISE).fill_mode(SDL_GPU_FILLMODE_FILL);
            create.multisample_state().sample_count(SDL_GPU_SAMPLECOUNT_1);
            final SDL_GPUColorTargetDescription.Buffer targets = SDL_GPUColorTargetDescription.calloc(1, stack);
            targets.get(0).format(resources.getTextureMeta(1).sdlFormat());
            targets.get(0).blend_state().color_write_mask((byte) (SDL_GPU_COLORCOMPONENT_R
                | SDL_GPU_COLORCOMPONENT_G | SDL_GPU_COLORCOMPONENT_B | SDL_GPU_COLORCOMPONENT_A));
            create.target_info().color_target_descriptions(targets).num_color_targets(1);
            final SDL_GPUVertexBufferDescription.Buffer buffers = SDL_GPUVertexBufferDescription.calloc(shadow ? 2 : 1, stack);
            buffers.get(0).slot(0).pitch(shadow ? 8 : VERTEX_STRIDE)
                .input_rate(SDL_GPU_VERTEXINPUTRATE_VERTEX).instance_step_rate(0);
            if (shadow) {
                buffers.get(1).slot(1).pitch(ShadowInstancedAttribs.STRIDE)
                    .input_rate(SDL_GPU_VERTEXINPUTRATE_INSTANCE).instance_step_rate(0);
            }
            final SDL_GPUVertexAttribute.Buffer attributes = SDL_GPUVertexAttribute.calloc(8, stack);
            int count = 0;
            if (shadow) {
                count = attribute(attributes, count, inputMask, 2, 0, SDL_GPU_VERTEXELEMENTFORMAT_FLOAT2, 0);
                count = attribute(attributes, count, inputMask, ShadowInstancedAttribs.LOC_ORIGIN, 1,
                    SDL_GPU_VERTEXELEMENTFORMAT_FLOAT3, ShadowInstancedAttribs.OFFSET_ORIGIN);
                count = attribute(attributes, count, inputMask, ShadowInstancedAttribs.LOC_SPAN, 1,
                    SDL_GPU_VERTEXELEMENTFORMAT_FLOAT2, ShadowInstancedAttribs.OFFSET_SPAN);
                count = attribute(attributes, count, inputMask, ShadowInstancedAttribs.LOC_UV, 1,
                    SDL_GPU_VERTEXELEMENTFORMAT_FLOAT4, ShadowInstancedAttribs.OFFSET_UV);
                count = attribute(attributes, count, inputMask, InstancedAttribs.LOC_COLOR, 1,
                    SDL_GPU_VERTEXELEMENTFORMAT_UBYTE4_NORM, ShadowInstancedAttribs.OFFSET_COLOR);
                count = attribute(attributes, count, inputMask, InstancedAttribs.LOC_OVERLAY, 1,
                    SDL_GPU_VERTEXELEMENTFORMAT_UBYTE4_NORM, ShadowInstancedAttribs.OFFSET_OVERLAY);
                count = attribute(attributes, count, inputMask, InstancedAttribs.LOC_LIGHTMAP, 1,
                    SDL_GPU_VERTEXELEMENTFORMAT_USHORT2, ShadowInstancedAttribs.OFFSET_LIGHTMAP);
            } else {
                count = attribute(attributes, count, inputMask, 0, 0, SDL_GPU_VERTEXELEMENTFORMAT_FLOAT3, 0);
                count = attribute(attributes, count, inputMask, 1, 0, SDL_GPU_VERTEXELEMENTFORMAT_UBYTE4_NORM, 12);
                count = attribute(attributes, count, inputMask, 2, 0, SDL_GPU_VERTEXELEMENTFORMAT_FLOAT2, 16);
            }
            attributes.limit(count);
            create.vertex_input_state().vertex_buffer_descriptions(buffers).num_vertex_buffers(buffers.remaining())
                .vertex_attributes(attributes).num_vertex_attributes(count);
            final long pipeline = SDL_CreateGPUGraphicsPipeline(device.getDevice(), create);
            assertNotEquals(0L, pipeline, SDLError::SDL_GetError);
            return pipeline;
        }
    }

    private static int attribute(SDL_GPUVertexAttribute.Buffer attributes, int count, int inputMask,
                                 int location, int buffer, int format, int offset) {
        if ((inputMask & (1 << location)) == 0) return count;
        attributes.get(count).location(location).buffer_slot(buffer).format(format).offset(offset);
        return count + 1;
    }

    private long upload(ByteBuffer bytes) {
        final long buffer = resources.createBuffer(nextBufferId++, SDL_GPU_BUFFERUSAGE_VERTEX, bytes.remaining());
        assertNotEquals(0L, buffer, SDLError::SDL_GetError);
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
        assertTrue(resources.arenaUpload(bytes, buffer, 0, false));
        resources.flushUploadArena();
        frames.endFrame();
        return buffer;
    }

    private byte[] draw(DrawProgram program, long vertices, long instances, int instanceOffset,
                        int firstInstance, int vertexCount, int instanceCount) {
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final SDL_GPUColorTargetInfo.Buffer target = SDL_GPUColorTargetInfo.calloc(1, stack);
            target.get(0).texture(resources.getTextureHandle(1)).load_op(SDL_GPU_LOADOP_CLEAR)
                .store_op(SDL_GPU_STOREOP_STORE);
            final long render = SDL_BeginGPURenderPass(frames.getCommandBuffer(), target, null);
            assertNotEquals(0L, render, SDLError::SDL_GetError);
            SDL_BindGPUGraphicsPipeline(render, program.pipeline);
            SDL_SetGPUViewport(render, SDL_GPUViewport.calloc(stack).w(SIZE).h(SIZE).max_depth(1));
            final SDL_GPUBufferBinding.Buffer bindings = SDL_GPUBufferBinding.calloc(instances == 0 ? 1 : 2, stack);
            bindings.get(0).buffer(vertices).offset(0);
            if (instances != 0) bindings.get(1).buffer(instances).offset(instanceOffset);
            SDL_BindGPUVertexBuffers(render, 0, bindings);
            SDL_PushGPUVertexUniformData(frames.getCommandBuffer(), 0, program.uniforms);
            SDL_DrawGPUPrimitives(render, vertexCount, instanceCount, 0, firstInstance);
            SDL_EndGPURenderPass(render);
        }
        frames.endFrame();
        final ByteBuffer pixels = MemoryUtilities.memAlloc(SIZE * SIZE * 4);
        try {
            TextureTransfers.download(device, resources, 1, 0, 0, SIZE, SIZE, 1, pixels);
            final byte[] result = new byte[pixels.remaining()];
            pixels.get(result);
            return result;
        } finally {
            MemoryUtilities.memFree(pixels);
        }
    }

    private static void putExpandedReceiver(ByteBuffer vertices, Receiver receiver) {
        for (int corner : new int[] {0, 1, 2, 2, 1, 3}) {
            final boolean maxX = (corner & 2) != 0;
            final boolean maxZ = (corner & 1) != 0;
            vertices.putFloat(maxX ? receiver.maxX : receiver.minX).putFloat(receiver.y)
                .putFloat(maxZ ? receiver.maxZ : receiver.minZ).putInt(receiver.color)
                .putFloat(maxX ? receiver.u1 : receiver.u0).putFloat(maxZ ? receiver.v1 : receiver.v0);
        }
    }

    private static boolean hasColoredPixels(byte[] pixels) {
        for (int i = 3; i < pixels.length; i += 4) {
            if (pixels[i] != 0) return true;
        }
        return false;
    }

    private static void assertPixelsEqual(byte[] expected, byte[] actual, String message) {
        assertEquals(expected.length, actual.length, message);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(Byte.toUnsignedInt(expected[i]), Byte.toUnsignedInt(actual[i]), 1,
                message + ", pixel " + i / 4 + ", channel " + i % 4);
        }
    }

    private record Receiver(float minX, float y, float minZ, float maxX, float maxZ,
                            float u0, float v0, float u1, float v1, int color) {}

    private static final class DrawProgram {
        private long vertex;
        private long fragment;
        private long pipeline;
        private ByteBuffer uniforms;
    }
}
