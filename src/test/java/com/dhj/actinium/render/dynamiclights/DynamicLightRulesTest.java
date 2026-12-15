package com.dhj.actinium.render.dynamiclights;

import com.dhj.actinium.api.dynamiclights.DynamicLightHandler;
import com.dhj.actinium.api.dynamiclights.DynamicLightHandlers;
import com.dhj.actinium.api.dynamiclights.ItemLightSource.StaticItemLightSource;
import com.dhj.actinium.api.dynamiclights.ItemLightSources;
import com.dhj.actinium.render.dynamiclights.DynamicLightsSettings.ExplosiveMode;
import com.dhj.actinium.render.dynamiclights.DynamicLightsSettings.Mode;
import com.dhj.actinium.render.dynamiclights.rules.PackLightDefinitions;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import com.mojang.authlib.GameProfile;
import dhj.embeddedt.embeddium.impl.render.viewport.Viewport;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyInteger;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.projectile.EntitySpectralArrow;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.SaveHandlerMP;
import net.minecraft.world.storage.WorldInfo;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynamicLightRulesTest {
    private static final String ITEM_ASSETS = "assets/celeritasdynamiclights/dynamiclights/item";

    @TempDir
    Path tempDir;

    @BeforeAll
    static void registerVanilla() {
        Bootstrap.register();
    }

    @AfterEach
    void restorePackRules() {
        reloadPacks(List.of(builtInPack()));
    }

    @Test
    void defersRuleReadsUntilEnabledAndUsesChangesFromDisabledReloads() throws Exception {
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer()) {
            int reads;

            @Override
            public IResource getResource(ResourceLocation id) throws IOException {
                reads++;
                return super.getResource(id);
            }
        };
        Path rules = tempDir.resolve("assets/minecraft/optifine/dynamic_lights.properties");
        Files.createDirectories(rules.getParent());
        Files.writeString(rules, "items=stick:3");
        var packs = List.<IResourcePack>of(builtInPack(), new FolderResourcePack(tempDir.toFile()));
        resources.reloadResources(packs);
        var options = settings();
        options.mode = Mode.OFF;
        DynamicLights.initialize(resources, options);
        assertEquals(0, resources.reads);

        options.mode = Mode.FAST;
        DynamicLights.settingsChanged();
        var stick = new ItemStack(Items.STICK);
        assertEquals(3, ItemLightSources.getLuminance(stick, () -> false));
        int reads = resources.reads;
        options.mode = Mode.OFF;
        DynamicLights.settingsChanged();
        Files.writeString(rules, "items=stick:9");
        resources.reloadResources(packs);
        assertEquals(reads, resources.reads);
        options.mode = Mode.REALTIME;
        DynamicLights.settingsChanged();
        assertEquals(9, ItemLightSources.getLuminance(stick, () -> false));
    }

    @Test
    void optifineRulesApplyToItemsAndExactEntityClassesThroughNormalQueries() throws Exception {
        Path configuration = tempDir.resolve("assets/minecraft/optifine/dynamic_lights.properties");
        Files.createDirectories(configuration.getParent());
        Files.writeString(configuration, "items=stick:15 flint:0\nentities=spectral_arrow:0\n");
        var pack = new FolderResourcePack(tempDir.toFile());
        reloadPacks(List.of(builtInPack(), pack));

        assertEquals(15, ItemLightSources.getLuminance(new ItemStack(Items.STICK), () -> false));
        assertEquals(15, ItemLightSources.getLuminance(new ItemStack(Items.STICK), () -> true));
        assertEquals(0, ItemLightSources.getLuminance(new ItemStack(Items.FLINT), () -> false));
        var world = new FixtureWorld(Blocks.AIR);
        var dropped = new EntityItem(world, 0, 0, 0, new ItemStack(Items.STICK));
        assertEquals(15, DynamicLightRules.entity(dropped, null, settings()));
        var disabled = settings();
        disabled.setDisabledEntityTypes(Set.of("minecraft:item", "minecraft:spectral_arrow"));
        assertEquals(0, DynamicLightRules.entity(dropped, null, disabled));
        var arrow = new EntitySpectralArrow(world);
        assertEquals(0, DynamicLightRules.entity(arrow, null, settings()));
        arrow.setFire(2);
        assertEquals(15, DynamicLightRules.entity(arrow, null, settings()));
        assertEquals(0, DynamicLightRules.entity(arrow, null, disabled));
        arrow.extinguish();
        assertEquals(-1, PackLightDefinitions.entity(new LightArrow(world)));

        Files.writeString(configuration, "items=stick:6\nentities=spectral_arrow:15\n");
        reloadPacks(List.of(builtInPack(), pack));
        assertEquals(6, ItemLightSources.getLuminance(new ItemStack(Items.STICK), () -> false));
        assertEquals(15, DynamicLightRules.entity(arrow, null, settings()));
        assertEquals(0, DynamicLightRules.entity(arrow, null, disabled));
        disabled.setDisabledEntityTypes(Set.of());
        disabled.entitiesLightSource = false;
        assertEquals(0, DynamicLightRules.entity(arrow, null, disabled));

        reloadPacks(List.of(builtInPack()));
        assertEquals(0, ItemLightSources.getLuminance(new ItemStack(Items.STICK), () -> false));
        assertEquals(8, DynamicLightRules.entity(arrow, null, settings()));
    }

    @Test
    void changingDisabledTypesAffectsOnlyExactRegisteredClasses() {
        var world = new FixtureWorld(Blocks.AIR);
        var arrow = new EntitySpectralArrow(world);
        var subclass = new LightArrow(world);
        var orb = new EntityXPOrb(world, 0, 0, 0, 4);
        UUID orbId = orb.getUniqueID();
        DynamicLightHandlers.registerEntityDynamicLightHandler(EntityXPOrb.class,
                entity -> orbId.equals(entity.getUniqueID()) ? entity.getXpValue() : 0);
        var settings = settings();
        int intrinsic = DynamicLightRules.entity(arrow, null, settings);
        assertTrue(intrinsic > 0);

        settings.setDisabledEntityTypes(Set.of("minecraft:spectral_arrow"));
        assertEquals(0, DynamicLightRules.entity(arrow, null, settings));
        assertTrue(DynamicLightRules.entity(subclass, null, settings) > 0);
        assertEquals(orb.getXpValue(), DynamicLightRules.entity(orb, null, settings));

        settings.setDisabledEntityTypes(Set.of("x:spectral_arrow", "minecraft:xp_orb"));
        assertEquals(intrinsic, DynamicLightRules.entity(arrow, null, settings));
        assertEquals(0, DynamicLightRules.entity(orb, null, settings));
        orb.setGlowing(true);
        assertEquals(0, DynamicLightRules.entity(orb, null, settings));
        settings.setDisabledEntityTypes(Set.of());
        assertTrue(DynamicLightRules.entity(orb, null, settings) > 0);
    }

    @Test
    void playersAndHeldItemsUseThePlayerAndEntitySwitches() {
        var world = new FixtureWorld(Blocks.AIR);
        var player = playerIn(world);
        var torch = new ItemStack(Blocks.TORCH);
        player.setHeldItem(EnumHand.MAIN_HAND, torch);
        var settings = settings();
        settings.setDisabledEntityTypes(Set.of("minecraft:player", "minecraft:item"));
        settings.waterSensitiveCheck = false;
        settings.entitiesLightSource = false;
        assertTrue(DynamicLightRules.entity(player, player, settings) > 0);
        assertTrue(DynamicLightRules.heldItems(player, torch, ItemStack.EMPTY, settings) > 0);
        assertEquals(0, DynamicLightRules.entity(player, null, settings));

        settings.entitiesLightSource = true;
        settings.selfLightSource = false;
        assertEquals(0, DynamicLightRules.entity(player, player, settings));
        assertEquals(0, DynamicLightRules.heldItems(player, torch, ItemStack.EMPTY, settings));
        assertTrue(DynamicLightRules.entity(player, null, settings) > 0);
    }

    @Test
    void shaderToggleRetiresLightsAndRetriesBusySectionsEvenWhilePaused() {
        var world = new FixtureWorld(Blocks.AIR);
        var player = playerIn(world);
        var torch = new ItemStack(Blocks.TORCH);
        player.setHeldItem(EnumHand.MAIN_HAND, torch);
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        resources.reloadResources(List.of(builtInPack()));
        var options = settings();
        options.mode = Mode.SLOW;
        options.enableWithShaders = false;
        options.adaptiveTicking = false;
        options.waterSensitiveCheck = false;
        DynamicLights.initialize(resources, options);
        var viewport = new Viewport((x, y, z, x2, y2, z2) -> true, new Vector3d());
        Set<BlockPos> lit = new HashSet<>();
        Set<BlockPos> cleared = new HashSet<>();
        try {
            DynamicLights.update(world, player, viewport, (x, y, z) -> lit.add(new BlockPos(x, y, z)), false);
            int brightness = DynamicLights.entityBrightness(player, 0);
            assertTrue(brightness > 0);
            assertFalse(lit.isEmpty());

            DynamicLights.update(world, player, viewport, (x, y, z) -> false, true);
            assertSame(LightSnapshot.EMPTY, DynamicLights.snapshot(world));
            assertEquals(0, DynamicLights.entityBrightness(player, 0));
            assertEquals(0, DynamicLights.handBrightness(player, torch, ItemStack.EMPTY, 0));
            DynamicLights.update(world, player, viewport, (x, y, z) -> cleared.add(new BlockPos(x, y, z)), true);
            assertEquals(lit, cleared);

            DynamicLights.update(world, player, viewport, (x, y, z) -> true, false);
            assertEquals(brightness, DynamicLights.entityBrightness(player, 0));
            DynamicLights.update(world, player, viewport, (x, y, z) -> false, true);
            DynamicLights.update(world, player, viewport, (x, y, z) -> true, false);
            assertEquals(brightness, DynamicLights.entityBrightness(player, 0));

            options.enableWithShaders = true;
            DynamicLights.settingsChanged();
            DynamicLights.update(world, player, viewport, (x, y, z) -> true, true);
            assertTrue(DynamicLights.handBrightness(player, torch, ItemStack.EMPTY, 0) > 0);
            options.mode = Mode.OFF;
            DynamicLights.settingsChanged();
            DynamicLights.update(world, player, viewport, (x, y, z) -> true, true);
            assertSame(LightSnapshot.EMPTY, DynamicLights.snapshot(world));
            assertEquals(0, DynamicLights.handBrightness(player, torch, ItemStack.EMPTY, 0));
        } finally {
            DynamicLights.unload(world);
        }
    }

    private static EntityPlayer playerIn(World world) {
        world.provider.setWorld(world);
        return new EntityPlayer(world, new GameProfile(UUID.randomUUID(), "player")) {
            @Override
            public boolean isSpectator() {
                return false;
            }

            @Override
            public boolean isCreative() {
                return false;
            }
        };
    }

    @Test
    void invalidOptifineEntriesDoNotDiscardValidNeighbors() throws Exception {
        Path configuration = tempDir.resolve("assets/minecraft/optifine/dynamic_lights.properties");
        Files.createDirectories(configuration.getParent());
        Files.writeString(configuration, """
                items=stick:7 missing_item:8 flint:16 diamond:-1 paper:nope stick:9 coal:4:extra
                entities=missing_entity:7 spectral_arrow:6
                """);
        reloadPacks(List.of(builtInPack(), new FolderResourcePack(tempDir.toFile())));
        assertEquals(9, ItemLightSources.getLuminance(new ItemStack(Items.STICK), () -> false));
        assertEquals(0, ItemLightSources.getLuminance(new ItemStack(Items.FLINT), () -> false));
        assertEquals(0, ItemLightSources.getLuminance(new ItemStack(Items.DIAMOND), () -> false));
        assertEquals(0, ItemLightSources.getLuminance(new ItemStack(Items.PAPER), () -> false));
        assertEquals(6, DynamicLightRules.entity(new EntitySpectralArrow(new FixtureWorld(Blocks.AIR)), null, settings()));
    }

    @Test
    void arbitraryJsonResourcesRespectPackPriorityAgainstPropertiesAndDisappearOnReload() throws Exception {
        Path lower = tempDir.resolve("lower");
        Path upper = tempDir.resolve("upper");
        Path properties = lower.resolve("assets/minecraft/optifine/dynamic_lights.properties");
        Path customJson = upper.resolve("assets/custompack/dynamiclights/item/nested/hand_light.json");
        Files.createDirectories(properties.getParent());
        Files.createDirectories(customJson.getParent());
        Files.writeString(properties, "items=stick:7\n");
        Files.writeString(customJson, """
                {"item":"minecraft:stick","luminance":15,"water_sensitive":true}
                """);
        var lowerPack = new FolderResourcePack(lower.toFile());
        var upperPack = new FolderResourcePack(upper.toFile());
        reloadPacks(List.of(builtInPack(), lowerPack, upperPack));
        assertEquals(15, ItemLightSources.getLuminance(new ItemStack(Items.STICK), () -> false));
        assertEquals(0, ItemLightSources.getLuminance(new ItemStack(Items.STICK), () -> true));

        reloadPacks(List.of(builtInPack(), upperPack, lowerPack));
        assertEquals(7, ItemLightSources.getLuminance(new ItemStack(Items.STICK), () -> false));
        Files.createDirectories(upper.resolve("assets/minecraft/optifine"));
        Files.writeString(upper.resolve("assets/minecraft/optifine/dynamic_lights.properties"), "items=stick:12\n");
        reloadPacks(List.of(builtInPack(), lowerPack, upperPack));
        assertEquals(12, ItemLightSources.getLuminance(new ItemStack(Items.STICK), () -> true));
        reloadPacks(List.of(builtInPack()));
        assertEquals(0, ItemLightSources.getLuminance(new ItemStack(Items.STICK), () -> false));
    }

    @Test
    void zipPackAddsJsonLightAndOverridesLowerProperties() throws Exception {
        Path lower = tempDir.resolve("lower/assets/minecraft/optifine/dynamic_lights.properties");
        Files.createDirectories(lower.getParent());
        Files.writeString(lower, "items=flint:3\n");
        Path zipFile = tempDir.resolve("lights.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(zipFile))) {
            zip.putNextEntry(new ZipEntry("assets/minecraft/optifine/dynamic_lights.properties"));
            zip.write("items=flint:11\n".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("assets/example/dynamiclights/item/diamond.json"));
            zip.write("{\"item\":\"minecraft:diamond\",\"luminance\":5}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        try (var zip = new FileResourcePack(zipFile.toFile())) {
            reloadPacks(List.of(builtInPack(), new FolderResourcePack(tempDir.resolve("lower").toFile()), zip));
            assertEquals(11, ItemLightSources.getLuminance(new ItemStack(Items.FLINT), () -> false));
            assertEquals(5, ItemLightSources.getLuminance(new ItemStack(Items.DIAMOND), () -> false));
        }
    }

    private static void reloadPacks(List<IResourcePack> packs) {
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        resources.reloadResources(packs);
        PackLightDefinitions.reload(ResourcePackTestSupport.index(resources, packs));
    }

    @Test
    void resourcePackReplacesAndRestoresDefinitionWhileStaticRuleRemains() throws Exception {
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        var defaults = builtInPack();
        var override = new FolderResourcePack(tempDir.toFile());
        Path directory = Files.createDirectories(tempDir.resolve(ITEM_ASSETS));
        Files.writeString(directory.resolve("fire_charge.json"), """
                {"item":"minecraft:fire_charge","luminance":4}
                """);
        Files.writeString(directory.resolve("blaze_powder.json"), """
                {"item":"minecraft:sugar","luminance":2}
                """);

        ItemStack stack = new ItemStack(Items.FIRE_CHARGE);
        ItemStack sugar = new ItemStack(Items.SUGAR);
        resources.reloadResources(List.of(defaults));
        DynamicLightRules.reload(resources);
        int defaultLight = ItemLightSources.getLuminance(stack, () -> false);
        assertTrue(defaultLight > 0);
        assertEquals(0, ItemLightSources.getLuminance(stack, () -> true));

        resources.reloadResources(List.of(defaults, override));
        DynamicLightRules.reload(resources);
        assertEquals(4, ItemLightSources.getLuminance(stack, () -> true));
        assertEquals(2, ItemLightSources.getLuminance(sugar, () -> false));
        ItemLightSources.registerItemLightSource(new StaticItemLightSource(
                new ResourceLocation("actinium", "test_static_item"), Items.SUGAR, 12, true));
        assertEquals(12, ItemLightSources.getLuminance(sugar, () -> false));
        assertEquals(0, ItemLightSources.getLuminance(sugar, () -> true));

        resources.reloadResources(List.of(defaults));
        DynamicLightRules.reload(resources);
        assertEquals(defaultLight, ItemLightSources.getLuminance(stack, () -> false));
        assertEquals(12, ItemLightSources.getLuminance(sugar, () -> false));
    }

    @Test
    void heldPistonsHaveNoDynamicLight() {
        assertAll(
                () -> assertEquals(0, ItemLightSources.getLuminance(new ItemStack(Blocks.PISTON), () -> false)),
                () -> assertEquals(0, ItemLightSources.getLuminance(new ItemStack(Blocks.STICKY_PISTON), () -> false)));
    }

    @Test
    void submersionExtinguishesTheTorchButNotGlowstoneDust() {
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        resources.reloadResources(List.of(builtInPack()));
        DynamicLightRules.reload(resources);

        var torch = new ItemStack(Blocks.TORCH);
        assertEquals(Blocks.TORCH.getDefaultState().getLightValue(), ItemLightSources.getLuminance(torch, () -> false));
        assertEquals(0, ItemLightSources.getLuminance(torch, () -> true));

        var dust = new ItemStack(Items.GLOWSTONE_DUST);
        int dry = ItemLightSources.getLuminance(dust, () -> false);
        assertTrue(dry > 0);
        assertEquals(dry, ItemLightSources.getLuminance(dust, () -> true));
    }

    @Test
    void blockStateTagOverridesTheDefaultLight() {
        var block = new VariableLightBlock();
        var stack = new ItemStack(new ItemBlock(block), 1, 2);
        int defaultLight = block.getDefaultState().getLightValue();
        assertEquals(defaultLight, ItemLightSources.getLuminance(stack, () -> false));

        var properties = new NBTTagCompound();
        properties.setString("light", "7");
        properties.setString("unknown", "4");
        var tag = new NBTTagCompound();
        tag.setTag("BlockStateTag", properties);
        stack.setTagCompound(tag);
        assertEquals(7, ItemLightSources.getLuminance(stack, () -> false));

        properties.setString("light", "invalid");
        assertEquals(defaultLight, ItemLightSources.getLuminance(stack, () -> false));
    }

    @Test
    void submergedHandlersDoNotSuppressDryContributionsFromSameOrParentClass() {
        DynamicLightHandlers.registerTileEntityDynamicLightHandler(ParentLightTile.class, tile -> 5);
        DynamicLightHandlers.registerTileEntityDynamicLightHandler(LightTile.class, tile -> 7);
        DynamicLightHandlers.registerTileEntityDynamicLightHandler(LightTile.class,
                DynamicLightHandler.makeHandler(tile -> 12, tile -> true));

        var tile = new LightTile();
        assertTrue(DynamicLightRules.hasTileHandlers());
        assertEquals(12, DynamicLightHandlers.getLuminanceFrom(tile, () -> false));
        assertEquals(7, DynamicLightHandlers.getLuminanceFrom(tile, () -> true));
        assertEquals(5, DynamicLightHandlers.getLuminanceFrom(new InheritedLightTile(), () -> true));

        var settings = settings();
        settings.blockEntitiesLightSource = false;
        assertEquals(0, DynamicLightRules.tileEntity(tile, settings));
        settings.blockEntitiesLightSource = true;
        assertEquals(12, DynamicLightRules.tileEntity(tile, settings));
        tile.invalidate();
        assertEquals(0, DynamicLightRules.tileEntity(tile, settings));
    }

    @Test
    void fancyTntGetsBrighterAsFuseRunsOutAndCanBeDisabled() {
        var settings = settings();
        var tnt = new EntityTNTPrimed(new FixtureWorld(Blocks.AIR));
        settings.tntLightingMode = ExplosiveMode.FANCY;
        tnt.setFuse(70);
        int early = DynamicLightRules.entity(tnt, null, settings);
        tnt.setFuse(20);
        int late = DynamicLightRules.entity(tnt, null, settings);
        assertTrue(early > 0 && late > early);

        settings.tntLightingMode = ExplosiveMode.SIMPLE;
        int simple = DynamicLightRules.entity(tnt, null, settings);
        tnt.setFuse(70);
        assertEquals(simple, DynamicLightRules.entity(tnt, null, settings));
        settings.tntLightingMode = ExplosiveMode.OFF;
        assertEquals(0, DynamicLightRules.entity(tnt, null, settings));
    }

    @Test
    void registeredEntityContributionCanRaiseIntrinsicLightAndObeysEntitySetting() {
        var settings = settings();
        var arrow = new LightArrow(new FixtureWorld(Blocks.AIR));
        int intrinsic = DynamicLightRules.entity(arrow, null, settings);
        assertTrue(intrinsic > 0);

        DynamicLightHandlers.registerEntityDynamicLightHandler(LightArrow.class, entity -> intrinsic + 1);
        assertEquals(intrinsic + 1, DynamicLightRules.entity(arrow, null, settings));
        settings.entitiesLightSource = false;
        assertEquals(0, DynamicLightRules.entity(arrow, null, settings));
    }

    private DynamicLightsSettings settings() {
        return DynamicLightsSettings.load(tempDir.resolve("dynamiclights.cfg").toFile());
    }

    private static FolderResourcePack builtInPack() {
        return new FolderResourcePack(Path.of(System.getProperty("actinium.projectRoot", "."), "src/main/resources").toFile());
    }

    private static class ParentLightTile extends TileEntity {
    }

    private static final class LightTile extends ParentLightTile {
    }

    private static final class InheritedLightTile extends ParentLightTile {
    }

    private static final class LightArrow extends EntitySpectralArrow {
        private LightArrow(World world) {
            super(world);
        }
    }

    private static final class FixtureWorld extends World {
        private final IBlockState state;

        private FixtureWorld(Block block) {
            super(new SaveHandlerMP(), new WorldInfo(
                    new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "DynamicLightRulesTest"),
                    new WorldProviderSurface(), new Profiler(), true);
            state = block.getDefaultState();
        }

        @Override
        public IBlockState getBlockState(BlockPos pos) {
            return state;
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

    private static final class VariableLightBlock extends Block {
        private static final PropertyInteger LIGHT = PropertyInteger.create("light", 0, 15);

        private VariableLightBlock() {
            super(Material.ROCK);
            setDefaultState(getDefaultState().withProperty(LIGHT, 3));
        }

        @Override
        protected BlockStateContainer createBlockState() {
            return new BlockStateContainer(this, LIGHT);
        }

        @Override
        public IBlockState getStateFromMeta(int meta) {
            return getDefaultState().withProperty(LIGHT, meta);
        }

        @Override
        public int getLightValue(IBlockState state) {
            return state.getValue(LIGHT);
        }
    }
}
