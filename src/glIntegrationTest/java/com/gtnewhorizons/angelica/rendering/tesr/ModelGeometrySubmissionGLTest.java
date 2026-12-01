package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.render.model.ModelPartPose;
import com.gtnewhorizons.angelica.api.tesr.ModelGeometry;
import com.gtnewhorizons.angelica.api.tesr.ModelGeometryProvider;
import com.gtnewhorizons.angelica.api.tesr.ModelPoseScope;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.api.tesr.TesrShader;
import com.gtnewhorizons.angelica.api.tesr.TesrShaders;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.ByteBuffer;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelGeometrySubmissionGLTest extends GLStateManagerIntegrationFixture {
    private static final float[] IDENTITY = new Matrix4f().get(new float[16]);
    private static final TesrShader SHADER = TesrShaders.register("actiniumtest:geometry_submission",
        new ResourceLocation("actiniumtest", "geometry_submission.vert"),
        new ResourceLocation("actiniumtest", "geometry_submission.frag"), (program, instanced) -> {
            GLSMPrograms.glUniformMatrix4(GLSMPrograms.glGetUniformLocation(program, "angelica_ProjectionMatrix"), false, IDENTITY);
            GLSMPrograms.glUniformMatrix4(GLSMPrograms.glGetUniformLocation(program, "iris_TextureMatrix"), false, IDENTITY);
        });
    private static final String FRAGMENT = """
        angelica_in vec4 submitted;
        void main() { angelica_FragColor = submitted; }
        """;
    private static final String INSTANCED = "layout(location = " + InstancedAttribs.LOC_ENTITY + ") in vec4 submittedIds;\n" + """
        angelica_out vec4 submitted;
        void main() {
            vec3 ids = submittedIds.xyz * 65535.0;
            submitted = vec4((ids.x + 2.0 * ids.y + 3.0 * ids.z) / 255.0,
                angelica_color().g,
                angelica_InstOverlay.r * 0.5 + angelica_InstOverlay.a * 0.25
                    + angelica_InstLightmap.x / 960.0,
                1.0);
            gl_Position = angelica_clipPosition();
        }
        """;
    private final ModelPartBatcher batcher = ModelPartBatcher.INSTANCE;
    private final ModelGeometryProvider provider = new ModelGeometryProviderImpl();
    private boolean previousBatching;
    private boolean previousCube;
    private boolean previousGpu;
    private boolean scopeOpen;

    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("ModelGeometrySubmissionGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLStateManager.recreateDefaultVertexArray();
        ShaderManager.enable();
        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.disableTexture();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.disableTexture();
        GLSMEnable.glDisable(GL11.GL_LIGHTING);
        GLSMEnable.glDisable(GL11.GL_FOG);
        GLSMRasterizer.disableCull();
        GLSMRasterizer.disableScissorTest();
        GLSMBlend.disableBlend();
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMDepthStencilAlpha.disableAlphaTest();
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.glClearDepth(1);
        GLSMBlend.glClearColor(0, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
        previousBatching = ActiniumRuntime.options().performance.enableEntityBatching;
        previousCube = ActiniumRuntime.options().performance.enableCubeInstancing;
        previousGpu = ActiniumRuntime.options().performance.enableGpuCubeData;
        ActiniumRuntime.options().performance.enableEntityBatching = true;
        ActiniumRuntime.options().performance.enableCubeInstancing = true;
        ActiniumRuntime.options().performance.enableGpuCubeData = true;
        CapturedRenderingState.INSTANCE.pushEntityState();
        final TesrShaderPrograms.Entry entry = TesrShaderPrograms.entry(SHADER);
        TesrShaderPrograms.link(entry, false, """
            angelica_out vec4 submitted;
            void main() { submitted = vec4(1, 0, 1, 1); gl_Position = angelica_clipPosition(); }
            """, FRAGMENT);
        TesrShaderPrograms.link(entry, true, INSTANCED, FRAGMENT);
        assertTrue(TesrShaderPrograms.instancedAvailable(entry));
        batcher.clear();
        TesrBatchRenderer.INSTANCE.beginPass(TesrBatchRenderer.PASS_MAIN_0, new Matrix4f(), 0, 0, 0);
        batcher.begin(ModelPartBatcher.Mode.ENTITIES);
        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        batcher.beginModelSubmission();
        scopeOpen = true;
    }

    @AfterEach
    void releaseState() {
        if (scopeOpen) batcher.endModelSubmission();
        BatchEligibility.reset();
        batcher.clear();
        TesrBatchRenderer.INSTANCE.clearRetained();
        GLSMPrograms.glUseProgram(0);
        TesrShaderPrograms.invalidateAll();
        CapturedRenderingState.INSTANCE.popEntityState();
        ActiniumRuntime.options().performance.enableEntityBatching = previousBatching;
        ActiniumRuntime.options().performance.enableCubeInstancing = previousCube;
        ActiniumRuntime.options().performance.enableGpuCubeData = previousGpu;
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void unsupportedMaterialRejectsLocalTreeBeforeCpuComposition() {
        final ModelGeometry geometry = provider.register(quad(.1F, .1F), 4, ModelGeometryProvider.QUADS);
        try (ModelPoseScope poses = provider.openPoses()) {
            final int root = poses.root(IDENTITY, 0);
            final int node = poses.node(-1, root, 1, 2, 3, 0, 0, 0, .2F, .3F, .4F, false);
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_ALWAYS);
            final long before = ModelPartPose.cpuCompositions();
            final long queued = batcher.statParts();
            assertTrue(provider.isAvailable());
            assertFalse(poses.trySubmit(geometry, node, -1, 0x00F000F0, 0, 0, null, TesrMaterial.CURRENT_STATE));
            assertEquals(before, ModelPartPose.cpuCompositions());
            assertEquals(queued, batcher.statParts());
        } finally {
            provider.release(geometry);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void acceptedApiGeometryParticipatesInMixedRendererDetection(int kind) {
        final ModelGeometry geometry = provider.register(quad(.1F, .1F), 4, ModelGeometryProvider.QUADS);
        final TesrMaterial material = TesrMaterial.builder().unlit().shader(SHADER).build();
        final long drawCount = GLSMDraws.drawCalls;
        try {
            if (kind == 0) {
                assertTrue(provider.trySubmit(geometry, IDENTITY, 0, -1, 0, 0, 0, null, material));
            } else if (kind == 1) {
                try (ModelPoseScope poses = provider.openPoses()) {
                    final int root = poses.root(IDENTITY, 0);
                    final int node = poses.node(-1, root, 0, 0, 0, 0, 0, 0, .1F, .2F, .3F, false);
                    assertTrue(poses.trySubmit(geometry, node, -1, 0, 0, 0, null, material));
                }
            } else {
                assertTrue(provider.submitBatch(geometry, IDENTITY, 0, 16, new int[] {-1}, new int[] {0},
                    new int[] {0}, new long[] {0}, 0, 1, null, material));
            }
            assertEquals(BatchEligibility.DENIED, BatchEligibility.end(BatchEligibility.SAFE, drawCount + 1));
        } finally {
            provider.release(geometry);
        }
    }

    @Test
    void rejectedAndEmptyApiSubmissionsLeaveMixedRendererDetectionUnchanged() {
        final ModelGeometry geometry = provider.register(quad(.1F, .1F), 4, ModelGeometryProvider.QUADS);
        final long drawCount = GLSMDraws.drawCalls;
        try {
            assertTrue(provider.submitBatch(geometry, new float[0], 0, 16, new int[0], new int[0],
                new int[0], new long[0], 0, 0, null, TesrMaterial.CURRENT_STATE));
            GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_ALWAYS);
            assertFalse(provider.trySubmit(geometry, IDENTITY, 0, -1, 0, 0, 0, null, TesrMaterial.CURRENT_STATE));
            assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.SAFE, drawCount + 1));
        } finally {
            provider.release(geometry);
        }
    }

    @Test
    void realProviderCopiesStridedBatchAttributesAndKeepsReplacedReleasedPendingGeometryVisible() {
        final TesrMaterial material = TesrMaterial.builder().unlit().shader(SHADER).build();
        final int[] source = quad(0.13F, 0.13F);
        final ModelGeometry geometry = provider.register(source, 4, ModelGeometryProvider.QUADS);
        Arrays.fill(source, 0);
        final float[] matrices = new float[4 + 2 * 20 + 16];
        final float[] x = {-0.65F, -0.2F, 0.2F};
        final float[] z = {-0.3F, -0.1F, 0.1F};
        for (int i = 0; i < 3; i++) new Matrix4f().translation(x[i], 0, z[i]).get(matrices, 4 + i * 20);
        final int[] colors = {0, 0xFF0020FF, 0xFF0080FF, 0xFF00E0FF};
        final int[] lights = {0, 0x00D00060, 0x00D00090, 0x00D000C0};
        final int[] overlays = {0, 0xFF000040, 0x80000080, 0x400000C0};
        final long[] infos = {0, InstancedAttribs.packEntityInfo(1, 2, 3),
            InstancedAttribs.packEntityInfo(4, 5, 6), InstancedAttribs.packEntityInfo(7, 8, 9)};
        assertTrue(provider.submitBatch(geometry, matrices, 4, 20, colors, lights, overlays, infos,
            1, 3, null, material));
        Arrays.fill(matrices, 0);
        Arrays.fill(colors, 0);
        Arrays.fill(lights, 0);
        Arrays.fill(overlays, 0);
        Arrays.fill(infos, 0);

        final int[] replacement = quad(0.08F, 0.25F);
        provider.replace(geometry, replacement, 4, ModelGeometryProvider.QUADS);
        Arrays.fill(replacement, 0);
        final float[] pose = new Matrix4f().translation(0.65F, 0, 0.3F).get(new float[16]);
        assertTrue(provider.trySubmit(geometry, pose, 0, 0xFF00B4FF, 0x00D000F0,
            0x20000020, InstancedAttribs.packEntityInfo(10, 11, 12), null, material));
        provider.release(geometry);
        assertThrows(IllegalStateException.class, () -> provider.invalidate(geometry));
        Arrays.fill(pose, 0);
        batcher.endModelSubmission();
        scopeOpen = false;
        final long before = batcher.statInstancedDraws();
        batcher.flush();
        assertTrue(batcher.statInstancedDraws() > before, "the real provider reaches the normal template draw");

        assertSubmitted(-0.65F, 0, 14, 32, 121, 0.35F);
        assertSubmitted(-0.2F, 0, 32, 128, 134, 0.45F);
        assertSubmitted(0.2F, 0, 50, 224, 163, 0.55F);
        assertSubmitted(0.65F, 0.18F, 68, 180, 88, 0.65F);
        final ByteBuffer empty = pixel(-0.65F, 0.18F, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        assertEquals(0, empty.get(0) & 255, "the original geometry retains its original shorter extent");

        batcher.clear();
        final ModelGeometry inactive = provider.register(quad(0.2F, 0.2F), 4, ModelGeometryProvider.QUADS);
        final long draws = GLSMDraws.drawCalls;
        assertFalse(provider.trySubmit(inactive, IDENTITY, 0, -1, 0, 0, 0, null, material));
        assertFalse(provider.submitBatch(inactive, IDENTITY, 0, 16, new int[] {-1}, new int[] {0},
            new int[] {0}, new long[] {0}, 0, 1, null, material));
        batcher.flush();
        assertEquals(draws, GLSMDraws.drawCalls, "an inactive scope queues and draws no geometry");
        provider.release(inactive);
        TesrBatchRenderer.INSTANCE.endFrame();
    }

    private static void assertSubmitted(float x, float y, int red, int green, int blue, float depth) {
        final ByteBuffer color = pixel(x, y, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        assertEquals(red, color.get(0) & 255, 1, "submitted owner IDs");
        assertEquals(green, color.get(1) & 255, 1, "submitted instance color");
        assertEquals(blue, color.get(2) & 255, 1, "submitted overlay and light");
        assertEquals(depth, pixel(x, y, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT).getFloat(0), 0.00001F,
            "submitted pose depth");
    }

    private static ByteBuffer pixel(float x, float y, int format, int type) {
        final ByteBuffer data = BufferUtils.createByteBuffer(4);
        GLSMFramebuffer.glReadPixels((int) ((x + 1) * WINDOW_WIDTH / 2), (int) ((y + 1) * WINDOW_HEIGHT / 2),
            1, 1, format, type, data);
        return data;
    }

    private static int[] quad(float halfWidth, float halfHeight) {
        final int[] vertices = new int[4 * 8];
        for (int corner = 0; corner < 4; corner++) {
            final int base = corner * 8;
            vertices[base] = Float.floatToRawIntBits(corner == 0 || corner == 3 ? -halfWidth : halfWidth);
            vertices[base + 1] = Float.floatToRawIntBits(corner < 2 ? -halfHeight : halfHeight);
            vertices[base + 5] = -1;
            vertices[base + 6] = 0x007F0000;
        }
        return vertices;
    }
}
