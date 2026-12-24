package com.gtnewhorizons.angelica.rendering.items;

import com.dhj.actinium.render.FastLitItemDisplayListCache;
import com.dhj.actinium.render.ItemVertexAlphaOverrides;
import com.dhj.actinium.runtime.ActiniumRuntime;
import com.google.common.collect.ImmutableMap;
import com.gtnewhorizons.angelica.glsm.GLSMDraws;
import com.gtnewhorizons.angelica.rendering.tesr.BatchEligibility;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.model.PerspectiveMapWrapper;
import net.minecraftforge.client.model.pipeline.LightUtil;
import net.minecraftforge.common.ForgeModContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies which item draws require vanilla rendering and how they are counted. */
class DroppedItemBailTest {

    private static final AtomicReference<Float> ALPHA = new AtomicReference<>(1.0F);
    private static final ItemColors COLORS = new ItemColors() {
        @Override
        public int colorMultiplier(ItemStack stack, int tintIndex) {
            return 0xFF00FF00;
        }
    };
    /** The vanilla quad loop, so a capture through this stub writes the same vertices. */
    private static final ItemQuadWriter QUADS = (buffer, quads, color, stack) -> {
        final int[] colors = FastLitItemDisplayListCache.getQuadColors(COLORS, quads, color, stack);
        for (int i = 0; i < quads.size(); i++) {
            LightUtil.renderQuadColor(buffer, quads.get(i), colors[i]);
        }
    };

    private boolean savedEmissive;
    private boolean savedGlintWorld;

    @BeforeAll
    static void bootstrapRegistries() {
        if (Launch.blackboard == null) Launch.blackboard = new Object2ObjectOpenHashMap<>();
        Launch.blackboard.putIfAbsent("forgeLaunchArgs", new Object2ObjectOpenHashMap<String, String>());
        Launch.blackboard.putIfAbsent("fml.deobfuscatedEnvironment", false);
        if (Launch.classLoader == null) Launch.classLoader = new LaunchClassLoader(new URL[0]);
        Bootstrap.register();
    }

    @BeforeEach
    void enterDroppedItemScope() {
        ALPHA.set(1.0F);
        this.savedEmissive = ForgeModContainer.allowEmissiveItems;
        this.savedGlintWorld = ActiniumRuntime.options().quality.glintWorld;
        ForgeModContainer.allowEmissiveItems = false;
        ActiniumRuntime.options().quality.glintWorld = true;
        DroppedItemInstancer.enterScope();
    }

    @AfterEach
    void leaveDroppedItemScope() {
        DroppedItemInstancer.exitScope();
        DroppedItemInstancer.clear();
        ItemVertexAlphaOverrides.clear();
        ALPHA.set(1.0F);
        ForgeModContainer.allowEmissiveItems = this.savedEmissive;
        ActiniumRuntime.options().quality.glintWorld = this.savedGlintWorld;
    }

    @Test
    void disablingWorldGlintSuppressesTheDroppedItemEffect() {
        ActiniumRuntime.options().quality.glintWorld = false;
        assertFalse(DroppedItemInstancer.shouldRenderEffect(),
            "the vanilla renderEffect path must be skipped for a dropped item while world glint is off");

        ActiniumRuntime.options().quality.glintWorld = true;
        assertTrue(DroppedItemInstancer.shouldRenderEffect(), "enabling world glint restores the dropped item effect");
    }

    @Test
    void disablingWorldGlintDoesNotSuppressHeldOrInventoryEffects() {
        ActiniumRuntime.options().quality.glintWorld = false;
        DroppedItemInstancer.exitScope();

        assertTrue(DroppedItemInstancer.shouldRenderEffect(),
            "held and inventory rendering is outside the dropped item scope and keeps its own behavior");
    }

    @Test
    void anItemOutsideTheDroppedItemScopeStaysVanilla() {
        DroppedItemInstancer.exitScope();

        assertEquals(DroppedItemInstancer.BailReason.SCOPE, DroppedItemInstancer.check(stack(), model()));
    }

    @Test
    void inventoryAndNestedHeldDrawsSkipTheDroppedPackProbe() {
        final CountingQuads quads = new CountingQuads();
        final ItemStack stack = stack();
        final long checks = DroppedItemInstancer.statPackChecks();
        final long immediate = BatchEligibility.immediateParts();
        DroppedItemInstancer.exitScope();
        assertEquals(DroppedItemInstancer.RUN,
            DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack, quads.model, () -> {}));
        DroppedItemInstancer.enterScope();
        DroppedItemInstancer.renderHeldItem(null, stack, quads.model, ItemCameraTransforms.TransformType.GUI, () -> {
            assertEquals(DroppedItemInstancer.BailReason.SCOPE, DroppedItemInstancer.check(stack, quads.model));
            assertEquals(DroppedItemInstancer.RUN,
                DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack, quads.model, () -> {}));
        });
        assertEquals(checks, DroppedItemInstancer.statPackChecks());
        assertEquals(immediate, BatchEligibility.immediateParts());
        assertEquals(0, quads.faces.getCalls());
    }

    @Test
    void nestedScopeCleanupPreservesTheOuterFallback() {
        final IBakedModel model = model();
        final long checks = DroppedItemInstancer.statPackChecks();
        final long immediate = BatchEligibility.immediateParts();
        assertEquals(GLSMDraws.drawCalls, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(), model, () -> {
            DroppedItemInstancer.enterScope();
            try {
                assertEquals(DroppedItemInstancer.RUN,
                    DroppedItemInstancer.renderItemPart(QUADS, COLORS, ItemStack.EMPTY, null, () -> {}));
            } finally {
                DroppedItemInstancer.exitScope();
            }
        }));
        assertEquals(immediate + 1, BatchEligibility.immediateParts());
        assertEquals(checks + 1, DroppedItemInstancer.statPackChecks());
    }

    @Test
    void nestedFallbackCannotHideAFollowingForeignDraw() {
        final long before = GLSMDraws.drawCalls;
        final IBakedModel model = model();
        BatchEligibility.begin(BatchEligibility.UNKNOWN, before);
        try {
            assertEquals(before, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(), model, () ->
                assertEquals(before, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(), model,
                    () -> GLSMDraws.drawCalls++))));
            GLSMDraws.drawCalls++;
            assertEquals(BatchEligibility.DENIED, BatchEligibility.end(BatchEligibility.UNKNOWN, GLSMDraws.drawCalls));
        } finally {
            GLSMDraws.drawCalls = before;
            BatchEligibility.reset();
        }
    }

    @Test
    void anEmptyStackStaysVanilla() {
        assertEquals(DroppedItemInstancer.BailReason.STACK, DroppedItemInstancer.check(ItemStack.EMPTY, model()));
        assertEquals(DroppedItemInstancer.BailReason.STACK, DroppedItemInstancer.check(null, model()));
    }

    @Test
    void aBuiltInRendererStaysVanilla() {
        final IBakedModel builtIn = new TestModel() {
            @Override
            public boolean isBuiltInRenderer() {
                return true;
            }
        };

        assertEquals(DroppedItemInstancer.BailReason.MODEL, DroppedItemInstancer.check(stack(), builtIn));
    }

    @Test
    void forgeLightingOnlyRejectsModelsWithSpecialLighting() {
        ForgeModContainer.allowEmissiveItems = true;
        assertNull(DroppedItemInstancer.check(stack(), model()));

        final BakedQuad lit = quad(DefaultVertexFormats.BLOCK);
        final IBakedModel mixed = new SimpleBakedModel(List.of(quad(DefaultVertexFormats.ITEM)), faces(lit),
            false, true, null, ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);
        assertEquals(DroppedItemInstancer.BailReason.EMISSIVE, DroppedItemInstancer.check(stack(), mixed));
        ForgeModContainer.allowEmissiveItems = false;
        assertEquals(DroppedItemInstancer.BailReason.FORMAT, DroppedItemInstancer.check(stack(), mixed));
    }

    @Test
    void nonDiffuseGeneralQuadFollowsTheLiveForgeSettingAndResourceReload() {
        final BakedQuad diffuse = quad(DefaultVertexFormats.ITEM);
        final BakedQuad unlit = new BakedQuad(diffuse.getVertexData(), diffuse.getTintIndex(), EnumFacing.NORTH,
            null, false, DefaultVertexFormats.ITEM);
        final List<BakedQuad> general = new ArrayList<>(List.of(diffuse, unlit));
        final IBakedModel mixed = new SimpleBakedModel(general, faces(diffuse), false, true, null,
            ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);

        assertNull(DroppedItemInstancer.check(stack(), mixed));
        ForgeModContainer.allowEmissiveItems = true;
        assertEquals(DroppedItemInstancer.BailReason.EMISSIVE, DroppedItemInstancer.check(stack(), mixed));
        general.remove(unlit);
        DroppedItemInstancer.clear();
        assertNull(DroppedItemInstancer.check(stack(), mixed));
    }

    @Test
    void aScaledVertexAlphaStaysVanilla() {
        ItemVertexAlphaOverrides.register(ALPHA::get);
        ALPHA.set(0.5F);

        assertEquals(DroppedItemInstancer.BailReason.ALPHA_OVERRIDE, DroppedItemInstancer.check(stack(), model()));
    }

    @Test
    void aModelOutsideTheStableSetStaysVanilla() {
        assertEquals(DroppedItemInstancer.BailReason.STABLE, DroppedItemInstancer.check(stack(), new TestModel()));
    }

    @Test
    void aPerspectiveWrappedBlockItemRemainsEligible() {
        final ItemStack stone = new ItemStack(Blocks.STONE);
        final IBakedModel wrapped = new PerspectiveMapWrapper(model(), ImmutableMap.of());

        assertNull(DroppedItemInstancer.check(stone, wrapped));
        assertNull(DroppedItemInstancer.check(stone, new PerspectiveMapWrapper(wrapped, ImmutableMap.of())));
    }

    @Test
    void wrappingAnUnknownModelDoesNotMakeItStable() {
        final IBakedModel wrapped = new PerspectiveMapWrapper(new TestModel(), ImmutableMap.of());
        final IBakedModel nested = new PerspectiveMapWrapper(wrapped, ImmutableMap.of());

        assertEquals(DroppedItemInstancer.BailReason.STABLE, DroppedItemInstancer.check(stack(), nested));
    }

    @Test
    void anUnknownPerspectiveWrapperSubclassStaysVanilla() {
        final IBakedModel subclass = new PerspectiveMapWrapper(model(), ImmutableMap.of()) {};
        final IBakedModel wrapped = new PerspectiveMapWrapper(subclass, ImmutableMap.of());

        assertEquals(DroppedItemInstancer.BailReason.STABLE, DroppedItemInstancer.check(stack(), wrapped));
    }

    @Test
    void aQuadThatIsNotInTheItemFormatStaysVanilla() {
        final IBakedModel model = new SimpleBakedModel(new ArrayList<>(), faces(quad(DefaultVertexFormats.POSITION_TEX)),
            false, true, null, ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);

        assertEquals(DroppedItemInstancer.BailReason.FORMAT, DroppedItemInstancer.check(stack(), model));
    }

    @Test
    void modelChecksReuseOneSampleAcrossForgeSettings() {
        final CountingQuads quads = new CountingQuads();

        assertNull(DroppedItemInstancer.check(stack(), quads.model));
        ForgeModContainer.allowEmissiveItems = true;
        assertNull(DroppedItemInstancer.check(stack(), quads.model));
        assertEquals(EnumFacing.VALUES.length + 1, DroppedItemInstancer.modelGeometry(quads.model).quads().size());
        assertEquals(EnumFacing.VALUES.length, quads.faces.getCalls());
    }

    @Test
    void closedBatchRejectsBeforeSamplingModelQuads() {
        final CountingQuads quads = new CountingQuads();
        final long refused = DroppedItemInstancer.statBail(DroppedItemInstancer.BailReason.NOT_ALLOWED);
        final long drawsBefore = GLSMDraws.drawCalls;

        assertEquals(drawsBefore, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(), quads.model, () -> {}),
            "the rejected item remains on the vanilla path with its expected draw count");
        assertEquals(0, quads.faces.getCalls(), "a closed batch rejects before querying directional quads");
        assertEquals(refused + 1, DroppedItemInstancer.statBail(DroppedItemInstancer.BailReason.NOT_ALLOWED));
    }

    @Test
    @SuppressWarnings("unchecked")
    void faceArrayQuadColorsPreserveFaceOrderAndTintResolution() {
        final List<BakedQuad>[] faces = new List[] {
            List.of(quad(DefaultVertexFormats.ITEM, 7), quad(DefaultVertexFormats.ITEM, -1)),
            List.of(quad(DefaultVertexFormats.ITEM, 2))
        };
        final List<BakedQuad> flattened = new ArrayList<>();
        flattened.addAll(faces[0]);
        flattened.addAll(faces[1]);
        final List<Integer> requestedTints = new ArrayList<>();
        final ItemColors colors = new ItemColors() {
            @Override
            public int colorMultiplier(ItemStack itemStack, int tintIndex) {
                requestedTints.add(tintIndex);
                return tintIndex;
            }
        };
        final ItemStack tintedStack = stack();

        final int[] fromFaces = FastLitItemDisplayListCache.getQuadColors(colors, faces, -1, tintedStack);
        final int[] fromList = FastLitItemDisplayListCache.getQuadColors(colors, flattened, -1, tintedStack);

        assertArrayEquals(fromList, fromFaces, "face grouping keeps the same per-quad tint sequence");
        assertEquals(List.of(7, 2, 7, 2), requestedTints,
            "both overloads resolve tinted quads in the original face order");
    }

    @Test
    void anAcceptedModelReportsTheDrawItLeavesToVanilla() {
        assertNull(DroppedItemInstancer.check(stack(), model()), "the model itself has to be accepted");
        final long refused = DroppedItemInstancer.statBail(DroppedItemInstancer.BailReason.NOT_ALLOWED);
        final long drawsBefore = GLSMDraws.drawCalls;

        assertEquals(drawsBefore, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(), model(), () -> {}),
            "a draw left to vanilla reports the count it starts from, so the batch can expect it");
        assertEquals(refused + 1, DroppedItemInstancer.statBail(DroppedItemInstancer.BailReason.NOT_ALLOWED),
            "a closed batch is the only thing left to refuse the item");
    }

    @Test
    void aDrawThatNeverHappensReportsNoDrawCount() {
        DroppedItemInstancer.exitScope();

        assertEquals(DroppedItemInstancer.RUN, DroppedItemInstancer.renderItemPart(QUADS, COLORS, stack(), model(), () -> {}),
            "an item outside the dropped item scope is not this class's draw to account for");
        DroppedItemInstancer.enterScope();
        assertEquals(DroppedItemInstancer.RUN, DroppedItemInstancer.renderItemPart(QUADS, COLORS, ItemStack.EMPTY, model(), () -> {}),
            "an empty stack draws nothing");
    }

    private static ItemStack stack() {
        return new ItemStack(new Item(), 1);
    }

    private static IBakedModel model() {
        return new SimpleBakedModel(new ArrayList<>(), faces(quad(DefaultVertexFormats.ITEM)), false, true, null,
            ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);
    }

    /** Every facing key, the way {@code SimpleBakedModel.Builder} leaves a baked model. */
    private static Map<EnumFacing, List<BakedQuad>> faces(BakedQuad quad) {
        final Map<EnumFacing, List<BakedQuad>> faces = new Object2ObjectOpenHashMap<>();
        for (EnumFacing facing : EnumFacing.values()) {
            faces.put(facing, facing == EnumFacing.NORTH ? Collections.singletonList(quad) : Collections.emptyList());
        }
        return faces;
    }

    private static final class CountingQuads {
        private final CountingFaceMap faces = new CountingFaceMap();
        private final SimpleBakedModel model;

        private CountingQuads() {
            for (EnumFacing facing : EnumFacing.VALUES) {
                this.faces.put(facing, List.of(quad(DefaultVertexFormats.ITEM)));
            }
            this.model = new SimpleBakedModel(List.of(quad(DefaultVertexFormats.ITEM)), this.faces, false, true, null,
                ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);
            this.faces.resetCounts();
        }
    }

    private static final class CountingFaceMap extends EnumMap<EnumFacing, List<BakedQuad>> {
        private static final long serialVersionUID = 1L;

        private int gets;

        private CountingFaceMap() {
            super(EnumFacing.class);
        }

        @Override
        public List<BakedQuad> get(Object key) {
            this.gets++;
            return super.get(key);
        }

        private int getCalls() {
            return this.gets;
        }

        private void resetCounts() {
            this.gets = 0;
        }
    }

    private static BakedQuad quad(VertexFormat format) {
        return quad(format, 0);
    }

    private static BakedQuad quad(VertexFormat format, int tintIndex) {
        final int stride = format.getIntegerSize();
        final int[] vertexData = new int[stride * 4];
        for (int vertex = 0; vertex < 4; vertex++) {
            final int at = vertex * stride;
            vertexData[at] = Float.floatToRawIntBits(vertex);
            for (int element = 1; element < stride; element++) {
                vertexData[at + element] = 0xFFFFFFFF;
            }
        }
        return new BakedQuad(vertexData, tintIndex, EnumFacing.NORTH, null, true, format);
    }

    /** A model whose class the instancer has no stability guarantee for. */
    private static class TestModel implements IBakedModel {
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
}
