package com.dhj.actinium.resourcepack.ctm;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import javax.annotation.Nonnull;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.dhj.actinium.resourcepack.ctm.api.client.QuadProcessor.ProcessingResult;
import com.dhj.actinium.resourcepack.ctm.client.processor.BaseCachingPredicates;
import com.dhj.actinium.runtime.ActiniumRuntime;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NaturalTexturesTest {
    @TempDir
    Path directory;

    private final TextureAtlasSprite stone = sprite("minecraft:blocks/stone");
    private final TextureMap atlas = new TextureMap("") {
        @Override
        @Nonnull
        public TextureAtlasSprite getAtlasSprite(String name) {
            return name.equals(stone.getIconName()) ? stone : getMissingSprite();
        }
    };

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @ParameterizedTest
    @CsvSource({"2,2", "4,4", "F,2", "2F,4", "4F,8"})
    void configuredVariantsPreserveVertexAttributesAndRemainStable(String type, int variantCount) throws Exception {
        NaturalTextures natural = natural("stone=" + type);
        var snapshot = new TerrainPackRules.Snapshot(List.of(), List.of(), null, natural);
        BakedQuad input = quad(DefaultVertexFormats.BLOCK, EnumFacing.UP, false);
        int[] original = input.getVertexData().clone();
        Set<List<Integer>> permutations = new HashSet<>();
        for (int x = -32; x < 32; x++) {
            BlockPos pos = new BlockPos(x, 65, -19);
            BakedQuad output = transformed(snapshot, input, pos, 0);
            assertSame(output, transformed(snapshot, input, pos, Long.MAX_VALUE));
            List<Integer> permutation = permutation(input, output);
            permutations.add(permutation);
            assertEquals(Set.of(0, 1, 2, 3), new HashSet<>(permutation));
            assertAttributes(input, output);
        }
        assertEquals(variantCount, permutations.size());
        assertArrayEquals(original, input.getVertexData());
        if (type.equals("2")) {
            assertEquals(Set.of(List.of(0, 1, 2, 3), List.of(2, 3, 0, 1)), permutations);
        }
        if (type.equals("F")) {
            assertEquals(Set.of(List.of(0, 1, 2, 3), List.of(3, 2, 1, 0)), permutations);
        }
    }

    @Test
    void croppedUvsKeepTheirRotationAndAllowFlipping() throws Exception {
        BakedQuad input = quad(DefaultVertexFormats.ITEM, EnumFacing.NORTH, true);
        var rotate = new TerrainPackRules.Snapshot(List.of(), List.of(), null, natural("stone=4"));
        var flip = new TerrainPackRules.Snapshot(List.of(), List.of(), null, natural("stone=4F"));
        Set<List<Integer>> flipped = new HashSet<>();
        for (int x = 0; x < 32; x++) {
            BlockPos pos = new BlockPos(x, 12, 3);
            assertSame(input, transformed(rotate, input, pos, 0));
            BakedQuad output = transformed(flip, input, pos, 0);
            flipped.add(permutation(input, output));
            assertAttributes(input, output);
        }
        assertEquals(Set.of(List.of(0, 1, 2, 3), List.of(3, 2, 1, 0)), flipped);
    }

    @Test
    void faceDirectionAndCoordinatesChooseVariantsForEachBlock() throws Exception {
        NaturalTextures natural = natural("stone=4F");
        var snapshot = new TerrainPackRules.Snapshot(List.of(), List.of(), null, natural);
        Set<List<Integer>> faces = new HashSet<>();
        for (EnumFacing face : EnumFacing.VALUES) {
            BakedQuad input = quad(DefaultVertexFormats.BLOCK, face, false);
            faces.add(permutation(input, transformed(snapshot, input, new BlockPos(-11, 65, 29), 0)));
        }
        assertTrue(faces.size() > 1);
        BakedQuad input = quad(DefaultVertexFormats.BLOCK, EnumFacing.UP, false);
        Set<List<Integer>> positions = new HashSet<>();
        for (int coordinate = 0; coordinate < 16; coordinate++) {
            positions.add(permutation(input, transformed(snapshot, input, new BlockPos(2, coordinate, 3), 0)));
            positions.add(permutation(input, transformed(snapshot, input, new BlockPos(2, 3, coordinate), 0)));
        }
        assertTrue(positions.size() > 1);
    }

    @Test
    void ctmReplacementKeepsItsUvsAndOverlayOnlyRuleAllowsNaturalBase() throws Exception {
        NaturalTextures natural = natural("stone=4F");
        BakedQuad input = quad(DefaultVertexFormats.BLOCK, EnumFacing.UP, false);
        BakedQuad replacement = quad(DefaultVertexFormats.BLOCK, EnumFacing.UP, false);
        var replace = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, state, seed, pass, context) -> {
            context.getExtraQuads().add(replacement);
            return ProcessingResult.STOP;
        }, new BaseCachingPredicates(null, null, false), null, null, false);
        var replaced = new TerrainPackRules.Snapshot(List.of(replace), List.of(), null, natural);
        var append = new TerrainPackRules.Rule((quad, texture, world, pos, appearance, state, seed, pass, context) -> {
            context.getExtraQuads().add(replacement);
            return ProcessingResult.NEXT_PROCESSOR;
        }, new BaseCachingPredicates(null, null, false), null, null, false);
        var appended = new TerrainPackRules.Snapshot(List.of(append), List.of(), null, natural);
        boolean varied = false;
        for (int x = 0; x < 16; x++) {
            BlockPos pos = new BlockPos(x, 0, 0);
            assertSame(replacement, transformed(replaced, input, pos, 0));
            var output = TerrainPackRules.transformQuads(appended, Blocks.STONE.getDefaultState(), null, pos,
                    BlockRenderLayer.SOLID, 0, List.of(input));
            assertNotNull(output);
            assertEquals(2, output.size());
            assertSame(replacement, output.getLast().quad());
            assertTrue(output.getLast().appended());
            varied |= output.getFirst().quad() != input;
        }
        assertTrue(varied);
    }

    @Test
    void highestPackWinsAndModuleWorksWithCtmDisabled() throws Exception {
        Path lower = directory.resolve("lower");
        writeConfiguration(lower, "stone=4F");
        Path archive = directory.resolve("natural.zip");
        try (var output = new ZipOutputStream(Files.newOutputStream(archive))) {
            output.putNextEntry(new ZipEntry("assets/minecraft/optifine/natural.properties"));
            output.write("# natural textures\nstone=F\nmissing=2\ninvalid=wrong\nbroken\n".getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        var settings = ActiniumRuntime.options().resourcePacks;
        boolean connected = settings.connectedTextures;
        boolean metadata = settings.ctmModTextures;
        boolean enabled = settings.naturalTextures;
        settings.connectedTextures = false;
        settings.ctmModTextures = false;
        settings.naturalTextures = true;
        try (var zip = new FileResourcePack(archive.toFile())) {
            List<IResourcePack> packs = List.of(new FolderResourcePack(lower.toFile()), zip);
            var index = index(packs);
            assertTrue(index.enabled("terrain"));
            var module = new TerrainCtmModule();
            var snapshot = module.finish(module.prepare(index), index, atlas);
            assertNotNull(snapshot);
            BakedQuad input = quad(DefaultVertexFormats.BLOCK, EnumFacing.UP, false);
            Set<List<Integer>> permutations = new HashSet<>();
            for (int x = 0; x < 32; x++) {
                BlockPos pos = new BlockPos(x, 0, 0);
                permutations.add(permutation(input, transformed(snapshot, input, pos, 0)));
            }
            assertEquals(Set.of(List.of(0, 1, 2, 3), List.of(3, 2, 1, 0)), permutations);
            settings.naturalTextures = false;
            assertFalse(index.enabled("terrain"));
            assertNull(module.finish(module.prepare(index), index, atlas));
            settings.naturalTextures = true;
            var empty = index(List.of());
            assertNull(module.finish(module.prepare(empty), empty, atlas));
        } finally {
            settings.connectedTextures = connected;
            settings.ctmModTextures = metadata;
            settings.naturalTextures = enabled;
        }
    }

    @Test
    void reloadUsesNewSpriteGenerationAndIgnoresUnmatchedOrUvFreeQuads() throws Exception {
        NaturalTextures first = natural("stone=4F");
        BakedQuad input = quad(DefaultVertexFormats.BLOCK, EnumFacing.UP, false);
        BlockPos chosen = null;
        for (int x = 0; x < 32; x++) {
            BlockPos pos = new BlockPos(x, 0, 0);
            if (first.transform(input, pos) != input) {
                chosen = pos;
                break;
            }
        }
        assertNotNull(chosen);
        BakedQuad output = first.transform(input, chosen);
        assertSame(output, first.transform(input, chosen));
        NaturalTextures next = natural("stone=4F");
        assertNotSame(output, next.transform(input, chosen));
        assertArrayEquals(output.getVertexData(), next.transform(input, chosen).getVertexData());
        var foreign = new BakedQuad(input.getVertexData(), 0, EnumFacing.UP, sprite("minecraft:blocks/dirt"),
                true, DefaultVertexFormats.BLOCK);
        assertSame(foreign, next.transform(foreign, chosen));
        var missing = new BakedQuad(input.getVertexData(), 0, EnumFacing.UP, null, true, DefaultVertexFormats.BLOCK);
        assertSame(missing, next.transform(missing, chosen));
        var noUv = new BakedQuad(new int[12], 0, EnumFacing.UP, stone, true, DefaultVertexFormats.POSITION);
        assertSame(noUv, next.transform(noUv, chosen));
    }

    private NaturalTextures natural(String configuration) throws Exception {
        writeConfiguration(directory, configuration);
        var index = index(List.of(new FolderResourcePack(directory.toFile())));
        return NaturalTextures.bake(NaturalTextures.prepare(index), atlas);
    }

    private static void writeConfiguration(Path root, String text) throws Exception {
        Path file = root.resolve("assets/minecraft/optifine/natural.properties");
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private static ResourcePackIndex index(List<IResourcePack> packs) {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(packs);
        return ResourcePackTestSupport.index(manager, packs);
    }

    private BakedQuad quad(VertexFormat format, EnumFacing face, boolean cropped) {
        int stride = format.getIntegerSize();
        int uv = format.getUvOffsetById(0) / Integer.BYTES;
        int[] vertices = new int[stride * 4];
        float minimum = cropped ? 4 : 0;
        float maximum = cropped ? 12 : 16;
        float[][] coordinates = {{minimum, minimum}, {minimum, maximum}, {maximum, maximum}, {maximum, minimum}};
        for (int vertex = 0; vertex < 4; vertex++) {
            Arrays.fill(vertices, vertex * stride, (vertex + 1) * stride, vertex + 17);
            vertices[vertex * stride + uv] = Float.floatToRawIntBits(stone.getInterpolatedU(coordinates[vertex][0]));
            vertices[vertex * stride + uv + 1] = Float.floatToRawIntBits(stone.getInterpolatedV(coordinates[vertex][1]));
        }
        return new BakedQuad(vertices, 2, face, stone, false, format);
    }

    private static BakedQuad transformed(TerrainPackRules.Snapshot snapshot, BakedQuad input, BlockPos pos, long seed) {
        var output = TerrainPackRules.transform(snapshot, Blocks.STONE.getDefaultState(), null, pos,
                BlockRenderLayer.SOLID, BlockRenderLayer.SOLID, input.getFace(), seed, List.of(input));
        return output == null ? input : output.getFirst().quad();
    }

    private static List<Integer> permutation(BakedQuad original, BakedQuad transformed) {
        int stride = original.getFormat().getIntegerSize();
        int uv = original.getFormat().getUvOffsetById(0) / Integer.BYTES;
        Integer[] result = new Integer[4];
        for (int vertex = 0; vertex < 4; vertex++) {
            for (int source = 0; source < 4; source++) {
                if (transformed.getVertexData()[vertex * stride + uv] == original.getVertexData()[source * stride + uv]
                        && transformed.getVertexData()[vertex * stride + uv + 1] == original.getVertexData()[source * stride + uv + 1]) {
                    result[vertex] = source;
                }
            }
        }
        return List.of(result);
    }

    private static void assertAttributes(BakedQuad input, BakedQuad output) {
        assertSame(input.getSprite(), output.getSprite());
        assertSame(input.getFormat(), output.getFormat());
        assertSame(input.getFace(), output.getFace());
        assertEquals(input.getTintIndex(), output.getTintIndex());
        assertEquals(input.shouldApplyDiffuseLighting(), output.shouldApplyDiffuseLighting());
        int stride = input.getFormat().getIntegerSize();
        int uv = input.getFormat().getUvOffsetById(0) / Integer.BYTES;
        for (int field = 0; field < input.getVertexData().length; field++) {
            if (field % stride != uv && field % stride != uv + 1) {
                assertEquals(input.getVertexData()[field], output.getVertexData()[field]);
            }
        }
    }

    private static TextureAtlasSprite sprite(String name) {
        var sprite = new TextureAtlasSprite(name) { };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(64, 64, 16, 16, false);
        return sprite;
    }
}
