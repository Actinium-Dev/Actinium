package com.dhj.actinium.resourcepack.entity;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.gtnewhorizon.gtnhlib.client.renderer.ClientRenderThread;
import com.dhj.actinium.resourcepack.cem.CemRenderContext;
import net.minecraft.block.BlockChest;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityHorse;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.entity.passive.EntityWolf;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class RandomTextureSubjectsTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void wolfSubjectsApplyCollarAndAgeWithoutRequiringAVillagerProfession() throws IOException {
        var world = new FixtureWorld();
        var rules = rules();
        var wolf = new EntityWolf(world);
        wolf.setGrowingAge(-24000);
        assertEquals(4, rules.select(RandomTextureSubjects.entity(wolf, false)));
        wolf.setTamed(true);
        wolf.setCollarColor(EnumDyeColor.RED);
        assertEquals(2, rules.select(RandomTextureSubjects.entity(wolf, false)));
        wolf.setCollarColor(EnumDyeColor.BLUE);
        assertEquals(4, rules.select(RandomTextureSubjects.entity(wolf, false)));
        wolf.setCollarColor(EnumDyeColor.RED);
        wolf.setGrowingAge(0);
        assertEquals(4, rules.select(RandomTextureSubjects.entity(wolf, false)));
    }

    @Test
    void sheepSubjectsApplyAgeWhileIgnoringCollarAndProfessionConditions() throws IOException {
        var rules = rules();
        var sheep = new EntitySheep(new FixtureWorld());
        sheep.setFleeceColor(EnumDyeColor.BLUE);
        sheep.setGrowingAge(-24000);
        assertEquals(2, rules.select(RandomTextureSubjects.entity(sheep, false)));
        sheep.setGrowingAge(0);
        assertEquals(4, rules.select(RandomTextureSubjects.entity(sheep, false)));
    }

    @Test
    void itemAndBlockEntitySubjectsIgnoreLivingEntityConditions() throws IOException {
        var world = new FixtureWorld();
        var rules = rules();
        assertEquals(2, rules.select(RandomTextureSubjects.entity(new EntityItem(world), false)));
        var beacon = new TileEntityBeacon();
        beacon.setWorld(world);
        beacon.setPos(new BlockPos(0, 64, 0));
        assertEquals(2, rules.select(RandomTextureSubjects.tile(beacon)));
    }

    private static RandomTextureRules rules() throws IOException {
        return rules("textures.1=2\nprofessions.1=farmer\ncollarColors.1=red\nbaby.1=true\ntextures.2=4");
    }

    @Test
    void entityUsesItsCurrentSupportingBlockAndTileUsesItsOwnBlock() throws IOException {
        var world = new FixtureWorld();
        var rules = rules("textures.1=2\nblocks.1=minecraft:wool:color=red beacon\ntextures.2=4");
        var pos = new BlockPos(-2, 64, 3);
        world.blocks.put(pos, Blocks.WOOL.getStateFromMeta(EnumDyeColor.RED.getMetadata()));
        world.blocks.put(pos.east(), Blocks.WOOL.getStateFromMeta(EnumDyeColor.BLUE.getMetadata()));
        var sheep = new EntitySheep(world);
        sheep.setPosition(-1.5, 65, 3.5);
        assertEquals(2, rules.select(RandomTextureSubjects.entity(sheep, false)));
        sheep.setPosition(-0.5, 65, 3.5);
        assertEquals(4, rules.select(RandomTextureSubjects.entity(sheep, false)));

        var tile = new TileEntityBeacon();
        tile.setWorld(world);
        tile.setPos(pos.east().up());
        world.blocks.put(tile.getPos(), Blocks.BEACON.getDefaultState());
        assertEquals(2, rules.select(RandomTextureSubjects.tile(tile)));
    }

    @Test
    void sheepTextureFollowsClientNbtAndRequiresAllTagsOfTheSameRule() throws IOException {
        var sheep = new EntitySheep(new FixtureWorld());
        sheep.setGrowingAge(-5);
        sheep.setFleeceColor(EnumDyeColor.RED);
        var rules = rules("""
                textures.1=2
                nbt.1.Age=range:(-10)-(-1)
                nbt.1.Color=raw:14b
                nbt.1.Pos.count=3
                nbt.1.CustomName=exists:false
                textures.2=4
                nbt.2.CustomName=ipattern:moon*
                """);
        assertEquals(2, rules.select(RandomTextureSubjects.entity(sheep, false)));
        sheep.setFleeceColor(EnumDyeColor.BLUE);
        assertEquals(1, rules.select(RandomTextureSubjects.entity(sheep, false)));
        sheep.setFleeceColor(EnumDyeColor.RED);
        sheep.setCustomNameTag("Moonlight");
        assertEquals(4, rules.select(RandomTextureSubjects.entity(sheep, false)));
    }

    @Test
    void horseCoatRulesDistinguishAnExplicitBaseFromAnUnmatchedComposite(@TempDir Path dir) throws IOException {
        Path assets = dir.resolve("assets/minecraft");
        Path coats = Files.createDirectories(assets.resolve("textures/entity/horse"));
        Files.createFile(coats.resolve("horse_white.png"));
        Path variants = Files.createDirectories(assets.resolve("optifine/random/entity/horse"));
        Files.createFile(variants.resolve("horse_white2.png"));
        Files.writeString(variants.resolve("horse_white.properties"), "textures.1=2\nname.1=Snow\ntextures.2=1\nname.2=Base");
        var folder = new FolderResourcePack(dir.toFile());
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(List.of(folder));
        var pack = RandomTexturePack.load(ResourcePackTestSupport.index(manager, List.of(folder)));
        var horse = new EntityHorse(new FixtureWorld());
        horse.setHorseVariant(1 << 8);
        var composite = new ResourceLocation(horse.getHorseTexture());
        try (var scope = ResourcePackEntities.enter(horse, false)) {
            assertEquals(composite, scope.select(pack, composite));
        }
        horse.setCustomNameTag("Snow");
        try (var scope = ResourcePackEntities.enter(horse, false)) {
            assertEquals(new ResourceLocation("optifine/random/entity/horse/horse_white2.png"), scope.select(pack, composite));
            var foreign = new ResourceLocation("test", composite.getPath());
            assertEquals(foreign, scope.select(pack, foreign));
        }
        horse.setCustomNameTag("Base");
        try (var scope = ResourcePackEntities.enter(horse, false)) {
            assertEquals(new ResourceLocation("textures/entity/horse/horse_white.png"), scope.select(pack, composite));
        }
    }

    @Test
    void failedNestedDrawRestoresParentTextureAndAnimationState() {
        var sheep = new EntitySheep(new FixtureWorld());
        var yaw = CemRenderContext.parameter("head_yaw");
        var failure = new IllegalArgumentException("nested draw");
        try (var textures = ResourcePackEntities.enter(sheep, false);
             var models = CemRenderContext.enter(sheep, 0.5F)) {
            CemRenderContext.animation(1, 2, 3, 4, 5, 6);
            CemRenderContext.eyes(() -> {
                assertSame(failure, assertThrows(IllegalArgumentException.class, () -> {
                    try (var tile = ResourcePackEntities.enter(new TileEntityBeacon(), 1);
                         var nested = CemRenderContext.enter(null, 0)) {
                        assertFalse(ResourcePackEntities.allowsModelTexture());
                        assertFalse(CemRenderContext.eyes());
                        assertEquals(0, yaw.evaluate());
                        CemRenderContext.animation(7, 8, 9, 10, 11, 12);
                        throw failure;
                    }
                }));
                assertTrue(ResourcePackEntities.allowsModelTexture());
                assertTrue(CemRenderContext.eyes());
                assertEquals(4, yaw.evaluate());
                try (var nested = CemRenderContext.enter(sheep, 0)) {
                    assertFalse(CemRenderContext.eyes());
                    for (String name : List.of("limb_swing", "limb_speed", "age", "head_yaw", "head_pitch", "scale")) {
                        assertEquals(0, CemRenderContext.parameter(name).evaluate(), name);
                    }
                }
            });
            assertFalse(CemRenderContext.eyes());
            assertEquals(4, yaw.evaluate());
        }
        assertEquals(0, yaw.evaluate());
    }

    @Test
    void openTextureScopesStayOnTheirThreadAcrossRenderOwnerChanges() throws Exception {
        final Thread previous = ClientRenderThread.get();
        final Thread here = Thread.currentThread();
        ClientRenderThread.bind(here);
        try (var worker = Executors.newSingleThreadExecutor();
             var outer = ResourcePackEntities.enter(new TileEntityBeacon(), 1)) {
            assertFalse(ResourcePackEntities.allowsModelTexture());
            worker.submit(() -> {
                ClientRenderThread.bind(Thread.currentThread());
                try {
                    assertTrue(ResourcePackEntities.allowsModelTexture());
                    assertThrows(IllegalStateException.class, outer::close);
                    try (var inner = ResourcePackEntities.enter(new TileEntityBeacon(), 1)) {
                        assertFalse(ResourcePackEntities.allowsModelTexture());
                        ClientRenderThread.bind(here);
                        assertFalse(ResourcePackEntities.allowsModelTexture());
                    }
                    assertTrue(ResourcePackEntities.allowsModelTexture());
                } finally {
                    ClientRenderThread.bind(here);
                }
            }).get(10, TimeUnit.SECONDS);
            assertFalse(ResourcePackEntities.allowsModelTexture());
            try (var nested = ResourcePackEntities.enter(new TileEntityBeacon(), -1)) {
                assertThrows(IllegalStateException.class, outer::close);
                assertTrue(ResourcePackEntities.allowsModelTexture());
            }
            assertFalse(ResourcePackEntities.allowsModelTexture());
        } finally {
            ClientRenderThread.bind(previous);
        }
        assertTrue(ResourcePackEntities.allowsModelTexture());
    }

    @Test
    void standaloneEyesFailureLeavesTheNextDrawClean() {
        var sheep = new EntitySheep(new FixtureWorld());
        assertThrows(IllegalArgumentException.class, () -> CemRenderContext.eyes(() -> {
            assertTrue(CemRenderContext.eyes());
            throw new IllegalArgumentException("eyes draw");
        }));
        try (var models = CemRenderContext.enter(sheep, 0)) {
            assertFalse(CemRenderContext.eyes());
            CemRenderContext.animation(1, 2, 3, 4, 5, 6);
            var pitch = CemRenderContext.parameter("head_pitch");
            try (var explicit = new CemRenderContext(null, 0)) {
                assertEquals(0, pitch.evaluate());
            }
            assertEquals(5, pitch.evaluate());
        }
    }

    @Test
    void chestTextureUsesItsRenderedPositionAndCurrentFacing() throws IOException {
        var world = new FixtureWorld();
        var chest = new TileEntityChest();
        chest.setWorld(world);
        var pos = new BlockPos(-3, 64, 11);
        chest.setPos(pos);
        var rules = rules("textures.1=1 2 4");
        world.blocks.put(pos, Blocks.CHEST.getDefaultState().withProperty(BlockChest.FACING, EnumFacing.NORTH));
        assertEquals(4, rules.select(RandomTextureSubjects.tile(chest)));
        world.blocks.put(pos, Blocks.CHEST.getDefaultState().withProperty(BlockChest.FACING, EnumFacing.SOUTH));
        chest.updateContainingBlockInfo();
        assertEquals(1, rules.select(RandomTextureSubjects.tile(chest)));

        var moved = new BlockPos(9, 65, -12);
        world.blocks.put(moved, world.getBlockState(pos));
        chest.setPos(moved);
        chest.updateContainingBlockInfo();
        assertEquals(4, rules.select(RandomTextureSubjects.tile(chest)));
    }

    @Test
    void blockEntityTextureMatchesItsSerializedCoordinates() throws IOException {
        var tile = new TileEntityBeacon();
        tile.setWorld(new FixtureWorld());
        var rules = rules("textures.1=2\nnbt.1.x=range:(-16)-(-1)\nnbt.1.id=minecraft:beacon\ntextures.2=4");
        tile.setPos(new BlockPos(-3, 64, 0));
        assertEquals(2, rules.select(RandomTextureSubjects.tile(tile)));
        tile.setPos(new BlockPos(0, 64, 0));
        assertEquals(4, rules.select(RandomTextureSubjects.tile(tile)));
    }

    private static RandomTextureRules rules(String config) throws IOException {
        var properties = new Properties();
        properties.load(new StringReader(config));
        return RandomTextureRules.parse(properties, new TreeSet<>(List.of(1, 2, 4)), false, message -> fail(message),
                new ResourceLocation("entity.properties"), "test pack");
    }

    private static final class FixtureWorld extends World {
        private final Map<BlockPos, IBlockState> blocks = new HashMap<>();

        @Override
        public IBlockState getBlockState(BlockPos pos) {
            return blocks.getOrDefault(pos, Blocks.AIR.getDefaultState());
        }

        private FixtureWorld() {
            super(new SaveHandlerMP(), new WorldInfo(
                    new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "RandomTextureSubjectsTest"),
                    new WorldProviderSurface(), new Profiler(), true);
            provider.setWorld(this);
        }

        @Override
        public Biome getBiome(BlockPos pos) {
            return Biomes.PLAINS;
        }

        @Override
        protected IChunkProvider createChunkProvider() {
            throw new UnsupportedOperationException();
        }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return false;
        }
    }
}
