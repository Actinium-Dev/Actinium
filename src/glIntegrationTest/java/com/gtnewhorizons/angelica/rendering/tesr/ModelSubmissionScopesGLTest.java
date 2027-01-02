package com.gtnewhorizons.angelica.rendering.tesr;

import com.dhj.actinium.mixinterface.features.iris.ModelBoxAccess;
import com.dhj.actinium.mixinterface.features.iris.ModelPartAccess;
import com.dhj.actinium.mixinterface.features.iris.TexturedQuadAccess;
import com.dhj.actinium.mixinterface.features.tesr.EntityBatchEligibilityAccess;
import com.dhj.actinium.mixinterface.features.tesr.ItemRenderCalls;
import com.dhj.actinium.render.model.ModelPartPose;
import com.dhj.actinium.render.model.ModelPartRenderer;
import com.dhj.actinium.render.model.ModelPoseBatch;
import com.dhj.actinium.resourcepack.cem.CemRenderContext;
import com.dhj.actinium.resourcepack.entity.ResourcePackEntities;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.gtnewhorizons.angelica.debugger.scene.CaptureOptions;
import com.gtnewhorizons.angelica.debugger.scene.CaptureSession;
import com.gtnewhorizons.angelica.debugger.scene.CaptureStatus;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureEvidence;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureFilter;
import com.gtnewhorizons.angelica.glsm.debug.capture.CaptureScope;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderCaptures;
import com.gtnewhorizons.angelica.glsm.debug.capture.RenderSubject;
import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizons.angelica.glsm.GLSMAttribStack;
import com.gtnewhorizon.gtnhlib.client.renderer.RuntimeOptionsBridge;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizons.angelica.api.tesr.ModelPartMeshBuilder;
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
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.CubeParams;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.glsm.ffp.UnitCubeMesh;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.glsm.hooks.GLSMHooks;
import com.gtnewhorizons.angelica.glsm.hooks.ModelDrawInputsInvalidator;
import com.gtnewhorizons.angelica.mixins.interfaces.ModelBoxData;
import com.gtnewhorizons.angelica.rendering.RenderingState;
import com.gtnewhorizons.angelica.rendering.items.DroppedItemInstancer;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BuiltInModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.gtnewhorizons.angelica.glsm.backend.BackendManager.RENDER_BACKEND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ModelSubmissionScopesGLTest extends GLStateManagerIntegrationFixture {
    private final ModelPartBatcher batcher = ModelPartBatcher.INSTANCE;
    private ModelRenderer part;
    private boolean previousBatching;
    private boolean previousEntityAtlas;
    private int scopes;
    private int hierarchyTexture;

    private static final ModelPartMeshBuilder QUAD = (tess, part, scale) -> {
        tess.startDrawing(GL11.GL_QUADS);
        tess.setNormal(0, 0, 1);
        vertex(tess, -0.2F, -0.2F);
        vertex(tess, 0.2F, -0.2F);
        vertex(tess, 0.2F, 0.2F);
        vertex(tess, -0.2F, 0.2F);
    };

    @BeforeEach
    void initializeState() {
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("ModelSubmissionScopesGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        part = new ModelRenderer(new TestModel(), 0, 0);
        GLStateManager.recreateDefaultVertexArray();
        ShaderManager.enable();
        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        GLSMEnable.glDisable(GL11.GL_LIGHTING);
        GLSMEnable.glDisable(GL11.GL_FOG);
        GLSMRasterizer.disableCull();
        GLSMRasterizer.disableScissorTest();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.disableTexture();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.disableTexture();
        GLSMBlend.enableBlend();
        GLSMBlend.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GLSMBlend.glColorMask(true, true, true, true);
        GLSMDepthStencilAlpha.disableAlphaTest();
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.glClearDepth(1);
        GLSMBlend.glClearColor(0, 0, 0, 1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
        GLSMDepthStencilAlpha.glDepthMask(false);
        GLSMCurrentAttribs.glColor4f(1, 0, 0, 1);
        GLSMCurrentAttribs.setLightmapTextureCoords(GL13.GL_TEXTURE1, 0, 0);
        previousEntityAtlas = ActiniumRuntime.options().performance.enableEntityTextureAtlas;
        previousBatching = ActiniumRuntime.options().performance.enableEntityBatching;
        ActiniumRuntime.options().performance.enableEntityBatching = true;
        batcher.clear();
        TesrBatchRenderer.INSTANCE.beginPass(TesrBatchRenderer.PASS_MAIN_0, new Matrix4f(), 0, 0, 0);
        batcher.begin(ModelPartBatcher.Mode.ENTITIES);
        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        beginScope();
    }

    @AfterEach
    void releaseState() {
        while (scopes > 0) endScope();
        BatchEligibility.reset();
        batcher.clear();
        TesrBatchRenderer.INSTANCE.clearRetained();
        if (hierarchyTexture != 0) {
            GLSMTextures.glDeleteTextures(hierarchyTexture);
            hierarchyTexture = 0;
            GLSMTextures.disableTexture();
        }
        ActiniumRuntime.options().performance.enableEntityTextureAtlas = previousEntityAtlas;
        ActiniumRuntime.options().performance.enableEntityBatching = previousBatching;
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMBlend.disableBlend();
        ShaderManager.disable();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError());
    }

    @Test
    void externalProgramKeepsModelsImmediateUntilItIsReleased() {
        int program = BatchDrawDefaultsGLTest.linkProgram();
        try {
            GLSMPrograms.glUseProgram(program);
            assertFalse(ModelPartBatcher.partDraw(part, 1, QUAD));
            assertEquals(program, GLSMPrograms.getActiveProgram());
            GLSMPrograms.glUseProgram(0);
            assertTrue(ModelPartBatcher.partDraw(part, 1, QUAD));
            endScope();
            GLSMPrograms.glUseProgram(program);
            assertFalse(ModelPartBatcher.partDraw(part, 1, QUAD));
            assertFalse(batcher.acceptsGeometry());
        } finally {
            GLSMPrograms.glUseProgram(0);
            GLSMPrograms.glDeleteProgram(program);
        }
        assertTrue(ModelPartBatcher.partDraw(part, 1, QUAD));
    }

    @Test
    void consecutivePartsKeepTheirOwnPosesAndNestedScopeColors() {
        drawAt(-0.6F);
        final ModelDrawInputsInvalidator outer = watcher();
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(-0.2F, 0, 0));
        GLSMCurrentAttribs.glColor4f(1, 0, 0, 1);
        GLSMCurrentAttribs.setLightmapTextureCoords(GL13.GL_TEXTURE1, 0, 0);
        assertSame(outer, watcher(), "unchanged inputs and the next part pose preserve the selected target");
        assertTrue(ModelPartBatcher.partDraw(part, 1, QUAD));

        beginScope();
        GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
        drawAt(0.2F);
        endScope();
        assertNull(GLStateManager.ctx().modelDrawInputsInvalidator);
        GLSMCurrentAttribs.glColor4f(0, 0, 1, 1);
        drawAt(0.6F);
        assertSame(outer, watcher(), "the enclosing scope selects its inputs again after the nested scope");
        endScope();

        final long draws = batcher.statInstancedDraws();
        batcher.flush();

        assertTrue(batcher.statInstancedDraws() > draws, "scoped parts reach the instanced renderer");
        assertPixel(-0.6F, 255, 0, 0);
        assertPixel(-0.2F, 255, 0, 0);
        assertPixel(0.2F, 0, 255, 0);
        assertPixel(0.6F, 0, 0, 255);
    }

    @Test
    void flushingBetweenRenderersEntersAndReleasesTheEntityPhase() {
        final var previous = GLSMHooks.drawCallObserver;
        final boolean[] drew = {false};
        GbufferPrograms.beginEntityLoop();
        try {
            try (var renderer = GbufferPrograms.enterEntityPhase()) {
                assertTrue(renderer.changedPhase());
                drawAt(0);
                endScope();
            }
            GLSMHooks.drawCallObserver = flags -> {
                try (var nested = GbufferPrograms.enterEntityPhase()) {
                    assertFalse(nested.changedPhase(), "the batch must own the entity phase during the draw");
                    drew[0] = true;
                }
            };
            BatchStateGuard.beforeChange();
            assertTrue(drew[0]);
            try (var next = GbufferPrograms.enterEntityPhase()) {
                assertTrue(next.changedPhase(), "the next renderer must start outside the batch's phase");
            }
        } finally {
            GLSMHooks.drawCallObserver = previous;
            GbufferPrograms.endEntityLoop();
        }
    }

    @Test
    void resetColorQueuesOpaqueWhiteWithoutChangingEarlierOrTransparentParts() {
        drawAt(-0.5F);
        GLStateManager.clearCurrentColor();
        drawAt(0);
        GLSMCurrentAttribs.glColor4f(0, 1, 0, 0);
        drawAt(0.5F);
        endScope();
        batcher.flush();

        assertPixel(-0.5F, 255, 0, 0);
        assertPixel(0, 255, 255, 255);
        assertPixel(0.5F, 0, 0, 0);
    }

    @Test
    void changedColorLightTextureAndPassRequireNewInputResolution() {
        drawAt(0);
        GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
        assertInvalidatedThenDraw();
        GLSMCurrentAttribs.setLightmapTextureCoords(GL13.GL_TEXTURE1, 128, 240);
        assertInvalidatedThenDraw();
        ModelPartBatcher.onTextureBind(new ResourceLocation("test", "first"), 0);
        assertInvalidatedThenDraw();
        final ModelDrawInputsInvalidator sameTexture = watcher();
        ModelPartBatcher.onTextureBind(new ResourceLocation("test", "first"), 0);
        assertSame(sameTexture, watcher(), "rebinding the same resource preserves the target");
        ModelPartBatcher.onTextureBind(new ResourceLocation("test", "second"), 0);
        assertInvalidatedThenDraw();
        final WorldRenderingPhase previous = GbufferPrograms.getOverridePhase();
        try {
            final WorldRenderingPhase changed = previous == WorldRenderingPhase.ENTITIES
                ? WorldRenderingPhase.BLOCK_ENTITIES : WorldRenderingPhase.ENTITIES;
            GbufferPrograms.setOverridePhase(changed);
            assertInvalidatedThenDraw();
            final ModelDrawInputsInvalidator samePass = watcher();
            GbufferPrograms.setOverridePhase(changed);
            assertSame(samePass, watcher(), "the unchanged pass preserves the target");
        } finally {
            GbufferPrograms.setOverridePhase(previous);
        }
    }

    @Test
    void coldCaptureRechecksEligibilityAndWarmPartsReuseCapturedGeometry() {
        final int[] captures = {0};
        final ModelPartMeshBuilder changesEligibility = (tess, modelPart, scale) -> {
            captures[0]++;
            QUAD.angelica$buildPart(tess, modelPart, scale);
            BatchEligibility.reset();
        };
        BatchEligibility.reset();
        assertFalse(ModelPartBatcher.partDraw(part, 1, changesEligibility));
        assertEquals(0, captures[0], "rejected renderers skip external geometry callbacks");

        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        assertFalse(ModelPartBatcher.partDraw(part, 1, changesEligibility));
        assertEquals(1, captures[0], "cold capture runs the callback before checking its resulting eligibility");

        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        assertTrue(ModelPartBatcher.partDraw(part, 1, changesEligibility));
        endScope();
        beginScope();
        assertTrue(ModelPartBatcher.partDraw(part, 1, changesEligibility));
        assertEquals(1, captures[0], "a new submission scope reuses the captured geometry");
    }

    @Test
    void stateChangeDrawsQueuedPartsAndCleanObservationRestoresBatching() {
        drawAt(-0.6F);
        endScope();
        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls));

        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        beginScope();
        GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
        drawAt(-0.2F);
        BatchStateGuard.beforeChange();
        assertFalse(BatchEligibility.batchingAllowed());
        assertPixel(-0.6F, 255, 0, 0);
        assertPixel(-0.2F, 0, 255, 0);
        endScope();
        assertEquals(BatchEligibility.UNKNOWN, BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls));

        assertFalse(BatchEligibility.begin(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls));
        BatchEligibility.onPartFallback(GLSMDraws.drawCalls, GLSMDraws.drawCalls);
        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls));

        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        beginScope();
        GLSMCurrentAttribs.glColor4f(0, 0, 1, 1);
        drawAt(0.6F);
        endScope();
        batcher.flush();
        assertPixel(0.6F, 0, 0, 255);
    }

    @Test
    void captureAssociatesStateFlushAndRepeatedEligibilityDecisions(@TempDir Path directory) throws Exception {
        try (CaptureSession session = CaptureSession.create(directory)) {
            RenderCaptures.install(session);
            session.configure(new CaptureOptions(true, CaptureFilter.parse(RenderSubject.Kind.ENTITY, "id=41"),
                EnumSet.of(CaptureEvidence.STATE, CaptureEvidence.STACKS)));
            assertTrue(session.request(CaptureSession.Mode.CONTINUOUS));
            session.beginFrame(1, Map::of);
            try (CaptureScope ignored = session.open(new RenderSubject(RenderSubject.Kind.ENTITY, Map.of("id", "41")),
                    "entity_model", 1, false)) {
                drawAt(0);
                BatchStateGuard.beforeChange();
                assertFalse(BatchEligibility.batchingAllowed());
                endScope();
                byte observed = BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls);
                assertEquals(BatchEligibility.UNKNOWN, observed);
                for (int i = 0; i < 1200; i++) BatchEligibility.onStateChange(this, observed);
            }
            try (CaptureScope ignored = session.open(new RenderSubject(RenderSubject.Kind.ENTITY, Map.of("id", "42")),
                    "entity_model", 1, false)) {
                BatchEligibility.onStateChange(this, BatchEligibility.UNKNOWN);
            }
            session.stop("manual");
            session.endFrame(true);
            assertEquals(CaptureStatus.State.COMPLETE, session.status().state());
            List<JsonObject> records = Files.readAllLines(session.status().file()).stream()
                .map(line -> JsonParser.parseString(line).getAsJsonObject()).toList();
            var flushes = records.stream().filter(record -> record.get("type").getAsString().equals("batch_state_flush")).toList();
            assertEquals(1, flushes.size());
            var flush = flushes.getFirst();
            assertTrue(flush.getAsJsonObject("data").get("insideRenderer").getAsBoolean());
            assertTrue(flush.getAsJsonObject("data").get("modelGeometry").getAsBoolean());
            assertEquals("change", flush.get("stackSite").getAsString());
            var decisions = records.stream().filter(record -> record.get("type").getAsString().equals("batch_eligibility")).toList();
            assertEquals(1200, decisions.size());
            for (var decision : decisions) {
                assertEquals(flush.get("operationId"), decision.get("operationId"));
                assertEquals("detection", decision.get("stackSite").getAsString());
                assertEquals("scope_state_change", decision.getAsJsonObject("data").get("reason").getAsString());
                assertEquals(decisions.getFirst().get("stackId"), decision.get("stackId"));
            }
            assertEquals(1200, decisions.stream().map(record -> record.get("sequence")).distinct().count());
        }
    }

    @Test
    void heldItemFallbackDrawsAfterQueuedModelPartsAndKeepsBatching() {
        Bootstrap.register();
        final ItemStack stack = new ItemStack(Items.STICK);
        final BuiltInModel model = new BuiltInModel(ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);
        final ItemRenderCalls renderer = new ItemRenderCalls() {
            @Override
            public void actinium$renderQuads(BufferBuilder buffer, List<BakedQuad> quads, int color, ItemStack item) {
                throw new AssertionError("A built-in model must draw through the original callback");
            }

            @Override
            public ItemColors actinium$itemColors() {
                return new ItemColors();
            }
        };
        final AtomicBoolean drewItem = new AtomicBoolean();
        drawAt(-0.6F);
        assertPixel(-0.6F, 0, 0, 0);

        DroppedItemInstancer.renderHeldItem(renderer, stack, model, TransformType.THIRD_PERSON_RIGHT_HAND, () -> {
            assertFalse(drewItem.getAndSet(true));
            assertPixel(-0.6F, 255, 0, 0);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 0);
        });

        assertTrue(drewItem.get());
        assertTrue(BatchEligibility.batchingAllowed());
        GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
        drawAt(0.6F);
        assertPixel(0.6F, 0, 0, 0);
        endScope();
        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        batcher.flush();
        assertPixel(0.6F, 0, 255, 0);
    }

    @Test
    void isolatedImmediatePartFlushesInOrderAndKeepsForeignDrawsVisible() {
        endScope();
        BatchEligibility.reset();
        batcher.clear();
        batcher.begin(ModelPartBatcher.Mode.BLOCK_ENTITIES);
        assertFalse(batcher.entitiesActive());
        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        beginScope();
        drawAt(-0.6F);
        assertTrue(batcher.hasQueuedGeometry());
        long before = GLSMDraws.drawCalls;
        BatchEligibility.beginIsolated(BatchEligibility.UNKNOWN, before);
        try {
            BatchStateGuard.beforeChange();
            assertFalse(batcher.hasQueuedGeometry());
            assertPixel(-0.6F, 255, 0, 0);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 0);
            GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 0);
            BatchEligibility.onPartFallback(before, GLSMDraws.drawCalls);
        } finally {
            BatchEligibility.endIsolated(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls);
        }
        assertTrue(BatchEligibility.batchingAllowed());
        GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
        drawAt(0.6F);
        endScope();
        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        batcher.flush();
        assertPixel(0.6F, 0, 255, 0);

        long start = GLSMDraws.drawCalls;
        for (int foreign = 0; foreign <= 1; foreign++) {
            assertFalse(BatchEligibility.begin(BatchEligibility.UNKNOWN, start));
            BatchEligibility.onPartFallback(start, start + 1);
            BatchEligibility.beginIsolated(BatchEligibility.UNKNOWN, start + 1);
            BatchEligibility.onPartFallback(start + 1, start + 3);
            BatchEligibility.endIsolated(BatchEligibility.UNKNOWN, start + 3);
            assertEquals(foreign == 0 ? BatchEligibility.SAFE : BatchEligibility.DENIED,
                BatchEligibility.end(BatchEligibility.UNKNOWN, start + 3 + foreign));
        }
    }

    @Test
    void tileMaterialScopeExcludesNestedEntitiesAndRestoresTheCaller() {
        assertFalse(ResourcePackEntities.renderingTile());
        try (var tile = ResourcePackEntities.enter(new TileEntity() {}, -1)) {
            assertTrue(ResourcePackEntities.renderingTile());
            try (var entity = ResourcePackEntities.enter(null, false)) {
                assertFalse(ResourcePackEntities.renderingTile());
            }
            assertTrue(ResourcePackEntities.renderingTile());
        }
        assertFalse(ResourcePackEntities.renderingTile());
    }

    @Test
    void nestedRenderFailureRestoresEyesAndMaterialBeforeTheNextTile() {
        var failure = new IllegalStateException("nested render");
        for (int i = 0; i < 2; i++) {
            try (var tile = ResourcePackEntities.enter(new TileEntity() {}, 0)) {
                assertFalse(ResourcePackEntities.allowsModelTexture());
                CemRenderContext.eyes(() -> {
                    assertSame(failure, assertThrows(IllegalStateException.class, () -> {
                        try (var material = ResourcePackEntities.enter(null, false);
                             var animation = new CemRenderContext(null, 0.5F)) {
                            assertTrue(ResourcePackEntities.allowsModelTexture());
                            assertFalse(CemRenderContext.eyes());
                            throw failure;
                        }
                    }));
                    assertTrue(CemRenderContext.eyes());
                    assertTrue(ResourcePackEntities.renderingTile());
                    assertFalse(ResourcePackEntities.allowsModelTexture());
                });
            }
            assertFalse(CemRenderContext.eyes());
            assertFalse(ResourcePackEntities.renderingTile());
            assertTrue(ResourcePackEntities.allowsModelTexture());
        }
    }

    @Test
    void stateChangeStillChecksForeignDrawsAndDeniedRenderersStayImmediate() {
        drawAt(0);
        BatchEligibility.onUncapturedState();
        endScope();
        assertEquals(BatchEligibility.DENIED,
            BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls + 1));
        assertFalse(BatchEligibility.begin(BatchEligibility.DENIED, GLSMDraws.drawCalls));
        BatchEligibility.onPartFallback(GLSMDraws.drawCalls, GLSMDraws.drawCalls);
        assertEquals(BatchEligibility.DENIED,
            BatchEligibility.end(BatchEligibility.DENIED, GLSMDraws.drawCalls));
    }

    @Test
    void foreignDrawOnlyDisablesBatchingForItsOwnEntity() {
        Bootstrap.register();
        endScope();
        BatchEligibility.reset();
        var mixed = new TestEntity();
        var clean = new TestEntity();
        var renderer = new TestEntityRenderer(mixed);

        TesrBrackets.renderEntity(renderer, mixed, 0, 0, 0, 0, 0);
        assertEquals(BatchEligibility.DENIED, mixed.actinium$batchState(renderer));
        TesrBrackets.renderEntity(renderer, clean, 0, 0, 0, 0, 0);
        assertEquals(BatchEligibility.SAFE, clean.actinium$batchState(renderer));
        TesrBrackets.renderEntity(renderer, clean, 0, 0, 0, 0, 0);
        assertTrue(batcher.hasQueuedGeometry(), "the clean entity can batch with the same renderer");

        TesrBrackets.renderEntity(renderer, mixed, 0, 0, 0, 0, 0);
        assertFalse(batcher.hasQueuedGeometry(), "the immediate draw submits the preceding batch");
        assertPixel(0, 255, 0, 0);

        mixed.setDead();
        TesrBrackets.renderEntity(renderer, clean, 0, 0, 0, 0, 0);
        assertTrue(batcher.hasQueuedGeometry(), "the clean entity still batches after removal");

        var replacement = new TestEntityRenderer(mixed);
        TesrBrackets.renderEntity(replacement, clean, 0, 0, 0, 0, 0);
        assertFalse(batcher.hasQueuedGeometry(), "a replacement renderer is observed immediately");
        TesrBrackets.renderEntity(replacement, clean, 0, 0, 0, 0, 0);
        assertTrue(batcher.hasQueuedGeometry(), "the preceding batch does not invalidate the new observation");
    }

    @Test
    void failedEntityLoopDoesNotSubmitThePreviousModel() {
        prepareOpaquePass();
        RuntimeException failure = new IllegalStateException("second entity");
        long draws = GLSMDraws.drawCalls;
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
            TesrBrackets.renderEntities(() -> queueThenFail(failure))));
        assertFalse(GbufferPrograms.isEntityLoopActive());
        assertEquals(0, failure.getSuppressed().length);
        assertDiscardedAndNextFrameDraws(draws);
    }

    @Test
    void failedShadowEntityLoopDiscardsModelsBeforeRestoringState() {
        var failure = new IllegalStateException("second shadow entity");
        checkInterruptedShadowEntities(failure, null);
        assertEquals(0, failure.getSuppressed().length);
    }

    @Test
    void failedShadowEntityRestoreKeepsTheDispatchError() {
        var failure = new IllegalStateException("shadow entity");
        var cleanup = new IllegalStateException("shadow restore");
        checkInterruptedShadowEntities(failure, cleanup);
        assertEquals(1, failure.getSuppressed().length);
        assertSame(cleanup, failure.getSuppressed()[0]);
    }

    @Test
    void repeatedShadowEntityErrorDoesNotSuppressItself() {
        var failure = new IllegalStateException("repeated shadow error");
        checkInterruptedShadowEntities(failure, failure);
        assertEquals(0, failure.getSuppressed().length);
    }

    private void checkInterruptedShadowEntities(RuntimeException failure, RuntimeException cleanup) {
        prepareOpaquePass();
        long draws = GLSMDraws.drawCalls;
        var camera = new Vector3d(RenderingState.INSTANCE.getCameraPosition());
        var modelView = new Matrix4f(GLSMMatrices.getModelViewMatrix());
        int depth = GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getModelViewMatrix());
        var safelyDiscarded = new AtomicBoolean();
        GLSMMatrices.glPushMatrix();
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(0, 0.1F, 0));
        RenderingState.INSTANCE.setCameraPosition(12, 34, 56);
        assertSame(failure, assertThrows(RuntimeException.class, () -> {
            try {
                TesrBrackets.beginShadowEntities();
                queueThenFail(failure);
            } catch (Throwable thrown) {
                TesrBrackets.endShadowEntities(thrown, () -> {
                    safelyDiscarded.set(BatchStateGuard.isSuspended() && !batcher.hasQueuedGeometry()
                        && BatchStateGuard.drawFlush == null);
                    BatchStateGuard.beforeChange();
                    RenderingState.INSTANCE.setCameraPosition(camera.x, camera.y, camera.z);
                    GLSMMatrices.glPopMatrix();
                    if (cleanup != null) throw cleanup;
                });
                throw thrown;
            }
        }));
        assertTrue(safelyDiscarded.get());
        assertEquals(camera, RenderingState.INSTANCE.getCameraPosition());
        assertEquals(modelView, new Matrix4f(GLSMMatrices.getModelViewMatrix()));
        assertEquals(depth, GLSMMatrices.getMatrixStackDepth(GLSMMatrices.getModelViewMatrix()));
        // Reopen the same source before switching to the main view, which uses a different queue.
        TesrBrackets.beginShadowEntities();
        assertFalse(batcher.hasQueuedGeometry());
        TesrBrackets.endShadowEntities(null, () -> {});
        assertDiscardedAndNextFrameDraws(draws);
    }

    @Test
    void completedShadowEntitiesSubmitBeforeRestoringState() {
        queueDrawableShadowModel();
        long draws = GLSMDraws.drawCalls;
        var restored = new AtomicBoolean();
        TesrBrackets.endShadowEntities(null, () -> {
            assertTrue(GLSMDraws.drawCalls > draws);
            assertFalse(batcher.hasQueuedGeometry());
            assertFalse(BatchStateGuard.isSuspended());
            assertFalse(restored.getAndSet(true));
        });
        assertTrue(restored.get());
        assertPixel(-0.6F, 255, 0, 0);
    }

    @Test
    void shadowSubmissionErrorSurvivesASecondFailureDuringRestore() {
        queueDrawableShadowModel();
        var submit = new IllegalStateException("shadow submission");
        var restore = new IllegalStateException("shadow restore");
        var previous = GLSMHooks.drawCallObserver;
        try {
            GLSMHooks.drawCallObserver = flags -> { throw submit; };
            assertSame(submit, assertThrows(IllegalStateException.class, () ->
                TesrBrackets.endShadowEntities(null, () -> { throw restore; })));
        } finally {
            GLSMHooks.drawCallObserver = previous;
        }
        assertEquals(1, submit.getSuppressed().length);
        assertSame(restore, submit.getSuppressed()[0]);
        assertFalse(BatchStateGuard.isSuspended());
        assertNull(BatchStateGuard.drawFlush);
        assertFalse(batcher.hasQueuedGeometry());
    }

    private void queueDrawableShadowModel() {
        // The standalone fixture has no texture manager. Depth writes keep its untextured
        // overlay eligible for the shadow pass instead of treating it as a decal.
        endScope();
        BatchEligibility.reset();
        GLSMDepthStencilAlpha.glDepthMask(true);
        TesrBrackets.beginShadowEntities();
        queueTestModel();
    }

    @Test
    void abortKeepsADrawHookInstalledByAnotherRenderer() {
        prepareOpaquePass();
        TesrBrackets.beginShadowEntities();
        Runnable otherHook = () -> {};
        BatchStateGuard.drawFlush = otherHook;
        try {
            TesrBrackets.endShadowEntities(new IllegalStateException("dispatch"), () -> {});
            assertSame(otherHook, BatchStateGuard.drawFlush);
        } finally {
            BatchStateGuard.drawFlush = null;
        }
    }

    @Test
    void failedShadowBlockEntityPassDropsQueuedModels() {
        prepareOpaquePass();
        var failure = new IllegalStateException("shadow block entity");
        long draws = GLSMDraws.drawCalls;
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
            TesrBrackets.shadowBlockEntities(new Matrix4f(), 0, 0, 0, () -> queueThenFail(failure))));
        assertFalse(PendingTesrDraws.canDefer());
        assertEquals(0, failure.getSuppressed().length);
        assertDiscardedAndNextFrameDraws(draws);
    }

    @Test
    void failedBlockEntityDispatchDiscardsTheForgeBatchAndPreservesTheFirstError() {
        prepareOpaquePass();
        var dispatcher = TileEntityRendererDispatcher.instance;
        Tessellator previous = dispatcher.batchBuffer;
        int depth = GLSMAttribStack.getAttribDepth();
        var cleanup = new IllegalStateException("discard");
        var interruptDiscard = new AtomicBoolean();
        var failure = new IllegalStateException("second block entity");
        long draws = GLSMDraws.drawCalls;
        try {
            dispatcher.batchBuffer = new Tessellator(64) {
                @Override public BufferBuilder getBuffer() {
                    if (interruptDiscard.get()) throw cleanup;
                    return super.getBuffer();
                }
            };
            assertSame(failure, assertThrows(IllegalStateException.class, () ->
                TesrBrackets.renderBlockEntities(0, () -> {
                    assertTrue(dispatcher.drawingBatch);
                    assertTrue(PendingTesrDraws.canDefer());
                    interruptDiscard.set(true);
                    queueThenFail(failure);
                    return 2;
                })));
            assertEquals(1, failure.getSuppressed().length);
            assertSame(cleanup, failure.getSuppressed()[0]);
            assertFalse(dispatcher.drawingBatch);
            assertFalse(PendingTesrDraws.canDefer());
            assertEquals(depth, GLSMAttribStack.getAttribDepth());
        } finally {
            dispatcher.drawingBatch = false;
            dispatcher.batchBuffer = previous;
        }
        assertDiscardedAndNextFrameDraws(draws);
    }

    private void prepareOpaquePass() {
        endScope();
        BatchEligibility.reset();
        // Use the fixture's GL texture directly. There is no client texture manager in this worker.
        ActiniumRuntime.options().performance.enableEntityTextureAtlas = false;
        createHierarchyTexture();
        clearModelTarget();
    }

    private void queueThenFail(RuntimeException failure) {
        queueTestModel();
        throw failure;
    }

    private void queueTestModel() {
        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        beginScope();
        drawAt(-0.6F);
        endScope();
        BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        assertTrue(batcher.hasQueuedGeometry());
    }

    private void assertDiscardedAndNextFrameDraws(long draws) {
        assertFalse(batcher.hasQueuedGeometry());
        assertFalse(TesrBatchRenderer.INSTANCE.hasPendingGeometry());
        assertFalse(BatchEligibility.insideRenderer());
        assertFalse(BatchStateGuard.isSuspended());
        BatchStateGuard.beforeChange();
        BatchStateGuard.beforeDraw();
        assertEquals(draws, GLSMDraws.drawCalls);
        // Switch back to the fixture's untextured overlay for the next successful frame.
        GLSMTextures.disableTexture();
        GLSMBlend.enableBlend();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_EQUAL);
        GLSMDepthStencilAlpha.glDepthMask(false);
        TesrBrackets.renderEntities(() -> {
            assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
            beginScope();
            GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
            drawAt(0.6F);
            endScope();
            BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        });
        assertPixel(-0.6F, 0, 0, 0);
        assertPixel(0.6F, 0, 255, 0);
    }

    @Test
    void immediateDrawBoundarySubmitsQueuedModelBeforeDrawing() {
        drawAt(0);
        assertTrue(batcher.hasQueuedGeometry());
        final long before = GLSMDraws.drawCalls;
        GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 0);
        assertFalse(batcher.hasQueuedGeometry());
        assertTrue(GLSMDraws.drawCalls > before);
        assertTrue(BatchEligibility.batchingAllowed());
        assertPixel(0, 255, 0, 0);
        drawAt(0.6F);
        assertTrue(batcher.hasQueuedGeometry());
        BatchStateGuard.beforeDraw();
        assertFalse(batcher.hasQueuedGeometry());
        assertPixel(0.6F, 255, 0, 0);
    }

    @Test
    void coldCaptureUsesColorChangedByBuilder() {
        drawAt(-0.4F);
        final ModelRenderer other = new ModelRenderer(new TestModel(), 0, 0);
        final ModelPartMeshBuilder changesColor = (tess, modelPart, scale) -> {
            QUAD.angelica$buildPart(tess, modelPart, scale);
            GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
        };
        assertTrue(ModelPartBatcher.partDraw(other, 1, changesColor, new Matrix4f().translation(0.4F, 0, 0)));
        endScope();
        batcher.flush();
        assertPixel(-0.4F, 255, 0, 0);
        assertPixel(0.4F, 0, 255, 0);
    }

    @Test
    void localTargetsRefreshAfterCustomChildPeelChangesAndSegmentRestarts() {
        assumeTrue(RENDER_BACKEND.supportsGpuCubeData());
        final boolean previousCube = ActiniumRuntime.options().performance.enableCubeInstancing;
        final boolean previousGpu = ActiniumRuntime.options().performance.enableGpuCubeData;
        final boolean previousDirect = ActiniumRuntime.options().advanced.allowDirectMemoryAccess;
        final boolean previousAtlas = ActiniumRuntime.options().performance.enableEntityTextureAtlas;
        final int previousGlsl = RenderSystem.getMaxGlslVersion();
        final ModelPartBatcher.BoundTexture previousBinding = new ModelPartBatcher.BoundTexture();
        previousBinding.capture();
        final boolean previousTextured = GLStateManager.getTextures().getTextureUnitStates(0).isEnabled();
        try {
            ActiniumRuntime.options().performance.enableCubeInstancing = true;
            ActiniumRuntime.options().performance.enableGpuCubeData = true;
            ActiniumRuntime.options().advanced.allowDirectMemoryAccess = true;
            ActiniumRuntime.options().performance.enableEntityTextureAtlas = false;
            RenderSystem.initializeGlslCapabilityForTesting(430);
            createHierarchyTexture();
            restartModelBatch();
            final RetainedTesrGroups groups = batcher.queuedModelGroups();
            final ModelPoseBatch poses = batcher.localPoseBatch();
            assertNotNull(poses);
            final HierarchyPart parent = new HierarchyPart();
            parent.addBox(-2, -2, -1, 4, 4, 2);
            parent.addChild(new ModelRenderer(new TestModel(), 0, 0) {
                @Override
                public void render(float scale) {
                    groups.setPeelReplay(true, false);
                }
            });
            final float scale = 0.0625F;
            final long before = batcher.statGpuPoseParts();
            parent.renderer.render(scale);
            assertEquals(1, batcher.statGpuPoseParts() - before);
            assertNull(GLStateManager.ctx().modelDrawInputsInvalidator,
                "the custom child invalidates the selected local target when it starts peel recording");
            final int node = poses.nodeCount() - 1;
            assertFalse(ModelPartBatcher.partDrawLocal(parent, scale, poses, node));
            groups.setPeelReplay(false, true);
            assertFalse(ModelPartBatcher.partDrawLocal(parent, scale, poses, node));
            groups.setPeelReplay(false, false);
            assertTrue(ModelPartBatcher.partDrawLocal(parent, scale, poses, node));
            watcher();

            groups.continuePass(new Matrix4f(), 0, 0, 0, null, null);
            assertNull(GLStateManager.ctx().modelDrawInputsInvalidator);
            assertFalse(ModelPartBatcher.partDrawLocal(parent, scale, poses, node));
            groups.continuePass(new Matrix4f(), 0, 0, 0, TesrBatchRenderer.INSTANCE.instancedRenderer, null);
            assertTrue(ModelPartBatcher.partDrawLocal(parent, scale, poses, node));
            watcher();

            final ModelPoseBatch foreignPoses = ModelPoseBatch.create();
            try {
                final int root = foreignPoses.addRoot(new Matrix4f());
                final int foreignNode = foreignPoses.addNode(parent, scale, false, -1, root);
                assertFalse(ModelPartBatcher.partDrawLocal(parent, scale, foreignPoses, foreignNode));
            } finally {
                foreignPoses.delete();
            }
        } finally {
            while (scopes > 0) endScope();
            batcher.clear();
            TesrBatchRenderer.INSTANCE.clearRetained();
            if (hierarchyTexture != 0) GLSMTextures.glDeleteTextures(hierarchyTexture);
            hierarchyTexture = 0;
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousBinding.id);
            previousBinding.apply();
            if (previousTextured) GLSMTextures.enableTexture();
            else GLSMTextures.disableTexture();
            ActiniumRuntime.options().performance.enableCubeInstancing = previousCube;
            ActiniumRuntime.options().performance.enableGpuCubeData = previousGpu;
            ActiniumRuntime.options().advanced.allowDirectMemoryAccess = previousDirect;
            ActiniumRuntime.options().performance.enableEntityTextureAtlas = previousAtlas;
            RenderSystem.initializeGlslCapabilityForTesting(previousGlsl);
        }
    }

    @Test
    void componentFixtureDrawsAcceptedLocalHierarchyAndJuvenileRootsWithCpuEquivalentColorAndDepth() {
        assumeTrue(RENDER_BACKEND.supportsGpuCubeData());
        final boolean previousCube = ActiniumRuntime.options().performance.enableCubeInstancing;
        final boolean previousGpu = ActiniumRuntime.options().performance.enableGpuCubeData;
        final boolean previousDirect = ActiniumRuntime.options().advanced.allowDirectMemoryAccess;
        final boolean previousAtlas = ActiniumRuntime.options().performance.enableEntityTextureAtlas;
        final int previousGlsl = RenderSystem.getMaxGlslVersion();
        final ModelPartBatcher.BoundTexture previousBinding = new ModelPartBatcher.BoundTexture();
        previousBinding.capture();
        final boolean previousTextured = GLStateManager.getTextures().getTextureUnitStates(0).isEnabled();
        final HierarchyPart parent = new HierarchyPart();
        parent.addBox(-2, -2, -1, 4, 4, 2);
        parent.addBox(2, -1, -1, 2, 2, 2);
        parent.offsetX = 0.02F;
        parent.rotateAngleZ = 0.2F;
        parent.rotationPointY = 1;
        final HierarchyPart child = new HierarchyPart();
        child.addBox(-1, -1, -1, 3, 3, 2);
        child.rotationPointX = 4;
        child.rotationPointZ = -1;
        child.rotateAngleY = -0.25F;
        final HierarchyPart leaf = new HierarchyPart();
        leaf.addBox(-1, -1, -1, 2, 3, 2);
        leaf.rotationPointY = 4;
        leaf.rotateAngleX = 0.15F;
        final HierarchyPart juvenile = new HierarchyPart();
        juvenile.addBox(-3, -3, -2, 6, 6, 4);
        juvenile.addBox(3, -1, -1, 2, 2, 2);
        juvenile.rotateAngleZ = -0.3F;
        CapturedRenderingState.INSTANCE.pushEntityState();
        try {
            ActiniumRuntime.options().performance.enableCubeInstancing = true;
            ActiniumRuntime.options().advanced.allowDirectMemoryAccess = true;
            ActiniumRuntime.options().performance.enableEntityTextureAtlas = false;
            assertTrue(RuntimeOptionsBridge.allowDirectMemoryAccess(), "the production direct-memory bridge must accept model capture");
            RenderSystem.initializeGlslCapabilityForTesting(430);
            createHierarchyTexture();
            ActiniumRuntime.options().performance.enableGpuCubeData = false;
            restartModelBatch();
            renderHierarchy(parent, child, leaf, juvenile, false);
            assertModelInputRecords(2, 2);
            endScope();
            drawQueuedHierarchy();
            final ByteBuffer expectedColor = readModelTarget(GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            final ByteBuffer expectedDepth = readModelTarget(GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);

            ActiniumRuntime.options().performance.enableGpuCubeData = true;
            restartModelBatch();
            assertNotNull(batcher.localPoseBatch(), "the real backend must accept local model-pose storage");
            final long acceptedBefore = batcher.statGpuPoseParts();
            renderHierarchy(parent, child, leaf, juvenile, true);
            assertEquals(4, batcher.statGpuPoseParts() - acceptedBefore,
                "all four production ModelPartRenderer calls must reach the compact local-pose queue");
            assertModelInputRecords(0, 4);
            endScope();
            drawQueuedHierarchy();
            final ByteBuffer actualColor = readModelTarget(GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE);
            final ByteBuffer actualDepth = readModelTarget(GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT);
            int covered = 0;
            for (int pixel = 0; pixel < WINDOW_WIDTH * WINDOW_HEIGHT; pixel++) {
                for (int channel = 0; channel < 4; channel++) {
                    final int offset = pixel * 4 + channel;
                    assertEquals(expectedColor.get(offset) & 255, actualColor.get(offset) & 255, 1,
                        "hierarchy pixel " + pixel + " channel " + channel);
                }
                assertEquals(expectedDepth.getFloat(pixel * 4), actualDepth.getFloat(pixel * 4), 0.00002F,
                    "hierarchy depth " + pixel);
                if (actualDepth.getFloat(pixel * 4) < 1F) covered++;
            }
            assertTrue(covered > 100, "the comparison includes both adult and juvenile model geometry");
        } finally {
            while (scopes > 0) endScope();
            batcher.clear();
            TesrBatchRenderer.INSTANCE.clearRetained();
            if (hierarchyTexture != 0) GLSMTextures.glDeleteTextures(hierarchyTexture);
            hierarchyTexture = 0;
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, previousBinding.id);
            previousBinding.apply();
            if (previousTextured) GLSMTextures.enableTexture();
            else GLSMTextures.disableTexture();
            CapturedRenderingState.INSTANCE.popEntityState();
            ActiniumRuntime.options().performance.enableCubeInstancing = previousCube;
            ActiniumRuntime.options().performance.enableGpuCubeData = previousGpu;
            ActiniumRuntime.options().advanced.allowDirectMemoryAccess = previousDirect;
            ActiniumRuntime.options().performance.enableEntityTextureAtlas = previousAtlas;
            RenderSystem.initializeGlslCapabilityForTesting(previousGlsl);
        }
    }

    private void restartModelBatch() {
        while (scopes > 0) endScope();
        BatchEligibility.reset();
        batcher.clear();
        TesrBatchRenderer.INSTANCE.clearRetained();
        clearModelTarget();
        TesrBatchRenderer.INSTANCE.beginPass(TesrBatchRenderer.PASS_MAIN_0, new Matrix4f(), 0, 0, 0);
        batcher.begin(ModelPartBatcher.Mode.ENTITIES);
        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        beginScope();
    }

    private void renderHierarchy(HierarchyPart parent, HierarchyPart child, HierarchyPart leaf,
                                 HierarchyPart juvenile, boolean local) {
        final float scale = 0.0625F;
        final Matrix4f root = new Matrix4f().translation(-0.45F, -0.2F, 0).rotateY(0.15F).scale(0.9F);
        GLSMMatrices.setModelViewMatrix(root);
        GLSMCurrentAttribs.glColor4f(1, 0, 0, 1);
        long accepted = batcher.statParts();
        long acceptedLocal = batcher.statGpuPoseParts();
        parent.renderer.render(scale);
        assertModelAccepted(accepted, acceptedLocal, local, "adult parent");
        if (local) {
            final ModelPoseBatch poses = batcher.localPoseBatch();
            assertNotNull(poses);
            final int parentNode = poses.nodeCount() - 1;
            final int rootIndex = poses.rootCount() - 1;
            GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
            accepted = batcher.statParts();
            acceptedLocal = batcher.statGpuPoseParts();
            child.renderer.renderLocalPose(scale, poses, parentNode, rootIndex, false, false);
            assertModelAccepted(accepted, acceptedLocal, true, "child");
            GLSMCurrentAttribs.glColor4f(0, 0, 1, 1);
            accepted = batcher.statParts();
            acceptedLocal = batcher.statGpuPoseParts();
            leaf.renderer.renderLocalPose(scale, poses, poses.nodeCount() - 1, rootIndex, false, false);
            assertModelAccepted(accepted, acceptedLocal, true, "grandchild");
        } else {
            final Matrix4f parentPose = new Matrix4f(root);
            ModelPartPose.apply(parentPose, parent, scale, false);
            GLSMCurrentAttribs.glColor4f(0, 1, 0, 1);
            accepted = batcher.statParts();
            acceptedLocal = batcher.statGpuPoseParts();
            child.renderer.renderPose(scale, parentPose, false, false);
            assertModelAccepted(accepted, acceptedLocal, false, "CPU child");
            final Matrix4f childPose = new Matrix4f(parentPose);
            ModelPartPose.apply(childPose, child, scale, false);
            GLSMCurrentAttribs.glColor4f(0, 0, 1, 1);
            accepted = batcher.statParts();
            acceptedLocal = batcher.statGpuPoseParts();
            leaf.renderer.renderPose(scale, childPose, false, false);
            assertModelAccepted(accepted, acceptedLocal, false, "CPU grandchild");
        }
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(0.45F, -0.1F, -0.2F)
            .scale(0.5F).translate(0, 0.35F, 0));
        GLSMCurrentAttribs.glColor4f(1, 1, 0, 1);
        accepted = batcher.statParts();
        acceptedLocal = batcher.statGpuPoseParts();
        juvenile.renderer.render(scale);
        assertModelAccepted(accepted, acceptedLocal, local, "juvenile root");
    }

    private void assertModelAccepted(long before, long beforeLocal, boolean local, String part) {
        assertEquals(1, batcher.statParts() - before, part + " must enter the production model queue");
        assertEquals(local ? 1 : 0, batcher.statGpuPoseParts() - beforeLocal,
            part + " must use the selected CPU or GPU pose path");
    }

    private void assertModelInputRecords(int templateParts, int cubeParts) {
        int templates = 0;
        int cubes = 0;
        for (var layerGroups : batcher.queuedModelGroups().groupsByLayer().values()) {
            for (var group : layerGroups) {
                templates += group.templateColumns.size;
                cubes += group.cubeColumns.size;
            }
        }
        assertEquals(templateParts, templates, "CPU multi-cube parts use one template instance before upload");
        assertEquals(cubeParts, cubes, "single cubes and local GPU poses preserve their direct cube input");
    }

    private void clearModelTarget() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, hierarchyTexture);
        GLSMTextures.enableTexture();
        ModelPartBatcher.onTextureBind(new ResourceLocation("actiniumtest", "hierarchy_component"), hierarchyTexture);
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMBlend.disableBlend();
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        assertSame(EntityMaterials.SOLID, EntityMaterials.fromCurrentState(true), "the component fixture must qualify as a normal textured entity material");
    }

    private void createHierarchyTexture() {
        BatchStateGuard.suspend();
        try {
            hierarchyTexture = GLSMTextures.glGenTextures();
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, hierarchyTexture);
            final ByteBuffer white = BufferUtils.createByteBuffer(4);
            white.putInt(-1).flip();
            GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, white);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        } finally {
            BatchStateGuard.resume();
        }
    }

    /** Replaces only the host TextureManager lookup; material state and queued model draws remain production calls. */
    private void drawQueuedHierarchy() {
        final RetainedTesrGroups queued = batcher.queuedModelGroups();
        BatchStateGuard.suspend();
        try {
            GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, hierarchyTexture);
            GLSMTextures.enableTexture();
            for (var layer : queued.groupsByLayer().keySet()) {
                layer.getState().apply();
                queued.drawLayer(layer);
            }
        } finally {
            BatchStateGuard.resume();
        }
    }

    private static ByteBuffer readModelTarget(int format, int type) {
        final ByteBuffer data = BufferUtils.createByteBuffer(WINDOW_WIDTH * WINDOW_HEIGHT * 4);
        GLSMFramebuffer.glReadPixels(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT, format, type, data);
        return data;
    }

    private static final class HierarchyPart extends ModelRenderer implements ModelPartAccess {
        private final ModelPartRenderer renderer = ModelPartRenderer.create(this);

        HierarchyPart() { super(new TestModel(), 0, 0); }

        @Override
        public ModelRenderer addBox(float x, float y, float z, int width, int height, int depth) {
            cubeList.add(new RoutedCube(this, x, y, z, width, height, depth));
            return this;
        }

        @Override
        public ModelPartRenderer actinium$modelPartRenderer() { return renderer; }

        @Override
        public boolean actinium$isVanillaCompiled() { return false; }

        @Override
        public int actinium$getVanillaDisplayList() { throw new AssertionError("model geometry must remain batched"); }

        @Override
        public void actinium$compileVanillaDisplayList(float scale) {
            throw new AssertionError("model geometry must remain batched");
        }
    }

    /** Supplies the interfaces and draw boundary normally installed by production model mixins. */
    private static final class RoutedCube extends ModelBox implements ModelBoxData, ModelBoxAccess {
        private final CubeParams params;
        private final TexturedQuad[] quads = new TexturedQuad[UnitCubeMesh.FACE_COUNT];

        RoutedCube(ModelRenderer part, float x, float y, float z, int width, int height, int depth) {
            super(part, 0, 0, x, y, z, width, height, depth, 0);
            params = CubeParams.of(part.textureWidth, part.textureHeight, false, 0, 0,
                x, y, z, width, height, depth, 0);
            for (int face = 0; face < quads.length; face++) {
                final PositionTextureVertex[] vertices = new PositionTextureVertex[4];
                for (int index = 0; index < vertices.length; index++) {
                    final float[] corner = UnitCubeMesh.CORNERS[UnitCubeMesh.FACES[face].corners()[index]];
                    vertices[index] = new PositionTextureVertex(params.minX() + corner[0] * params.spanX(),
                        params.minY() + corner[1] * params.spanY(), params.minZ() + corner[2] * params.spanZ(), 0, 0);
                }
                quads[face] = new RoutedFace(vertices);
            }
        }

        @Override
        public CubeParams angelica$cubeParams() { return params; }

        @Override
        public TexturedQuad[] actinium$getQuadList() { return quads; }

        @Override
        public void render(BufferBuilder buffer, float scale) {
            for (UnitCubeMesh.Face face : UnitCubeMesh.FACES) {
                buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.OLDMODEL_POSITION_TEX_NORMAL);
                for (int index = 0; index < 4; index++) {
                    final float[] corner = UnitCubeMesh.CORNERS[face.corners()[index]];
                    buffer.pos((params.minX() + corner[0] * params.spanX()) * scale,
                        (params.minY() + corner[1] * params.spanY()) * scale,
                        (params.minZ() + corner[2] * params.spanZ()) * scale)
                        .tex(0, 0).normal(face.normal()[0], face.normal()[1], face.normal()[2]).endVertex();
                }
                buffer.finishDrawing();
                TessellatorManager.interceptBufferBuilderDraw(buffer);
            }
        }
    }

    private static final class RoutedFace extends TexturedQuad implements TexturedQuadAccess {
        RoutedFace(PositionTextureVertex[] vertices) { super(vertices); }

        @Override
        public boolean actinium$isInvertNormal() { return false; }
    }

    private void assertInvalidatedThenDraw() {
        assertNull(GLStateManager.ctx().modelDrawInputsInvalidator, "changed inputs detach the previous selection");
        drawAt(0);
        watcher();
    }

    private ModelDrawInputsInvalidator watcher() {
        final ModelDrawInputsInvalidator watcher = GLStateManager.ctx().modelDrawInputsInvalidator;
        assertNotNull(watcher, "a scoped part must select and watch a reusable draw target");
        return watcher;
    }

    private void drawAt(float x) {
        assertTrue(ModelPartBatcher.partDraw(part, 1, QUAD, new Matrix4f().translation(x, 0, 0)));
    }

    private void beginScope() {
        batcher.beginModelSubmission();
        scopes++;
    }

    private void endScope() {
        batcher.endModelSubmission();
        scopes--;
    }

    private static void vertex(DirectTessellator tess, float x, float y) {
        tess.addVertexWithUV(x, y, 1, 0, 0);
    }

    private static void assertPixel(float x, int red, int green, int blue) {
        final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        final int pixelX = (int) ((x + 1) * WINDOW_WIDTH / 2);
        GLSMFramebuffer.glReadPixels(pixelX, WINDOW_HEIGHT / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        assertEquals(red, Byte.toUnsignedInt(pixel.get(0)), 2, "red at " + x);
        assertEquals(green, Byte.toUnsignedInt(pixel.get(1)), 2, "green at " + x);
        assertEquals(blue, Byte.toUnsignedInt(pixel.get(2)), 2, "blue at " + x);
    }

    private static final class TestModel extends ModelBase {}

    private static final class TestEntity extends EntityItem implements EntityBatchEligibilityAccess {
        private Render<?> batchRenderer;
        private byte batchState;

        private TestEntity() {
            super(null);
        }

        @Override
        public byte actinium$batchState(Render<?> renderer) {
            return batchRenderer == renderer ? batchState : BatchEligibility.UNKNOWN;
        }

        @Override
        public void actinium$setBatchState(Render<?> renderer, byte state) {
            batchRenderer = renderer;
            batchState = state;
        }
    }

    private final class TestEntityRenderer extends Render<Entity> {
        private final Entity mixed;

        private TestEntityRenderer(Entity mixed) {
            super(null);
            this.mixed = mixed;
        }

        @Override
        public void doRender(Entity entity, double x, double y, double z, float yaw, float partialTicks) {
            if (!ModelPartBatcher.partDraw(part, 1, QUAD, new Matrix4f())) {
                assertFalse(batcher.hasQueuedGeometry(), "the previous entity is submitted before an immediate draw");
                long before = GLSMDraws.drawCalls;
                GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 0);
                BatchEligibility.onPartFallback(before, GLSMDraws.drawCalls);
            }
            if (entity == mixed) {
                assertFalse(BatchEligibility.batchingAllowed());
                // A foreign draw bypasses the ordering hook that makes ordinary GLSM draws safe.
                BatchStateGuard.suspend();
                try {
                    GLSMDraws.glDrawArrays(GL11.GL_TRIANGLES, 0, 0);
                } finally {
                    BatchStateGuard.resume();
                }
            }
        }

        @Override
        protected ResourceLocation getEntityTexture(Entity entity) {
            return null;
        }
    }
}
