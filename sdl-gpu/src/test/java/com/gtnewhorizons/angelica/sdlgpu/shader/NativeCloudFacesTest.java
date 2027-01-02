package com.gtnewhorizons.angelica.sdlgpu.shader;

import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.BackendOptions;
import com.gtnewhorizons.angelica.glsm.backend.RenderBackendCandidates;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMConfig;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.shader.ShaderDiskCache;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPUGate;
import com.gtnewhorizons.angelica.sdlgpu.SDLGPURenderBackend;
import com.gtnewhorizons.angelica.sdlgpu.SdlTestDevice;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderConstants;
import dhj.embeddedt.embeddium.impl.gl.shader.ShaderParser;
import dhj.embeddedt.embeddium.impl.render.shader.ShaderLoader;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.sdl.SDLInit;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("sdl-gpu-device")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NativeCloudFacesTest {
    private static final int SIZE = 64;
    private static final float CELL_HEIGHT = 4.0f;
    private static final int TARGET = GL11.GL_TEXTURE_2D;
    private final Matrix4f view = new Matrix4f().lookAt(3, 6, 4, 0.5f, 2, 0.5f, 0, 1, 0);
    private final Matrix4f mvp = new Matrix4f().perspective((float) Math.toRadians(70), 1, 0.05f, 100).mul(view);
    private final boolean previousPrecision = BackendOptions.precisePosition();
    private final boolean previousPresenter = GLSMConfig.sdlGpuPresenterThread;
    private SDLGPURenderBackend backend;
    private int framebuffer, color, depth, white, vao, instances, indices;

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
        final String requested = BackendOptions.sdlGpuDriver();
        final String actual = SDLGPUGate.device().getDriverName();
        if (!requested.isEmpty()) {
            assertTrue(requested.equalsIgnoreCase(actual), () -> "Requested " + requested + ", got " + actual);
        }
        backend.onFrameBegin();
        try {
            backend.activeTexture(GL13.GL_TEXTURE0);
            framebuffer = backend.genFramebuffers();
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            color = backend.genTextures();
            backend.bindTexture(TARGET, color);
            backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, SIZE, SIZE);
            backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, TARGET, color, 0);
            depth = backend.genTextures();
            backend.bindTexture(TARGET, depth);
            backend.texStorage2D(TARGET, 1, GL30.GL_DEPTH_COMPONENT32F, SIZE, SIZE);
            backend.framebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, TARGET, depth, 0);
            backend.drawBuffers(GL30.GL_COLOR_ATTACHMENT0);
            assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, backend.checkFramebufferStatus(GL30.GL_FRAMEBUFFER));

            white = backend.genTextures();
            backend.bindTexture(TARGET, white);
            backend.texStorage2D(TARGET, 1, GL11.GL_RGBA8, 1, 1);
            backend.texParameteri(TARGET, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            backend.texParameteri(TARGET, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            backend.textureSubImage2D(white, 0, 0, 0, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                BufferUtils.createByteBuffer(4).putInt(-1).flip());

            vao = backend.genVertexArrays();
            backend.bindVertexArray(vao);
            final int[] faces = new int[6];
            for (int direction = 0; direction < faces.length; direction++) {
                faces[direction] = 512 | (512 << 10) | (direction << 20);
            }
            instances = backend.genBuffers();
            backend.bindBuffer(GL15.GL_ARRAY_BUFFER, instances);
            backend.bufferData(GL15.GL_ARRAY_BUFFER, faces, GL15.GL_STATIC_DRAW);
            backend.vertexAttribIPointer(0, 1, GL11.GL_INT, Integer.BYTES, 0L);
            backend.enableVertexAttribArray(0);
            backend.vertexAttribDivisor(0, 1);
            indices = backend.genBuffers();
            backend.bindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, indices);
            backend.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, new int[]{0, 1, 2, 0, 2, 3}, GL15.GL_STATIC_DRAW);
        } finally {
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            backend.onFrameEnd();
        }
    }

    @AfterAll
    void stopDevice() {
        try {
            if (backend != null) {
                backend.bindVertexArray(0);
                backend.deleteVertexArrays(vao);
                backend.deleteBuffers(instances);
                backend.deleteBuffers(indices);
                backend.deleteFramebuffers(framebuffer);
                backend.deleteTextures(white);
                backend.deleteTextures(color);
                backend.deleteTextures(depth);
                backend.shutdown();
            }
        } finally {
            GLSMConfig.sdlGpuPresenterThread = previousPresenter;
            ClientRenderThread.bind(null);
            SDLInit.SDL_QuitSubSystem(SDLInit.SDL_INIT_VIDEO);
        }
    }

    @ParameterizedTest(name = "precise={0}, textured={1}, prewarm={2}")
    @CsvSource({
        "true, true, false", "true, false, false", "false, true, false", "false, false, false",
        "true, true, true", "true, false, true", "false, true, true", "false, false, true"
    })
    void cloudCellStaysInsideProjectedBounds(boolean precise, boolean textured, boolean prewarm,
                                            @TempDir Path cache) throws IOException {
        final ShaderConstants constants = textured ? ShaderConstants.EMPTY : ShaderConstants.builder().add("UNTEXTURED").build();
        final String vertex = source("cloud_faces.vert", constants);
        final String fragment = source("cloud_faces.frag", constants);
        final String label = SDLGPUGate.device().getDriverName() + "_precise_" + precise
            + "_textured_" + textured + "_prewarm_" + prewarm;
        ShaderManager.clearPrewarmCache();
        try {
            BackendOptions.latch(BackendOptions.configBackend(), BackendOptions.configDriver(), BackendOptions.configMacVulkanDriver(),
                BackendOptions.configGlVersion(), precise, BackendOptions.metalPresenter());
            ShaderDiskCache.configure(cache, "cloud-faces");
            final boolean positionChain = precise && SDLGPUGate.device().isVulkan();
            final var key = prewarm ? ShaderManager.prewarmKey(vertex, GL20.GL_VERTEX_SHADER, null, null, positionChain)
                : ShaderManager.transformDiskKey(vertex, GL20.GL_VERTEX_SHADER, null, null);
            assertNull(ShaderDiskCache.get(key));
            final ByteBuffer cold = draw(vertex, fragment, textured, prewarm, false);
            checkBounds(cold, label + "_cold");
            checkVertexCache(key, prewarm, positionChain);
            GLSMHooks.postTransformProcessor.clearCache();
            final ByteBuffer warm = draw(vertex, fragment, textured, prewarm, false);
            checkBounds(warm, label + "_warm");
            assertEquals(-1, cold.mismatch(warm), "First differing RGBA byte after cache reload");
            draw(vertex, fragment, textured, prewarm, true);
        } finally {
            ShaderManager.clearPrewarmCache();
            ShaderDiskCache.resetForTesting();
            BackendOptions.latch(BackendOptions.configBackend(), BackendOptions.configDriver(), BackendOptions.configMacVulkanDriver(),
                BackendOptions.configGlVersion(), previousPrecision, BackendOptions.metalPresenter());
        }
    }

    private static void checkVertexCache(ShaderDiskCache.Key key, boolean prewarm, boolean positionChain) {
        byte[] stage = ShaderDiskCache.get(key);
        assertNotNull(stage, "Missing vertex cache entry");
        if (!prewarm) {
            final var transform = ShaderStageSerializer.decodeTransform(stage);
            assertNotNull(transform, "Invalid vertex transform");
            stage = ShaderDiskCache.get(ShaderManager.stageKey(transform, GL20.GL_VERTEX_SHADER, positionChain));
            assertNotNull(stage, "Missing compiled vertex stage");
        }
        assertNotNull(ShaderStageSerializer.decode(stage), "Invalid compiled vertex stage");
    }

    private static String source(String file, ShaderConstants constants) {
        return ShaderParser.parseShader(ShaderLoader.getShaderSource("actinium:" + file), ShaderLoader::getShaderSource, constants);
    }

    private void attach(int program, ShaderType type, String source, boolean prewarm) {
        if (prewarm) GLSMHooks.postTransformProcessor.onTransformed(source, type);
        final int shader = backend.createShader(type.id);
        try {
            backend.shaderSource(shader, source);
            backend.compileShader(shader);
            assertEquals(GL11.GL_TRUE, backend.getShaderi(shader, GL20.GL_COMPILE_STATUS),
                () -> backend.getShaderInfoLog(shader, 4096));
            backend.attachShader(program, shader);
        } finally {
            backend.deleteShader(shader);
        }
    }

    private ByteBuffer draw(String vertex, String fragment, boolean textured, boolean prewarm, boolean fogCutoff) {
        backend.onFrameBegin();
        final int program = backend.createProgram();
        try {
            attach(program, ShaderType.VERTEX, vertex, prewarm);
            attach(program, ShaderType.FRAGMENT, fragment, prewarm);
            backend.linkProgram(program);
            assertEquals(GL11.GL_TRUE, backend.getProgrami(program, GL20.GL_LINK_STATUS),
                () -> backend.getProgramInfoLog(program, 4096));
            backend.useProgram(program);
            backend.uniformMatrix4(backend.getUniformLocation(program, "u_MVPMatrix"), false, mvp.get(BufferUtils.createFloatBuffer(16)));
            backend.uniformMatrix4(backend.getUniformLocation(program, "u_MVMatrix"), false, view.get(BufferUtils.createFloatBuffer(16)));
            backend.uniform1f(backend.getUniformLocation(program, "u_CellHeight"), CELL_HEIGHT);
            backend.uniform4f(backend.getUniformLocation(program, "u_ColorMult"), 1, 1, 1, 1);
            backend.uniform1i(backend.getUniformLocation(program, "u_FogEnabled"), fogCutoff ? 1 : 0);
            backend.uniform1f(backend.getUniformLocation(program, "u_FogCutoff"), fogCutoff ? 1.0f : 0.0f);
            backend.uniform4f(backend.getUniformLocation(program, "u_FogParams"), -1, 1, 0, 0);
            if (textured) {
                backend.uniform4f(backend.getUniformLocation(program, "u_Scroll"), 0, 0, 1, 1);
                backend.bindTexture(TARGET, white);
                backend.uniform1i(backend.getUniformLocation(program, "u_Tex"), 0);
            }
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
            backend.viewport(0, 0, SIZE, SIZE);
            backend.clearColor(0, 0, 0, 0);
            backend.enable(GL11.GL_DEPTH_TEST);
            backend.depthMask(true);
            backend.clearDepth(1.0);
            backend.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            backend.bindVertexArray(vao);
            backend.drawElementsInstanced(GL11.GL_TRIANGLES, 6, GL11.GL_UNSIGNED_INT, 0L, 6);
            final var centerDepth = BufferUtils.createFloatBuffer(1);
            backend.readPixels(SIZE / 2, SIZE / 2, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, centerDepth);
            if (fogCutoff) {
                assertEquals(1.0f, centerDepth.get(0), "Fully fogged cloud must leave depth at the clear value");
            } else {
                assertTrue(centerDepth.get(0) < 1.0f, "Visible cloud must write depth");
            }
            final ByteBuffer pixels = BufferUtils.createByteBuffer(SIZE * SIZE * 4);
            backend.readPixels(0, 0, SIZE, SIZE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            return pixels.rewind();
        } finally {
            backend.useProgram(0);
            backend.bindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
            backend.onFrameEnd();
            backend.deleteProgram(program);
        }
    }

    private void checkBounds(ByteBuffer pixels, String label) throws IOException {
        float minX = SIZE, minY = SIZE, maxX = 0, maxY = 0;
        for (int corner = 0; corner < 8; corner++) {
            final Vector4f clip = mvp.transform(new Vector4f(corner & 1, ((corner >> 1) & 1) * CELL_HEIGHT, corner >> 2, 1));
            final float x = (clip.x / clip.w * 0.5f + 0.5f) * SIZE;
            final float y = (clip.y / clip.w * 0.5f + 0.5f) * SIZE;
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
        }
        assertTrue(minX >= 0 && minY >= 0 && maxX <= SIZE && maxY <= SIZE, "Projected cell leaves the target");
        int outside = 0;
        int inside = 0;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                final int offset = (y * SIZE + x) * 4;
                if ((pixels.get(offset) | pixels.get(offset + 1) | pixels.get(offset + 2)) == 0) continue;
                final float cx = x + 0.5f, cy = y + 0.5f;
                if (cx < minX - 1 || cx > maxX + 1 || cy < minY - 1 || cy > maxY + 1) outside++;
                else inside++;
            }
        }
        final float area = (maxX - minX) * (maxY - minY);
        if (outside == 0 && inside >= area * 0.25f) return;
        final Path png = Path.of("build", "reports", "cloud-faces", label + ".png");
        Files.createDirectories(png.getParent());
        final BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < SIZE * SIZE; i++) {
            final int rgb = (pixels.get(i * 4) & 255) << 16 | (pixels.get(i * 4 + 1) & 255) << 8 | (pixels.get(i * 4 + 2) & 255);
            image.setRGB(i % SIZE, SIZE - 1 - i / SIZE, rgb);
        }
        ImageIO.write(image, "png", png.toFile());
        throw new AssertionError("Bounds [" + minX + ", " + maxX + "] x [" + minY + ", " + maxY
            + "], outside=" + outside + ", inside=" + inside + ", area=" + area + ", image=" + png.toAbsolutePath());
    }
}
