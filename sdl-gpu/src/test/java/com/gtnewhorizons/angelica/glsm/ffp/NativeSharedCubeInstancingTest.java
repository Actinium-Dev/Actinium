package com.gtnewhorizons.angelica.glsm.ffp;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeDescriptors;
import com.gtnewhorizons.angelica.glsm.streaming.GpuCubeLayout;
import com.gtnewhorizons.angelica.sdlgpu.device.Device;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import com.gtnewhorizons.angelica.sdlgpu.resource.TextureTransfers;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import com.gtnewhorizons.angelica.spirv.link.UniformMemberInfo;
import com.gtnewhorizons.angelica.spirv.uniform.Std140Writer;
import org.joml.Matrix4f;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.sdl.SDLGPU.*;
import static org.lwjgl.sdl.SDLInit.SDL_INIT_VIDEO;
import static org.lwjgl.sdl.SDLInit.SDL_InitSubSystem;
import static org.lwjgl.sdl.SDLInit.SDL_QuitSubSystem;

/** Compares production shared storage reads with CPU-composed cube instance records. */
@Tag("sdl-gpu-device")
class NativeSharedCubeInstancingTest {
    private static final int SIZE = 64;
    private static final long KEY = (1L << 12) | (1L << 16) | (1L << 17) | (1L << 18);
    private static final String FRAGMENT = """
        #version 430 core
        in vec4 v_Color;
        in vec4 v_Overlay;
        in vec4 v_TexCoord0;
        layout(location=0) out vec4 color;
        void main() {
            color = vec4(v_TexCoord0.xy * v_Color.rg, v_Overlay.b, v_Color.a);
        }
        """;

    @Test
    void sharedPartAndStaticDescriptionsMatchCubeGeometryUvAndMaterial() {
        assertTrue(SDL_InitSubSystem(SDL_INIT_VIDEO), SDLError::SDL_GetError);
        final Device device = new Device();
        FrameManager frames = null;
        ResourceManager resources = null;
        ShaderManager shaders = null;
        final DrawProgram[] programs = new DrawProgram[2];
        final GpuCubeDescriptors descriptions = new GpuCubeDescriptors();
        final ByteBuffer quadVertices = MemoryUtilities.memAlloc(UnitCubeMesh.VERTEX_COUNT * UnitCubeMesh.VERTEX_STRIDE);
        final ByteBuffer triangles = MemoryUtilities.memAlloc(36 * UnitCubeMesh.VERTEX_STRIDE);
        final ByteBuffer parts = MemoryUtilities.memCalloc(2 * GpuCubeLayout.PART_STRIDE);
        final ByteBuffer references = MemoryUtilities.memCalloc(3 * GpuCubeLayout.REFERENCE_STRIDE);
        final ByteBuffer composed = MemoryUtilities.memCalloc(2 * CubeInstancedAttribs.STRIDE);
        try {
            assertTrue(device.createDevice(), SDLError::SDL_GetError);
            frames = new FrameManager(device);
            resources = new ResourceManager(device, frames);
            frames.setResourceManager(resources);
            shaders = new ShaderManager(device);
            assertNotEquals(0L, resources.createTexture(1, GL11.GL_TEXTURE_2D, GL11.GL_RGBA8, SIZE, SIZE, 1, 1));
            UnitCubeMesh.write(MemoryUtilities.memAddress(quadVertices));
            for (int face = 0; face < 6; face++) {
                for (int corner : new int[] {0, 1, 2, 2, 3, 0}) {
                    final int source = (face * 4 + corner) * UnitCubeMesh.VERTEX_STRIDE;
                    for (int b = 0; b < UnitCubeMesh.VERTEX_STRIDE; b++) triangles.put(quadVertices.get(source + b));
                }
            }
            triangles.flip();
            final CubeParams[] cubes = {
                new CubeParams(-0.8f, -0.5f, 0, 0.45f, 0.75f, 0.1f, 0.05f, 0.15f, 0.125f, 0.25f, 0.0625f, 0.125f),
                new CubeParams(0.15f, -0.25f, 0, 0.6f, 0.8f, 0.1f, 0.45f, 0.05f, -0.125f, 0.25f, 0.0625f, 0.125f)
            };
            final Matrix4f pose = new Matrix4f().rotateZ(0.125f).scale(0.9f, 1.0f, 1.0f);
            final float[] matrix = pose.get(new float[16]);
            final int color = 0xFF80C0FF;
            final int overlay = 0x40C02010;
            GpuCubeLayout.writePart(MemoryUtilities.memAddress(parts) + GpuCubeLayout.PART_STRIDE, matrix, 0,
                0x00F000D0, color, overlay, InstancedAttribs.packEntityInfo(17, -1, 321), 1.0f);
            final int first = descriptions.register(cubes, null, 0.125f, 0.25f, 0.75f, 0.5f);
            for (int i = 0; i < cubes.length; i++) {
                references.putInt((i + 1) * 8, 1).putInt((i + 1) * 8 + 4, first + i);
                final long output = MemoryUtilities.memAddress(composed) + (long) i * CubeInstancedAttribs.STRIDE;
                cubes[i].writeRows(output, pose, 1.0f);
                InstancedAttribs.writeTail(output, color, overlay, InstancedAttribs.packEntityInfo(17, -1, 321));
                InstancedAttribs.writeLightmap(output + CubeInstancedAttribs.OFFSET_LIGHTMAP_SCALE, 0x00F000D0);
                cubes[i].writeTexture(output, 0.125f, 0.25f, 0.75f, 0.5f);
            }
            programs[0] = program(device, resources, shaders, Instancing.CUBE);
            programs[1] = program(device, resources, shaders, Instancing.SHARED_CUBE);
            final long vertices = upload(resources, frames, 100, triangles, SDL_GPU_BUFFERUSAGE_VERTEX);
            final long instanceBuffer = upload(resources, frames, 101, composed, SDL_GPU_BUFFERUSAGE_VERTEX);
            final long referenceBuffer = upload(resources, frames, 102, references, SDL_GPU_BUFFERUSAGE_VERTEX);
            final long partBuffer = upload(resources, frames, 103, parts, SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ);
            final long descriptionBuffer = upload(resources, frames, 104, descriptions.buffer(), SDL_GPU_BUFFERUSAGE_GRAPHICS_STORAGE_READ);
            final byte[] expected = draw(device, resources, frames, programs[0], vertices, instanceBuffer, 0, 0, 0);
            final byte[] actual = draw(device, resources, frames, programs[1], vertices, referenceBuffer, 8, partBuffer, descriptionBuffer);
            int colored = 0;
            for (int i = 0; i < expected.length; i++) {
                if (i % 4 == 3 && expected[i] != 0) colored++;
                assertEquals(Byte.toUnsignedInt(expected[i]), Byte.toUnsignedInt(actual[i]), 1,
                    "shared cube pixel " + i / 4 + " channel " + i % 4);
            }
            assertTrue(colored > 0, "reference geometry must be visible");
        } finally {
            if (device.getDevice() != 0) {
                if (frames != null && frames.isFrameActive()) frames.endFrame();
                SDL_WaitForGPUIdle(device.getDevice());
                for (DrawProgram program : programs) {
                    if (program == null) continue;
                    SDL_ReleaseGPUGraphicsPipeline(device.getDevice(), program.pipeline);
                    SDL_ReleaseGPUShader(device.getDevice(), program.vertex);
                    SDL_ReleaseGPUShader(device.getDevice(), program.fragment);
                    MemoryUtilities.memFree(program.uniforms);
                }
                if (shaders != null) shaders.shutdown();
                if (frames != null) frames.releaseAllRegisteredFrames();
                if (resources != null) resources.shutdown();
                device.shutdown();
            }
            descriptions.destroy();
            MemoryUtilities.memFree(quadVertices);
            MemoryUtilities.memFree(triangles);
            MemoryUtilities.memFree(parts);
            MemoryUtilities.memFree(references);
            MemoryUtilities.memFree(composed);
            SDL_QuitSubSystem(SDL_INIT_VIDEO);
        }
    }

    private static long upload(ResourceManager resources, FrameManager frames, int id, ByteBuffer data, int usage) {
        final long buffer = resources.createBuffer(id, usage, data.remaining());
        assertNotEquals(0L, buffer, SDLError::SDL_GetError);
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
        assertTrue(resources.arenaUpload(data, buffer, 0, false));
        resources.flushUploadArena();
        frames.endFrame();
        return buffer;
    }

    private static DrawProgram program(Device device, ResourceManager resources, ShaderManager shaders, Instancing kind) {
        final int vertex = shaders.createShader(GL20.GL_VERTEX_SHADER);
        final int fragment = shaders.createShader(GL20.GL_FRAGMENT_SHADER);
        final int id = shaders.createProgram();
        try {
            shaders.shaderSource(vertex, VertexShaderGenerator.generate(VertexKey.fromPacked(VertexKey.withInstancing(KEY, kind))));
            shaders.shaderSource(fragment, FRAGMENT);
            shaders.compileShader(vertex);
            shaders.compileShader(fragment);
            shaders.attachShader(id, vertex);
            shaders.attachShader(id, fragment);
            shaders.linkProgram(id);
            final ShaderManager.ProgramObject linked = shaders.getProgram(id);
            assertTrue(linked.linked, () -> linked.infoLog);
            final long vs = shaders.createSDLShader(linked.vertexSpirv, SDL_GPU_SHADERSTAGE_VERTEX,
                linked.vertexResources.numSamplers(), linked.vertexResources.numUBOs(),
                linked.vertexResources.numStorageBuffers(), linked.vertexResources.numStorageTextures());
            final long fs = shaders.createSDLShader(linked.fragmentSpirv, SDL_GPU_SHADERSTAGE_FRAGMENT,
                linked.fragmentResources.numSamplers(), linked.fragmentResources.numUBOs(),
                linked.fragmentResources.numStorageBuffers(), linked.fragmentResources.numStorageTextures());
            assertNotEquals(0L, vs, SDLError::SDL_GetError);
            assertNotEquals(0L, fs, SDLError::SDL_GetError);
            final ByteBuffer uniforms = MemoryUtilities.memCalloc(linked.vertexUboSize);
            final UniformMemberInfo projection = ShaderManager.getMemberInfo(linked,
                shaders.getUniformLocation(id, "u_ProjectionMatrix"), true);
            assertNotNull(projection);
            Std140Writer.write(uniforms.asFloatBuffer(), projection, new Matrix4f().get(new float[16]), 1);
            try (MemoryStack stack = MemoryStack.stackPush()) {
                final SDL_GPUGraphicsPipelineCreateInfo info = SDL_GPUGraphicsPipelineCreateInfo.calloc(stack)
                    .vertex_shader(vs).fragment_shader(fs).primitive_type(SDL_GPU_PRIMITIVETYPE_TRIANGLELIST);
                info.rasterizer_state().cull_mode(SDL_GPU_CULLMODE_NONE).front_face(SDL_GPU_FRONTFACE_COUNTER_CLOCKWISE)
                    .fill_mode(SDL_GPU_FILLMODE_FILL);
                info.multisample_state().sample_count(SDL_GPU_SAMPLECOUNT_1);
                final SDL_GPUColorTargetDescription.Buffer targets = SDL_GPUColorTargetDescription.calloc(1, stack);
                targets.get(0).format(resources.getTextureMeta(1).sdlFormat());
                targets.get(0).blend_state().color_write_mask((byte) 15);
                info.target_info().color_target_descriptions(targets).num_color_targets(1);
                final SDL_GPUVertexBufferDescription.Buffer buffers = SDL_GPUVertexBufferDescription.calloc(2, stack);
                buffers.get(0).slot(0).pitch(UnitCubeMesh.VERTEX_STRIDE).input_rate(SDL_GPU_VERTEXINPUTRATE_VERTEX);
                buffers.get(1).slot(1).pitch(kind == Instancing.CUBE ? CubeInstancedAttribs.STRIDE : 8)
                    .input_rate(SDL_GPU_VERTEXINPUTRATE_INSTANCE);
                final SDL_GPUVertexAttribute.Buffer attributes = SDL_GPUVertexAttribute.calloc(12, stack);
                int count = 0;
                count = attribute(attributes, count, linked.vertexInputMask, 0, 0, SDL_GPU_VERTEXELEMENTFORMAT_FLOAT3, 0);
                count = attribute(attributes, count, linked.vertexInputMask, 1, 0, SDL_GPU_VERTEXELEMENTFORMAT_UBYTE4_NORM, 12);
                count = attribute(attributes, count, linked.vertexInputMask, 2, 0, SDL_GPU_VERTEXELEMENTFORMAT_FLOAT4, 16);
                count = attribute(attributes, count, linked.vertexInputMask, 3, 0, SDL_GPU_VERTEXELEMENTFORMAT_FLOAT4, 32);
                count = attribute(attributes, count, linked.vertexInputMask, 4, 0, SDL_GPU_VERTEXELEMENTFORMAT_FLOAT3, 48);
                if (kind == Instancing.CUBE) {
                    for (int row = 0; row < 3; row++) count = attribute(attributes, count, linked.vertexInputMask,
                        5 + row, 1, SDL_GPU_VERTEXELEMENTFORMAT_FLOAT4, row * 16);
                    count = attribute(attributes, count, linked.vertexInputMask, 8, 1, SDL_GPU_VERTEXELEMENTFORMAT_UBYTE4_NORM, 48);
                    count = attribute(attributes, count, linked.vertexInputMask, 9, 1, SDL_GPU_VERTEXELEMENTFORMAT_UBYTE4_NORM, 52);
                    count = attribute(attributes, count, linked.vertexInputMask, 10, 1, SDL_GPU_VERTEXELEMENTFORMAT_FLOAT4, 64);
                    count = attribute(attributes, count, linked.vertexInputMask, 15, 1, SDL_GPU_VERTEXELEMENTFORMAT_FLOAT4, 80);
                } else {
                    count = attribute(attributes, count, linked.vertexInputMask, 5, 1, SDL_GPU_VERTEXELEMENTFORMAT_UINT2, 0);
                }
                attributes.limit(count);
                info.vertex_input_state().vertex_buffer_descriptions(buffers).num_vertex_buffers(2)
                    .vertex_attributes(attributes).num_vertex_attributes(count);
                final long pipeline = SDL_CreateGPUGraphicsPipeline(device.getDevice(), info);
                assertNotEquals(0L, pipeline, SDLError::SDL_GetError);
                return new DrawProgram(vs, fs, pipeline, uniforms);
            }
        } finally {
            shaders.releaseProgramFinal(id);
            shaders.deleteShader(vertex);
            shaders.deleteShader(fragment);
        }
    }

    private static int attribute(SDL_GPUVertexAttribute.Buffer attributes, int count, int mask,
                                 int location, int slot, int format, int offset) {
        if ((mask & (1 << location)) == 0) return count;
        attributes.get(count).location(location).buffer_slot(slot).format(format).offset(offset);
        return count + 1;
    }

    private static byte[] draw(Device device, ResourceManager resources, FrameManager frames, DrawProgram program,
                               long vertices, long instances, int offset, long parts, long descriptions) {
        frames.beginFrame();
        frames.frame().swapchainUnavailable = true;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            final SDL_GPUColorTargetInfo.Buffer target = SDL_GPUColorTargetInfo.calloc(1, stack);
            target.get(0).texture(resources.getTextureHandle(1)).load_op(SDL_GPU_LOADOP_CLEAR).store_op(SDL_GPU_STOREOP_STORE);
            final long render = SDL_BeginGPURenderPass(frames.getCommandBuffer(), target, null);
            assertNotEquals(0L, render, SDLError::SDL_GetError);
            SDL_BindGPUGraphicsPipeline(render, program.pipeline);
            SDL_SetGPUViewport(render, SDL_GPUViewport.calloc(stack).w(SIZE).h(SIZE).max_depth(1));
            final SDL_GPUBufferBinding.Buffer buffers = SDL_GPUBufferBinding.calloc(2, stack);
            buffers.get(0).buffer(vertices);
            buffers.get(1).buffer(instances).offset(offset);
            SDL_BindGPUVertexBuffers(render, 0, buffers);
            if (parts != 0) SDL_BindGPUVertexStorageBuffers(render, 0, stack.pointers(parts, descriptions));
            SDL_PushGPUVertexUniformData(frames.getCommandBuffer(), 0, program.uniforms);
            SDL_DrawGPUPrimitives(render, 36, 2, 0, 0);
            SDL_EndGPURenderPass(render);
        }
        frames.endFrame();
        final ByteBuffer pixels = MemoryUtilities.memAlloc(SIZE * SIZE * 4);
        try {
            TextureTransfers.download(device, resources, 1, 0, 0, SIZE, SIZE, 1, pixels);
            final byte[] output = new byte[pixels.remaining()];
            pixels.get(output);
            return output;
        } finally {
            MemoryUtilities.memFree(pixels);
        }
    }

    private record DrawProgram(long vertex, long fragment, long pipeline, ByteBuffer uniforms) {}
}
