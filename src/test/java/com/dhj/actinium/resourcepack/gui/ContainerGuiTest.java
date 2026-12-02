package com.dhj.actinium.resourcepack.gui;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiDispenser;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityDropper;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityShulkerBox;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static net.minecraft.init.Biomes.PLAINS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContainerGuiTest {
    private static final ResourceLocation RULE = new ResourceLocation("optifine/gui/container/test.properties");

    @TempDir
    Path directory;

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void everyContainerHasItsOwnTextureMappingAndCreativeUsesExplicitPaths() throws Exception {
        for (ContainerGui container : ContainerGui.values()) {
            String texture = container == ContainerGui.CREATIVE ? "texture.container/creative_inventory/tab_items" : "texture";
            var rule = parse("container=" + container.name() + "\n" + texture + "=replacement");
            ResourceLocation original = container == ContainerGui.CREATIVE
                    ? new ResourceLocation("textures/gui/container/creative_inventory/tab_items.png") : container.texture();
            assertEquals(Map.of(original, new ResourceLocation("optifine/gui/container/replacement.png")), rule.textures());
        }
        assertThrows(IllegalArgumentException.class, () -> parse("container=creative\ntexture=unused"));
        var dispenser = new GuiDispenser(new InventoryPlayer(null), new TileEntityDropper());
        assertEquals(ContainerGui.DISPENSER, ContainerGui.of(dispenser));
        assertNull(ContainerGui.of(new GuiScreen() {}));
    }

    @Test
    void texturePathsResolveRelativeNamesNamespacesAndPerTextureOverrides() throws Exception {
        var rule = parse("""
                container=chest
                texture=base
                texture.container/generic_54.png=./nested/../selected.png
                texture.container/inventory=~/shared/inventory
                texture.container/beacon=test:textures/custom/beacon
                texture.container/anvil=/shared/anvil
                """);
        assertEquals(new ResourceLocation("optifine/gui/container/selected.png"), rule.textures().get(ContainerGui.CHEST.texture()));
        assertEquals(new ResourceLocation("optifine/shared/inventory.png"), rule.textures().get(ContainerGui.INVENTORY.texture()));
        assertEquals(new ResourceLocation("test:textures/custom/beacon.png"), rule.textures().get(ContainerGui.BEACON.texture()));
        assertEquals(new ResourceLocation("optifine/shared/anvil.png"), rule.textures().get(ContainerGui.ANVIL.texture()));
        assertThrows(IllegalArgumentException.class, () -> parse("container=chest\ntexture=../../../../escape"));
    }

    @Test
    void generalConditionsUseTheScreenNameBiomeAndCurrentContainerHeight() throws Exception {
        var rule = parse("""
                container=furnace
                texture=furnace
                name=ipattern:Forge *?
                biomes=IcePlains minecraft:plains
                heights=10-30 64 90-110
                """);
        assertTrue(rule.matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 64, "forge A1", null)));
        assertTrue(rule.matches(new ContainerSubject(ContainerGui.FURNACE, Biomes.ICE_PLAINS, 30, "Forge AB", null)));
        assertFalse(rule.matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 63, "Forge AB", null)));
        assertFalse(rule.matches(new ContainerSubject(ContainerGui.FURNACE, Biomes.DESERT, 64, "Forge AB", null)));
        assertFalse(rule.matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 64, "Forge ", null)));
        assertFalse(rule.matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 64, null, null)));
        assertFalse(rule.matches(new ContainerSubject(ContainerGui.ANVIL, PLAINS, 64, "Forge AB", null)));
        assertTrue(parse("container=furnace\ntexture=furnace\nname=regex:Forge [0-9]+")
                .matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 64, "Forge 19", null)));
        assertTrue(parse("container=furnace\ntexture=furnace\nname=iregex:FORGE [a-z]+")
                .matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 64, "forge name", null)));
        var secret = parse("container=furnace\ntexture=furnace\nname=!ipattern:Secret*\nbiomes=!desert");
        assertTrue(secret.matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 64, "SECRET\nFurnace", null)));
        assertFalse(secret.matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 64, "Public furnace", null)));
        assertFalse(secret.matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 64, null, null)));
        var literal = parse("container=furnace\ntexture=furnace\nname=Custom: Furnace");
        assertTrue(literal.matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 64, "Custom: Furnace", null)));
        assertFalse(literal.matches(new ContainerSubject(ContainerGui.FURNACE, PLAINS, 64, "custom: Furnace", null)));
    }

    @Test
    void chestFlagsAndBeaconLevelsFilterOnlyTheCorrespondingContainer() throws Exception {
        var chest = parse("container=chest\ntexture=chest\nlarge=true\ntrapped=true\nchristmas=false\nender=false");
        assertTrue(chest.matches(subject(ContainerGui.CHEST, new ContainerSubject.Chest(true, true, false, false))));
        for (var details : List.of(new ContainerSubject.Chest(false, true, false, false),
                new ContainerSubject.Chest(true, false, false, false), new ContainerSubject.Chest(true, true, true, false),
                new ContainerSubject.Chest(true, true, false, true))) {
            assertFalse(chest.matches(subject(ContainerGui.CHEST, details)));
        }
        assertFalse(chest.matches(subject(ContainerGui.CHEST, null)));
        var beacon = parse("container=beacon\ntexture=beacon\nlevels=2-4");
        assertTrue(beacon.matches(subject(ContainerGui.BEACON, new ContainerSubject.Beacon(3))));
        assertFalse(beacon.matches(subject(ContainerGui.BEACON, new ContainerSubject.Beacon(1))));
        assertFalse(beacon.matches(subject(ContainerGui.BEACON, null)));
        assertTrue(ResourcePackGuis.christmas(LocalDate.of(2026, 12, 24)));
        assertTrue(ResourcePackGuis.christmas(LocalDate.of(2026, 12, 26)));
        assertFalse(ResourcePackGuis.christmas(LocalDate.of(2026, 12, 23)));
        assertFalse(ResourcePackGuis.christmas(LocalDate.of(2026, 12, 27)));
    }

    @Test
    void horseDispenserAndShulkerConditionsUseVariantsAndDyeNames() throws Exception {
        var horse = parse("container=horse\ntexture=horse\nvariants=horse donkey mule llama\ncolors=red lightBlue");
        assertTrue(horse.matches(subject(ContainerGui.HORSE, new ContainerSubject.Horse("llama", EnumDyeColor.RED))));
        assertTrue(horse.matches(subject(ContainerGui.HORSE, new ContainerSubject.Horse("llama", EnumDyeColor.LIGHT_BLUE))));
        assertFalse(horse.matches(subject(ContainerGui.HORSE, new ContainerSubject.Horse("llama", EnumDyeColor.BLACK))));
        assertFalse(horse.matches(subject(ContainerGui.HORSE, new ContainerSubject.Horse("llama", null))));
        for (String variant : List.of("horse", "donkey", "mule")) {
            assertTrue(horse.matches(subject(ContainerGui.HORSE, new ContainerSubject.Horse(variant, null))));
        }
        assertFalse(horse.matches(subject(ContainerGui.HORSE, new ContainerSubject.Horse(null, null))));
        assertTrue(parse("container=horse\ntexture=horse").matches(subject(ContainerGui.HORSE, new ContainerSubject.Horse(null, null))));
        var dispenser = parse("container=dispenser\ntexture=dropper\nvariants=dropper");
        assertTrue(dispenser.matches(subject(ContainerGui.DISPENSER, new ContainerSubject.Dispenser("dropper"))));
        assertFalse(dispenser.matches(subject(ContainerGui.DISPENSER, new ContainerSubject.Dispenser("dispenser"))));
        var shulker = parse("container=shulker_box\ntexture=box\ncolors=silver");
        assertTrue(shulker.matches(subject(ContainerGui.SHULKER_BOX, new ContainerSubject.Shulker(EnumDyeColor.SILVER))));
        assertFalse(shulker.matches(subject(ContainerGui.SHULKER_BOX, new ContainerSubject.Shulker(EnumDyeColor.WHITE))));
    }

    @Test
    void professionRulesMatchVanillaAliasesNamedCareersAndModdedRegistries() throws Exception {
        var rule = parse("container=villager\ntexture=trades\nprofessions=farmer:fisherman 1:2 blacksmith:armor,tool test:merchant:2");
        assertTrue(rule.usesCareer());
        assertTrue(rule.matches(subject(ContainerGui.VILLAGER, new ContainerSubject.Villager(new ResourceLocation("farmer"), 2))));
        assertTrue(rule.matches(subject(ContainerGui.VILLAGER, new ContainerSubject.Villager(new ResourceLocation("librarian"), 2))));
        assertTrue(rule.matches(subject(ContainerGui.VILLAGER, new ContainerSubject.Villager(new ResourceLocation("smith"), 3))));
        assertTrue(rule.matches(subject(ContainerGui.VILLAGER, new ContainerSubject.Villager(new ResourceLocation("test:merchant"), 2))));
        assertFalse(rule.matches(subject(ContainerGui.VILLAGER, new ContainerSubject.Villager(new ResourceLocation("farmer"), 1))));
        assertFalse(rule.matches(subject(ContainerGui.VILLAGER, new ContainerSubject.Villager(new ResourceLocation("farmer"), 0))));
        var professionOnly = parse("container=villager\ntexture=trades\nprofessions=minecraft:farmer");
        assertFalse(professionOnly.usesCareer());
        assertTrue(professionOnly.matches(subject(ContainerGui.VILLAGER, new ContainerSubject.Villager(new ResourceLocation("farmer"), 0))));
    }

    @Test
    void zeroCareerSelectsTheUnassignedVillagerGui() throws Exception {
        String root = "optifine/gui/container/";
        write(directory, root + "z.properties", "container=villager\ntexture=assigned");
        write(directory, root + "assigned.png", "image");
        write(directory, root + "unassigned.png", "image");
        for (String professions : List.of("farmer:0 test:merchant:0", "0:00 test:merchant:00")) {
            write(directory, root + "a.properties", "container=villager\ntexture=unassigned\nprofessions=" + professions);
            var pack = ContainerPack.load(index(List.of(new FolderResourcePack(directory.toFile()))));
            var gui = ContainerGui.VILLAGER;
            assertTrue(pack.usesCareer(gui));
            for (String profession : List.of("minecraft:farmer", "test:merchant")) {
                assertEquals(new ResourceLocation(root + "unassigned.png"), pack.select(gui.texture(),
                        subject(gui, new ContainerSubject.Villager(new ResourceLocation(profession), 0))));
                assertEquals(new ResourceLocation(root + "assigned.png"), pack.select(gui.texture(),
                        subject(gui, new ContainerSubject.Villager(new ResourceLocation(profession), 1))));
            }
            assertEquals(new ResourceLocation(root + "assigned.png"), pack.select(gui.texture(),
                    subject(gui, new ContainerSubject.Villager(new ResourceLocation("librarian"), 0))));
        }
    }

    @Test
    void blockSubjectsReadActualTilePropertiesAndPreserveContainerCoordinates() throws Exception {
        var position = new BlockPos(7, 89, -4);
        var beacon = new TileEntityBeacon();
        var tag = new NBTTagCompound();
        tag.setInteger("Levels", 3);
        beacon.readFromNBT(tag);
        var access = new BlockAccess(beacon);
        var subject = ContainerSubject.block(ContainerGui.BEACON, access, position, "Beacon title", false);
        assertEquals(89, subject.height());
        assertSame(Biomes.PLAINS, subject.biome());
        assertEquals("Beacon title", subject.name());
        assertTrue(parse("container=beacon\ntexture=beacon\nlevels=3").matches(subject));
        var chest = new TileEntityChest();
        chest.adjacentChestXPos = new TileEntityChest();
        assertTrue(parse("container=chest\ntexture=chest\nlarge=true\nchristmas=true")
                .matches(ContainerSubject.block(ContainerGui.CHEST, new BlockAccess(chest), position, "Chest", true)));
        assertTrue(parse("container=chest\ntexture=ender\nender=true\nlarge=false\nchristmas=false")
                .matches(ContainerSubject.block(ContainerGui.CHEST, new BlockAccess(new TileEntityEnderChest()), position, "Ender", true)));
        assertTrue(parse("container=dispenser\ntexture=dropper\nvariants=dropper")
                .matches(ContainerSubject.block(ContainerGui.DISPENSER, new BlockAccess(new TileEntityDropper()), position, null, false)));
        assertTrue(parse("container=shulker_box\ntexture=box\ncolors=red")
                .matches(ContainerSubject.block(ContainerGui.SHULKER_BOX, new BlockAccess(new TileEntityShulkerBox(EnumDyeColor.RED)), position, null, false)));
    }

    @Test
    void packPriorityFilenameOrderAndReloadsDetermineTheSelectedTexture() throws Exception {
        Path base = directory.resolve("base");
        write(base, "optifine/gui/container/a.properties", "container=furnace\ntexture=first");
        write(base, "optifine/gui/container/z.properties", "container=furnace\ntexture=last");
        write(base, "optifine/gui/container/first.png", "image");
        write(base, "optifine/gui/container/last.png", "image");
        write(base, "optifine/gui/container/top.png", "image");
        Path zip = directory.resolve("top.zip");
        try (var output = new ZipOutputStream(Files.newOutputStream(zip))) {
            output.putNextEntry(new ZipEntry("assets/minecraft/optifine/gui/container/zz.properties"));
            output.write("container=furnace\ntexture=top".getBytes(StandardCharsets.ISO_8859_1));
            output.closeEntry();
        }
        var folder = new FolderResourcePack(base.toFile());
        var zipped = new FileResourcePack(zip.toFile());
        var module = new ResourcePackGuis.Module();
        var index = index(List.of(folder, zipped));
        ContainerPack top = module.finish(module.prepare(index), index, null);
        var subject = subject(ContainerGui.FURNACE, null);
        var original = ContainerGui.FURNACE.texture();
        assertEquals(new ResourceLocation("optifine/gui/container/top.png"), top.select(original, subject));
        ContainerPack bottom = ContainerPack.load(index(List.of(folder)));
        assertEquals(new ResourceLocation("optifine/gui/container/first.png"), bottom.select(original, subject));
        assertSame(original, top.select(original, subject(ContainerGui.INVENTORY, null)));
        Files.delete(base.resolve("assets/minecraft/optifine/gui/container/a.properties"));
        Files.delete(base.resolve("assets/minecraft/optifine/gui/container/z.properties"));
        ContainerPack removed = ContainerPack.load(index(List.of(folder)));
        assertSame(original, removed.select(original, subject));
        assertEquals(new ResourceLocation("optifine/gui/container/first.png"), bottom.select(original, subject));
        zipped.close();
    }

    @Test
    void samePathRulesInDifferentPacksRemainIndependent() throws Exception {
        String root = "optifine/gui/container/";
        Path base = directory.resolve("base"), upper = directory.resolve("upper");
        write(base, root + "a.properties", "container=furnace\ntexture=base");
        write(upper, root + "a.properties", "container=furnace\nname=Kiln\ntexture=named");
        write(upper, root + "z.properties", "container=furnace\nname=Forge\ntexture=forge");
        var folder = new FolderResourcePack(base.toFile());
        var top = new FolderResourcePack(upper.toFile());
        var gui = ContainerGui.FURNACE;
        var pack = ContainerPack.load(index(List.of(folder, top)));
        for (var entry : Map.of("Kiln", "named", "Forge", "forge", "Other", "base").entrySet()) {
            var furnace = new ContainerSubject(gui, PLAINS, 64, entry.getKey(), null);
            assertEquals(new ResourceLocation(root + entry.getValue() + ".png"), pack.select(gui.texture(), furnace));
        }
        write(upper, root + "a.properties", "container=unknown\ntexture=bad");
        var reloaded = ContainerPack.load(index(List.of(folder, top)));
        assertEquals(new ResourceLocation(root + "base.png"), reloaded.select(gui.texture(), subject(gui, null)));
    }

    @Test
    void theFirstMatchingRuleOwnsAllMappingsForItsContainer() throws Exception {
        Path base = directory.resolve("base");
        write(base, "optifine/gui/container/a.properties", "container=chest\ntexture.container/inventory=inventory");
        write(base, "optifine/gui/container/z.properties", "container=chest\ntexture=chest");
        write(base, "optifine/gui/container/inventory.png", "image");
        write(base, "optifine/gui/container/chest.png", "image");
        ContainerPack pack = ContainerPack.load(index(List.of(new FolderResourcePack(base.toFile()))));
        var subject = subject(ContainerGui.CHEST, new ContainerSubject.Chest(false, false, false, false));
        assertSame(ContainerGui.CHEST.texture(), pack.select(ContainerGui.CHEST.texture(), subject));
        assertEquals(new ResourceLocation("optifine/gui/container/inventory.png"), pack.select(ContainerGui.INVENTORY.texture(), subject));
    }

    @Test
    void missingTexturePreservesOtherMappingsAndTheFirstMatchingRule() throws Exception {
        String root = "optifine/gui/container/";
        write(directory, root + "a.properties", """
                container=chest
                texture=missing
                texture.container/inventory=inventory
                """);
        write(directory, root + "z.properties", """
                container=chest
                texture=later
                texture.container/inventory=later
                """);
        write(directory, root + "inventory.png", "image");
        write(directory, root + "later.png", "image");
        var index = index(List.of(new FolderResourcePack(directory.toFile())));
        var module = new ResourcePackGuis.Module();
        ContainerPack pack = module.finish(module.prepare(index), index, null);
        var subject = subject(ContainerGui.CHEST, new ContainerSubject.Chest(false, false, false, false));
        assertEquals(new ResourceLocation(root + "missing.png"), pack.select(ContainerGui.CHEST.texture(), subject));
        assertEquals(new ResourceLocation(root + "inventory.png"), pack.select(ContainerGui.INVENTORY.texture(), subject));
    }

    @Test
    void invalidRulesFailParsingAndAreLoggedWithoutBlockingOtherResources() throws Exception {
        for (String properties : List.of("container=unknown\ntexture=image", "container=chest", "container=chest\ntexture=",
                "container=chest\ntexture=image\ncolors=unknown", "container=chest\ntexture=image\nvariants=horse",
                "container=villager\ntexture=image\nprofessions=farmer:unknown",
                "container=villager\ntexture=image\nprofessions=farmer:-1",
                "container=villager\ntexture=image\nprofessions=test:merchant:-1",
                "container=furnace\ntexture=image\nname=regex:[")) {
            assertThrows(IllegalArgumentException.class, () -> parse(properties), properties);
        }
        Path base = directory.resolve("base");
        write(base, "optifine/gui/container/a.properties", "container=chest\ntexture=image\ncolors=unknown");
        write(base, "optifine/gui/container/b.properties", "container=chest\ntexture=valid");
        write(base, "optifine/gui/container/valid.png", "image");
        ContainerPack pack = ContainerPack.load(index(List.of(new FolderResourcePack(base.toFile()))));
        assertEquals(new ResourceLocation("optifine/gui/container/valid.png"), pack.select(ContainerGui.CHEST.texture(),
                subject(ContainerGui.CHEST, new ContainerSubject.Chest(false, false, false, false))));
    }

    @Test
    void invalidChestFlagKeepsTheOtherConditionsAndTexture() throws Exception {
        String root = "optifine/gui/container/";
        write(directory, root + "a.properties", "container=chest\ntexture=trapped\nlarge=yes\ntrapped=TRUE");
        write(directory, root + "trapped.png", "image");
        var pack = ContainerPack.load(index(List.of(new FolderResourcePack(directory.toFile()))));
        var gui = ContainerGui.CHEST;
        for (boolean large : List.of(false, true)) {
            var trapped = subject(gui, new ContainerSubject.Chest(large, true, false, false));
            var normal = subject(gui, new ContainerSubject.Chest(large, false, false, false));
            assertEquals(new ResourceLocation(root + "trapped.png"), pack.select(gui.texture(), trapped));
            assertEquals(gui.texture(), pack.select(gui.texture(), normal));
        }
    }

    @Test
    void unknownBiomeDoesNotDiscardTheRemainingContainerBiomes() throws Exception {
        String root = "optifine/gui/container/";
        write(directory, root + "a.properties", "container=furnace\ntexture=hot\nbiomes=unknown Nether");
        write(directory, root + "b.properties", "container=furnace\ntexture=cold\nbiomes=!Nether");
        write(directory, root + "hot.png", "image");
        write(directory, root + "cold.png", "image");
        var pack = ContainerPack.load(index(List.of(new FolderResourcePack(directory.toFile()))));
        var furnace = ContainerGui.FURNACE;
        assertEquals(new ResourceLocation(root + "hot.png"), pack.select(furnace.texture(),
                new ContainerSubject(furnace, Biomes.HELL, 64, null, null)));
        assertEquals(new ResourceLocation(root + "cold.png"), pack.select(furnace.texture(),
                new ContainerSubject(furnace, PLAINS, 64, null, null)));
        assertFalse(parse("container=furnace\ntexture=hot\nbiomes=unknown").matches(subject(furnace, null)));
    }

    @Test
    void beaconTextureUsesBothHeightAndLevelRanges() throws Exception {
        String root = "optifine/gui/container/";
        Path folder = directory.resolve("beacon");
        write(folder, root + "beacon.png", "image");
        var pack = new FolderResourcePack(folder.toFile());
        var gui = ContainerGui.BEACON;
        var replacement = new ResourceLocation(root + "beacon.png");
        for (String heights : List.of("32, 80-64", "64,oops", "")) {
            write(folder, root + "a.properties", "container=beacon\ntexture=beacon\nlevels=0,4-2\nheights=" + heights);
            var rules = ContainerPack.load(index(List.of(pack)));
            assertEquals(heights.isEmpty() ? gui.texture() : replacement, rules.select(gui.texture(),
                    new ContainerSubject(gui, PLAINS, 80, null, new ContainerSubject.Beacon(2))));
            assertEquals(heights.equals("64,oops") ? replacement : gui.texture(), rules.select(gui.texture(),
                    new ContainerSubject(gui, PLAINS, 63, null, new ContainerSubject.Beacon(4))));
            assertSame(gui.texture(), rules.select(gui.texture(),
                    new ContainerSubject(gui, PLAINS, 64, null, new ContainerSubject.Beacon(1))));
        }
    }

    private static ContainerRule parse(String text) throws Exception {
        var properties = new Properties();
        properties.load(new StringReader(text));
        return ContainerRule.parse(RULE, properties);
    }

    private static ContainerSubject subject(ContainerGui gui, ContainerSubject.Details details) {
        return new ContainerSubject(gui, PLAINS, 64, "Container", details);
    }

    private static void write(Path pack, String path, String content) throws Exception {
        Path file = pack.resolve("assets/minecraft/" + path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private static ResourcePackIndex index(List<IResourcePack> packs) {
        var manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        manager.reloadResources(packs);
        return ResourcePackTestSupport.index(manager, packs);
    }

    private record BlockAccess(TileEntity tile) implements IBlockAccess {
        @Override public TileEntity getTileEntity(BlockPos pos) { return tile; }
        @Override public int getCombinedLight(BlockPos pos, int minimum) { return 0; }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public boolean isAirBlock(BlockPos pos) { return true; }
        @Override public Biome getBiome(BlockPos pos) { return Biomes.PLAINS; }
        @Override public int getStrongPower(BlockPos pos, EnumFacing direction) { return 0; }
        @Override public WorldType getWorldType() { return WorldType.DEFAULT; }
        @Override public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) { return false; }
    }
}
