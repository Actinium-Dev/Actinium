package com.gtnewhorizons.angelica.rendering.items;

import com.gtnewhorizons.angelica.rendering.tesr.SharedVertexLayout;
import com.gtnewhorizons.angelica.rendering.tesr.TemplateBuffer;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemModelGeometryTest {
    private boolean previousAnaglyph;

    @BeforeEach
    void initializeColorMode() {
        previousAnaglyph = EntityRenderer.anaglyphEnable;
        EntityRenderer.anaglyphEnable = false;
    }

    @BeforeAll
    static void bootstrapRegistries() {
        if (Launch.blackboard == null) Launch.blackboard = new Object2ObjectOpenHashMap<>();
        Launch.blackboard.putIfAbsent("forgeLaunchArgs", new Object2ObjectOpenHashMap<String, String>());
        Launch.blackboard.putIfAbsent("fml.deobfuscatedEnvironment", false);
        if (Launch.classLoader == null) Launch.classLoader = new LaunchClassLoader(new URL[0]);
        Bootstrap.register();
    }

    @AfterEach
    void clearSources() {
        DroppedItemInstancer.clear();
        EntityRenderer.anaglyphEnable = previousAnaglyph;
    }

    @Test
    void theExistingModelOwnerSamplesDirectionalQuadsOnlyOnItsFirstUse() {
        final CountingFaces faces = faces();
        faces.put(EnumFacing.NORTH, List.of(quad(-1, -1)));
        final IBakedModel model = model(faces, List.of(quad(2, -1)));
        final ItemModelGeometry first = DroppedItemInstancer.modelGeometry(model);
        final int sampled = faces.queries;
        assertSame(first, DroppedItemInstancer.modelGeometry(model));
        assertEquals(sampled, faces.queries);
        assertEquals(2, first.quads().size());

        DroppedItemInstancer.clear();
        assertNotSame(first, DroppedItemInstancer.modelGeometry(model));
        assertEquals(sampled * 2, faces.queries);
    }

    @Test
    void emittedGeometryUsesOnlyTheLiveRangeAndRetainsItsOwnCopy() {
        final IBakedModel model = model(faces(), List.of(quad(-1, -1)));
        final int count = 8;
        final int size = count * SharedVertexLayout.VERTEX_INTS;
        final int[] producer = new int[size * 2];
        Arrays.setAll(producer, i -> i);
        final int[] original = Arrays.copyOf(producer, size);
        final TemplateBuffer template = DroppedItemInstancer.emittedTemplate(model, producer, count);

        producer[size] = -1;
        assertSame(template, DroppedItemInstancer.emittedTemplate(model, producer, count));
        assertNull(DroppedItemInstancer.emittedTemplate(model, producer, count / 2));
        for (int i = 0; i < size; i++) {
            producer[i] ^= 1;
            assertNull(DroppedItemInstancer.emittedTemplate(model, producer, count));
            producer[i] ^= 1;
        }
        assertArrayEquals(original, template.data);
        assertSame(template, DroppedItemInstancer.emittedTemplate(model, producer, count));
        assertEquals(1, DroppedItemInstancer.modelGeometry(model).quads().size());
        DroppedItemInstancer.clear();
        assertNotSame(template, DroppedItemInstancer.emittedTemplate(model, producer, count));
    }

    @Test
    void tintRunsPreserveDirectionalAndGeneralQuadOrder() {
        final CountingFaces faces = faces();
        final BakedQuad first = quad(3, -1);
        final BakedQuad second = quad(3, -1);
        final BakedQuad untinted = quad(-1, -1);
        final BakedQuad later = quad(3, -1);
        final BakedQuad negativeTint = quad(-2, -1);
        faces.put(EnumFacing.DOWN, List.of(first, second));
        faces.put(EnumFacing.UP, List.of(untinted));
        final ItemModelGeometry geometry = ItemModelGeometry.sample(model(faces, List.of(later, negativeTint)));

        assertEquals(List.of(first, second, untinted, later, negativeTint), geometry.quads());
        assertEquals(4, geometry.layers().length);
        assertEquals(List.of(first, second), geometry.layers()[0].quads());
        assertEquals(List.of(untinted), geometry.layers()[1].quads());
        assertEquals(List.of(later), geometry.layers()[2].quads());
        assertEquals(List.of(negativeTint), geometry.layers()[3].quads());
        assertTrue(geometry.itemFormat());
        assertTrue(geometry.simpleLit());
        assertTrue(geometry.whiteColors());
    }

    @Test
    void eachStackDrawResolvesCurrentTintWithoutRebuildingGeometry() {
        final CountingFaces faces = faces();
        faces.put(EnumFacing.NORTH, List.of(quad(7, -1), quad(7, -1), quad(-1, -1), quad(-2, -1)));
        final ItemModelGeometry geometry = ItemModelGeometry.sample(model(faces, List.of()));
        final List<Integer> requests = new ArrayList<>();
        final AtomicInteger current = new AtomicInteger(0x102030);
        final ItemColors colors = new ItemColors() {
            @Override
            public int colorMultiplier(ItemStack stack, int tintIndex) {
                requests.add(tintIndex);
                return current.get();
            }
        };
        final ItemStack stack = new ItemStack(new Item());
        assertArrayEquals(new int[] {0xFF102030, -1, 0xFF102030}, geometry.layerColors(colors, -1, stack));
        current.set(0x405060);
        assertArrayEquals(new int[] {0xFF405060, -1, 0xFF405060}, geometry.layerColors(colors, -1, stack));
        assertEquals(List.of(7, -2, 7, -2), requests);
        assertEquals(4, geometry.quads().size());
    }

    @Test
    void explicitColorAndEmptyStacksKeepVanillaTintRules() {
        final ItemColors colors = new ItemColors() {
            @Override
            public int colorMultiplier(ItemStack stack, int tintIndex) {
                throw new AssertionError("this draw must not invoke the tint handler");
            }
        };
        final ItemStack stack = new ItemStack(new Item());
        assertEquals(0x7F123456, ItemTintColors.resolve(colors, 3, 0x7F123456, stack));
        assertEquals(-1, ItemTintColors.resolve(colors, 3, -1, ItemStack.EMPTY));
        assertEquals(-1, ItemTintColors.resolve(colors, -1, -1, stack));
    }

    @Test
    void coloredSourcesRetainTheExactByteMultiplicationPath() {
        final CountingFaces faces = faces();
        faces.put(EnumFacing.NORTH, List.of(quad(0, 0xFF3F7FBF)));
        final ItemModelGeometry geometry = ItemModelGeometry.sample(model(faces, List.of()));
        assertTrue(geometry.itemFormat());
        assertFalse(geometry.whiteColors());
    }

    @Test
    void untintedModelsReuseTheirDefaultColorVector() {
        final CountingFaces faces = faces();
        faces.put(EnumFacing.NORTH, List.of(quad(-1, -1), quad(-1, -1)));
        final ItemModelGeometry geometry = ItemModelGeometry.sample(model(faces, List.of()));
        final ItemColors colors = new ItemColors();
        assertSame(geometry.layerColors(colors, -1, ItemStack.EMPTY),
            geometry.layerColors(colors, -1, new ItemStack(new Item())));
    }

    private static CountingFaces faces() {
        final CountingFaces faces = new CountingFaces();
        for (EnumFacing facing : EnumFacing.VALUES) faces.put(facing, List.of());
        return faces;
    }

    private static IBakedModel model(CountingFaces faces, List<BakedQuad> general) {
        return new SimpleBakedModel(general, faces, false, true, null,
            ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);
    }

    private static BakedQuad quad(int tint, int color) {
        final int stride = DefaultVertexFormats.ITEM.getIntegerSize();
        final int[] data = new int[stride * 4];
        final int colorOffset = DefaultVertexFormats.ITEM.getColorOffset() / Integer.BYTES;
        for (int vertex = 0; vertex < 4; vertex++) data[vertex * stride + colorOffset] = color;
        return new BakedQuad(data, tint, EnumFacing.NORTH, null, true, DefaultVertexFormats.ITEM);
    }

    private static final class CountingFaces extends EnumMap<EnumFacing, List<BakedQuad>> {
        private int queries;

        private CountingFaces() { super(EnumFacing.class); }

        @Override
        public List<BakedQuad> get(Object key) {
            queries++;
            return super.get(key);
        }
    }
}
