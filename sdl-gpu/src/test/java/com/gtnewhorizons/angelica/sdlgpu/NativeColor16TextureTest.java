package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;
import org.lwjgl.sdl.SDLError;
import org.lwjgl.sdl.SDLInit;
import top.outlands.foundation.boot.MainThreadExecutor;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sdl-gpu-device")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NativeColor16TextureTest {
    private SDLGPURenderBackend backend;
    private final List<Integer> textures = new ArrayList<>();
    private final List<Integer> programs = new ArrayList<>();
    private int fbo, vao, vbo;

    @BeforeAll
    void startDevice() {
        MainThreadExecutor.init();
        assertTrue(SDLInit.SDL_InitSubSystem(SDLInit.SDL_INIT_VIDEO), SDLError::SDL_GetError);
        assertTrue(SDLGPUGate.device().createDevice(), SDLError::SDL_GetError);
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

}
