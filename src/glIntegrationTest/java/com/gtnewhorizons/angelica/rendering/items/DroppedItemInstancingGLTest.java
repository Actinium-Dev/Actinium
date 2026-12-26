package com.gtnewhorizons.angelica.rendering.items;

import com.dhj.actinium.mixinterface.features.tesr.CustomHeldItemRenderer;
import com.dhj.actinium.mixinterface.features.tesr.EntityBatchEligibilityAccess;
import com.dhj.actinium.mixinterface.features.tesr.ItemRenderCalls;
import com.dhj.actinium.render.FastLitItemDisplayListCache;
import com.dhj.actinium.render.RenderingState;
import com.dhj.actinium.render.TessellatorDrawRouter;
import com.dhj.actinium.resourcepack.item.ItemPackRendering;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.texture.SpriteExtension;
import com.gtnewhorizon.gtnhlib.client.renderer.ITessellatorInstance;
import com.gtnewhorizons.angelica.glsm.GLSMBlend;
import com.gtnewhorizons.angelica.glsm.GLSMCurrentAttribs;
import com.gtnewhorizons.angelica.glsm.GLSMDepthStencilAlpha;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.glsm.GLSMEnable;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMLighting;
import com.gtnewhorizons.angelica.glsm.GLSMMatrices;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.GLSMTextures;
import com.gtnewhorizons.angelica.glsm.GLStateManager;
import com.gtnewhorizons.angelica.glsm.GLStateManagerIntegrationFixture;
import com.gtnewhorizons.angelica.glsm.ITessellatorData;
import com.gtnewhorizons.angelica.glsm.backend.WindowBackends;
import com.gtnewhorizons.angelica.glsm.ffp.ShaderManager;
import com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility;
import com.gtnewhorizons.angelica.rendering.tesr.EntityRenderCalls;
import com.gtnewhorizons.angelica.rendering.tesr.EntityTextureFixture;
import com.gtnewhorizons.angelica.rendering.tesr.ModelPartBatcher;
import com.gtnewhorizons.angelica.rendering.tesr.ProjectedShadowWriter;
import com.gtnewhorizons.angelica.rendering.tesr.SharedVertexLayout;
import com.gtnewhorizons.angelica.rendering.tesr.ShadowInstanceWriter;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBatchRenderer;
import com.gtnewhorizons.angelica.rendering.tesr.TesrBrackets;
import com.gtnewhorizons.angelica.rendering.tesr.VanillaEntityEffects;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.coderbot.iris.layer.GbufferPrograms;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.client.renderer.block.model.BlockPartFace;
import net.minecraft.client.renderer.block.model.FaceBakery;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.ItemTransformVec3f;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderEntityItem;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.LoadedSimpleTextureFixture;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.projectile.EntitySnowball;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Enchantments;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHandSide;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.model.PerspectiveMapWrapper;
import net.minecraftforge.client.model.pipeline.LightUtil;
import net.minecraftforge.common.ForgeModContainer;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.lwjgl.util.vector.Vector3f;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.COLOR_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.LIGHT_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.NORMAL_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEX_Y_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.X_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.Y_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.Z_INDEX;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests item templates and draw routing with an active entity batch. */
class DroppedItemInstancingGLTest extends GLStateManagerIntegrationFixture {

    private static final ResourceLocation ATLAS = new ResourceLocation("minecraft", "textures/atlas/blocks.png");
    private static ITextureObject loadedAtlas;
    private static ITextureObject loadedShadow;
    private static SimpleReloadableResourceManager resources;
    private static final int LIGHTMAP_U = 0x00F0;
    private static final int LIGHTMAP_V = 0x000A;
    private static final int LIGHTMAP = LIGHTMAP_U | LIGHTMAP_V << 16;
    private static final int TINT = 0xFF00FF00;
    private static final int OTHER_TINT = 0xFFFF0000;

    private static final ItemColors COLORS = new ItemColors() {
        @Override
        public int colorMultiplier(ItemStack stack, int tintIndex) {
            return TINT;
        }
    };
    private static final ItemColors OTHER_COLORS = new ItemColors() {
        @Override
        public int colorMultiplier(ItemStack stack, int tintIndex) {
            return OTHER_TINT;
        }
    };

    private static final ItemQuadWriter QUADS = writer(COLORS);
    private static final ItemQuadWriter OTHER_QUADS = writer(OTHER_COLORS);

    private boolean savedBatching;
    private boolean savedGlintWorld;
    private int entityAtlas;
    private boolean savedEmissive;

    @BeforeAll
    static void bootstrapRegistries(@TempDir Path directory) {
        if (Launch.blackboard == null) Launch.blackboard = new Object2ObjectOpenHashMap<>();
        Launch.blackboard.putIfAbsent("forgeLaunchArgs", new Object2ObjectOpenHashMap<String, String>());
        Launch.blackboard.putIfAbsent("fml.deobfuscatedEnvironment", false);
        if (Launch.classLoader == null) Launch.classLoader = new LaunchClassLoader(new URL[0]);
        Bootstrap.register();
        resources = EntityTextureFixture.install(directory, WINDOW_WIDTH, WINDOW_HEIGHT, location -> {
            if (ATLAS.equals(location)) return loadedAtlas;
            return VanillaEntityEffects.SHADOW_TEXTURE.equals(location) ? loadedShadow : null;
        });
    }

    @BeforeEach
    void setUp() {
        WindowBackends.useSdl();
        installDefaultGlsmConfig();
        GLStateManager.markSplashComplete("DroppedItemInstancingGLTest");
        GLStateManager.bindDisplayContext(new Object(), context);
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
        this.savedBatching = ActiniumRuntime.options().performance.enableEntityBatching;
        this.savedGlintWorld = ActiniumRuntime.options().quality.glintWorld;
        this.savedEmissive = ForgeModContainer.allowEmissiveItems;
        ActiniumRuntime.options().performance.enableEntityBatching = true;
        ActiniumRuntime.options().quality.glintWorld = true;
        ShaderManager.enable();
        TesrBatchRenderer.INSTANCE.beginPass(TesrBatchRenderer.PASS_MAIN_0, new Matrix4f(), 0.0, 0.0, 0.0);
        ModelPartBatcher.INSTANCE.begin(ModelPartBatcher.Mode.ENTITIES);
        GLSMDepthStencilAlpha.enableDepthTest();
        GLSMDepthStencilAlpha.glDepthFunc(GL11.GL_LEQUAL);
        GLSMDepthStencilAlpha.glDepthMask(true);
        GLSMDepthStencilAlpha.enableAlphaTest();
        GLSMDepthStencilAlpha.glAlphaFunc(GL11.GL_GREATER, 0.1F);
        GLSMBlend.enableBlend();
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        GLSMCurrentAttribs.setLightmapTextureCoords(GL13.GL_TEXTURE1, LIGHTMAP_U, LIGHTMAP_V);
        GLSMCurrentAttribs.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
        ModelPartBatcher.onTextureBind(ATLAS, GLSMTextures.getBoundTextureForServerState());
        DroppedItemInstancer.clear();
        DroppedItemInstancer.enterScope();
    }

    @AfterEach
    void tearDown() {
        DroppedItemInstancer.exitScope();
        BatchEligibility.reset();
        ModelPartBatcher.INSTANCE.clear();
        TesrBatchRenderer.INSTANCE.clearRetained();
        if (loadedShadow != null) {
            GLSMTextures.glDeleteTextures(loadedShadow.getGlTextureId());
            loadedShadow = null;
        }
        if (entityAtlas != 0) {
            if (GbufferPrograms.isEntityLoopActive()) GbufferPrograms.endEntityLoop();
            GLSMTextures.glDeleteTextures(entityAtlas);
            loadedAtlas = null;
            routeVertexFormats(false);
            GLSMTextures.disableTexture();
        }
        ActiniumRuntime.options().performance.enableEntityBatching = this.savedBatching;
        ActiniumRuntime.options().quality.glintWorld = this.savedGlintWorld;
        ForgeModContainer.allowEmissiveItems = this.savedEmissive;
        ShaderManager.disable();
        DroppedItemInstancer.clear();
        assertEquals(GL11.GL_NO_ERROR, GL11.glGetError(), "the dropped item path must leave no GL error");
    }

    @Test
    void theTemplateHoldsTheVerticesTheVanillaDrawWrites() {
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, 0x40C0FF20), genericQuad(-1, 0x10203040));
        final BufferBuilder vanilla = new BufferBuilder(8 * 1024);
        vanilla.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
        for (EnumFacing facing : EnumFacing.values()) {
            for (BakedQuad quad : model.getQuads(null, facing, 0L)) {
                LightUtil.renderQuadColor(vanilla, quad, -1);
            }
        }
        for (BakedQuad quad : model.getQuads(null, null, 0L)) {
            LightUtil.renderQuadColor(vanilla, quad, -1);
        }
        final TemplateBuffer template = DroppedItemInstancer.template(QUADS, COLORS, stack(false), model);

        assertEquals(vanilla.getVertexCount(), template.vertexCount, "one template vertex per vanilla vertex");
        assertEquals(GL11.GL_QUADS, template.drawMode);
        final int stride = vanilla.getVertexFormat().getSize();
        for (int vertex = 0; vertex < template.vertexCount; vertex++) {
            final int base = vertex * VERTEX_SIZE;
            final int at = vertex * stride;
            assertEquals(vanilla.getByteBuffer().getFloat(at), Float.intBitsToFloat(template.data[base + X_INDEX]), 1.0e-6F);
            assertEquals(vanilla.getByteBuffer().getFloat(at + 4), Float.intBitsToFloat(template.data[base + Y_INDEX]), 1.0e-6F);
            assertEquals(vanilla.getByteBuffer().getFloat(at + 8), Float.intBitsToFloat(template.data[base + Z_INDEX]), 1.0e-6F);
            assertEquals(vanilla.getByteBuffer().getFloat(at + 16), Float.intBitsToFloat(template.data[base + TEX_X_INDEX]), 1.0e-6F);
            assertEquals(vanilla.getByteBuffer().getFloat(at + 20), Float.intBitsToFloat(template.data[base + TEX_Y_INDEX]), 1.0e-6F);
            assertEquals(vanilla.getByteBuffer().getInt(at + 12), template.data[base + COLOR_INDEX]);
            assertEquals((vanilla.getByteBuffer().get(at + 24) & 0xFF)
                | (vanilla.getByteBuffer().get(at + 25) & 0xFF) << 8
                | (vanilla.getByteBuffer().get(at + 26) & 0xFF) << 16, template.data[base + NORMAL_INDEX]);
            assertEquals(LIGHTMAP, template.data[base + LIGHT_INDEX],
                "the capture stores the frame lightmap in the slot a plain vertex draw reads");
        }
    }

    @Test
    void aDifferentTintCapturesADifferentTemplate() {
        final IBakedModel model = model(quad(EnumFacing.NORTH, 0, 0xFFFFFFFF), genericQuad(-1, 0xFFFFFFFF));

        final long capturedBefore = DroppedItemInstancer.statCaptured();
        final TemplateBuffer tinted = DroppedItemInstancer.template(QUADS, COLORS, stack(false), model);
        final TemplateBuffer other = DroppedItemInstancer.template(OTHER_QUADS, OTHER_COLORS, stack(false), model);

        assertNotEquals(tinted, other, "one model with two tints needs two templates");
        assertNotEquals(tinted.data[COLOR_INDEX], other.data[COLOR_INDEX],
            "each template bakes the colour the vanilla draw would have written into its vertices");
        assertEquals(capturedBefore + 2, DroppedItemInstancer.statCaptured(), "one capture per tint");

        final long cachedBefore = DroppedItemInstancer.statCached();
        assertEquals(tinted, DroppedItemInstancer.template(QUADS, COLORS, stack(false), model),
            "the second render of the same tint reuses its template");
        assertEquals(cachedBefore + 1, DroppedItemInstancer.statCached());
        assertEquals(capturedBefore + 2, DroppedItemInstancer.statCaptured(), "a hit must not capture again");
    }

    @Test
    void changingTintReusesTheStableLayerGeometryInTheProductionQueue() {
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        final IBakedModel model = model(quad(EnumFacing.NORTH, 0, -1), genericQuad(-1, -1));
        final long capturedBefore = DroppedItemInstancer.statCaptured();
        final long baseBefore = DroppedItemInstancer.statInstanced();
        assertEquals(DroppedItemInstancer.SKIP,
            DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(false), model, DroppedItemInstancingGLTest::vanillaDraw));
        final long capturedAfterFirst = DroppedItemInstancer.statCaptured();
        assertEquals(DroppedItemInstancer.SKIP,
            DroppedItemInstancer.renderItemPart(OTHER_QUADS, OTHER_COLORS, stack(false), model, DroppedItemInstancingGLTest::vanillaDraw));
        assertEquals(capturedBefore + 2, capturedAfterFirst);
        assertEquals(capturedAfterFirst, DroppedItemInstancer.statCaptured());
        assertEquals(baseBefore + 2, DroppedItemInstancer.statInstanced());
    }

    @Test
    void aPreviouslyCapturedGlintSourceAlsoServesOneDynamicTintRun() {
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        final IBakedModel model = model(quad(EnumFacing.NORTH, 0, -1), genericQuad(0, -1));
        GLSMCurrentAttribs.glColor4f(0.5F, 1, 1, 1);
        assertEquals(DroppedItemInstancer.SKIP,
            DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(true), model, DroppedItemInstancingGLTest::vanillaDraw));
        final long capturedBefore = DroppedItemInstancer.statCaptured();
        GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
        assertEquals(DroppedItemInstancer.SKIP,
            DroppedItemInstancer.renderItemPart(OTHER_QUADS, OTHER_COLORS, stack(true), model, DroppedItemInstancingGLTest::vanillaDraw));
        assertEquals(capturedBefore, DroppedItemInstancer.statCaptured());
    }

    @Test
    void theGlintQueuesBothLayersAndLeavesTheStateTheSkippedBlockWould() {
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        final long glintPasses = ModelPartBatcher.INSTANCE.statGlintPassReuses();
        final long baseBefore = DroppedItemInstancer.statInstanced();
        final long glintBefore = DroppedItemInstancer.statGlintInstanced();
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, 0xFFFFFFFF), genericQuad(-1, 0xFFFFFFFF));

        assertEquals(DroppedItemInstancer.SKIP, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(true), model, DroppedItemInstancingGLTest::vanillaDraw),
            "an enchanted item is queued together with its glint");
        assertEquals(glintPasses + 1, ModelPartBatcher.INSTANCE.statGlintPassReuses());
        assertEquals(baseBefore + 1, DroppedItemInstancer.statInstanced(), "one instance for the base geometry");
        assertEquals(glintBefore + 2, DroppedItemInstancer.statGlintInstanced(), "one layer per glint pass");

        assertTrue(GLSMDepthStencilAlpha.isEffectiveDepthMaskEnabled(), "the skipped block restores the depth mask");
        assertEquals(GL11.GL_LEQUAL, GLSMDepthStencilAlpha.getDepthState().getFunc());
        assertTrue(GLSMLighting.getLightingState().isEnabled(), "the skipped block re-enables lighting");
        assertEquals(GL11.GL_SRC_ALPHA, GLSMBlend.getBlendState().getSrcRgb());
        assertEquals(GL11.GL_ONE_MINUS_SRC_ALPHA, GLSMBlend.getBlendState().getDstRgb());
    }

    @Test
    void disablingWorldGlintKeepsTheBaseItemButQueuesNoGlintLayers() {
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        ActiniumRuntime.options().quality.glintWorld = false;
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, 0xFFFFFFFF), genericQuad(-1, 0xFFFFFFFF));
        final long baseBefore = DroppedItemInstancer.statInstanced();
        final long glintBefore = DroppedItemInstancer.statGlintInstanced();

        assertEquals(DroppedItemInstancer.SKIP, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(true), model, DroppedItemInstancingGLTest::vanillaDraw),
            "disabling glint must not remove the base item");
        assertEquals(baseBefore + 1, DroppedItemInstancer.statInstanced(), "the base geometry is still instanced");
        assertEquals(glintBefore, DroppedItemInstancer.statGlintInstanced(), "no glint layer may be queued while world glint is off");
    }

    @Test
    void forgeLightingKeepsRegularInstancesAndLeavesMixedModelsToTheOriginalDraw() {
        bindItemAtlas();
        final boolean previous = ForgeModContainer.allowEmissiveItems;
        ForgeModContainer.allowEmissiveItems = true;
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        try {
            final BakedQuad face = quad(EnumFacing.NORTH, -1, -1);
            final IBakedModel regular = model(face, genericQuad(0, -1));
            final IBakedModel mixed = model(face, new BakedQuad(vertexData(-1), -1, null, null, false,
                DefaultVertexFormats.ITEM));
            final ItemStack stack = stack(false);
            final long instanced = DroppedItemInstancer.statInstanced();
            final long rejected = DroppedItemInstancer.statBail(DroppedItemInstancer.BailReason.EMISSIVE);
            assertTrue(DroppedItemInstancer.inItemScope());
            assertEquals(GLSMDraws.drawCalls, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack, mixed,
                DroppedItemInstancingGLTest::vanillaDraw));
            assertEquals(DroppedItemInstancer.SKIP, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack, regular,
                DroppedItemInstancingGLTest::vanillaDraw));
            DroppedItemInstancer.exitScope();

            final HeldItemProbe renderer = new HeldItemProbe();
            renderer.draw(stack, regular, TransformType.THIRD_PERSON_LEFT_HAND);
            renderer.draw(stack, mixed, TransformType.THIRD_PERSON_RIGHT_HAND);
            renderer.draw(stack, regular, TransformType.THIRD_PERSON_RIGHT_HAND);
            assertEquals(1, renderer.immediateDraws);
            assertFalse(DroppedItemInstancer.inItemScope());
            assertEquals(instanced + 3, DroppedItemInstancer.statInstanced());
            assertEquals(rejected + 2, DroppedItemInstancer.statBail(DroppedItemInstancer.BailReason.EMISSIVE));
        } finally {
            ForgeModContainer.allowEmissiveItems = previous;
            BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        }
    }

    @Test
    void heldModelsRespectTemporaryFramebufferAndLightChanges() {
        DroppedItemInstancer.exitScope();
        final HeldItemProbe renderer = new HeldItemProbe();
        final ItemStack stack = stack(false);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, -1), genericQuad(-1, -1));
        final int original = GLSMFramebuffer.getDrawFramebuffer();
        final int temporary = GLSMFramebuffer.glGenFramebuffers();
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        try {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, temporary);
            renderer.draw(stack, model, TransformType.THIRD_PERSON_RIGHT_HAND);
            assertEquals(1, renderer.immediateDraws);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, original);
            GLSMLighting.enableLighting();
            GLSMLighting.enableLight(0);
            renderer.draw(stack, model, TransformType.THIRD_PERSON_LEFT_HAND);
            assertEquals(2, renderer.immediateDraws);
            GLSMLighting.disableLight(0);
            renderer.draw(stack, model, TransformType.THIRD_PERSON_LEFT_HAND);
            assertEquals(2, renderer.immediateDraws);
        } finally {
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, original);
            GLSMFramebuffer.glDeleteFramebuffers(temporary);
            GLSMLighting.disableLight(0);
            GLSMLighting.disableLighting();
            BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        }
    }

    @Test
    void thirdPersonHeldItemsRequireDepthWritesAndFixedNeedsAnEntityRenderer() {
        ForgeModContainer.allowEmissiveItems = true;
        DroppedItemInstancer.exitScope();
        final ItemStack stack = stack(false);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, 0xFFFFFFFF), genericQuad(-1, 0xFFFFFFFF));
        final HeldItemProbe renderer = new HeldItemProbe();
        final long baseBefore = DroppedItemInstancer.statInstanced();
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        try {
            renderer.draw(stack, model, TransformType.FIRST_PERSON_RIGHT_HAND);
            renderer.draw(stack, model, TransformType.GUI);
            renderer.draw(stack, model, TransformType.FIXED);
            assertEquals(3, renderer.immediateDraws);
            GLSMDepthStencilAlpha.glDepthMask(false);
            renderer.draw(stack, model, TransformType.THIRD_PERSON_RIGHT_HAND);
            assertEquals(baseBefore, DroppedItemInstancer.statInstanced());
            assertEquals(4, renderer.immediateDraws);

            GLSMDepthStencilAlpha.glDepthMask(true);
            renderer.draw(stack, model, TransformType.THIRD_PERSON_RIGHT_HAND);
            renderer.draw(stack, model, TransformType.THIRD_PERSON_LEFT_HAND);
            assertEquals(baseBefore + 2, DroppedItemInstancer.statInstanced());
            assertEquals(4, renderer.immediateDraws);
        } finally {
            GLSMDepthStencilAlpha.glDepthMask(true);
            BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        }
    }

    private void beginEntityLoop() {
        DroppedItemInstancer.exitScope();
        bindItemAtlas();
        GbufferPrograms.beginEntityLoop();
    }

    private void bindItemAtlas() {
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMTextures.enableTexture();
        entityAtlas = GLSMTextures.glGenTextures();
        loadedAtlas = LoadedSimpleTextureFixture.create(ATLAS, entityAtlas);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, entityAtlas);
        final ByteBuffer pixel = BufferUtils.createByteBuffer(4).putInt(-1).flip();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        ModelPartBatcher.onTextureBind(TextureMap.LOCATION_BLOCKS_TEXTURE, entityAtlas);
    }

    private EntityProbe litItemRenderer(int[] vertices, LitItemTessellator tessellator) {
        final ItemStack stack = stack(false);
        final IBakedModel model = new UnstableModel();
        final BakedQuad quad = new BakedQuad(vertices, 0, EnumFacing.NORTH, null, true, DefaultVertexFormats.ITEM);
        return new EntityProbe(() -> {
            DroppedItemInstancer.enterScope();
            try {
                assertEquals(GLSMDraws.drawCalls, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack, model, () -> {
                    tessellator.buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
                    tessellator.writer.renderQuads(tessellator.buffer, List.of(quad), -1, stack);
                    DroppedItemInstancer.drawLitItem(tessellator, stack, model);
                    assertEquals(0, tessellator.buffer.getVertexCount());
                    assertFalse(tessellator.buffer.isDrawing());
                }));
            } finally {
                DroppedItemInstancer.exitScope();
            }
        });
    }

    @Test
    void perspectiveWrappedWoolAndInterleavedShadowsShareTwoDraws() {
        prepareItemScene();
        final int shadow = GLSMTextures.glGenTextures();
        loadedShadow = LoadedSimpleTextureFixture.create(VanillaEntityEffects.SHADOW_TEXTURE, shadow);
        GLSMTextures.glBindTexture(GL11.GL_TEXTURE_2D, shadow);
        final ByteBuffer blue = BufferUtils.createByteBuffer(4).putInt(0xFFFF0000).flip();
        GLSMTextures.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, 1, 1, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, blue);
        GLSMTextures.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
        GLSMMatrices.setProjectionMatrix(new Matrix4f().rotateX((float) Math.toRadians(30)));
        final boolean previousProjection = ActiniumRuntime.options().performance.enableGpuShadowProjection;
        ActiniumRuntime.options().performance.enableGpuShadowProjection = true;
        GLSMLighting.enableLighting();
        try {
            final WoolRenderer renderer = new WoolRenderer(woolModel(false));
            final BatchItem left = new BatchItem();
            final BatchItem right = new BatchItem();
            renderer.draw(left, -0.5F);
            renderer.draw(right, 0.5F);
            assertEquals(BatchEligibility.SAFE, left.actinium$batchState(renderer));
            assertEquals(BatchEligibility.SAFE, right.actinium$batchState(renderer));
            final ByteBuffer reference = pixelAt(WINDOW_WIDTH / 4);
            assertTrue(Byte.toUnsignedInt(reference.get(0)) > 0);
            GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            final ModelPartBatcher batcher = ModelPartBatcher.INSTANCE;
            final long draws = GLSMDraws.drawCalls;
            final long instances = DroppedItemInstancer.statInstanced();
            final long templates = DroppedItemInstancer.statCaptured();
            final long shadows = batcher.statShadowDraws();
            final long receivers = batcher.statShadowReceivers() + batcher.statShadowQuads();
            final int count = 630;
            for (int i = 0; i < count; i++) {
                final float x = (i & 1) == 0 ? -0.5F : 0.5F;
                renderer.draw((i & 1) == 0 ? left : right, x);
                queueWoolShadow(x);
            }
            assertEquals(draws, GLSMDraws.drawCalls, "the next item must not drain the previous shadow");
            assertEquals(instances + count, DroppedItemInstancer.statInstanced());
            assertEquals(templates + 1, DroppedItemInstancer.statCaptured());
            assertEquals(shadows + 1, batcher.statShadowDraws());
            assertEquals(receivers + count, batcher.statShadowReceivers() + batcher.statShadowQuads());
            batcher.flush();
            assertEquals(draws + 2, GLSMDraws.drawCalls, "one cube mesh and one receiver stream");
            for (int x : new int[] {WINDOW_WIDTH / 4, 3 * WINDOW_WIDTH / 4}) {
                final ByteBuffer actual = pixelAt(x);
                for (int channel = 0; channel < 3; channel++) {
                    assertEquals(Byte.toUnsignedInt(reference.get(channel)), Byte.toUnsignedInt(actual.get(channel)), 2);
                }
                final ByteBuffer floor = pixelAt(x, WINDOW_HEIGHT / 3);
                assertTrue(Byte.toUnsignedInt(floor.get(2)) > Byte.toUnsignedInt(floor.get(0)));
            }
        } finally {
            ActiniumRuntime.options().performance.enableGpuShadowProjection = previousProjection;
            GLSMMatrices.setProjectionMatrix(new Matrix4f());
            GLSMLighting.disableLighting();
            RenderHelper.disableStandardItemLighting();
        }
    }

    private static void queueWoolShadow(float x) {
        final ModelPartBatcher batcher = ModelPartBatcher.INSTANCE;
        final ShadowInstanceWriter writer = batcher.beginEntityShadow(Minecraft.getMinecraft().getTextureManager());
        assertNotNull(writer);
        final int first = writer.size();
        if (writer instanceof ProjectedShadowWriter projected && projected.projectsReceivers()) {
            projected.projection(x, -0.35F, 0, 0, 0, 0, 0.15F, 0.75F);
            projected.receiver(-0.15F, 0, -0.15F, 0.15F, 0.15F, 0, 1);
        } else {
            writer.quad(x - 0.15F, -0.35F + 1F / 64, -0.15F, x + 0.15F, 0.15F, 1, 1, 0, 0, 0x5FFFFFFF);
        }
        batcher.endEntityShadow(writer, first);
    }

    @Test
    void changedWoolVerticesRenderTheirNewColorUnderTheSamePerspectiveWrapper() {
        prepareItemScene();
        final IBakedModel model = woolModel(true);
        final WoolRenderer renderer = new WoolRenderer(model);
        final BatchItem item = new BatchItem();
        try {
            renderer.draw(item, -0.5F);
            assertEquals(BatchEligibility.SAFE, item.actinium$batchState(renderer));
            final long instances = DroppedItemInstancer.statInstanced();
            renderer.draw(item, -0.5F);
            assertEquals(instances + 1, DroppedItemInstancer.statInstanced());
            for (EnumFacing face : EnumFacing.values()) {
                final int[] vertices = model.getQuads(null, face, 0).get(0).getVertexData();
                for (int i = 3; i < vertices.length; i += DefaultVertexFormats.ITEM.getIntegerSize()) {
                    vertices[i] = 0xFF0000FF;
                }
            }
            renderer.draw(item, 0.5F);
            assertEquals(instances + 1, DroppedItemInstancer.statInstanced());
            ModelPartBatcher.INSTANCE.flush();
            assertTrue(Byte.toUnsignedInt(pixelAt(WINDOW_WIDTH / 4).get(1)) > 0);
            assertTintAt(3 * WINDOW_WIDTH / 4, OTHER_TINT);
        } finally {
            RenderHelper.disableStandardItemLighting();
        }
    }

    private static final class WoolSprite extends TextureAtlasSprite implements SpriteExtension {
        private boolean active;

        WoolSprite() { super("minecraft:blocks/wool_colored_white"); }
        @Override public void celeritas$markActive() { active = true; }
        @Override public boolean celeritas$shouldUpdate() { return active; }
    }

    private static IBakedModel woolModel(boolean mutable) {
        final TextureAtlasSprite sprite = new WoolSprite();
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(16, 16, 0, 0, false);
        final FaceBakery bakery = new FaceBakery();
        final Map<EnumFacing, List<BakedQuad>> faces = new Object2ObjectOpenHashMap<>();
        for (EnumFacing side : EnumFacing.values()) {
            final BlockPartFace face = new BlockPartFace(side, -1, "#all", new BlockFaceUV(new float[] {0, 0, 16, 16}, 0));
            faces.put(side, List.of(bakery.makeBakedQuad(new Vector3f(), new Vector3f(16, 16, 16), face,
                sprite, side, ModelRotation.X0_Y0, null, false, true)));
        }
        final ItemTransformVec3f identity = ItemTransformVec3f.DEFAULT;
        final ItemTransformVec3f ground = new ItemTransformVec3f(new Vector3f(), new Vector3f(0, 3F / 16, 0),
            new Vector3f(0.25F, 0.25F, 0.25F));
        final ItemCameraTransforms transforms = new ItemCameraTransforms(identity, identity, identity, identity,
            identity, identity, ground, identity);
        // A custom parent can change its vertices. Forge's plain wrapper preserves the parent's stability.
        final IBakedModel cube = mutable
            ? new SimpleBakedModel(List.of(), faces, true, true, sprite, transforms, ItemOverrideList.NONE) {}
            : new SimpleBakedModel(List.of(), faces, true, true, sprite, transforms, ItemOverrideList.NONE);
        return new PerspectiveMapWrapper(cube, PerspectiveMapWrapper.getTransforms(transforms));
    }

    @Test
    void mutableItemModelsReuseOnlyTheVerticesTheirWriterActuallySubmitted() {
        final LitItemTessellator tessellator = new LitItemTessellator();
        final EntityProbe renderer = litItemRenderer(prepareTintedQuad(), tessellator);
        final BatchSnowball projectile = new BatchSnowball();
        projectile.actinium$setBatchState(renderer, BatchEligibility.SAFE);
        final long before = DroppedItemInstancer.statInstanced();
        final long cached = DroppedItemInstancer.statCached();
        final long immediate = BatchEligibility.immediateParts();
        final long draws = GLSMDraws.drawCalls;
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(-0.75F, -0.25F, 0).scale(0.5F));
        renderer.draw(projectile);
        renderer.draw(projectile);
        assertEquals(before + 2, DroppedItemInstancer.statInstanced());
        assertEquals(cached + 1, DroppedItemInstancer.statCached());
        assertEquals(immediate, BatchEligibility.immediateParts());
        assertEquals(draws, GLSMDraws.drawCalls);

        tessellator.writer = OTHER_QUADS;
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(0.25F, -0.25F, 0).scale(0.5F));
        renderer.draw(projectile);
        assertEquals(before + 2, DroppedItemInstancer.statInstanced());
        assertEquals(immediate + 1, BatchEligibility.immediateParts());
        assertTrue(GLSMDraws.drawCalls > draws);
        tessellator.writer = QUADS;
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(-0.25F, -0.25F, 0).scale(0.5F));
        GLSMDepthStencilAlpha.glDepthMask(false);
        try {
            renderer.draw(projectile);
            assertEquals(before + 2, DroppedItemInstancer.statInstanced());
            assertEquals(immediate + 2, BatchEligibility.immediateParts());
        } finally {
            GLSMDepthStencilAlpha.glDepthMask(true);
        }
        renderer.draw(projectile);
        assertEquals(before + 3, DroppedItemInstancer.statInstanced());
        ModelPartBatcher.INSTANCE.flush();
        assertTintAt(WINDOW_WIDTH / 4, TINT);
        assertTintAt(WINDOW_WIDTH / 2, TINT);
        assertTintAt(3 * WINDOW_WIDTH / 4, OTHER_TINT);
    }

    @Test
    void completedItemDrawAllowsOnlyAnInertTwoSidedStencilTest() {
        final LitItemTessellator tessellator = new LitItemTessellator();
        final EntityProbe renderer = litItemRenderer(prepareTintedQuad(), tessellator);
        final BatchSnowball projectile = new BatchSnowball();
        projectile.actinium$setBatchState(renderer, BatchEligibility.SAFE);
        final long before = DroppedItemInstancer.statInstanced();
        final long immediate = BatchEligibility.immediateParts();
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(-0.5F, -0.5F, 0));
        GLSMEnable.glEnable(GL11.GL_STENCIL_TEST);
        try {
            renderer.draw(projectile);
            assertEquals(before + 1, DroppedItemInstancer.statInstanced());
            assertEquals(immediate, BatchEligibility.immediateParts());
            GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_EQUAL, 1, -1);
            renderer.draw(projectile);
            assertEquals(before + 1, DroppedItemInstancer.statInstanced());
            assertEquals(immediate + 1, BatchEligibility.immediateParts());
            GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_ALWAYS, 0, -1);
            GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_FRONT, GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_REPLACE);
            renderer.draw(projectile);
            assertEquals(before + 1, DroppedItemInstancer.statInstanced());
            assertEquals(immediate + 2, BatchEligibility.immediateParts());
            GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_FRONT, GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
            renderer.draw(projectile);
            assertEquals(before + 2, DroppedItemInstancer.statInstanced());
            ModelPartBatcher.INSTANCE.flush();
            assertTrue(GLSMDepthStencilAlpha.getStencilTest().isEnabled());
            assertTintAt(WINDOW_WIDTH / 2, TINT);
        } finally {
            GLSMDepthStencilAlpha.glStencilFuncSeparate(GL11.GL_BACK, GL11.GL_ALWAYS, 0, -1);
            GLSMDepthStencilAlpha.glStencilOpSeparate(GL11.GL_FRONT, GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
            GLSMEnable.glDisable(GL11.GL_STENCIL_TEST);
        }
    }

    @Test
    void scaledLitItemsMatchAnImmediateDrawWithRescalingAndAnInertStencil() {
        final LitItemTessellator tessellator = new LitItemTessellator();
        final EntityProbe renderer = litItemRenderer(prepareTintedQuad(), tessellator);
        final BatchSnowball projectile = new BatchSnowball();
        projectile.actinium$setBatchState(renderer, BatchEligibility.SAFE);
        final long before = DroppedItemInstancer.statInstanced();
        final long immediate = BatchEligibility.immediateParts();
        GLSMLighting.enableLighting();
        GLSMEnable.glDisable(GL11.GL_NORMALIZE);
        GLSMEnable.glEnable(GL12.GL_RESCALE_NORMAL);
        GLSMEnable.glEnable(GL11.GL_STENCIL_TEST);
        try {
            GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(-0.75F, -0.25F, 0).scale(0.5F));
            tessellator.gtnhlib$setCompiling(true);
            renderer.draw(projectile);
            assertEquals(immediate + 1, BatchEligibility.immediateParts());
            tessellator.gtnhlib$setCompiling(false);
            GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(0.25F, -0.25F, 0).scale(0.5F));
            renderer.draw(projectile);
            assertEquals(before + 1, DroppedItemInstancer.statInstanced());
            ModelPartBatcher.INSTANCE.flush();
            final ByteBuffer left = pixelAt(WINDOW_WIDTH / 4);
            final ByteBuffer right = pixelAt(3 * WINDOW_WIDTH / 4);
            assertTrue(Byte.toUnsignedInt(left.get(1)) > 0);
            for (int i = 0; i < 4; i++) {
                assertEquals(Byte.toUnsignedInt(left.get(i)), Byte.toUnsignedInt(right.get(i)), 2);
            }
        } finally {
            GLSMEnable.glDisable(GL11.GL_STENCIL_TEST);
            GLSMEnable.glDisable(GL12.GL_RESCALE_NORMAL);
            GLSMLighting.disableLighting();
        }
    }

    @Test
    void shortLitNormalsAndTessellatorCompilationPreserveTheImmediateDraw() {
        final int[] vertices = prepareTintedQuad();
        for (int i = 0; i < 4; i++) vertices[i * DefaultVertexFormats.ITEM.getIntegerSize() + 6] = 63 << 16;
        final LitItemTessellator tessellator = new LitItemTessellator();
        final EntityProbe renderer = litItemRenderer(vertices, tessellator);
        final BatchSnowball projectile = new BatchSnowball();
        projectile.actinium$setBatchState(renderer, BatchEligibility.SAFE);
        final long before = DroppedItemInstancer.statInstanced();
        final long immediate = BatchEligibility.immediateParts();
        GLSMLighting.enableLighting();
        GLSMEnable.glDisable(GL11.GL_NORMALIZE);
        GLSMMatrices.setModelViewMatrix(new Matrix4f());
        try {
            renderer.draw(projectile);
            assertEquals(before, DroppedItemInstancer.statInstanced());
            assertEquals(immediate + 1, BatchEligibility.immediateParts());
            GLSMEnable.glEnable(GL11.GL_NORMALIZE);
            tessellator.gtnhlib$setCompiling(true);
            renderer.draw(projectile);
            assertEquals(before, DroppedItemInstancer.statInstanced());
            assertEquals(immediate + 2, BatchEligibility.immediateParts());
            tessellator.gtnhlib$setCompiling(false);
            renderer.draw(projectile);
            assertEquals(before + 1, DroppedItemInstancer.statInstanced());
        } finally {
            GLSMEnable.glDisable(GL11.GL_NORMALIZE);
            GLSMLighting.disableLighting();
        }
    }

    @Test
    void aGroundProjectileLearnsFromTheOriginalDrawAndInstancesTheNextVisit() {
        beginEntityLoop();
        final BatchSnowball projectile = new BatchSnowball();
        final HeldItemProbe items = new HeldItemProbe();
        final ItemStack stack = stack(false);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, -1), genericQuad(-1, -1));
        final EntityProbe renderer = new EntityProbe(() ->
            DroppedItemInstancer.renderHeldItem(items, stack, model, TransformType.GROUND, () -> {
                items.immediateDraws++;
                vanillaDraw();
            }));
        final long before = DroppedItemInstancer.statInstanced();
        GLSMEnable.glEnable(GL12.GL_RESCALE_NORMAL);
        GLSMMatrices.glPushMatrix();
        try {
            GLSMMatrices.glRotatef(25, 0, 1, 0);
            GLSMMatrices.glScalef(0.5F, 0.5F, 0.5F);
            renderer.draw(projectile);
            assertEquals(1, items.immediateDraws);
            assertEquals(before, DroppedItemInstancer.statInstanced());
            assertEquals(BatchEligibility.SAFE, projectile.actinium$batchState(renderer));
            renderer.draw(projectile);
        } finally {
            GLSMMatrices.glPopMatrix();
            GLSMEnable.glDisable(GL12.GL_RESCALE_NORMAL);
        }
        assertEquals(1, items.immediateDraws);
        assertEquals(before + 1, DroppedItemInstancer.statInstanced());
    }

    private void prepareItemScene() {
        beginEntityLoop();
        GLStateManager.recreateDefaultVertexArray();
        routeVertexFormats(true);
        GLSMRasterizer.glViewport(0, 0, WINDOW_WIDTH, WINDOW_HEIGHT);
        GLSMMatrices.glMatrixMode(GL11.GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL11.GL_MODELVIEW);
        GLSMRasterizer.disableCull();
        GLSMLighting.disableLighting();
        GLSMEnable.glDisable(GL11.GL_FOG);
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE1);
        GLSMTextures.disableTexture();
        GLSMTextures.glActiveTexture(GL13.GL_TEXTURE0);
        GLSMBlend.glClearColor(0, 0, 0, 1);
        GLSMDepthStencilAlpha.glClearDepth(1);
        GLSMFramebuffer.glClear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
    }

    private int[] prepareTintedQuad() {
        prepareItemScene();
        final int[] vertices = vertexData(-1);
        for (int vertex = 0; vertex < 4; vertex++) {
            final int base = vertex * DefaultVertexFormats.ITEM.getIntegerSize();
            vertices[base] = Float.floatToRawIntBits(vertex == 0 || vertex == 3 ? 0 : 1);
            vertices[base + 1] = Float.floatToRawIntBits(vertex < 2 ? 0 : 1);
            vertices[base + 2] = Float.floatToRawIntBits(0.5F);
            vertices[base + 6] = 127 << 16;
        }
        return vertices;
    }

    @Test
    void consecutiveProjectilesShareOneDrawWithIndependentPosesAndTints() {
        final int[] vertices = prepareTintedQuad();
        final IBakedModel model = model(new BakedQuad(vertices, 0, EnumFacing.NORTH, null, true,
            DefaultVertexFormats.ITEM), new BakedQuad(vertices, 0, null, null, true, DefaultVertexFormats.ITEM));
        final HeldItemProbe items = new HeldItemProbe();
        final ItemStack stack = stack(false);
        final EntityProbe renderer = new EntityProbe(() ->
            items.draw(stack, model, TransformType.GROUND));
        final long draws = GLSMDraws.drawCalls;
        final long instances = ModelPartBatcher.INSTANCE.statInstancedInstances();
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(-0.5F, 0, 0).scale(0.5F));
        final BatchSnowball first = new BatchSnowball();
        final BatchSnowball second = new BatchSnowball();
        first.actinium$setBatchState(renderer, BatchEligibility.SAFE);
        second.actinium$setBatchState(renderer, BatchEligibility.SAFE);
        renderer.draw(first);
        items.colors = OTHER_COLORS;
        GLSMMatrices.setModelViewMatrix(new Matrix4f().translation(0.5F, 0, 0).scale(0.5F));
        renderer.draw(second);
        assertEquals(0, items.immediateDraws);
        assertEquals(draws, GLSMDraws.drawCalls);
        ModelPartBatcher.INSTANCE.flush();
        assertEquals(draws + 1, GLSMDraws.drawCalls);
        assertEquals(instances + 2, ModelPartBatcher.INSTANCE.statInstancedInstances());
        assertTintAt(WINDOW_WIDTH / 4, TINT);
        assertTintAt(3 * WINDOW_WIDTH / 4, OTHER_TINT);
    }

    private static ByteBuffer pixelAt(int x) {
        return pixelAt(x, WINDOW_HEIGHT / 2);
    }

    private static ByteBuffer pixelAt(int x, int y) {
        final ByteBuffer pixel = BufferUtils.createByteBuffer(4);
        GLSMFramebuffer.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
        return pixel;
    }

    private static void assertTintAt(int x, int tint) {
        final ByteBuffer pixel = pixelAt(x);
        for (int channel = 0; channel < 3; channel++) {
            assertEquals((tint >>> (16 - channel * 8)) & 255, Byte.toUnsignedInt(pixel.get(channel)), 2);
        }
    }

    @Test
    void layersInheritOnlyTheActiveEntityModelDraw() {
        beginEntityLoop();
        final BatchArmorStand entity = new BatchArmorStand();
        final HeldItemProbe items = new HeldItemProbe();
        final ItemStack stack = stack(false);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, -1), genericQuad(-1, -1));
        final List<TransformType> transforms = List.of(TransformType.GROUND, TransformType.NONE,
            TransformType.FIXED, TransformType.HEAD);
        final EntityProbe layer = new EntityProbe(() -> {
            for (TransformType transform : transforms) items.draw(stack, model, transform);
        });
        final long before = DroppedItemInstancer.statInstanced();
        final EntityProbe renderer = new EntityProbe(() ->
            TesrBrackets.renderLayer(layer, entity, 0, 0, 0, 0, 0, 0, 1));
        entity.actinium$setBatchState(renderer, BatchEligibility.SAFE);
        renderer.draw(entity);
        assertEquals(0, items.immediateDraws);
        assertEquals(before + transforms.size(), DroppedItemInstancer.statInstanced());
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        try {
            for (TransformType transform : transforms) items.expectImmediate(stack, model, transform);
        } finally {
            BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        }
    }

    @Test
    void nestedRenderersAndCustomItemDrawsCannotBorrowTheEntityScope() {
        beginEntityLoop();
        final BatchSnowball entity = new BatchSnowball();
        final HeldItemProbe items = new HeldItemProbe();
        final ItemStack stack = stack(false);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, -1), genericQuad(-1, -1));
        final EntityProbe nested = new EntityProbe(
            () -> items.expectImmediate(stack, model, TransformType.GROUND));
        final EntityProbe renderer = new EntityProbe(() -> {
            nested.draw(entity);
            EntityRenderCalls.renderEntity(nested, entity, 0, 0, 0, 0, 0, true);
            EntityRenderCalls.renderEffects(nested, entity, 0, 0, 0, 0, 0, false);
            TesrBatchRenderer.INSTANCE.beginScope();
            try {
                items.expectImmediate(stack, model, TransformType.FIXED);
            } finally {
                TesrBatchRenderer.INSTANCE.endScope();
            }
            items.expectImmediate(stack, model, TransformType.GUI);
            items.expectImmediate(stack, model, TransformType.FIRST_PERSON_RIGHT_HAND);
            ItemPackRendering.withPerspective(TransformType.FIRST_PERSON_LEFT_HAND, EnumHandSide.LEFT, () ->
                ItemPackRendering.withPerspective(TransformType.GROUND, EnumHandSide.RIGHT, () ->
                    items.expectImmediate(stack, model, TransformType.GROUND)));
            RenderingState.setRenderingGuiItem(true);
            try {
                items.expectImmediate(stack, model, TransformType.GROUND);
            } finally {
                RenderingState.setRenderingGuiItem(false);
            }
            final IllegalStateException failure = new IllegalStateException("custom renderer failed");
            assertSame(failure, assertThrows(IllegalStateException.class, () ->
                DroppedItemInstancer.renderHeldItem(items, new ItemStack(new DrawableItem()), model, TransformType.GROUND, () -> {
                    items.expectImmediate(stack, model, TransformType.GROUND);
                    throw failure;
                })));
            assertFalse(DroppedItemInstancer.inItemScope());
            items.draw(stack, model, TransformType.GROUND);
        });
        final long before = DroppedItemInstancer.statInstanced();
        entity.actinium$setBatchState(renderer, BatchEligibility.SAFE);
        assertEquals(BatchEligibility.UNKNOWN, entity.actinium$batchState(nested));
        renderer.draw(entity);
        assertEquals(before + 1, DroppedItemInstancer.statInstanced());
    }

    @Test
    void groundGlintFollowsPackReloadEvenWithDroppedGlintDisabled(@TempDir Path root) throws IOException {
        beginEntityLoop();
        ActiniumRuntime.options().quality.glintWorld = false;
        final ItemStack stack = stack(true);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, -1), genericQuad(-1, -1));
        final HeldItemProbe items = new HeldItemProbe();
        final EntityProbe renderer = new EntityProbe(() ->
            items.draw(stack, model, TransformType.GROUND));
        final BatchSnowball entity = new BatchSnowball();
        entity.actinium$setBatchState(renderer, BatchEligibility.SAFE);
        final long base = DroppedItemInstancer.statInstanced();
        final long glint = DroppedItemInstancer.statGlintInstanced();
        final Path texture = root.resolve("assets/minecraft").resolve(ItemGlint.texture().getPath());
        Files.createDirectories(texture.getParent());
        final BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
        final FolderResourcePack pack = new FolderResourcePack(root.toFile());
        try {
            ImageIO.write(image, "png", texture.toFile());
            resources.reloadResources(List.of(pack));
            renderer.draw(entity);
            assertEquals(1, items.immediateDraws);
            assertEquals(base, DroppedItemInstancer.statInstanced());
            assertEquals(glint, DroppedItemInstancer.statGlintInstanced());

            image.setRGB(0, 0, 0xFFFFFFFF);
            ImageIO.write(image, "png", texture.toFile());
            resources.reloadResources(List.of(pack));
            renderer.draw(entity);
            assertEquals(1, items.immediateDraws);
            assertEquals(base + 1, DroppedItemInstancer.statInstanced());
            assertEquals(glint + 2, DroppedItemInstancer.statGlintInstanced());
        } finally {
            resources.reloadResources(List.of());
        }
    }

    @Test
    void entityItemsKeepTheOriginalDrawForReplacedTexturesDepthAndUnsafeGlint() {
        beginEntityLoop();
        final HeldItemProbe items = new HeldItemProbe();
        final ItemStack stack = stack(false);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, -1), genericQuad(-1, -1));
        final EntityProbe renderer = new EntityProbe(() -> {
            ModelPartBatcher.onTextureBind(new ResourceLocation("test", "custom"), entityAtlas);
            items.expectImmediate(stack, model, TransformType.GROUND);
            ModelPartBatcher.onTextureBind(TextureMap.LOCATION_BLOCKS_TEXTURE, entityAtlas);
            GLSMCurrentAttribs.glColor4f(0.5F, 1, 1, 1);
            items.expectImmediate(stack, model, TransformType.GROUND);
            GLSMCurrentAttribs.glColor4f(1, 1, 1, 1);
            GLSMBlend.disableBlend();
            items.expectImmediate(stack(true), model, TransformType.GROUND);
            GLSMBlend.enableBlend();
            GLSMMatrices.glPushMatrix();
            try {
                GLSMMatrices.glScalef(1, 2, 1);
                items.expectImmediate(stack, model, TransformType.NONE);
            } finally {
                GLSMMatrices.glPopMatrix();
            }
            GLSMDepthStencilAlpha.glDepthMask(false);
            try {
                items.expectImmediate(stack, model, TransformType.HEAD);
            } finally {
                GLSMDepthStencilAlpha.glDepthMask(true);
            }
            ActiniumRuntime.options().quality.glintWorld = false;
            GLSMEnable.glEnable(GL11.GL_STENCIL_TEST);
            GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_EQUAL, 1, -1);
            try {
                final int calls = items.immediateDraws;
                DroppedItemInstancer.renderHeldItem(items, stack(true), model, TransformType.GROUND, () -> {
                    assertTrue(DroppedItemInstancer.shouldRenderEffect());
                    items.immediateDraws++;
                });
                assertEquals(calls + 1, items.immediateDraws);
            } finally {
                GLSMDepthStencilAlpha.glStencilFunc(GL11.GL_ALWAYS, 0, -1);
                GLSMEnable.glDisable(GL11.GL_STENCIL_TEST);
            }
        });
        final BatchSnowball entity = new BatchSnowball();
        entity.actinium$setBatchState(renderer, BatchEligibility.SAFE);
        renderer.draw(entity);
    }

    @Test
    void drawableAndInactiveBatchLeaveExactlyOneDrawToTheRedirect() {
        DroppedItemInstancer.exitScope();
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, -1), genericQuad(-1, -1));
        final HeldItemProbe renderer = new HeldItemProbe();
        final long baseBefore = DroppedItemInstancer.statInstanced();
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        try {
            final ItemStack drawable = new ItemStack(new DrawableItem());
            renderer.draw(drawable, model, TransformType.THIRD_PERSON_RIGHT_HAND);
            assertEquals(1, renderer.immediateDraws);
            assertEquals(baseBefore, DroppedItemInstancer.statInstanced());
            renderer.draw(drawable, model, TransformType.FIRST_PERSON_LEFT_HAND);
            assertEquals(2, renderer.immediateDraws);
            ModelPartBatcher.INSTANCE.clear();
            renderer.draw(stack(false), model, TransformType.THIRD_PERSON_RIGHT_HAND);
            assertEquals(3, renderer.immediateDraws);
            assertEquals(baseBefore, DroppedItemInstancer.statInstanced());
        } finally {
            BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        }
    }

    @Test
    void failedFallbackReportsTheDrawOnceAndPropagatesTheOriginalException() {
        DroppedItemInstancer.exitScope();
        final HeldItemProbe renderer = new HeldItemProbe();
        final ItemStack stack = stack(false);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, -1), genericQuad(-1, -1));
        final IllegalStateException failure = new IllegalStateException("redirect failed after drawing");
        BatchEligibility.begin(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls);
        try {
            final IllegalStateException thrown = assertThrows(IllegalStateException.class, () ->
                DroppedItemInstancer.renderHeldItem(renderer, stack, model, TransformType.THIRD_PERSON_LEFT_HAND, () -> {
                    assertTrue(DroppedItemInstancer.inItemScope());
                    renderer.immediateDraws++;
                    vanillaDraw();
                    throw failure;
                }));
            assertSame(failure, thrown);
            assertEquals(1, renderer.immediateDraws);
            assertFalse(DroppedItemInstancer.inItemScope());
        } finally {
            assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls));
        }
    }

    @Test
    void heldItemFallbackAccountsForTheRedirectedDrawBeforeBatchingTheNextFrame() {
        DroppedItemInstancer.exitScope();
        final ItemStack stack = stack(false);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, -1), genericQuad(-1, -1));
        final HeldItemProbe renderer = new HeldItemProbe();
        final long baseBefore = DroppedItemInstancer.statInstanced();
        BatchEligibility.begin(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls);
        DroppedItemInstancer.renderHeldItem(renderer, stack, model, TransformType.THIRD_PERSON_RIGHT_HAND, () -> {
            renderer.immediateDraws++;
            vanillaDraw();
        });
        assertEquals(1, renderer.immediateDraws);
        assertEquals(baseBefore, DroppedItemInstancer.statInstanced());
        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls));
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        renderer.draw(stack, model, TransformType.THIRD_PERSON_RIGHT_HAND);
        assertEquals(1, renderer.immediateDraws);
        assertEquals(baseBefore + 1, DroppedItemInstancer.statInstanced());
        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls));
    }

    @Test
    void aFallbackFramePromotesTheRendererToSafeAndTheNextFrameIsInstanced() {
        ForgeModContainer.allowEmissiveItems = true;
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, 0xFFFFFFFF), genericQuad(-1, 0xFFFFFFFF));

        final long observationDraws = GLSMDraws.drawCalls;
        assertFalse(BatchEligibility.begin(BatchEligibility.UNKNOWN, observationDraws),
            "an unknown renderer starts unbatched");
        final long part = DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(false), model, DroppedItemInstancingGLTest::vanillaDraw);
        assertEquals(observationDraws, part, "a draw left to vanilla reports the count it starts from");
        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls),
            "the fallback draw is what promotes the renderer");

        assertTrue(BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls));
        assertEquals(DroppedItemInstancer.SKIP, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(false), model, DroppedItemInstancingGLTest::vanillaDraw),
            "a trusted renderer has its item instanced");
        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls));
    }

    @Test
    void aStableAndAnUnstableModelAreBothAccountedInTheObservationFrame() {
        final IBakedModel stable = model(quad(EnumFacing.NORTH, -1, 0xFFFFFFFF), genericQuad(-1, 0xFFFFFFFF));
        final IBakedModel unstable = new UnstableModel();

        BatchEligibility.begin(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls);
        assertEquals(GLSMDraws.drawCalls, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(false), stable, DroppedItemInstancingGLTest::vanillaDraw));
        assertEquals(GLSMDraws.drawCalls, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(false), unstable, DroppedItemInstancingGLTest::vanillaDraw),
            "the model outside the stable set stays vanilla in the observation frame too");

        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls),
            "both draws of the frame have to be expected, or the second one reads as a foreign draw");
    }

    @Test
    void anEmissiveDroppedItemKeepsTheSharedRendererEligible() {
        ForgeModContainer.allowEmissiveItems = true;
        final BakedQuad unlit = new BakedQuad(vertexData(-1), -1, EnumFacing.NORTH, null, false,
            DefaultVertexFormats.ITEM);
        final IBakedModel emissive = model(unlit, genericQuad(-1, -1));
        final long refused = DroppedItemInstancer.statBail(DroppedItemInstancer.BailReason.EMISSIVE);
        final long drawsBefore = GLSMDraws.drawCalls;
        BatchEligibility.begin(BatchEligibility.SAFE, drawsBefore);
        assertEquals(drawsBefore, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(false), emissive,
            DroppedItemInstancingGLTest::vanillaDraw));
        assertEquals(drawsBefore + 1, GLSMDraws.drawCalls);
        assertEquals(refused + 1, DroppedItemInstancer.statBail(DroppedItemInstancer.BailReason.EMISSIVE));
        final byte observed = BatchEligibility.end(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        assertEquals(BatchEligibility.SAFE, observed);

        BatchEligibility.begin(observed, GLSMDraws.drawCalls);
        final IBakedModel ordinary = model(quad(EnumFacing.NORTH, -1, -1), genericQuad(-1, -1));
        assertEquals(DroppedItemInstancer.SKIP, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(false),
            ordinary, DroppedItemInstancingGLTest::vanillaDraw));
        assertEquals(BatchEligibility.SAFE, BatchEligibility.end(observed, GLSMDraws.drawCalls));
    }

    @Test
    void aStateTheBatchCannotReproduceStaysVanilla() {
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, 0xFFFFFFFF), genericQuad(-1, 0xFFFFFFFF));
        final long refused = DroppedItemInstancer.statBail(DroppedItemInstancer.BailReason.MATERIAL);
        GLSMBlend.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);

        assertEquals(GLSMDraws.drawCalls, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(false), model, DroppedItemInstancingGLTest::vanillaDraw),
            "a blend the batch has no material for leaves the item to the vanilla draw");
        assertEquals(refused + 1, DroppedItemInstancer.statBail(DroppedItemInstancer.BailReason.MATERIAL));
    }

    @Test
    void theQueuedInstanceIsUnderTheCentringTheVanillaDrawUses() {
        BatchEligibility.begin(BatchEligibility.SAFE, GLSMDraws.drawCalls);
        final IBakedModel model = model(quad(EnumFacing.NORTH, -1, 0xFFFFFFFF), genericQuad(-1, 0xFFFFFFFF));
        final Matrix4f before = new Matrix4f(GLSMMatrices.getModelViewMatrix());

        assertEquals(DroppedItemInstancer.SKIP, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(false), model, DroppedItemInstancingGLTest::vanillaDraw));

        assertEquals(GL11.GL_MODELVIEW, GLSMMatrices.getMatrixMode().getMode(), "the matrix mode is restored");
        assertTrue(before.equals(GLSMMatrices.getModelViewMatrix(), 0.0F),
            "the push, the centring translation and the pop leave the modelview stack balanced");
    }

    @Test
    void theGlintInstanceColorKeepsTheChannelsOfTheVanillaGlintColor() {
        final int vanilla = -8372020;
        final int instance = DroppedItemInstancer.glintColor();

        assertEquals((vanilla >>> 16) & 0xFF, instance & 0xFF, "red");
        assertEquals((vanilla >>> 8) & 0xFF, (instance >>> 8) & 0xFF, "green");
        assertEquals(vanilla & 0xFF, (instance >>> 16) & 0xFF, "blue");
        assertEquals((vanilla >>> 24) & 0xFF, (instance >>> 24) & 0xFF, "alpha");
    }

    private static ItemQuadWriter writer(ItemColors colors) {
        return (buffer, quads, color, stack) -> {
            final int[] resolved = FastLitItemDisplayListCache.getQuadColors(colors, quads, color, stack);
            for (int i = 0; i < quads.size(); i++) {
                LightUtil.renderQuadColor(buffer, quads.get(i), resolved[i]);
            }
        };
    }

    private static final class DrawableItem extends Item implements CustomHeldItemRenderer {}

    /** Vanilla owns the copy count, bob, rotation and Forge GROUND perspective. */
    private static final class WoolRenderer extends RenderEntityItem {

        WoolRenderer(IBakedModel model) {
            super(null, new WoolItemRenderer(model));
        }

        @Override
        protected boolean bindEntityTexture(EntityItem entity) {
            Minecraft.getMinecraft().getTextureManager().bindTexture(ATLAS);
            return false; // The fixture atlas already uses nearest filtering and has no mip levels.
        }

        @SuppressWarnings("unchecked")
        void draw(BatchItem item, float x) {
            item.setPosition(x, -0.35, 0);
            final Render<Entity> renderer = (Render<Entity>) (Render<?>) this;
            ItemPackRendering.withPerspective(TransformType.GROUND, EnumHandSide.RIGHT,
                () -> EntityRenderCalls.renderEntity(renderer, item, x, item.posY, 0, 0, 0, false));
            GLSMBlend.disableBlend();
            GLSMEnable.glDisable(GL12.GL_RESCALE_NORMAL);
        }
    }

    /** The fixture has no Minecraft mixins. Bridge the vanilla matrix and ITEM writer into the live draw router. */
    private static final class WoolItemRenderer extends RenderItem {
        private final FloatBuffer pose = BufferUtils.createFloatBuffer(16);
        private final LitItemTessellator tessellator = new LitItemTessellator();

        WoolItemRenderer(IBakedModel model) {
            super(Minecraft.getMinecraft().getTextureManager(), new ModelManager(null) {
                @Override public IBakedModel getModel(ModelResourceLocation location) { return model; }
            }, COLORS);
        }

        @Override
        public void renderItem(ItemStack stack, IBakedModel model) {
            assertEquals(PerspectiveMapWrapper.class, model.getClass());
            assertTrue(model.isGui3d());
            GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, pose);
            GLSMMatrices.glPushMatrix();
            try {
                GLSMMatrices.setModelViewMatrix(new Matrix4f().set(pose));
                GLSMEnable.glEnable(GL12.GL_RESCALE_NORMAL);
                GLSMBlend.enableBlend();
                GLSMBlend.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
                DroppedItemInstancer.renderItemPart(this::renderQuads, itemColors, stack, model, () -> {
                    GLSMMatrices.glTranslatef(-0.5F, -0.5F, -0.5F);
                    final LitBuffer buffer = tessellator.buffer;
                    buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
                    for (EnumFacing face : EnumFacing.values()) {
                        renderQuads(buffer, model.getQuads(null, face, 0), -1, stack);
                    }
                    renderQuads(buffer, model.getQuads(null, null, 0), -1, stack);
                    DroppedItemInstancer.drawLitItem(tessellator, stack, model);
                });
            } finally {
                GLSMMatrices.glPopMatrix();
            }
        }
    }

    /** The GL fixture runs without the mixins that expose the live vanilla builder to the draw router. */
    private static final class LitItemTessellator extends Tessellator implements ITessellatorInstance {
        final LitBuffer buffer = new LitBuffer();
        ItemQuadWriter writer = QUADS;
        boolean compiling;

        LitItemTessellator() { super(256); }
        @Override public BufferBuilder getBuffer() { return buffer; }
        @Override public void draw() { assertTrue(TessellatorDrawRouter.draw(buffer, buffer)); }
        @Override public void discard() { buffer.angelica$reset(); }
        @Override public boolean gtnhlib$isCompiling() { return compiling; }
        @Override public void gtnhlib$setCompiling(boolean enabled) { compiling = enabled; }
    }

    private static final class LitBuffer extends BufferBuilder implements ITessellatorData {
        private final SharedVertexLayout.PackedVertices packed = new SharedVertexLayout.PackedVertices();
        private boolean drawing;

        LitBuffer() { super(256); }
        @Override public void begin(int mode, VertexFormat format) {
            super.begin(mode, format);
            drawing = true;
        }
        @Override public boolean isDrawing() { return drawing; }
        @Override public void setDrawing(boolean active) { drawing = active; }
        @Override public int[] getRawBuffer() { return packed.owned(getByteBuffer(), getVertexFormat(), getVertexCount()); }
        @Override public int[] getBorrowedRawBuffer() { return packed.borrowed(getByteBuffer(), getVertexFormat(), getVertexCount()); }
        @Override public int getRawBufferIndex() { return getVertexCount() * SharedVertexLayout.VERTEX_INTS; }
        @Override public int getRawBufferSize() { return packed.ownedSize(); }
        @Override public void setRawBufferSize(int size) { throw new AssertionError("Unexpected resize of the packed item"); }
        @Override public void setRawBuffer(int[] buffer) { packed.setOwned(buffer); }
        @Override public boolean hasTexture() { return true; }
        @Override public boolean hasColor() { return true; }
        @Override public boolean hasNormals() { return true; }
        @Override public boolean hasBrightness() { return false; }
        @Override public void angelica$reset() {
            finishDrawing();
            reset();
            packed.reset();
        }
    }

    /** Replaces the entity fields normally installed by the production Mixin. */
    private static final class EntityVerdict {
        private Render<?> renderer;
        private byte state;

        byte get(Render<?> current) {
            return renderer == current ? state : BatchEligibility.UNKNOWN;
        }

        void set(Render<?> current, byte next) {
            renderer = current;
            state = next;
        }
    }

    private static final class BatchSnowball extends EntitySnowball implements EntityBatchEligibilityAccess {
        private final EntityVerdict verdict = new EntityVerdict();

        BatchSnowball() {
            super(null);
        }

        @Override
        public byte actinium$batchState(Render<?> renderer) {
            return verdict.get(renderer);
        }

        @Override
        public void actinium$setBatchState(Render<?> renderer, byte state) {
            verdict.set(renderer, state);
        }
    }

    private static final class BatchArmorStand extends EntityArmorStand implements EntityBatchEligibilityAccess {
        private final EntityVerdict verdict = new EntityVerdict();

        BatchArmorStand() {
            super(null);
        }

        @Override
        public byte actinium$batchState(Render<?> renderer) {
            return verdict.get(renderer);
        }

        @Override
        public void actinium$setBatchState(Render<?> renderer, byte state) {
            verdict.set(renderer, state);
        }
    }

    private static final class BatchItem extends EntityItem implements EntityBatchEligibilityAccess {
        private final EntityVerdict verdict = new EntityVerdict();

        BatchItem() {
            super(null, 0, -0.35, 0, new ItemStack(Blocks.WOOL));
            hoverStart = 0;
        }

        @Override
        public byte actinium$batchState(Render<?> renderer) {
            return verdict.get(renderer);
        }

        @Override
        public void actinium$setBatchState(Render<?> renderer, byte state) {
            verdict.set(renderer, state);
        }
    }

    private static final class EntityProbe extends Render<Entity> implements LayerRenderer<EntityLivingBase> {
        private final Runnable render;

        EntityProbe(Runnable render) {
            super(null);
            this.render = render;
        }

        void draw(Entity entity) {
            EntityRenderCalls.renderEntity(this, entity, 0, 0, 0, 0, 0, false);
        }

        @Override protected ResourceLocation getEntityTexture(Entity entity) { return ATLAS; }
        @Override public boolean shouldCombineTextures() { return false; }

        @Override
        public void doRender(Entity entity, double x, double y, double z, float yaw, float ticks) {
            render.run();
        }

        @Override
        public void doRenderShadowAndFire(Entity entity, double x, double y, double z, float yaw, float ticks) {
            render.run();
        }

        @Override
        public void doRenderLayer(EntityLivingBase entity, float limb, float amount, float ticks, float age,
                                  float yaw, float pitch, float scale) {
            render.run();
        }
    }

    private static final class HeldItemProbe implements ItemRenderCalls {
        private int immediateDraws;
        private ItemColors colors = COLORS;

        void expectImmediate(ItemStack stack, IBakedModel model, TransformType transform) {
            final long before = DroppedItemInstancer.statInstanced();
            final int calls = immediateDraws;
            draw(stack, model, transform);
            assertEquals(calls + 1, immediateDraws, transform.name());
            assertEquals(before, DroppedItemInstancer.statInstanced(), transform.name());
        }

        void draw(ItemStack stack, IBakedModel model, TransformType transform) {
            DroppedItemInstancer.renderHeldItem(this, stack, model, transform, () -> {
                assertTrue(DroppedItemInstancer.inItemScope());
                immediateDraws++;
            });
        }

        @Override
        public void actinium$renderQuads(BufferBuilder buffer, List<BakedQuad> quads, int color, ItemStack stack) {
            QUADS.renderQuads(buffer, quads, color, stack);
        }

        @Override
        public ItemColors actinium$itemColors() {
            return colors;
        }
    }

    /** The draw the vanilla renderer would have made for one item. */
    private static void vanillaDraw() {
        GLSMDraws.glDrawArrays(GL11.GL_QUADS, 0, 0);
    }

    /** A model whose class carries no stability guarantee. */
    private static final class UnstableModel implements IBakedModel {
        @Override
        public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
            return Collections.emptyList();
        }

        @Override
        public boolean isAmbientOcclusion() {
            return false;
        }

        @Override
        public boolean isGui3d() {
            return true;
        }

        @Override
        public boolean isBuiltInRenderer() {
            return false;
        }

        @Override
        public TextureAtlasSprite getParticleTexture() {
            return null;
        }

        @Override
        public ItemOverrideList getOverrides() {
            return ItemOverrideList.NONE;
        }
    }

    private static IBakedModel model(BakedQuad faceQuad, BakedQuad generalQuad) {
        final Map<EnumFacing, List<BakedQuad>> faces = new Object2ObjectOpenHashMap<>();
        for (EnumFacing facing : EnumFacing.values()) {
            faces.put(facing, facing == EnumFacing.NORTH ? Collections.singletonList(faceQuad) : Collections.emptyList());
        }
        final List<BakedQuad> general = new ArrayList<>();
        general.add(generalQuad);
        return new SimpleBakedModel(general, faces, false, true, null, ItemCameraTransforms.DEFAULT,
            ItemOverrideList.NONE);
    }

    private static ItemStack stack(boolean enchanted) {
        final ItemStack stack = new ItemStack(new Item(), 1);
        if (enchanted) {
            stack.addEnchantment(Enchantments.SHARPNESS, 1);
        }
        return stack;
    }

    private static BakedQuad quad(EnumFacing facing, int tintIndex, int color) {
        return new BakedQuad(vertexData(color), tintIndex, facing, null, true, DefaultVertexFormats.ITEM);
    }

    private static BakedQuad genericQuad(int tintIndex, int color) {
        return new BakedQuad(vertexData(color), tintIndex, null, null, true, DefaultVertexFormats.ITEM);
    }

    /** One {@code ITEM} quad: 28 bytes, position, colour, texture coordinate and normal. */
    private static int[] vertexData(int color) {
        final int stride = DefaultVertexFormats.ITEM.getIntegerSize();
        final int[] data = new int[stride * 4];
        for (int vertex = 0; vertex < 4; vertex++) {
            final int at = vertex * stride;
            data[at] = Float.floatToRawIntBits(vertex);
            data[at + 1] = Float.floatToRawIntBits(vertex * 0.5F);
            data[at + 2] = Float.floatToRawIntBits(-vertex);
            data[at + 3] = color;
            data[at + 4] = Float.floatToRawIntBits(vertex * 0.25F);
            data[at + 5] = Float.floatToRawIntBits(0.75F);
            data[at + 6] = 0x00010000;
        }
        return data;
    }
}
