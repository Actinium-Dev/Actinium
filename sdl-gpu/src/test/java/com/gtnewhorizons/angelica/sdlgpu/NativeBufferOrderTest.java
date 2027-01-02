package com.gtnewhorizons.angelica.sdlgpu;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.debug.GLSMPerfDebug.FenceSource;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.streaming.InstanceUploadBuffer;
import com.gtnewhorizons.angelica.sdlgpu.frame.FrameManager;
import com.gtnewhorizons.angelica.sdlgpu.shader.ShaderManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.sdl.SDLHints;
import org.lwjgl.sdl.SDLInit;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sdl-gpu-device")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NativeBufferOrderTest {
    private static final int WIDTH = 8;
    private static final int HEIGHT = 4;
    private static final int VBO = GL15.GL_ARRAY_BUFFER;
    private static final int EBO = GL15.GL_ELEMENT_ARRAY_BUFFER;
    private static final int SSBO = GL43.GL_SHADER_STORAGE_BUFFER;
    private static final int COPY = GL31.GL_COPY_READ_BUFFER;
    private static final int UBO = GL31.GL_UNIFORM_BUFFER;
    private static final int GREEN = 0x00ff00ff;
    private static final int BLUE = 0x0000ffff;
    private static final int BLACK = 0x000000ff;
    private static final String VERTEX = """
        #version 430 core
        layout(location = 0) in vec4 tint;
        out vec4 color;
        void main() {
            vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
            gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            color = tint;
        }
        """;
    private static final String FRAGMENT = """
        #version 430 core
        in vec4 color;
        layout(location = 0) out vec4 pixel;
        void main() { pixel = color; }
        """;
    private static final String ADD = """
        #version 430 core
        layout(local_size_x = 1) in;
        layout(std430, binding = 2) buffer Result { uint sum; };
        layout(std430, binding = 3) readonly buffer InputValue { uint addend; };
        void main() { atomicAdd(sum, addend); }
        """;

    private final List<Integer> buffers = new ArrayList<>();
    private SDLGPURenderBackend backend;
    private int graphics, storageGraphics, compute, texture, framebuffer, vao;

    @BeforeAll
    void startDevice() {
        assertTrue(SDLHints.SDL_SetHintWithPriority(SDLHints.SDL_HINT_ASSERT, "abort", SDLHints.SDL_HINT_OVERRIDE));
        SdlTestDevice.create();
        ClientRenderThread.bind(Thread.currentThread());
        GLSMConfig.sdlGpuPresenterThread = false;
        backend = new SDLGPURenderBackend() {
            @Override
            public boolean isAvailable() { return true; }
        };
        RenderBackendCandidates.register(() -> backend);
        assertSame(backend, BackendManager.RENDER_BACKEND);
        backend.onPostWindowCreate(0);
        backend.init();
        backend.onFrameBegin();
        texture = backend.genTextures();
        backend.bindTexture(GL11.GL_TEXTURE_2D, texture);
        backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA8, WIDTH, HEIGHT);
        framebuffer = backend.genFramebuffers();
        backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
        graphics = backend.createProgram();
        attach(graphics, GL20.GL_VERTEX_SHADER, VERTEX);
        attach(graphics, GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        link(graphics);
        storageGraphics = backend.createProgram();
        attach(storageGraphics, GL20.GL_VERTEX_SHADER, VERTEX);
        attach(storageGraphics, GL20.GL_FRAGMENT_SHADER, """
            #version 430 core
            layout(std430, binding = 3) readonly buffer Tint { uint blue; };
            layout(location = 0) out vec4 pixel;
            void main() { pixel = blue == 1u ? vec4(0,0,1,1) : vec4(0,1,0,1); }
            """);
        link(storageGraphics);
        compute = backend.createProgram();
        attach(compute, GL43.GL_COMPUTE_SHADER, ADD);
        link(compute);
        backend.onFrameEnd();
    }

    private void attach(int program, int stage, String source) {
        int shader = backend.createShader(stage);
        backend.shaderSource(shader, source);
        backend.compileShader(shader);
        assertEquals(GL11.GL_TRUE, backend.getShaderi(shader, GL20.GL_COMPILE_STATUS),
            () -> backend.getShaderInfoLog(shader, 4096));
        backend.attachShader(program, shader);
        backend.deleteShader(shader);
    }

    private void link(int program) {
        backend.linkProgram(program);
        assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS),
            () -> backend.getProgramInfoLog(program, 4096));
    }

    @BeforeEach
    void beginFrame() {
        backend.onFrameBegin();
        backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        backend.viewport(0, 0, WIDTH, HEIGHT);
        backend.disable(GL11.GL_SCISSOR_TEST);
        backend.clearColor(1f, 0f, 0f, 1f);
        backend.clear(GL11.GL_COLOR_BUFFER_BIT);
        backend.enable(GL11.GL_SCISSOR_TEST);
        vao = backend.genVertexArrays();
        backend.bindVertexArray(vao);
    }

    @AfterEach
    void endFrame() {
        backend.onFrameEnd();
        backend.useProgram(0);
        backend.bindVertexArray(0);
        backend.deleteVertexArrays(vao);
        for (int buffer : buffers) backend.deleteBuffers(buffer);
        buffers.clear();
    }

    @AfterAll
    void stopDevice() {
        try {
            if (backend != null) {
                backend.deleteProgram(graphics);
                backend.deleteProgram(storageGraphics);
                backend.deleteProgram(compute);
                backend.deleteFramebuffers(framebuffer);
                backend.deleteTextures(texture);
                backend.shutdown();
            } else {
                SDLGPUGate.device().shutdown();
            }
        } finally {
            ClientRenderThread.bind(null);
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }

    private int newBuffer(int target) {
        int buffer = backend.genBuffers();
        buffers.add(buffer);
        backend.bindBuffer(target, buffer);
        return buffer;
    }

    private int store(int target, ByteBuffer initial) {
        int buffer = newBuffer(target);
        backend.bufferData(target, initial, GL15.GL_DYNAMIC_DRAW);
        return buffer;
    }

    private static ByteBuffer words(int... values) {
        ByteBuffer data = BufferUtils.createByteBuffer(values.length * Integer.BYTES);
        data.asIntBuffer().put(values);
        return data;
    }

    private static ByteBuffer colors(int... values) {
        ByteBuffer data = BufferUtils.createByteBuffer(values.length * 4);
        for (int rgba : values) {
            data.put((byte) (rgba >>> 24)).put((byte) (rgba >>> 16)).put((byte) (rgba >>> 8)).put((byte) rgba);
        }
        return data.flip();
    }

    private int colorBuffer(int... values) {
        int buffer = store(VBO, colors(values));
        backend.enableVertexAttribArray(0);
        backend.vertexAttribPointer(0, 4, GL11.GL_UNSIGNED_BYTE, true, 4, 0);
        backend.useProgram(graphics);
        return buffer;
    }

    private void half(int x) {
        backend.scissor(x, 0, WIDTH / 2, HEIGHT);
    }

    private void draw(int x) {
        half(x);
        backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
    }

    @Test
    void validatesStorageBeforeAllocationAndExposesTheExactArrayLength() throws IOException {
        int buffer = newBuffer(SSBO);
        long maximum = backend.getInteger64(GL43.GL_MAX_SHADER_STORAGE_BLOCK_SIZE);
        assertThrows(IllegalArgumentException.class, () -> backend.bufferStorage(SSBO, maximum + 1, 0));
        byte[] seed = {1, 2, 3, 4, 5};
        int bytes = 5 * Integer.BYTES;
        backend.bufferStorage(SSBO, bytes, GL44.GL_DYNAMIC_STORAGE_BIT);
        assertEquals(bytes, backend.getBoundBufferSize(SSBO));
        try (var input = new DataInputStream(new ByteArrayInputStream(seed))) {
            backend.initializeShaderStorage(bytes, seed.length, input);
        }
        int program = backend.createProgram();
        try {
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x=1) in;
                layout(std430, binding=2) buffer Storage { uint result; uint payload[]; };
                void main() { result = uint(payload.length()); }
                """);
            link(program);
            backend.useProgram(program);
            backend.bindBufferBase(SSBO, 2, buffer);
            backend.dispatchCompute(1, 1, 1);
            ByteBuffer actual = BufferUtils.createByteBuffer(bytes);
            backend.getBufferSubData(SSBO, 0, actual);
            assertEquals(4, actual.getInt(0));
            assertEquals(seed[4], actual.get(4));
            for (int i = seed.length; i < bytes; i++) assertEquals(0, actual.get(i));
            backend.initializeShaderStorage(bytes, 0, null);
            backend.getBufferSubData(SSBO, 0, actual.clear());
            for (int i = 0; i < bytes; i++) assertEquals(0, actual.get(i));
        } finally {
            backend.useProgram(0);
            backend.deleteProgram(program);
        }
    }

    @Test
    void sparseDrawBuffersPreserveAttachmentSizeAndOutputLocations() {
        int program = backend.createProgram();
        int second = backend.genTextures();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                in vec4 color;
                layout(location = 0) out vec4 unused;
                layout(location = 1) out vec4 visible;
                layout(location = 2) out vec4 outsideDrawBuffers;
                void main() {
                    unused = vec4(1,0,0,1);
                    visible = color;
                    outsideDrawBuffers = vec4(0,0,1,1);
                }
                """);
            link(program);
            colorBuffer(GREEN, GREEN, GREEN);
            backend.useProgram(program);
            backend.drawBuffers(BufferUtils.createIntBuffer(2).put(GL11.GL_NONE).put(GL30.GL_COLOR_ATTACHMENT0).flip());
            backend.disable(GL11.GL_SCISSOR_TEST);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            assertHalves(GREEN, GREEN);

            backend.bindTexture(GL11.GL_TEXTURE_2D, second);
            backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA8, WIDTH, HEIGHT);
            backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT3, GL11.GL_TEXTURE_2D, second, 0);
            backend.drawBuffers(BufferUtils.createIntBuffer(3)
                .put(GL11.GL_NONE).put(GL30.GL_COLOR_ATTACHMENT0).put(GL30.GL_COLOR_ATTACHMENT3).flip());
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.readBuffer(GL30.GL_COLOR_ATTACHMENT3);
            assertHalves(BLUE, BLUE);
            backend.readBuffer(GL30.GL_COLOR_ATTACHMENT0);
            assertHalves(GREEN, GREEN);
            backend.drawBuffer(GL30.GL_COLOR_ATTACHMENT3);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);
            backend.readBuffer(GL30.GL_COLOR_ATTACHMENT3);
            assertHalves(0xff0000ff, 0xff0000ff);
        } finally {
            backend.readBuffer(GL30.GL_COLOR_ATTACHMENT0);
            backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
            backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT3, GL11.GL_TEXTURE_2D, 0, 0);
            backend.deleteTextures(second);
            backend.useProgram(0);
            backend.deleteProgram(program);
        }
    }

    @Test
    void geometryShaderExpandsAnIndexedPrimitiveIntoSeparateStrips() {
        int program = backend.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
            attach(program, GL32.GL_GEOMETRY_SHADER, """
                #version 430 core
                layout(triangles) in;
                layout(triangle_strip, max_vertices=8) out;
                in vec4 color[];
                flat out vec4 stripColor;
                void main() {
                    for (int strip = 0; strip < 2; strip++) {
                        for (int corner = 0; corner < 4; corner++) {
                            stripColor = color[strip];
                            gl_Position = vec4(float(strip + (corner >> 1)) - 1.0,
                                float(corner & 1) * 2.0 - 1.0, 0, 1);
                            EmitVertex();
                        }
                        EndPrimitive();
                    }
                }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                flat in vec4 stripColor;
                layout(location=0) out vec4 pixel;
                void main() { pixel = stripColor; }
                """);
            link(program);
            colorBuffer(BLUE, BLACK, GREEN);
            store(EBO, words(2, 0, 1));
            backend.useProgram(program);
            backend.disable(GL11.GL_SCISSOR_TEST);
            backend.drawElements(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0L);
            assertHalves(GREEN, BLUE);
        } finally {
            backend.useProgram(0);
            backend.deleteProgram(program);
        }
    }

    @Test
    void geometryStorageWritesSurviveDiscardRestartAndInstancing() {
        int program = backend.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 430 core
                flat out int stamp;
                void main() {
                    stamp = gl_VertexID + 10 * gl_InstanceID;
                    gl_Position = vec4(0, 0, 0, 1);
                }
                """);
            attach(program, GL32.GL_GEOMETRY_SHADER, """
                #version 430 core
                layout(lines) in;
                layout(points, max_vertices=1) out;
                flat in int stamp[];
                layout(std430, binding=2) buffer Counter { int total; };
                uniform int scale;
                void main() {
                    atomicAdd(total, (10 * stamp[0] + stamp[1]) * scale + gl_PrimitiveIDIn);
                    gl_Position = gl_in[0].gl_Position;
                    EmitVertex();
                }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                layout(location=0) out vec4 pixel;
                void main() { pixel = vec4(1); }
                """);
            link(program);
            int counter = ssbo(2, 11);
            store(EBO, words(99, 2, 0, -1, 1, 2));
            backend.useProgram(program);
            backend.uniform1i(backend.getUniformLocation(program, "scale"), 2);
            backend.enable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
            backend.enable(GL30.GL_RASTERIZER_DISCARD);
            backend.drawElementsInstanced(GL11.GL_LINE_STRIP, 5, GL11.GL_UNSIGNED_INT, Integer.BYTES, 2);
            backend.memoryBarrier(GL43.GL_SHADER_STORAGE_BARRIER_BIT);
            // Per instance the two lines use vertices (2,0) and (1,2). Restart preserves primitive IDs.
            assertEquals(11 + 2 * (20 + 12 + 130 + 122) + 2, readWord(counter));
            assertHalves(0xff0000ff, 0xff0000ff);
        } finally {
            backend.disable(GL30.GL_RASTERIZER_DISCARD);
            backend.disable(GL43.GL_PRIMITIVE_RESTART_FIXED_INDEX);
            backend.useProgram(0);
            backend.deleteProgram(program);
        }
    }

    @Test
    void geometryIndirectDrawUsesBaseInstanceDivisorAndExplicitZeroStride() {
        int program = backend.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 460 core
                layout(location=0) in uint instanceValue;
                layout(location=1) in uint constantStream;
                flat out uint value;
                void main() {
                    value = instanceValue + constantStream + uint(100 * gl_DrawID + gl_BaseInstance);
                    gl_Position = vec4(0, 0, 0, 1);
                }
                """);
            attach(program, GL32.GL_GEOMETRY_SHADER, """
                #version 460 core
                layout(points) in;
                layout(points, max_vertices=1) out;
                flat in uint value[];
                layout(std430, binding=2) buffer Counter { uint total; };
                void main() {
                    atomicAdd(total, value[0]);
                    gl_Position = gl_in[0].gl_Position;
                    EmitVertex();
                }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, FRAGMENT.replace("pixel = color", "pixel = vec4(1)"));
            link(program);
            backend.useProgram(program);
            int counter = ssbo(2, 0);
            store(VBO, words(1000, 2, 7, 9, 1100, 1200));
            backend.vertexAttribIPointer(0, 1, GL11.GL_UNSIGNED_INT, 0, 0);
            backend.enableVertexAttribArray(0);
            backend.vertexAttribDivisor(0, 2);
            int fixed = store(VBO, words(3, 600, 900, 1200));
            backend.vertexAttribIPointer(1, 1, GL11.GL_UNSIGNED_INT, 0, 0);
            backend.bindVertexBuffer(1, fixed, 0, 0);
            backend.enableVertexAttribArray(1);
            store(GL40.GL_DRAW_INDIRECT_BUFFER, words(1, 3, 1, 1, 0, 1, 1, 2, 3));
            backend.enable(GL30.GL_RASTERIZER_DISCARD);
            backend.multiDrawArraysIndirect(GL11.GL_POINTS, 0L, 2, 20);
            assertEquals((2 + 2 + 7) + 3 * (3 + 1) + (9 + 3 + 3 + 100), readWord(counter));
        } finally {
            backend.disable(GL30.GL_RASTERIZER_DISCARD);
            backend.useProgram(0);
            backend.deleteProgram(program);
        }
    }

    private void assertHalves(int left, int right) {
        ByteBuffer pixels = BufferUtils.createByteBuffer(WIDTH * HEIGHT * 4);
        backend.readPixels(0, 0, WIDTH, HEIGHT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = 0; x < WIDTH; x++) {
                int offset = (y * WIDTH + x) * 4;
                int rgba = (Byte.toUnsignedInt(pixels.get(offset)) << 24)
                    | (Byte.toUnsignedInt(pixels.get(offset + 1)) << 16)
                    | (Byte.toUnsignedInt(pixels.get(offset + 2)) << 8)
                    | Byte.toUnsignedInt(pixels.get(offset + 3));
                assertEquals(x < WIDTH / 2 ? left : right, rgba, "pixel (" + x + ", " + y + ")");
            }
        }
    }

    @ParameterizedTest(name = "Revelation R8I frame index, attach to {0}")
    @ValueSource(ints = {GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_READ_FRAMEBUFFER})
    void revelationCloudFrameIndexSurvivesAttachmentAndPartialDraw(int attachTarget) {
        if ("vulkan".equalsIgnoreCase(System.getProperty("angelica.sdlgpu.driver"))) {
            assertEquals("vulkan", SDLGPUGate.device().getDriverName());
        }
        int cloud = backend.genTextures();
        int frameIndex = backend.genTextures();
        int cloudsFbo = backend.genFramebuffers();
        int program = backend.createProgram();
        try {
            assertHalves(0xff0000ff, 0xff0000ff);
            backend.bindTexture(GL11.GL_TEXTURE_2D, cloud);
            backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_RGBA16F, WIDTH, HEIGHT);
            backend.texSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, WIDTH, HEIGHT, GL11.GL_RGBA, GL30.GL_HALF_FLOAT,
                BufferUtils.createByteBuffer(WIDTH * HEIGHT * 4 * Short.BYTES));
            backend.bindTexture(GL11.GL_TEXTURE_2D, frameIndex);
            backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL30.GL_R8I, WIDTH, HEIGHT);
            ByteBuffer history = BufferUtils.createByteBuffer(WIDTH * HEIGHT);
            for (int i = 0; i < history.capacity(); i++) history.put((byte) (-1 - i));
            backend.texSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, WIDTH, HEIGHT,
                GL30.GL_RED_INTEGER, GL11.GL_BYTE, history.flip());

            backend.bindFramebuffer(attachTarget, cloudsFbo);
            backend.framebufferTexture2D(attachTarget, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, cloud, 0);
            backend.framebufferTexture2D(attachTarget, GL30.GL_COLOR_ATTACHMENT1, GL11.GL_TEXTURE_2D, frameIndex, 0);
            assertEquals(history, readCloudFrameIndices(cloudsFbo), "R8I history after attachment");
            backend.bindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, cloudsFbo);
            backend.drawBuffers(words(GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT1).asIntBuffer());
            assertEquals(history, readCloudFrameIndices(cloudsFbo), "R8I history after draw binding, before draw");

            attach(program, GL20.GL_VERTEX_SHADER, """
                #version 430 core
                layout(location = 0) in vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
                """);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                layout(location = 0) out vec4 cloudOut;
                layout(location = 1) out int frameOut;
                void main() {
                    cloudOut = vec4(0, 1, 0, 1);
                    frameOut = 1 + int(gl_FragCoord.x);
                }
                """);
            link(program);
            backend.bindVertexArray(vao);
            newBuffer(VBO);
            backend.bufferData(VBO, new float[]{-1f, -1f, 3f, -1f, -1f, 3f}, GL15.GL_STATIC_DRAW);
            backend.enableVertexAttribArray(0);
            backend.vertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 2 * Float.BYTES, 0);
            backend.useProgram(program);
            backend.viewport(0, 0, WIDTH, HEIGHT);
            backend.enable(GL11.GL_SCISSOR_TEST);
            backend.scissor(WIDTH / 2, 0, WIDTH / 2, HEIGHT);
            backend.drawArrays(GL11.GL_TRIANGLES, 0, 3);

            ByteBuffer result = readCloudFrameIndices(cloudsFbo);
            backend.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, cloudsFbo);
            backend.readBuffer(GL30.GL_COLOR_ATTACHMENT0);
            assertAll("deferred3 outputs",
                () -> assertHalves(0, GREEN),
                () -> assertFrameIndexHalf(result, history, 0),
                () -> assertFrameIndexHalf(result, history, WIDTH / 2));
        } finally {
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            backend.useProgram(0);
            backend.deleteProgram(program);
            backend.deleteFramebuffers(cloudsFbo);
            backend.deleteTextures(frameIndex);
            backend.deleteTextures(cloud);
        }
    }

    private ByteBuffer readCloudFrameIndices(int fbo) {
        backend.bindFramebuffer(GL30.GL_READ_FRAMEBUFFER, fbo);
        backend.readBuffer(GL30.GL_COLOR_ATTACHMENT1);
        ByteBuffer indices = BufferUtils.createByteBuffer(WIDTH * HEIGHT);
        backend.readPixels(0, 0, WIDTH, HEIGHT, GL30.GL_RED_INTEGER, GL11.GL_BYTE, indices);
        return indices;
    }

    private static void assertFrameIndexHalf(ByteBuffer result, ByteBuffer history, int startX) {
        for (int y = 0; y < HEIGHT; y++) {
            for (int x = startX; x < startX + WIDTH / 2; x++) {
                int i = y * WIDTH + x;
                int expected = startX == 0 ? history.get(i) : 1 + x;
                assertEquals(expected, result.get(i), "R8I pixel (" + x + ", " + y + ")");
            }
        }
    }

    private enum UnpackWrite { MAP, RANGE, DATA, SUB_DATA, SUB_DATA_AFTER_MAP, COPY }

    @ParameterizedTest
    @EnumSource(UnpackWrite.class)
    void pixelUnpackUsesBufferOffsetsAndTheLatestWrite(UnpackWrite write) {
        int unpack = GL21.GL_PIXEL_UNPACK_BUFFER;
        int target = GL11.GL_TEXTURE_2D;
        int image = backend.genTextures();
        newBuffer(unpack);
        try {
            ByteBuffer pixels = colors(BLACK, BLACK, GREEN, BLACK, BLUE);
            int size = pixels.remaining();
            backend.bufferData(unpack, size, GL15.GL_STREAM_DRAW);
            switch (write) {
                case MAP, RANGE, SUB_DATA_AFTER_MAP -> {
                    int offset = write == UnpackWrite.RANGE ? 8 : 0;
                    ByteBuffer mapped = backend.mapBufferRange(unpack, offset, size - offset,
                        GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_RANGE_BIT);
                    assertNotNull(mapped);
                    mapped.put(write == UnpackWrite.SUB_DATA_AFTER_MAP ? colors(BLACK, BLACK, BLACK, BLACK, BLUE) : pixels.position(offset));
                    assertTrue(backend.unmapBuffer(unpack));
                    if (write == UnpackWrite.SUB_DATA_AFTER_MAP) backend.bufferSubData(unpack, 8, colors(GREEN));
                }
                case DATA -> backend.bufferData(unpack, pixels, GL15.GL_STREAM_DRAW);
                case SUB_DATA -> backend.bufferSubData(unpack, 8, pixels.position(8));
                case COPY -> {
                    backend.bufferData(unpack, colors(BLACK, BLACK, BLACK, BLACK, BLACK), GL15.GL_STREAM_DRAW);
                    store(COPY, pixels);
                    backend.copyBufferSubData(COPY, unpack, 0, 0, size);
                }
            }
            backend.bindTexture(target, image);
            backend.texImage2D(target, 0, GL11.GL_RGBA8, 2, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 8L);
            backend.texSubImage2D(target, 0, 1, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, 16L);
            backend.bindBuffer(unpack, 0);
            ByteBuffer result = BufferUtils.createByteBuffer(8);
            backend.getTextureImage(image, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, result);
            assertEquals(colors(GREEN, BLUE), result.clear());
        } finally {
            backend.bindBuffer(unpack, 0);
            backend.deleteTextures(image);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fragmentImageLoadsFollowRebindingAndPendingClears(boolean remapUniform) {
        int program = backend.createProgram();
        int first = backend.genTextures();
        int second = backend.genTextures();
        int source = backend.genFramebuffers();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
            attach(program, GL20.GL_FRAGMENT_SHADER, """
                #version 430 core
                layout(rgba8, binding = 1) readonly uniform image2D src;
                layout(location = 0) out vec4 pixel;
                void main() { pixel = imageLoad(src, ivec2(0)); }
                """);
            link(program);
            backend.disable(GL11.GL_SCISSOR_TEST);
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, source);
            for (int image : new int[]{first, second}) {
                backend.bindTexture(GL11.GL_TEXTURE_2D, image);
                backend.texStorage2D(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA8, 1, 1);
                backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, image, 0);
                backend.clearColor(0, image == first ? 1 : 0, image == second ? 1 : 0, 1);
                backend.clear(GL11.GL_COLOR_BUFFER_BIT);
            }
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            backend.enable(GL11.GL_SCISSOR_TEST);
            colorBuffer(BLACK, BLACK, BLACK);
            backend.useProgram(program);
            backend.bindImageTexture(1, first, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            backend.bindImageTexture(2, second, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            draw(0);
            if (remapUniform) backend.uniform1i(backend.getUniformLocation(program, "src"), 2);
            else backend.bindImageTexture(1, second, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            draw(WIDTH / 2);
            assertHalves(GREEN, BLUE);
        } finally {
            backend.useProgram(0);
            backend.bindImageTexture(1, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            backend.bindImageTexture(2, 0, 0, false, 0, GL15.GL_READ_ONLY, GL11.GL_RGBA8);
            backend.deleteFramebuffers(source);
            backend.deleteTextures(first);
            backend.deleteTextures(second);
            backend.deleteProgram(program);
        }
    }

    private enum Write { SUB_DATA, NAMED, MAP, UNPACK_MAP, CLEAR, COPY_BUFFER, UNIFORM_COPY }

    private void writeColor(Write write, int buffer, int rgba) {
        ByteBuffer data = colors(rgba, rgba, rgba);
        switch (write) {
            case SUB_DATA -> backend.bufferSubData(VBO, 0, data);
            case NAMED -> backend.namedBufferSubData(buffer, 0, data);
            case MAP, UNPACK_MAP -> {
                int target = write == Write.MAP ? VBO : GL21.GL_PIXEL_UNPACK_BUFFER;
                backend.bindBuffer(target, buffer);
                ByteBuffer mapped = backend.mapBufferRange(target, 0, data.remaining(),
                    GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_RANGE_BIT);
                assertNotNull(mapped);
                mapped.put(data);
                assertTrue(backend.unmapBuffer(target));
            }
            case CLEAR -> backend.clearBufferSubData(VBO, GL11.GL_RGBA8, 0, data.remaining(),
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, colors(rgba));
            case COPY_BUFFER, UNIFORM_COPY -> {
                int target = write == Write.COPY_BUFFER ? COPY : UBO;
                store(target, data);
                backend.copyBufferSubData(target, VBO, 0, 0, data.capacity());
            }
        }
    }

    @ParameterizedTest
    @EnumSource(Write.class)
    void drawsReadPrecedingVertexWrites(Write write) {
        int buffer = colorBuffer(BLACK, BLACK, BLACK);
        writeColor(write, buffer, GREEN);
        draw(0);
        writeColor(write, buffer, BLUE);
        draw(WIDTH / 2);
        assertHalves(GREEN, BLUE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void indexedDrawsReadCurrentIndicesWithSharedVertices(boolean switchBuffer) {
        colorBuffer(GREEN, GREEN, GREEN, BLACK, BLUE, BLUE, BLUE);
        int second = switchBuffer ? store(EBO, words(4, 5, 6)) : 0;
        store(EBO, words(0, 1, 2));
        half(0);
        backend.drawElements(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0L);
        if (switchBuffer) backend.bindBuffer(EBO, second);
        else backend.bufferSubData(EBO, 0, words(4, 5, 6));
        half(WIDTH / 2);
        backend.drawElements(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0L);
        assertHalves(GREEN, BLUE);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fragmentShaderReadsPrecedingStorageWrites(boolean replaceStore) {
        colorBuffer(BLACK, BLACK, BLACK);
        backend.useProgram(storageGraphics);
        ssbo(3, 0);
        draw(0);
        if (replaceStore) backend.bufferData(SSBO, words(1), GL15.GL_DYNAMIC_DRAW);
        else backend.bufferSubData(SSBO, 0, words(1));
        draw(WIDTH / 2);
        assertHalves(GREEN, BLUE);
    }

    @Test
    void largeUploadAfterSmallWritePreservesUntouchedVertices() {
        int size = 128 * 1024;
        colorBuffer(BLACK, BLACK, BLACK);
        backend.bufferData(VBO, (long) size + 16, GL15.GL_DYNAMIC_DRAW);
        backend.bufferSubData(VBO, 0, colors(GREEN, GREEN, GREEN));
        backend.bufferSubData(VBO, 16, colors(GREEN, GREEN, GREEN));
        ByteBuffer large = BufferUtils.createByteBuffer(size);
        large.put(colors(BLUE, BLUE, BLUE)).clear();
        backend.bufferSubData(VBO, 16, large);
        draw(0);
        half(WIDTH / 2);
        backend.drawArrays(GL11.GL_TRIANGLES, 4, 3);
        assertHalves(GREEN, BLUE);
    }

    private enum InstanceDraw { DIRECT, ARRAYS_INDIRECT, ELEMENTS_INDIRECT }

    @ParameterizedTest
    @EnumSource(InstanceDraw.class)
    void baseInstanceAdvancesAttributesButKeepsLocalInstanceIds(InstanceDraw draw) {
        int program = backend.createProgram();
        ShaderManager.clearPrewarmCache();
        try {
            String vertex = """
                #version 430 core
                layout(location=0) in uint side;
                layout(location=1) in uint material;
                out vec4 color;
                void main() {
                    vec2 p = vec2(gl_VertexID & 1, gl_VertexID & 2);
                    gl_Position = vec4(p.x + float(side) - 1.0, p.y - 1.0, 0, 1);
                    color = vec4(float(gl_InstanceID) / 255.0, float(material), float(side), 1);
                }
                """;
            if (draw == InstanceDraw.ARRAYS_INDIRECT) {
                ShaderManager.prewarmSpirv(vertex, GL20.GL_VERTEX_SHADER);
            } else if (draw == InstanceDraw.ELEMENTS_INDIRECT) {
                int header = vertex.indexOf('\n') + 1;
                var body = GlslTransformUtils.parseFullQuiet(vertex.substring(header));
                ShaderManager.prewarmSpirv(vertex, body, header, GL20.GL_VERTEX_SHADER);
            }
            attach(program, GL20.GL_VERTEX_SHADER, vertex);
            attach(program, GL20.GL_FRAGMENT_SHADER, FRAGMENT);
            link(program);
            backend.useProgram(program);
            backend.disable(GL11.GL_SCISSOR_TEST);
            int attributes = store(VBO, words(0, 0, 1, 0, 0, 1, 1, 1));
            backend.bindVertexBuffer(0, attributes, 0, 2 * Integer.BYTES);
            backend.vertexBindingDivisor(0, 1);
            for (int i = 0; i < 2; i++) {
                backend.vertexAttribIFormat(i, 1, GL11.GL_UNSIGNED_INT, i * Integer.BYTES);
                backend.vertexAttribBinding(i, 0);
                backend.enableVertexAttribArray(i);
            }
            store(EBO, words(0, 1, 2, 3));
            switch (draw) {
                case DIRECT -> backend.drawElementsInstancedBaseVertexBaseInstance(
                    GL11.GL_TRIANGLE_STRIP, 4, GL11.GL_UNSIGNED_INT, 0, 2, 0, 2);
                case ARRAYS_INDIRECT -> {
                    store(GL40.GL_DRAW_INDIRECT_BUFFER, words(4, 2, 0, 2));
                    backend.multiDrawArraysIndirect(GL11.GL_TRIANGLE_STRIP, 0, 1, 0);
                }
                case ELEMENTS_INDIRECT -> {
                    store(GL40.GL_DRAW_INDIRECT_BUFFER, words(4, 2, 0, 0, 2));
                    backend.multiDrawElementsIndirect(GL11.GL_TRIANGLE_STRIP, GL11.GL_UNSIGNED_INT, 0, 1, 0);
                }
            }
            assertHalves(GREEN, 0x01ffffff);
            backend.drawElementsInstanced(GL11.GL_TRIANGLE_STRIP, 4, GL11.GL_UNSIGNED_INT, 0, 2);
            assertHalves(BLACK, 0x0100ffff);
        } finally {
            backend.useProgram(0);
            backend.deleteProgram(program);
            ShaderManager.clearPrewarmCache();
        }
    }

    @Test
    void arrayIndirectDrawReadsComputeWritesBeforeTheCommandIsReplaced() {
        int commands = store(SSBO, words(0, 1, 0, 0));
        backend.bindBufferBase(SSBO, 2, commands);
        ssbo(3, 3);
        backend.useProgram(compute);
        backend.dispatchCompute(1, 1, 1);
        backend.memoryBarrier(GL43.GL_COMMAND_BARRIER_BIT);
        backend.bindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
        colorBuffer(GREEN, GREEN, GREEN, BLACK, BLUE, BLUE, BLUE);
        half(0);
        backend.multiDrawArraysIndirect(GL11.GL_TRIANGLES, 0, 1, 0);
        backend.bufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, 2 * Integer.BYTES, words(4));
        half(WIDTH / 2);
        backend.multiDrawArraysIndirect(GL11.GL_TRIANGLES, 0, 1, 0);
        assertHalves(GREEN, BLUE);
    }

    @Test
    void indirectDrawsReadPrecedingCommandWrites() {
        colorBuffer(GREEN, GREEN, GREEN, BLACK, BLUE, BLUE, BLUE);
        store(EBO, words(0, 1, 2, 4, 5, 6));
        ByteBuffer commands = words(3, 1, 0, 0, 0, 3, 1, 0, 0, 0);
        int stride = 5 * Integer.BYTES;
        store(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
        half(0);
        backend.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, stride, 1, 0);
        backend.bufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, stride + 2 * Integer.BYTES, words(3));
        half(WIDTH / 2);
        backend.multiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, stride, 1, 0);
        assertHalves(GREEN, BLUE);
        ByteBuffer actual = BufferUtils.createByteBuffer(commands.capacity());
        backend.getBufferSubData(GL40.GL_DRAW_INDIRECT_BUFFER, 0, actual);
        assertEquals(words(3, 1, 0, 0, 0, 3, 1, 3, 0, 0), actual.clear());
    }

    private int ssbo(int binding, int value) {
        int buffer = store(SSBO, words(value));
        backend.bindBufferBase(SSBO, binding, buffer);
        return buffer;
    }

    @Test
    void indirectCommandShadowsObserveWritesThroughOtherTargetsAndStoreReplacement() {
        final int target = GL40.GL_DRAW_INDIRECT_BUFFER;
        final int commands = store(target, words(3, 1, 0, 0, 0));
        assertIndirectWords(3, 1, 0, 0, 0);
        backend.bindBuffer(COPY, commands);
        backend.bufferSubData(COPY, 8, words(7));
        assertIndirectWords(3, 1, 7, 0, 0);

        backend.bufferData(target, words(6, 1, 2, 0, 0), GL15.GL_STATIC_DRAW);
        assertIndirectWords(6, 1, 2, 0, 0);
        ByteBuffer mapped = backend.mapBufferRange(COPY, 8, 4, GL30.GL_MAP_WRITE_BIT);
        assertNotNull(mapped);
        mapped.putInt(0, 9);
        assertTrue(backend.unmapBuffer(COPY));
        assertIndirectWords(6, 1, 9, 0, 0);

        backend.bufferData(target, words(3, 1, 4, 0, 0), GL15.GL_STATIC_DRAW);
        store(COPY, words(12));
        backend.bindBuffer(GL31.GL_COPY_WRITE_BUFFER, commands);
        backend.copyBufferSubData(COPY, GL31.GL_COPY_WRITE_BUFFER, 0, 8, 4);
        assertIndirectWords(3, 1, 12, 0, 0);
        backend.bufferData(target, 20L, GL15.GL_STATIC_DRAW);
        backend.bufferSubData(target, 0, words(9, 2, 1, 4, 5));
        assertIndirectWords(9, 2, 1, 4, 5);
    }

    @Test
    void persistentIndirectCommandsObserveExplicitFlushes() {
        final int target = GL40.GL_DRAW_INDIRECT_BUFFER;
        newBuffer(target);
        final int access = GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_WRITE_BIT;
        backend.bufferStorage(target, words(3, 1, 0, 0, 0), access);
        assertIndirectWords(3, 1, 0, 0, 0);
        ByteBuffer mapped = backend.mapBufferRange(target, 8, 4, access | GL30.GL_MAP_FLUSH_EXPLICIT_BIT);
        assertNotNull(mapped);
        mapped.putInt(0, 7);
        backend.flushMappedBufferRange(target, 0, 4);
        assertIndirectWords(3, 1, 7, 0, 0);
        mapped.putInt(0, 13);
        backend.flushMappedBufferRange(target, 0, 4);
        assertIndirectWords(3, 1, 13, 0, 0);
        assertTrue(backend.unmapBuffer(target));
    }

    @ParameterizedTest
    @ValueSource(ints = {SSBO, GL40.GL_DRAW_INDIRECT_BUFFER})
    void gpuWrittenIndirectCommandsReadTheComputeResult(int allocationTarget) {
        final int commands = store(allocationTarget, words(3, 1, 0, 0, 0));
        backend.bindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commands);
        assertIndirectWords(3, 1, 0, 0, 0);
        backend.bindBufferBase(SSBO, 2, commands);
        ssbo(3, 6);
        backend.useProgram(compute);
        backend.dispatchCompute(1, 1, 1);
        backend.memoryBarrier(GL43.GL_COMMAND_BARRIER_BIT);
        assertIndirectWords(9, 1, 0, 0, 0);
    }

    @Test
    void dispatchUsesGroupCountsWrittenAfterIndirectAllocation() {
        int commands = store(GL43.GL_DISPATCH_INDIRECT_BUFFER, words(1, 1, 1));
        backend.bindBufferBase(SSBO, 2, commands);
        ssbo(3, 2);
        backend.useProgram(compute);
        backend.dispatchCompute(1, 1, 1);
        backend.memoryBarrier(GL43.GL_COMMAND_BARRIER_BIT);
        int sum = ssbo(2, 0);
        backend.dispatchComputeIndirect(0);
        assertEquals(6, readWord(sum));
    }

    private void assertIndirectWords(int... expected) {
        assertBufferWords(GL40.GL_DRAW_INDIRECT_BUFFER, expected);
    }

    private void assertBufferWords(int target, int... expected) {
        ByteBuffer actual = BufferUtils.createByteBuffer(expected.length * Integer.BYTES);
        backend.getBufferSubData(target, 0, actual);
        assertEquals(actual.capacity(), actual.position());
        assertEquals(words(expected), actual.flip());
    }

    @Test
    void indexShadowFollowsWritesThroughOtherTargets() {
        final int ebo = GL15.GL_ELEMENT_ARRAY_BUFFER;
        final int index = store(ebo, words(0, 1, 2));
        backend.bindBuffer(COPY, index);
        backend.bufferSubData(COPY, Integer.BYTES, words(4));
        assertBufferWords(ebo, 0, 4, 2);

        backend.namedBufferSubData(index, 2L * Integer.BYTES, words(5));
        assertBufferWords(ebo, 0, 4, 5);

        final ByteBuffer map = backend.mapBufferRange(COPY, Integer.BYTES, Integer.BYTES, GL30.GL_MAP_WRITE_BIT);
        assertNotNull(map);
        assertEquals(4, map.getInt(0));
        map.putInt(0, 6);
        assertTrue(backend.unmapBuffer(COPY));
        assertBufferWords(ebo, 0, 6, 5);

        backend.clearBufferSubData(COPY, GL30.GL_R32UI, Integer.BYTES, Integer.BYTES,
            GL30.GL_RED_INTEGER, GL11.GL_UNSIGNED_INT, words(7));
        assertBufferWords(ebo, 0, 7, 5);

        store(COPY, words(8));
        backend.bindBuffer(GL31.GL_COPY_WRITE_BUFFER, index);
        backend.copyBufferSubData(COPY, GL31.GL_COPY_WRITE_BUFFER, 0, Integer.BYTES, Integer.BYTES);
        assertBufferWords(ebo, 0, 8, 5);

        backend.namedBufferData(index, words(9, 10), GL15.GL_STATIC_DRAW);
        assertBufferWords(ebo, 9, 10);
    }

    @Test
    void indexReadbackObservesSuccessivePersistentFlushes() {
        final int ebo = GL15.GL_ELEMENT_ARRAY_BUFFER;
        final int index = newBuffer(ebo);
        final int access = GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_WRITE_BIT;
        backend.bufferStorage(ebo, words(0, 1, 2), access);
        assertBufferWords(ebo, 0, 1, 2);

        backend.bindBuffer(COPY, index);
        final ByteBuffer map = backend.mapBufferRange(COPY, Integer.BYTES, Integer.BYTES, access | GL30.GL_MAP_FLUSH_EXPLICIT_BIT);
        assertNotNull(map);
        map.putInt(0, 5);
        backend.flushMappedBufferRange(COPY, 0, Integer.BYTES);
        assertBufferWords(ebo, 0, 5, 2);
        map.putInt(0, 9);
        backend.flushMappedBufferRange(COPY, 0, Integer.BYTES);
        assertBufferWords(ebo, 0, 9, 2);
        assertTrue(backend.unmapBuffer(COPY));
        assertBufferWords(ebo, 0, 9, 2);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void indexReadbackInvalidatesOnEveryComputeWrite(boolean indirect) {
        final int ebo = GL15.GL_ELEMENT_ARRAY_BUFFER;
        final int index = store(SSBO, words(3, 1, 2));
        backend.bindBuffer(ebo, index);
        backend.bindBufferBase(SSBO, 2, index);
        ssbo(3, 6);
        if (indirect) store(GL43.GL_DISPATCH_INDIRECT_BUFFER, words(1, 1, 1));
        backend.useProgram(compute);

        assertBufferWords(ebo, 3, 1, 2);
        assertBufferWords(ebo, 3, 1, 2);
        if (indirect) backend.dispatchComputeIndirect(0);
        else backend.dispatchCompute(1, 1, 1);
        backend.memoryBarrier(GL43.GL_BUFFER_UPDATE_BARRIER_BIT);
        assertBufferWords(ebo, 9, 1, 2);

        if (indirect) backend.dispatchComputeIndirect(0);
        else backend.dispatchCompute(1, 1, 1);
        backend.memoryBarrier(GL43.GL_BUFFER_UPDATE_BARRIER_BIT);
        assertBufferWords(ebo, 15, 1, 2);
    }

    private int readWord(int buffer) {
        backend.bindBuffer(SSBO, buffer);
        ByteBuffer data = words(-1);
        backend.getBufferSubData(SSBO, 0, data);
        return data.getInt(0);
    }

    @Test
    void extendedProductsWriteBothHalvesInGlslOrder() {
        int program = backend.createProgram();
        try {
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x = 1) in;
                layout(std430, binding = 2) readonly buffer Factors { uvec2 a; uvec2 b; };
                layout(std430, binding = 3) writeonly buffer Products { uvec2 data[]; };
                void main() {
                    ivec2 hi, lo;
                    imulExtended(ivec2(a), ivec2(b), hi, lo);
                    umulExtended(a, b, data[0], data[1]);
                    data[2] = uvec2(hi);
                    data[3] = uvec2(lo);
                }
                """);
            link(program);
            backend.useProgram(program);
            int a = 0x8000ffff, b = Integer.MAX_VALUE;
            backend.bindBufferBase(SSBO, 2, store(SSBO, words(-1, a, -1, b)));
            backend.bindBufferBase(SSBO, 3, store(SSBO, words(new int[8])));
            backend.dispatchCompute(1, 1, 1);
            long unsigned = Integer.toUnsignedLong(a) * b;
            long signed = (long) a * b;
            assertBufferWords(SSBO, -2, (int) (unsigned >>> 32), 1, (int) unsigned,
                0, (int) (signed >>> 32), 1, (int) signed);
        } finally {
            backend.useProgram(0);
            backend.deleteProgram(program);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void computeWritesShaderPackBuffersAlongsideVoxelizationInputs(boolean voxelize) {
        int program = backend.createProgram();
        try {
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x = 1) in;
                layout(std430, binding = 0) writeonly buffer First { uint first; };
                layout(std430, binding = 8) writeonly buffer Middle { uint middle; };
                layout(std430, binding = 12) writeonly buffer Last { uint last; };
                layout(std430, binding = 16) readonly buffer Vertices { uint vertex; };
                layout(std430, binding = 17) readonly buffer Ranges { uint rangeStart; };
                void main() {
                    first = vertex;
                    middle = rangeStart;
                    last = vertex + rangeStart;
                }
                """);
            link(program);
            backend.useProgram(program);
            int first = ssbo(0, 0);
            int middle = ssbo(8, 0);
            int last = ssbo(12, 0);
            ssbo(16, 23);
            ssbo(17, 41);
            backend.bindBuffer(EBO, last);
            assertBufferWords(EBO, 0);
            assertBufferWords(EBO, 0);
            if (voxelize) {
                long pass = backend.beginVoxelizationBatch(16);
                assertTrue(pass != 0);
                try {
                    backend.voxelizeRegion(pass, false, 0, 0, 0, 0, 1, 1);
                } finally {
                    backend.endVoxelizationBatch(pass);
                }
            } else {
                backend.dispatchCompute(1, 1, 1);
            }
            backend.memoryBarrier(GL43.GL_BUFFER_UPDATE_BARRIER_BIT);
            assertAll(
                () -> assertEquals(23, readWord(first)),
                () -> assertEquals(41, readWord(middle)),
                () -> assertBufferWords(EBO, 64),
                () -> assertEquals(64, readWord(last)));
        } finally {
            backend.useProgram(0);
            backend.deleteProgram(program);
        }
    }

    @Test
    void fragmentStorageOverflowFailsAtLink() {
        int limit = backend.getInteger(GL43.GL_MAX_FRAGMENT_SHADER_STORAGE_BLOCKS);
        StringBuilder source = new StringBuilder("#version 430 core\n");
        StringBuilder sum = new StringBuilder("0.0");
        for (int i = 0; i <= limit; i++) {
            source.append("layout(std430, binding = %d) readonly buffer B%d { float v%d; };\n".formatted(i, i, i));
            sum.append(" + v").append(i);
        }
        source.append("out vec4 pixel;\nvoid main() { pixel = vec4(").append(sum).append("); }\n");
        int program = backend.createProgram();
        try {
            attach(program, GL20.GL_VERTEX_SHADER, VERTEX);
            attach(program, GL20.GL_FRAGMENT_SHADER, source.toString());
            backend.linkProgram(program);
            assertEquals(GL11.GL_FALSE, backend.getProgrami(program, GL20.GL_LINK_STATUS));
            String log = backend.getProgramInfoLog(program, 4096);
            assertTrue(log.contains("fragment shader reads " + (limit + 1) + " storage buffers"), log);
        } finally {
            backend.deleteProgram(program);
        }
    }

    @Test
    void dispatchReadsEarlierInputAndCompletesBeforeOutputRewrite() {
        backend.useProgram(compute);
        int sum = ssbo(2, 1);
        int add = ssbo(3, 10);
        backend.dispatchCompute(1, 1, 1);
        backend.bindBuffer(SSBO, add);
        backend.bufferSubData(SSBO, 0, words(100));
        backend.dispatchCompute(1, 1, 1);
        assertEquals(111, readWord(sum));
        backend.dispatchCompute(1, 1, 1);
        backend.bufferSubData(SSBO, 0, words(5));
        assertEquals(5, readWord(sum));
    }

    @Test
    void indirectDispatchReadsPrecedingGroupCounts() {
        backend.useProgram(compute);
        int sum = ssbo(2, 0);
        ssbo(3, 1);
        store(GL43.GL_DISPATCH_INDIRECT_BUFFER, words(1, 1, 1));
        backend.dispatchComputeIndirect(0);
        backend.bufferSubData(GL43.GL_DISPATCH_INDIRECT_BUFFER, 0, words(3));
        backend.dispatchComputeIndirect(0);
        assertEquals(4, readWord(sum));
    }

    @Test
    void batchedDispatchesReadTheInputAtEachDispatch() {
        int program = backend.createProgram();
        try {
            attach(program, GL43.GL_COMPUTE_SHADER, """
                #version 430 core
                layout(local_size_x = 1) in;
                layout(std430, binding = 2) writeonly buffer Result { uint value; };
                layout(std430, binding = 3) readonly buffer InputValue { uint addend; };
                void main() { value = addend + 1u; }
                """);
            link(program);
            backend.useProgram(program);
            int second = ssbo(2, 0);
            int first = ssbo(2, 0);
            int input = ssbo(3, 10);
            backend.beginComputeDispatchBatch();
            try {
                backend.dispatchCompute(1, 1, 1);
                backend.bindBuffer(SSBO, input);
                backend.bufferSubData(SSBO, 0, words(100));
                backend.bindBufferBase(SSBO, 2, second);
                backend.dispatchCompute(1, 1, 1);
            } finally {
                backend.endComputeDispatchBatch();
            }
            assertEquals(11, readWord(first));
            assertEquals(101, readWord(second));
        } finally {
            backend.useProgram(0);
            backend.deleteProgram(program);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void copyFromMappedComputeOutputReadsTheGpuResult(boolean submitBeforeDispatch) {
        int result = store(GL31.GL_COPY_WRITE_BUFFER, words(-1));
        int source = newBuffer(SSBO);
        int access = GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_WRITE_BIT;
        backend.bufferStorage(SSBO, words(1), access);
        ByteBuffer mapped = backend.mapBufferRange(SSBO, 0, Integer.BYTES, access | GL30.GL_MAP_FLUSH_EXPLICIT_BIT);
        assertNotNull(mapped);
        mapped.putInt(0, 7);
        backend.flushMappedBufferRange(SSBO, 0, Integer.BYTES);
        if (submitBeforeDispatch) assertEquals(7, readWord(source), "initial GPU value after flushing the mapping");
        backend.bindBufferBase(SSBO, 2, source);
        ssbo(3, 10);
        backend.useProgram(compute);
        backend.dispatchCompute(1, 1, 1);
        backend.bindBuffer(COPY, source);
        backend.copyBufferSubData(COPY, GL31.GL_COPY_WRITE_BUFFER, 0, 0, Integer.BYTES);
        int copied = readWord(result);
        assertEquals(17, readWord(source), "compute output on the GPU");
        assertEquals(17, copied, "copy of compute output while the source is mapped");
        assertTrue(backend.unmapBuffer(COPY));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4})
    void immediatelyUnmappingPreservesTheFlushedSubrange(int mapOffset) {
        int buffer = newBuffer(SSBO);
        int access = GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_WRITE_BIT;
        backend.bufferStorage(SSBO, words(11, 22, 33, 44), access);
        ByteBuffer mapped = backend.mapBufferRange(SSBO, mapOffset, 8, access | GL30.GL_MAP_FLUSH_EXPLICIT_BIT);
        assertNotNull(mapped);
        mapped.putInt(4, 99);
        backend.flushMappedBufferRange(SSBO, 4, Integer.BYTES);
        assertTrue(backend.unmapBuffer(SSBO));
        ByteBuffer expected = words(11, 22, 33, 44);
        expected.putInt(mapOffset + 4, 99);
        ByteBuffer actual = words(-1, -1, -1, -1);
        backend.bindBuffer(SSBO, buffer);
        backend.getBufferSubData(SSBO, 0, actual);
        assertEquals(expected, actual.clear());
    }

    @Test
    void mappedUpdateFollowsEarlierWritesAndDrawsInTheFrame() {
        colorBuffer(BLACK, BLACK, BLACK);
        int vertices = newBuffer(VBO);
        int access = GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_WRITE_BIT;
        backend.bufferStorage(VBO, colors(BLACK, BLACK, BLACK), access | GL44.GL_DYNAMIC_STORAGE_BIT);
        backend.vertexAttribPointer(0, 4, GL11.GL_UNSIGNED_BYTE, true, 4, 0);
        ByteBuffer mapped = backend.mapBufferRange(VBO, 0, 12, access | GL30.GL_MAP_FLUSH_EXPLICIT_BIT);
        assertNotNull(mapped);
        backend.namedBufferSubData(vertices, 0, colors(GREEN, GREEN, GREEN));
        draw(0);
        mapped.put(colors(BLUE, BLUE, BLUE));
        backend.flushMappedBufferRange(VBO, 0, 12);
        draw(WIDTH / 2);
        assertHalves(GREEN, BLUE);
        assertTrue(backend.unmapBuffer(VBO));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void copyPreservesTheSourceAtCopyTime(boolean rewriteSource) {
        colorBuffer(BLACK, BLACK, BLACK);
        store(COPY, colors(GREEN, GREEN, GREEN));
        backend.copyBufferSubData(COPY, VBO, 0, 0, 12);
        backend.bufferSubData(rewriteSource ? COPY : VBO, 0, colors(BLUE, BLUE, BLUE));
        draw(0);
        draw(WIDTH / 2);
        assertHalves(rewriteSource ? GREEN : BLUE, rewriteSource ? GREEN : BLUE);
    }

    @Test
    void copyReadsBothTheFlushedMappedRangeAndTheRestOfTheStore() {
        colorBuffer(BLACK, BLACK, BLACK, BLACK, BLACK, BLACK, BLACK);
        newBuffer(COPY);
        int flags = GL44.GL_MAP_PERSISTENT_BIT | GL30.GL_MAP_WRITE_BIT;
        backend.bufferStorage(COPY, colors(BLACK, BLACK, BLACK, BLACK, BLUE, BLUE, BLUE), flags);
        ByteBuffer mapped = backend.mapBufferRange(COPY, 0, 12, flags | GL30.GL_MAP_FLUSH_EXPLICIT_BIT);
        assertNotNull(mapped);
        mapped.put(colors(GREEN, GREEN, GREEN));
        backend.flushMappedBufferRange(COPY, 0, 12);
        backend.copyBufferSubData(COPY, VBO, 0, 0, 28);
        draw(0);
        half(WIDTH / 2);
        backend.drawArrays(GL11.GL_TRIANGLES, 4, 3);
        assertHalves(GREEN, BLUE);
        assertTrue(backend.unmapBuffer(COPY));
    }

    @Test
    void vertexStreamPreservesPreviousDrawsWhenAlignedRangesWrap() {
        InstanceUploadBuffer stream = backend.createVertexUploadBuffer(32, FenceSource.BUFFER_BUILDER);
        assertNotNull(stream);
        try {
            backend.bindBuffer(VBO, stream.getBufferId());
            backend.enableVertexAttribArray(0);
            backend.vertexAttribPointer(0, 4, GL11.GL_UNSIGNED_BYTE, true, 4, 0);
            backend.useProgram(graphics);
            stream.upload(colors(BLACK), 4, 1);
            int first = stream.upload(colors(GREEN, GREEN, GREEN), 4, 4);
            assertTrue(first > 0 && first % 4 == 0);
            half(0);
            backend.drawArrays(GL11.GL_TRIANGLES, first, 3);
            int wrapped = stream.upload(colors(BLUE, BLUE, BLUE), 4, 4);
            assertTrue(wrapped >= 0 && wrapped < first);
            half(WIDTH / 2);
            backend.drawArrays(GL11.GL_TRIANGLES, wrapped, 3);
            assertHalves(GREEN, BLUE);
        } finally {
            stream.destroy();
        }
    }

    @Test
    void currentAttributeSurvivesDrawsThatUseAnArrayInstead() {
        colorBuffer(GREEN, GREEN, GREEN);
        backend.vertexAttrib4f(0, 1, 0, 0, 1);
        draw(0);
        backend.vertexAttrib4f(0, 0, 0, 1, 1);
        draw(0);
        backend.disableVertexAttribArray(0);
        draw(WIDTH / 2);
        assertHalves(GREEN, BLUE);
    }

    @Test
    void automaticSubmissionPublishesConstantAndStreamedAttributes() {
        store(SSBO, words(0));
        InstanceUploadBuffer stream = backend.createVertexUploadBuffer(32, FenceSource.BUFFER_BUILDER);
        assertNotNull(stream);
        try {
            backend.useProgram(graphics);
            backend.vertexAttrib4f(0, 0, 1, 0, 1);
            draw(0);
            int first = stream.upload(colors(BLUE, BLUE, BLUE), 4, 1);
            assertTrue(first >= 0);
            backend.bindBuffer(VBO, stream.getBufferId());
            backend.enableVertexAttribArray(0);
            backend.vertexAttribPointer(0, 4, GL11.GL_UNSIGNED_BYTE, true, 4, 0);
            half(WIDTH / 2);
            backend.drawArrays(GL11.GL_TRIANGLES, first, 3);
            ByteBuffer data = words(1);
            for (int i = 0; i <= FrameManager.MAX_PENDING_UPLOAD_COMMANDS; i++) {
                backend.bufferSubData(SSBO, 0, data);
            }
            assertHalves(GREEN, BLUE);
        } finally {
            stream.destroy();
        }
    }

    @Test
    void copyBeforeDrawReadsTheCommittedInstanceRange() {
        int copy = colorBuffer(BLACK, BLACK, BLACK);
        InstanceUploadBuffer instances = backend.createInstanceUploadBuffer(12);
        assertNotNull(instances);
        try {
            long offset = instances.reserve(12, 4);
            assertTrue(offset >= 0);
            MemoryUtilities.memByteBuffer(instances.address(offset), 12).put(colors(GREEN, GREEN, GREEN));
            instances.commit(offset, 12);
            backend.bindBuffer(COPY, instances.getBufferId());
            backend.bindBuffer(VBO, copy);
            backend.copyBufferSubData(COPY, VBO, offset, 0, 12);
            backend.bufferSubData(COPY, offset, colors(BLUE, BLUE, BLUE));
            draw(0);
            backend.bindBuffer(VBO, instances.getBufferId());
            backend.vertexAttribPointer(0, 4, GL11.GL_UNSIGNED_BYTE, true, 4, offset);
            draw(WIDTH / 2);
            assertHalves(GREEN, BLUE);
        } finally {
            instances.destroy();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3, 4, 9, 12, 16, 20})
    void sizeOnlyUniformStoreClearsEveryByte(int size) {
        store(UBO, words(-1, -1, -1, -1, -1, -1, -1, -1));
        backend.bufferData(UBO, (long) size, GL15.GL_DYNAMIC_DRAW);
        ByteBuffer initial = words(-1, -1, -1, -1, -1);
        store(SSBO, initial);
        backend.copyBufferSubData(UBO, SSBO, 0, 0, size);
        ByteBuffer result = words(-2, -2, -2, -2, -2);
        backend.getBufferSubData(SSBO, 0, result);
        for (int offset = 0; offset < result.capacity(); offset++)
            assertEquals(offset < size ? 0 : -1, result.get(offset), "UBO copy at byte " + offset);
    }
}
