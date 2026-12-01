package com.gtnewhorizons.angelica.rendering.tesr;

import com.gtnewhorizons.angelica.glsm.texture.TextureInfo;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.TEXTURE_INDEX;
import static com.gtnewhorizon.gtnhlib.client.renderer.cel.util.ModelQuadUtil.VERTEX_SIZE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModelFaceCullingTest {
    private final TestTextures textures = new TestTextures();
    private final List<TemplateBuffer> retired = new ArrayList<>();
    private final ModelFaceCulling culling = new ModelFaceCulling(textures, retired::add);

    @Test
    void removesWholeTransparentFacesWithoutChangingSourceOrOtherAttributes() {
        final TestTexture texture = textures.create(1);
        texture.alpha[10 * texture.getWidth() + 10] = 1;
        final TemplateBuffer source = twoFaces();
        final int[] original = source.data.clone();

        final ModelFaceCulling.Selection selected = culling.select(source, 1, true);

        assertNotSame(source, selected.template());
        assertEquals(1, selected.culledFaces());
        assertEquals(4, selected.template().vertexCount);
        assertArrayEquals(Arrays.copyOfRange(original, 4 * VERTEX_SIZE, original.length), selected.template().data);
        assertArrayEquals(original, source.data);
        assertArrayEquals(original, source.work());
        assertNotSame(source.work(), selected.template().work());
        assertSame(selected, culling.select(source, 1, true));
        assertEquals(1, textures.reads);
        assertEquals(texture.alpha.length + selected.template().allocatedBytes(), culling.cachedBytes());
    }

    @Test
    void checksInteriorAndBothTexelBoundaries() {
        for (int[] opaque : new int[][] {{3, 3}, {1, 2}, {4, 2}, {2, 1}, {2, 4}}) {
            final TestTexture texture = textures.create(1);
            texture.alpha[opaque[1] * texture.getWidth() + opaque[0]] = 1;
            final TemplateBuffer source = face(2 / 16.0F, 2 / 16.0F, 4 / 16.0F, 4 / 16.0F);

            assertSame(source, culling.select(source, 1, true).template());
        }
        final TestTexture adjacent = textures.create(1);
        adjacent.alpha[2 * adjacent.getWidth() + 4] = 1;
        final TemplateBuffer floatBoundary = face(2 / 16.0F, 2 / 16.0F, Math.nextDown(4 / 16.0F), 4 / 16.0F);
        assertSame(floatBoundary, culling.select(floatBoundary, 1, true).template());
        assertEquals(0, culling.variantCount());
    }

    @Test
    void keepsUnsupportedUvShapesAndPrimitiveModes() {
        textures.create(1);
        final TemplateBuffer triangle = new TemplateBuffer(new int[3 * VERTEX_SIZE], 3, GL11.GL_TRIANGLES);
        assertSame(triangle, culling.select(triangle, 1, true).template());
        assertEquals(0, textures.reads);
        final TemplateBuffer nonRectangle = face(0.1F, 0.1F, 0.4F, 0.4F);
        nonRectangle.data[TEXTURE_INDEX] = Float.floatToRawIntBits(0.2F);
        final TemplateBuffer duplicateCorner = face(0.1F, 0.1F, 0.4F, 0.4F);
        duplicateCorner.data[3 * VERTEX_SIZE + TEXTURE_INDEX + 1] = Float.floatToRawIntBits(0.1F);
        final TemplateBuffer outside = face(-0.1F, 0.1F, 0.4F, 0.4F);
        final TemplateBuffer invalid = face(Float.NaN, 0.1F, 0.4F, 0.4F);

        for (TemplateBuffer source : new TemplateBuffer[] {nonRectangle, duplicateCorner, outside, invalid}) {
            assertSame(source, culling.select(source, 1, true).template());
        }
        assertEquals(1, textures.reads);
    }

    @Test
    void representsFullyRemovedGeometryAsAnEmptyTemplate() {
        textures.create(1);
        final TemplateBuffer source = face(0.1F, 0.1F, 0.4F, 0.4F);

        final ModelFaceCulling.Selection selected = culling.select(source, 1, true);

        assertNotSame(source, selected.template());
        assertEquals(0, selected.template().vertexCount);
        assertEquals(0, selected.template().data.length);
        assertEquals(1, selected.culledFaces());
    }

    @Test
    void textureUpdatesRestoreVisibleFacesAndRetireOldVariants() {
        final TestTexture texture = textures.create(1);
        final TemplateBuffer source = face(0.1F, 0.1F, 0.4F, 0.4F);
        final TemplateBuffer transparent = culling.select(source, 1, true).template();
        Arrays.fill(texture.alpha, (byte) 0xFF);
        texture.upload();

        assertSame(source, culling.select(source, 1, true).template());
        assertEquals(List.of(transparent), retired);
        assertEquals(0, culling.variantCount());
        assertEquals(2, textures.reads);
        culling.select(source, 1, true);
        assertEquals(2, textures.reads);
        Arrays.fill(texture.alpha, (byte) 0);
        texture.upload();
        final TemplateBuffer transparentAgain = culling.select(source, 1, true).template();
        assertNotSame(transparent, transparentAgain);
        assertNotSame(source, transparentAgain);
        texture.linearFilter();

        assertSame(source, culling.select(source, 1, true).template());
        assertEquals(List.of(transparent, transparentAgain), retired);
        assertEquals(3, textures.reads);
        assertEquals(0, culling.cachedBytes());
        texture.nearestFilter();
        final TemplateBuffer nearest = culling.select(source, 1, true).template();
        texture.externalWrite();
        assertSame(source, culling.select(source, 1, true).template());
        assertEquals(List.of(transparent, transparentAgain, nearest), retired);
        assertEquals(4, textures.reads);
    }

    @Test
    void materialAndSamplerQualificationAvoidsReadback() {
        final TestTexture texture = textures.create(1);
        final TemplateBuffer source = face(0.1F, 0.1F, 0.4F, 0.4F);
        assertSame(source, culling.select(source, 1, false).template());
        assertEquals(0, textures.lookups);
        texture.mipmaps(true);
        assertSame(source, culling.select(source, 1, true).template());
        texture.mipmaps(false);
        texture.setBaseLevel(1);
        assertSame(source, culling.select(source, 1, true).template());
        texture.setBaseLevel(0);
        texture.setWrapS(GL11.GL_CLAMP);
        assertSame(source, culling.select(source, 1, true).template());
        assertEquals(0, textures.reads);
        texture.setWrapS(GL12.GL_CLAMP_TO_EDGE);
        assertNotSame(source, culling.select(source, 1, true).template());
        assertEquals(1, textures.reads);
    }

    @Test
    void clampAndRepeatAccountForSamplesAtTextureEdges() {
        final TestTexture texture = textures.create(1);
        texture.alpha[3 * texture.getWidth() + texture.getWidth() - 1] = 1;
        final TemplateBuffer source = face(0, 2.25F / 16, 0.1F, 3.75F / 16);
        assertNotSame(source, culling.select(source, 1, true).template());
        texture.setWrapS(GL11.GL_REPEAT);

        assertSame(source, culling.select(source, 1, true).template());
        assertEquals(1, retired.size());
        assertEquals(2, textures.reads);
    }

    @Test
    void textureIdentityAndExplicitInvalidationReleaseOnlyDerivedGeometry() {
        textures.create(1);
        final TemplateBuffer first = face(0.1F, 0.1F, 0.4F, 0.4F);
        final TemplateBuffer second = face(0.2F, 0.2F, 0.5F, 0.5F);
        final TemplateBuffer old = culling.select(first, 1, true).template();
        textures.create(1);
        final TemplateBuffer rebuilt = culling.select(first, 1, true).template();
        final TemplateBuffer other = culling.select(second, 1, true).template();
        assertNotSame(old, rebuilt);
        assertEquals(List.of(old), retired);
        culling.invalidate(first);
        assertEquals(List.of(old, rebuilt), retired);
        assertEquals(1, culling.variantCount());
        culling.invalidate(1);
        assertEquals(List.of(old, rebuilt, other), retired);
        assertEquals(0, culling.cachedBytes());
        final TemplateBuffer last = culling.select(first, 1, true).template();
        culling.clear();
        assertEquals(List.of(old, rebuilt, other, last), retired);
        assertEquals(0, culling.variantCount());
        assertEquals(0, culling.culledFaces());
        assertEquals(0, culling.cachedBytes());
        assertEquals(textures.reads, culling.readbackCount());
    }

    @Test
    void oversizedTexturesAreRejectedBeforeReadingTheirPixels() {
        final TestTexture texture = textures.create(1);
        texture.dimensions(128, 128);
        final long budget = 2048;
        final ModelFaceCulling bounded = new ModelFaceCulling(textures, retired::add, budget);
        final TemplateBuffer source = face(0.1F, 0.1F, 0.4F, 0.4F);

        assertSame(source, bounded.select(source, 1, true).template());
        assertSame(source, bounded.select(source, 1, true).template());
        assertEquals(0, textures.reads);
        assertEquals(0, bounded.variantCount());
        assertEquals(0, bounded.cachedBytes());
        assertTrue(bounded.cacheUsageBytes() <= budget);
    }

    @Test
    void coldTextureInsertionEvictsInRegistrationOrderWithoutPromotingHotReads() {
        final TemplateBuffer source = twoFaces();
        final long oneTexture = measuredEntryBytes(source);
        for (int id = 2; id <= 3; id++) textures.create(id).alpha[10 * 16 + 10] = 1;
        final long budget = oneTexture * 2;
        final List<TemplateBuffer> evicted = new ArrayList<>();
        final ModelFaceCulling bounded = new ModelFaceCulling(textures, evicted::add, budget);
        final ModelFaceCulling.Selection first = bounded.select(source, 1, true);
        final ModelFaceCulling.Selection second = bounded.select(source, 2, true);
        assertSame(first, bounded.select(source, 1, true));

        bounded.select(source, 3, true);

        assertEquals(List.of(first.template()), evicted);
        assertSame(second, bounded.select(source, 2, true));
        assertTrue(bounded.cacheUsageBytes() <= budget);
        assertNotSame(first, bounded.select(source, 1, true));
        assertEquals(List.of(first.template(), second.template()), evicted);
        assertTrue(bounded.cacheUsageBytes() <= budget);
    }

    @Test
    void lastSourceRetirementAlsoReleasesItsTextureAlpha() {
        final TestTexture texture = textures.create(1);
        texture.alpha[10 * 16 + 10] = 1;
        final TemplateBuffer first = twoFaces();
        final TemplateBuffer second = new TemplateBuffer(first.data.clone(), first.vertexCount, first.drawMode);
        final TemplateBuffer firstVariant = culling.select(first, 1, true).template();
        final TemplateBuffer secondVariant = culling.select(second, 1, true).template();

        culling.invalidate(first);

        assertEquals(texture.alpha.length + secondVariant.allocatedBytes(), culling.cachedBytes());
        culling.invalidate(second);
        assertEquals(List.of(firstVariant, secondVariant), retired);
        assertEquals(0, culling.cachedBytes());
        assertEquals(0, culling.cacheUsageBytes());
    }

    @Test
    void delayedScratchGrowthIsCountedAndReclaimedAtTheNextColdInsertion() {
        final TemplateBuffer source = twoFaces();
        final long oneTexture = measuredEntryBytes(source);
        for (int id = 2; id <= 3; id++) textures.create(id).alpha[10 * 16 + 10] = 1;
        final long budget = oneTexture * 2;
        final List<TemplateBuffer> evicted = new ArrayList<>();
        final ModelFaceCulling bounded = new ModelFaceCulling(textures, evicted::add, budget);
        final ModelFaceCulling.Selection first = bounded.select(source, 1, true);
        final ModelFaceCulling.Selection second = bounded.select(source, 2, true);
        final long beforeScratch = bounded.cachedBytes();
        first.template().work();
        assertEquals(beforeScratch + (long) first.template().data.length * Integer.BYTES, bounded.cachedBytes());
        assertTrue(bounded.cacheUsageBytes() > budget);

        assertSame(first, bounded.select(source, 1, true));
        assertSame(second, bounded.select(source, 2, true));
        assertEquals(List.of(), evicted);
        bounded.select(source, 3, true);

        assertEquals(List.of(first.template()), evicted);
        assertTrue(bounded.cacheUsageBytes() <= budget);
    }

    @Test
    void oversizedVariantsKeepTheOriginalGeometryAndCacheTheRejection() {
        final long budget = measuredEntryBytes(twoFaces());
        final int[] visible = face(9.25F / 16, 9.25F / 16, 10.75F / 16, 10.75F / 16).data;
        final int[] transparent = face(2.25F / 16, 2.25F / 16, 3.75F / 16, 3.75F / 16).data;
        final int[] data = new int[visible.length * 100];
        System.arraycopy(transparent, 0, data, 0, transparent.length);
        for (int offset = visible.length; offset < data.length; offset += visible.length) {
            System.arraycopy(visible, 0, data, offset, visible.length);
        }
        final TemplateBuffer source = new TemplateBuffer(data, data.length / VERTEX_SIZE, GL11.GL_QUADS);
        final ModelFaceCulling bounded = new ModelFaceCulling(textures, retired::add, budget);
        final ModelFaceCulling.Selection selected = bounded.select(source, 1, true);

        assertSame(source, selected.template());
        assertSame(selected, bounded.select(source, 1, true));
        assertEquals(0, bounded.variantCount());
        assertEquals(List.of(), retired);
        assertEquals(1, bounded.readbackCount());
        assertTrue(bounded.cacheUsageBytes() <= budget);
    }

    @Test
    void ineligibleTextureMetadataAlsoStaysWithinTheBudget() {
        final long budget = measuredEntryBytes(twoFaces()) * 2;
        final ModelFaceCulling bounded = new ModelFaceCulling(textures, retired::add, budget);
        final TemplateBuffer source = twoFaces();
        final int readsBefore = textures.reads;

        for (int id = 2; id < 100; id++) {
            textures.create(id).linearFilter();
            assertSame(source, bounded.select(source, id, true).template());
            assertTrue(bounded.cacheUsageBytes() <= budget);
        }

        assertEquals(readsBefore, textures.reads);
        assertEquals(0, bounded.cachedBytes());
    }

    private long measuredEntryBytes(TemplateBuffer source) {
        textures.create(1).alpha[10 * 16 + 10] = 1;
        culling.select(source, 1, true);
        return culling.cacheUsageBytes();
    }

    private static TemplateBuffer twoFaces() {
        final int[] first = face(2.25F / 16, 2.25F / 16, 3.75F / 16, 3.75F / 16).data;
        final int[] second = face(9.25F / 16, 9.25F / 16, 10.75F / 16, 10.75F / 16).data;
        final int[] data = Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, data, first.length, second.length);
        return new TemplateBuffer(data, 8, GL11.GL_QUADS);
    }

    private static TemplateBuffer face(float u0, float v0, float u1, float v1) {
        final int[] data = new int[4 * VERTEX_SIZE];
        for (int i = 0; i < data.length; i++) data[i] = i * 7919;
        for (int vertex = 0; vertex < 4; vertex++) {
            final int offset = vertex * VERTEX_SIZE + TEXTURE_INDEX;
            data[offset] = Float.floatToRawIntBits(vertex == 0 || vertex == 3 ? u0 : u1);
            data[offset + 1] = Float.floatToRawIntBits(vertex < 2 ? v0 : v1);
        }
        return new TemplateBuffer(data, 4, GL11.GL_QUADS);
    }

    private static final class TestTextures implements ModelFaceCulling.TextureAccess {
        final Int2ObjectOpenHashMap<TestTexture> textures = new Int2ObjectOpenHashMap<>();
        int lookups;
        int reads;

        TestTexture create(int id) {
            final TestTexture texture = new TestTexture(id);
            textures.put(id, texture);
            return texture;
        }

        @Override
        public TextureInfo info(int texture) {
            lookups++;
            return textures.get(texture);
        }

        @Override
        public byte[] readAlpha(TextureInfo info) {
            reads++;
            return textures.get(info.getId()).alpha.clone();
        }
    }

    private static final class TestTexture extends TextureInfo {
        final byte[] alpha;

        TestTexture(int id) {
            super(id);
            width = height = 16;
            internalFormat = GL11.GL_RGBA8;
            minFilter = magFilter = GL11.GL_NEAREST;
            wrapS = wrapT = GL12.GL_CLAMP_TO_EDGE;
            alpha = new byte[width * height];
        }

        void upload() { uploadGeneration++; changeStamp++; }
        void linearFilter() { minFilter = GL11.GL_LINEAR; changeStamp++; }
        void nearestFilter() { minFilter = GL11.GL_NEAREST; changeStamp++; }
        void externalWrite() { writtenOutsideUploads = true; changeStamp++; }
        void mipmaps(boolean enabled) { generateMipmap = enabled; }
        void dimensions(int width, int height) { this.width = width; this.height = height; upload(); }
    }
}
