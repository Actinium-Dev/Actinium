package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.gtnewhorizons.angelica.api.tesr.TesrMaterial;
import com.gtnewhorizons.angelica.glsm.DepthPeel;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMBuffers;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMFog;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMPrograms;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.InstanceColumns;
import com.gtnewhorizons.angelica.rendering.tesr.RetainedTesrGroups.TexRun;
import dhj.embeddedt.embeddium.impl.gui.TranslucencyMode;
import net.coderbot.iris.gl.framebuffer.GlFramebuffer;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.COLOR_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.POSITION_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RetainedTesrGroupsGLTest extends GLStateManagerIntegrationFixture {
    private static final int SIZE = 32;
    private static final int CENTER = SIZE / 2;
    private static final float HALF_ALPHA = 128 / 255f;
    private static final TesrMaterial RED = translucent(1, 0, 0);
    private static final TesrMaterial GREEN = translucent(0, 1, 0);
    private static final TesrMaterial BLUE = translucent(0, 0, 1);
    private static final TesrMaterial WHITE = translucent(1, 1, 1);
    private static final TesrMaterial OPAQUE_BLUE = TesrMaterial.builder().stream().unlit().color(0, 0, 1, 1).build();

    private final TesrBatchRenderer batcher = TesrBatchRenderer.INSTANCE;
    private TranslucencyMode previousMode;
    private GlFramebuffer target;
    private int color;
    private int depth;

    @BeforeAll
    static void initializeGlsm() {
        initializeDisplaySupport();
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("RetainedTesrGroupsGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
    }

    @BeforeEach
    void setUp() {
        routeVertexFormats(true);
        previousMode = ActiniumRuntime.options().performance.translucencyMode;
        ActiniumRuntime.options().performance.translucencyMode = TranslucencyMode.FANCY;
        ShaderManager.enable();
        CapturedRenderingState.INSTANCE.setCurrentEntityColor(0, 0, 0, 0);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.disableTexture();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.disableTexture();
        GLSMLighting.disableLighting();
        GLSMFog.disableFog();
        GLSMBlend.disableBlend();
        GLSMBlend.glBlendEquation(GL14.GL_FUNC_ADD);
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMDepthStencilAlpha.disableAlphaTest();
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMRasterizer.disableScissorTest();
        GLSMRasterizer.disableCull();
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();

        color = texture(GL11.GL_RGBA8, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
        depth = texture(GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
        target = new GlFramebuffer();
        target.addColorAttachment(0, color);
        target.addDepthAttachment(depth);
        target.drawBuffers(new int[] {0});
        target.readBuffer(0);
        target.bind();
        assertEquals(GL30.GL_FRAMEBUFFER_COMPLETE, GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER));
        GLSMRasterizer.glViewport(0, 0, SIZE, SIZE);
        GLSMBlend.glClearColor(0, 0, 0, 1);
        GLSMDepthStencilAlpha.glClearDepth(1.0);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);

        TranslucentPeel.beginPass();
        batcher.beginPass(TesrBatchRenderer.PASS_MAIN_0, new Matrix4f(), 0, 0, 0);
    }

    @AfterEach
    void tearDown() {
        routeVertexFormats(false);
        batcher.clearRetained();
        TranslucentPeel.endPass();
        TranslucentPeel.destroy();
        ActiniumRuntime.options().performance.translucencyMode = previousMode;
        GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
        BatchDrawDefaults.capturePassFramebuffer();
        if (target != null) target.destroy();
        GLSMTextures.glDeleteTextures(color);
        GLSMTextures.glDeleteTextures(depth);
        ShaderManager.disable();
    }

    @Test
    void opaqueInstancedQuadDrawsWithMaterialColor() {
        queue(quadTemplate(0.75f), OPAQUE_BLUE, 0, 0);
        final long instancedDraws = batcher.statInstancedDraws();

        batcher.flush();

        assertTrue(batcher.statInstancedDraws() > instancedDraws, "an instanced draw must be submitted");
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        assertPixel(CENTER, CENTER, 0, 0, 255, "opaque material color");
        assertPixel(1, 1, 0, 0, 0, "outside the quad coverage");
    }

    @Test
    void customProgramAndLightStayImmediateUntilThePassInputsReturn() {
        final TemplateBuffer quad = quadTemplate(0.18f);
        final TesrMaterial lit = TesrMaterial.builder().stream().build();
        final int program = BatchDrawDefaultsGLTest.linkProgram();
        try {
            queue(quad, OPAQUE_BLUE, -0.5f, 0);
            assertTrue(batcher.hasQueuedGeometry());
            GLSMPrograms.glUseProgram(program);
            queue(quad, OPAQUE_BLUE, 0, 0);
            assertFalse(batcher.hasQueuedGeometry());
            assertEquals(program, GLSMPrograms.getActiveProgram());
            assertPixel(SIZE / 4, CENTER, 0, 0, 255, "the pass program draws the earlier mesh");
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
        GLSMLighting.enableLighting();
        GLSMLighting.enableLight(0);
        try {
            final long before = GLSMDraws.drawCalls;
            queue(quad, lit, 0, 0);
            assertTrue(GLSMDraws.drawCalls > before);
            assertFalse(batcher.hasQueuedGeometry());
        } finally {
            GLSMLighting.disableLight(0);
            GLSMLighting.disableLighting();
        }
        queue(quad, OPAQUE_BLUE, 0.5f, 0);
        assertTrue(batcher.hasQueuedGeometry());
        batcher.flush();
        assertPixel(3 * SIZE / 4, CENTER, 0, 0, 255, "later compatible mesh");
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void beamIgnoresFogOnlyWhileDrawingAndLeavesTheNextLayerFogged() {
        final TemplateBuffer quad = quadTemplate(0.18f);
        final TesrMaterial beam = TesrMaterial.builder().stream().unlit().color(1, 0, 0, 1)
            .special(TesrMaterial.SpecialRender.BEACON_BEAM).build();
        GLSMFog.glFogi(GL11.GL_FOG_MODE, GL11.GL_LINEAR);
        GLSMFog.glFogf(GL11.GL_FOG_START, 0);
        GLSMFog.glFogf(GL11.GL_FOG_END, 0.1f);
        GLSMFog.fogColor(0, 1, 0, 1);
        GLSMFog.enableFog();
        final List<Boolean> notifiedFog = new ArrayList<>();
        GLSMHooks.FOG_STATE_CHANGE.addListener(event -> notifiedFog.add(GLSMFog.getFogMode().isEnabled()));
        try {
            queue(quad, beam, -0.5f, -0.5f);
            queue(quad, OPAQUE_BLUE, 0.5f, -0.5f);
            assertTrue(batcher.hasQueuedGeometry());
            batcher.flush();
            assertPixel(SIZE / 4, CENTER, 255, 0, 0, "unfogged beam");
            assertPixel(3 * SIZE / 4, CENTER, 0, 255, 0, "world fog on the next mesh");
            assertTrue(GLSMFog.getFogMode().isEnabled());
            assertEquals(List.of(false, true), notifiedFog, "Iris sees each beam fog transition exactly once");
        } finally {
            GLSMFog.disableFog();
        }
        queue(quad, beam, 0, -0.5f);
        assertFalse(GLSMFog.getFogMode().isEnabled(), "an immediate beam must preserve disabled fog");
        assertPixel(CENTER, CENTER, 255, 0, 0, "immediate beam");
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void stateChangeIsolatesOnlyTheCurrentTileAndItsNestedMeshes() {
        final TemplateBuffer quad = quadTemplate(0.18f);
        queue(quad, OPAQUE_BLUE, -0.5f, 0);
        batcher.beginScope();
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        try {
            GLSMRasterizer.enableScissorTest();
            GLSMRasterizer.glScissor(0, 0, SIZE, SIZE);
            assertPixel(SIZE / 4, CENTER, 0, 0, 255, "previous batch precedes the scissor change");
            batcher.beginScope();
            try {
                queue(quad, OPAQUE_BLUE, 0, 0);
                assertFalse(batcher.hasQueuedGeometry());
                assertPixel(CENTER, CENTER, 0, 0, 255, "nested mesh uses the tile's live state");
            } finally {
                batcher.endScope();
            }
        } finally {
            GLSMRasterizer.disableScissorTest();
            BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls);
            batcher.endScope();
        }
        batcher.beginScope();
        try {
            queue(quad, OPAQUE_BLUE, 0.5f, 0);
            assertTrue(batcher.hasQueuedGeometry(), "the next tile can batch again");
            assertPixel(3 * SIZE / 4, CENTER, 0, 0, 0, "later mesh is still queued");
        } finally {
            batcher.endScope();
        }
        batcher.flush();
        assertPixel(3 * SIZE / 4, CENTER, 0, 0, 255, "later mesh drawn at pass exit");
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void flushingQueuedTesrsPreservesVertexBindingsForThePendingIndexedDraw() {
        queue(quadTemplate(0.75f), OPAQUE_BLUE, 0, 0);
        final Runnable previousFlush = BatchStateGuard.drawFlush;
        final int vao = GLSMVertexInput.glGenVertexArrays();
        final int vbo = GLSMBuffers.glGenBuffers();
        final int ebo = GLSMBuffers.glGenBuffers();
        try {
            GLSMVertexInput.glBindVertexArray(vao);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, vbo);
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
            assertTrue(batcher.hasQueuedGeometry());
            BatchStateGuard.drawFlush = batcher::flushAndContinue;

            // Check the bindings before an index offset of zero could be read as a null pointer.
            BatchStateGuard.beforePhysicalDraw();

            assertPixel(CENTER, CENTER, 0, 0, 255, "queued TESR submitted before the indexed draw");
            assertAll(
                () -> assertEquals(vao, GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING), "driver VAO"),
                () -> assertEquals(ebo, GL11.glGetInteger(GL15.GL_ELEMENT_ARRAY_BUFFER_BINDING), "driver EBO"),
                () -> assertEquals(vbo, GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING), "driver VBO"),
                () -> assertEquals(vao, GLSMVertexInput.getBoundVAO(), "GLSM VAO"),
                () -> assertEquals(ebo, GLSMVertexInput.getBoundEBO(), "GLSM EBO"),
                () -> assertEquals(vbo, GLSMBuffers.getBoundVBO(), "GLSM VBO"));
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            BatchStateGuard.drawFlush = previousFlush;
            GLSMVertexInput.glBindVertexArray(0);
            GLSMBuffers.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
            GLSMVertexInput.glDeleteVertexArrays(vao);
            GLSMBuffers.glDeleteBuffers(ebo);
            GLSMBuffers.glDeleteBuffers(vbo);
        }
    }

    @Test
    void packedTemplatesKeepMeshBucketsAndDisjointRunSegments() {
        final InstanceRing ring = new InstanceRing();
        final InstancedTemplateRenderer renderer = new InstancedTemplateRenderer(ring);
        final InstanceColumns columns = new InstanceColumns();
        try {
            final TemplateBuffer large = quadTemplate(0.2F);
            final TemplateBuffer small = quadTemplate(0.15F);
            columns.addPackedTemplate(large, new Matrix4f().translation(-0.5F, 0, 0), 0, 0xFF0000FF, 0, 0);
            columns.addPackedTemplate(large, new Matrix4f(), 0, 0xFF00FF00, 0, 0);
            columns.add(small, new Matrix4f().translation(0.5F, 0, 0), 0, 0xFFFF0000, 0, 0);
            columns.addPackedTemplate(large, new Matrix4f().translation(0, 0.5F, 0), 0, 0xFF00FFFF, 0, 0);
            final TexRun run = splitRun(0, 1, 2, 4, 3, 3);

            assertEquals(2, renderer.drawTemplates(columns, run, 1));

            assertPixel(SIZE / 4, CENTER, 255, 0, 0, "first template bucket");
            assertPixel(SIZE * 3 / 4, CENTER, 0, 0, 255, "column instance in the second bucket");
            assertPixel(CENTER, SIZE * 3 / 4, 255, 255, 0, "later packed instance in the first bucket");
            assertPixel(CENTER, CENTER, 0, 0, 0, "part outside both run segments");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            if (columns.packed != null) columns.packed.delete();
            renderer.clear();
            ring.delete();
        }
    }

    @Test
    void packedCubesKeepMultipleCubesAndColumnInstancesInDisjointRuns() {
        final InstanceRing ring = new InstanceRing();
        final InstancedTemplateRenderer renderer = new InstancedTemplateRenderer(ring);
        final InstanceColumns columns = new InstanceColumns();
        try {
            final CubeParams cube = CubeParams.of(16, 16, false, 0, 0, 0, 0, 0, 1, 1, 1, 0);
            final Matrix4f left = new Matrix4f().translation(-0.65F, -0.15F, 0).scale(0.3F, 0.3F, 0.1F);
            final Matrix4f right = new Matrix4f().translation(0.35F, -0.15F, 0).scale(0.3F, 0.3F, 0.1F);
            final Matrix4f skipped = new Matrix4f().translation(-0.15F, -0.15F, 0).scale(0.3F, 0.3F, 0.1F);
            final Matrix4f top = new Matrix4f().translation(-0.15F, 0.35F, 0).scale(0.3F, 0.3F, 0.1F);
            columns.addPackedCubes(new CubeParams[] {cube, cube}, 1, left, 0, 0xFF0000FF, 0, 0, null);
            columns.addPackedCubes(new CubeParams[] {cube}, 1, right, 0, 0xFFFF0000, 0, 0, null);
            columns.addPackedCubes(new CubeParams[] {cube}, 1, skipped, 0, 0xFF00FF00, 0, 0, null);
            columns.addCubes(null, new CubeParams[] {cube}, 1, top, 0, 0xFF00FFFF, 0, 0, null);

            renderer.drawCubes(columns, splitRun(0, 2, 3, 4, 3, 4));

            assertPixel(SIZE / 4, CENTER, 255, 0, 0, "packed part containing two cubes");
            assertPixel(SIZE * 3 / 4, CENTER, 0, 0, 255, "adjacent packed part");
            assertPixel(CENTER, SIZE * 3 / 4, 255, 255, 0, "column part following packed records");
            assertPixel(CENTER, CENTER, 0, 0, 0, "part outside both run segments");
            assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
        } finally {
            if (columns.packed != null) columns.packed.delete();
            renderer.clear();
            ring.delete();
        }
    }

    private static TexRun splitRun(int start, int end, int nextStart, int nextEnd, int parts, int instances) {
        final TexRun first = new TexRun();
        first.start = start;
        first.end = end;
        first.parts = parts;
        first.instances = instances;
        first.next = new TexRun();
        first.next.start = nextStart;
        first.next.end = nextEnd;
        return first;
    }

    @Test
    void opaqueModelAndTesrBatchesRestoreCallerStateBeforeTranslucency() {
        final ModelPartBatcher models = ModelPartBatcher.INSTANCE;
        final TemplateBuffer quad = quadTemplate(0.18f);
        models.begin(ModelPartBatcher.Mode.BLOCK_ENTITIES);
        BatchStateGuard.suspend();
        GLSMAttribStack.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        try {
            models.queuedModelGroups().queue(RetainedTesrTestSupport.SCOPE, quad,
                RetainedTesrTestSupport.capturedLayer(OPAQUE_BLUE), OPAQUE_BLUE,
                new Matrix4f().translation(-0.5f, 0, 0), 0, 0xFFFF0000, 0, 0L, 1, null);
            queue(quad, OPAQUE_BLUE, 0.5f, 0);
            queue(quad, RED, 0, 0);
            GLSMLighting.enableLighting();
            GLSMRasterizer.enableCull();
            GLSMBlend.enableBlend();
            GLSMBlend.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE);
            GLSMDepthStencilAlpha.glDepthMask(false);
            final int callerDepth = GLSMAttribStack.getAttribDepth();

            models.drawOpaque();
            batcher.drawOpaque();

            assertEquals(callerDepth, GLSMAttribStack.getAttribDepth());
            assertTrue(GLSMLighting.getLightingState().isEnabled());
            assertTrue(GLSMRasterizer.getCullState().isEnabled());
            assertTrue(GLSMBlend.isEffectiveBlendEnabled());
            assertEquals(GL11.GL_ONE, GLSMBlend.getBlendState().getDstRgb());
            assertFalse(GLSMDepthStencilAlpha.isEffectiveDepthMaskEnabled());
            assertPixel(SIZE / 4, CENTER, 0, 0, 255, "opaque model");
            assertPixel(3 * SIZE / 4, CENTER, 0, 0, 255, "opaque TESR");
            assertTrue(batcher.hasQueuedGeometry(), "the translucent TESR remains queued");
        } finally {
            models.clear();
            GLSMAttribStack.glPopAttrib();
            BatchStateGuard.resume();
        }
    }

    @Test
    void fourOverlappingRetainedSurfacesBlendFromBackToFront() {
        final TemplateBuffer quad = quadTemplate(0.75f);
        queue(quad, RED, 0, -0.6f);
        queue(quad, BLUE, 0, 0.2f);
        queue(quad, GREEN, 0, -0.2f);
        queue(quad, WHITE, 0, 0.6f);

        peelPendingBatch();

        assertPixel(CENTER, CENTER, 144, 80, 48, "white, blue, green and red from far to near");
        assertPixel(1, 1, 0, 0, 0, "outside the quad coverage");
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void opaqueDepthClipsOverlappingRetainedSurfacesPerPixel() {
        final TemplateBuffer translucentQuad = quadTemplate(0.75f);
        final TemplateBuffer opaqueQuad = quadTemplate(0.375f);
        queue(translucentQuad, RED, 0, -0.5f);
        queue(translucentQuad, GREEN, 0, 0.5f);
        queue(opaqueQuad, OPAQUE_BLUE, 0.375f, 0);

        peelPendingBatch();

        assertPixel(SIZE / 4, CENTER, 128, 64, 0, "green remains visible behind red without an opaque occluder");
        assertPixel(3 * SIZE / 4, CENTER, 128, 0, 127, "opaque blue hides green while red blends over blue");
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    private void peelPendingBatch() {
        BatchStateGuard.suspend();
        try {
            batcher.drawOpaque();
            assertTrue(batcher.beginPeel(), "the retained batch must contain translucent geometry");
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + DepthPeel.TEXTURE_UNIT);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, color);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0 + DepthPeel.SCENE_TEXTURE_UNIT);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, depth);
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
            TranslucentPeel.peel(depth, SIZE, SIZE, 0, batcher::drawPeeled);
            assertEquals(target.getId(), GLSMFramebuffer.getDrawFramebuffer());
            assertEquals(0, GLSMFramebuffer.getReadFramebuffer());
            assertEquals(0, GLSMTextures.getActiveTextureUnit());
            assertEquals(color, GLSMTextures.getTextures().getTextureUnitBindings(DepthPeel.TEXTURE_UNIT).getBinding());
            assertEquals(depth, GLSMTextures.getTextures().getTextureUnitBindings(DepthPeel.SCENE_TEXTURE_UNIT).getBinding());
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.getId());
        } finally {
            try {
                batcher.endPeel();
            } finally {
                BatchStateGuard.resume();
            }
        }
    }

    private void queue(TemplateBuffer quad, TesrMaterial material, float x, float z) {
        TranslucentPeel.beforeBlockEntity();
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(x, 0, z));
        batcher.queue(quad, null, material);
        GLSMMatrices.glLoadIdentity();
    }

    private static TesrMaterial translucent(float red, float green, float blue) {
        return TesrMaterial.builder().stream().unlit().translucent().color(red, green, blue, HALF_ALPHA).build();
    }

    private static TemplateBuffer quadTemplate(float extent) {
        final int[] xs = {-1, 1, 1, -1, 1, -1};
        final int[] ys = {-1, -1, 1, -1, 1, 1};
        final int[] data = new int[xs.length * VERTEX_SIZE];
        for (int i = 0; i < xs.length; i++) {
            final int offset = i * VERTEX_SIZE;
            data[offset + POSITION_INDEX] = Float.floatToIntBits(xs[i] * extent);
            data[offset + POSITION_INDEX + 1] = Float.floatToIntBits(ys[i] * extent);
            data[offset + COLOR_INDEX] = -1;
        }
        return new TemplateBuffer(data, xs.length, GL11.GL_TRIANGLES);
    }

    private static int texture(int internalFormat, int format, int type) {
        final int texture = GLSMTextures.glGenTextures();
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internalFormat, SIZE, SIZE, 0, format, type, (ByteBuffer) null);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        return texture;
    }

    private static void assertPixel(int x, int y, int red, int green, int blue, String description) {
        final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        GLSMFramebuffer.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        assertEquals(red, Byte.toUnsignedInt(pixel.get(0)), 2, description + " (red)");
        assertEquals(green, Byte.toUnsignedInt(pixel.get(1)), 2, description + " (green)");
        assertEquals(blue, Byte.toUnsignedInt(pixel.get(2)), 2, description + " (blue)");
    }
}
