package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.sdlgpu.resource.ResourceManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLInit;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

@Tag("sdl-gpu-device")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NativeColor16TextureTest {
    private SDLGPURenderBackend backend;
    private final List<Integer> textures = new ArrayList<>();
    private final List<Integer> programs = new ArrayList<>();
    private int fbo, vao, vbo;

    @BeforeAll
    void startDevice() {
        SdlTestDevice.create();
        ClientRenderThread.bind(Thread.currentThread());
        GLSMConfig.sdlGpuPresenterThread = false;
        backend = new SDLGPURenderBackend() {
            @Override public boolean isAvailable() { return true; }
        };
        RenderBackendCandidates.register(() -> backend);
        assertSame(backend, BackendManager.RENDER_BACKEND);
        backend.onPostWindowCreate(0);
        backend.init();
    }

    @AfterAll
    void stopDevice() {
        try {
            if (backend != null) backend.shutdown();
        } finally {
            ClientRenderThread.bind(null);
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }

    @BeforeEach
    void beginFrame() {
        backend.onFrameBegin();
        fbo = backend.genFramebuffers();
        backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        vao = backend.genVertexArrays();
        backend.bindVertexArray(vao);
        vbo = backend.genBuffers();
        backend.bindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
        backend.bufferData(GL15.GL_ARRAY_BUFFER, new float[]{-1,-1, 3,-1, -1,3}, GL15.GL_STATIC_DRAW);
        backend.enableVertexAttribArray(0);
        backend.vertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 8, 0);
        backend.viewport(0, 0, 2, 1);
    }

    @AfterEach
    void endFrame() {
        backend.useProgram(0);
        backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        backend.onFrameEnd();
        backend.deleteFramebuffers(fbo);
        backend.deleteBuffers(vbo);
        backend.deleteVertexArrays(vao);
        textures.forEach(backend::deleteTextures);
        textures.clear();
        programs.forEach(backend::deleteProgram);
        programs.clear();
    }

    @Test
    void externalLookupTracksAllocationAndDeletion() {
        ResourceManager resources = backend.getResourceManager();
        int texture = backend.createTextures(GL11.GL_TEXTURE_2D);
        try {
            backend.textureStorage2D(texture, 1, GL11.GL_RGBA8, 32, 16);
            ResourceManager.TextureMeta meta = resources.getTextureMeta(texture);
            assertEquals(32, meta.width());
            assertEquals(16, meta.height());
            assertEquals(GL11.GL_RGBA8, meta.glFormat());
        } finally {
            backend.deleteTextures(texture);
        }
        assertNull(resources.getTextureMeta(texture));
    }

    private int texture(int target) {
        int id = backend.genTextures();
        textures.add(id);
        backend.bindTexture(target, id);
        backend.texParameteri(target, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        backend.texParameteri(target, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        return id;
    }

    private void attach(int program, int stage, String source) {
        int shader = backend.createShader(stage);
        backend.shaderSource(shader, source);
        backend.compileShader(shader);
        assertEquals(GL11.GL_TRUE, backend.getShaderi(shader, GL20.GL_COMPILE_STATUS), () -> backend.getShaderInfoLog(shader, 4096));
        backend.attachShader(program, shader);
        backend.deleteShader(shader);
    }

    private void use(int program) {
        programs.add(program);
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS), () -> backend.getProgramInfoLog(program, 4096));
        backend.useProgram(program);
    }

    private int drawProgram(String fragment) {
        int program = backend.createProgram();
        attach(program, GL20.GL_VERTEX_SHADER, """
            #version 430 core
            layout(location=0) in vec2 position;
            void main() { gl_Position = vec4(position, 0, 1); }
            """);
        attach(program, GL20.GL_FRAGMENT_SHADER, "#version 430 core\nlayout(location=0) out vec4 color;\n" + fragment);
        use(program);
        return program;
    }

    private ByteBuffer sample(int texture, int target, String sampler, String expression) {
        int output = texture(GL11.GL_TEXTURE_2D);
        backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_RGBA32F, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, output, 0);
        backend.bindTexture(target, texture);
        int program = drawProgram("uniform " + sampler + " inputTex;\nvoid main() { color = " + expression + "; }");
        backend.uniform1i(backend.getUniformLocation(program, "inputTex"), 0);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        ByteBuffer pixels = BufferUtils.createByteBuffer(32);
        backend.readPixels(0, 0, 2, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixels);
        return pixels;
    }

    @Test
    void rg16ImageWritesRetainTheAdjacentUnormValuesThroughSampling() {
        int id = texture(GL11.GL_TEXTURE_2D);
        ByteBuffer initial = BufferUtils.createByteBuffer(8);
        initial.putShort((short) 30000).putShort((short) 50001).putShort((short) 1000).putShort((short) 1001).flip();
        backend.texImage2D(GL11.GL_TEXTURE_2D, 0, GL30.GL_RG16, 2, 1, 0, GL30.GL_RG, GL11.GL_UNSIGNED_SHORT, initial);
        int compute = backend.createProgram();
        attach(compute, GL43.GL_COMPUTE_SHADER, """
            #version 430 core
            layout(local_size_x=1) in;
            layout(rg16, binding=0) uniform writeonly image2D target;
            void main() { imageStore(target, ivec2(1,0), vec4(30001.0/65535.0,50000.0/65535.0,0,1)); }
            """);
        use(compute);
        backend.bindImageTexture(0, id, 0, false, 0, GL15.GL_WRITE_ONLY, GL30.GL_RG16);
        backend.dispatchCompute(1, 1, 1);
        backend.memoryBarrier(GL42.GL_TEXTURE_FETCH_BARRIER_BIT);
        ByteBuffer sampled = sample(id, GL11.GL_TEXTURE_2D, "sampler2D", "texelFetch(inputTex, ivec2(gl_FragCoord.xy), 0)");
        assertEquals(30000, Math.round(sampled.getFloat(0) * 65535));
        assertEquals(50001, Math.round(sampled.getFloat(4) * 65535));
        assertEquals(30001, Math.round(sampled.getFloat(16) * 65535));
        assertEquals(50000, Math.round(sampled.getFloat(20) * 65535));
        assertEquals(0f, sampled.getFloat(24));
        assertEquals(1f, sampled.getFloat(28));
    }

    @Test
    void rgb16fAttachmentKeepsSampledAlphaOneAfterClearAndPartialDraw() {
        int id = texture(GL11.GL_TEXTURE_2D);
        backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_RGB16F, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, id, 0);
        assertEquals(GL11.GL_FLOAT, backend.getFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
            GL30.GL_FRAMEBUFFER_ATTACHMENT_COMPONENT_TYPE));
        assertEquals(0, backend.getFramebufferAttachmentParameteri(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
            GL30.GL_FRAMEBUFFER_ATTACHMENT_ALPHA_SIZE));
        backend.clearColor(2, -0.5f, 4, 0.125f);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        drawProgram("void main() { color = vec4(5, 6, 7, 0.25); }");
        backend.enable(GL11.GL_SCISSOR_TEST);
        backend.scissor(1, 0, 1, 1);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
        backend.disable(GL11.GL_SCISSOR_TEST);
        ByteBuffer sampled = sample(id, GL11.GL_TEXTURE_2D, "sampler2D", "texelFetch(inputTex, ivec2(gl_FragCoord.xy), 0)");
        float[] expected = {2, -0.5f, 4, 1, 5, 6, 7, 1};
        for (int i = 0; i < expected.length; i++) assertEquals(expected[i], sampled.getFloat(i * 4));
    }

    @Test
    void framebufferCopyDiscardsOnlyThePromotedTargetsAlpha() {
        int src = texture(GL11.GL_TEXTURE_2D);
        backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_RGBA16F, 2, 1);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, src, 0);
        backend.clearColor(-1, 2, 3, 0.25f);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        int rgb = texture(GL11.GL_TEXTURE_2D);
        backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_RGB16F, 2, 1);
        backend.copyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, 2, 1);
        String fetch = "texelFetch(inputTex, ivec2(gl_FragCoord.xy), 0)";
        ByteBuffer result = sample(rgb, GL11.GL_TEXTURE_2D, "sampler2D", fetch);
        assertEquals(-1f, result.getFloat(0));
        assertEquals(2f, result.getFloat(4));
        assertEquals(3f, result.getFloat(8));
        assertEquals(1f, result.getFloat(12));
        assertEquals(0.25f, sample(src, GL11.GL_TEXTURE_2D, "sampler2D", fetch).getFloat(12));
    }

    @Test
    void pixelBufferOffsetsAndPaddedRowsPreserveNeighboringBytes() {
        int id = texture(GL11.GL_TEXTURE_2D);
        backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_RGB16F, 1, 2);
        int upload = backend.genBuffers();
        int download = backend.genBuffers();
        try {
            ByteBuffer initial = BufferUtils.createByteBuffer(32);
            initial.putShort(8, (short) 0x4001).putShort(20, (short) 0x4202);
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, upload);
            backend.bufferData(GL21.GL_PIXEL_UNPACK_BUFFER, initial, GL15.GL_STATIC_DRAW);
            backend.pixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 2);
            backend.pixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 1);
            backend.texSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 1, 2, GL11.GL_RGB, GL30.GL_HALF_FLOAT, 2L);
            ByteBuffer expected = BufferUtils.createByteBuffer(32);
            for (int i = 0; i < expected.capacity(); i++) expected.put(i, (byte) 51);
            backend.bindBuffer(GL21.GL_PIXEL_PACK_BUFFER, download);
            backend.bufferData(GL21.GL_PIXEL_PACK_BUFFER, expected, GL15.GL_DYNAMIC_READ);
            backend.pixelStorei(GL11.GL_PACK_ROW_LENGTH, 2);
            backend.pixelStorei(GL11.GL_PACK_SKIP_PIXELS, 1);
            backend.getTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGB, GL30.GL_HALF_FLOAT, 2L);
            for (int row = 0; row < 2; row++)
                for (int i = 0; i < 6; i++) expected.put(8 + row * 12 + i, initial.get(8 + row * 12 + i));
            ByteBuffer result = BufferUtils.createByteBuffer(32);
            backend.getBufferSubData(GL21.GL_PIXEL_PACK_BUFFER, 0, result.duplicate());
            assertEquals(expected, result);
        } finally {
            backend.pixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
            backend.pixelStorei(GL11.GL_PACK_SKIP_PIXELS, 0);
            backend.pixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            backend.pixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            backend.bindBuffer(GL21.GL_PIXEL_PACK_BUFFER, 0);
            backend.bindBuffer(GL21.GL_PIXEL_UNPACK_BUFFER, 0);
            backend.deleteBuffers(download);
            backend.deleteBuffers(upload);
        }
    }

    @Test
    void cubeFaceDefinitionsShareStorageAndIgnoreVolumeOnlyPixelStore() {
        texture(GL13.GL_TEXTURE_CUBE_MAP);
        backend.pixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 2);
        backend.pixelStorei(GL12.GL_PACK_SKIP_IMAGES, 2);
        try {
            for (int face = 0; face < 6; face++) {
                ByteBuffer input = BufferUtils.createByteBuffer(6);
                input.putShort(0, (short) (0x4000 + face));
                backend.texImage2D(GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, 0, GL30.GL_RGB16F, 1, 1, 0,
                    GL11.GL_RGB, GL30.GL_HALF_FLOAT, input);
            }
            for (int face = 0; face < 6; face++) {
                ByteBuffer pixel = BufferUtils.createByteBuffer(8);
                backend.getTexImage(GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, 0, GL11.GL_RGBA, GL30.GL_HALF_FLOAT, pixel);
                assertEquals(0x4000 + face, pixel.getShort(0));
                assertEquals(0x3c00, pixel.getShort(6));
            }
        } finally {
            backend.pixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
            backend.pixelStorei(GL12.GL_PACK_SKIP_IMAGES, 0);
        }
    }

    @Test
    void volumeSubImageHonorsSkippedImagesAndRowsOnUploadAndDownload() {
        int id = texture(GL12.GL_TEXTURE_3D);
        backend.texStorage3D(GL12.GL_TEXTURE_3D, 1, GL30.GL_RGB16F, 3, 2, 2);
        backend.clearTexImage(id, 0, GL11.GL_RGB, GL30.GL_HALF_FLOAT);
        ByteBuffer source = BufferUtils.createByteBuffer(134);
        backend.pixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 3);
        backend.pixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 1);
        backend.pixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 3);
        backend.pixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 1);
        backend.pixelStorei(GL11.GL_UNPACK_SWAP_BYTES, 1);
        for (int z = 0; z < 2; z++) {
            for (int c = 0; c < 3; c++)
                source.putShort(66 + 60 * z + 2 * c, Short.reverseBytes((short)(0x4001 + 10 * z + c)));
        }
        try {
            backend.texSubImage3D(GL12.GL_TEXTURE_3D, 0, 1, 1, 0, 1, 1, 2, GL11.GL_RGB, GL30.GL_HALF_FLOAT, source);
        } finally {
            backend.pixelStorei(GL12.GL_UNPACK_IMAGE_HEIGHT, 0);
            backend.pixelStorei(GL12.GL_UNPACK_SKIP_IMAGES, 0);
            backend.pixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 0);
            backend.pixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 0);
            backend.pixelStorei(GL11.GL_UNPACK_SWAP_BYTES, 0);
        }
        ByteBuffer actual = BufferUtils.createByteBuffer(180);
        for (int i = 0; i < actual.capacity(); i++) actual.put(i, (byte) 77);
        backend.pixelStorei(GL12.GL_PACK_IMAGE_HEIGHT, 3);
        backend.pixelStorei(GL12.GL_PACK_SKIP_IMAGES, 1);
        try {
            backend.getTexImage(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGB, GL30.GL_HALF_FLOAT, actual);
        } finally {
            backend.pixelStorei(GL12.GL_PACK_IMAGE_HEIGHT, 0);
            backend.pixelStorei(GL12.GL_PACK_SKIP_IMAGES, 0);
        }
        for (int z = 0; z < 2; z++) {
            int slice = 60 + z * 60;
            for (int c = 0; c < 3; c++) assertEquals(0x4001 + 10 * z + c, actual.getShort(slice + 26 + c * 2));
            assertEquals(0, actual.getShort(slice));
            assertEquals(77, actual.get(slice + 18));
            assertEquals(77, actual.get(slice + 40));
        }
        assertEquals(77, actual.get(0));
        ByteBuffer sampled = sample(id, GL12.GL_TEXTURE_3D, "sampler3D", "texelFetch(inputTex, ivec3(1,1,int(gl_FragCoord.x)), 0)");
        for (int z = 0; z < 2; z++) {
            for (int c = 0; c < 3; c++) assertEquals(Float.float16ToFloat((short)(0x4001 + 10 * z + c)), sampled.getFloat(z * 16 + c * 4));
            assertEquals(1f, sampled.getFloat(z * 16 + 12));
        }
    }
}
