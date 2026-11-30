package com.dhj.actinium.resourcepack.item;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class CitItemFilterTest {
    @TempDir Path directory;

    @BeforeAll
    static void bootstrap() { Bootstrap.register(); }

    @Test
    void resolvesMixedListsReversedIdsAndImplicitItems() throws Exception {
        String root = "optifine/cit/";
        Path folder = Files.createDirectories(directory.resolve("assets/minecraft/" + root));
        Path rule = folder.resolve("iron_helmet.properties");
        Files.createFile(folder.resolve("custom.png"));
        String armor = "type=armor\ntexture=custom\n";
        int first = Item.getIdFromItem(Items.IRON_HELMET);
        int last = Item.getIdFromItem(Items.IRON_BOOTS);
        Files.writeString(rule, armor + "matchItems=" + last + "-" + first + " absent:gear minecraft:diamond_helmet");
        var snapshot = load();
        var image = new ResourceLocation(root + "custom.png");
        for (Item item : List.of(Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_BOOTS, Items.DIAMOND_HELMET)) {
            assertEquals(image, snapshot.first(CitRule.Type.ARMOR, new ItemStack(item), CitConditions.Hand.MAIN).textures().get(""));
        }
        assertNull(snapshot.first(CitRule.Type.ARMOR, new ItemStack(Items.GOLDEN_BOOTS), CitConditions.Hand.MAIN));
        Files.writeString(rule, armor + "items=\nmatchItems=minecraft:iron_helmet");
        assertNull(load().first(CitRule.Type.ARMOR, new ItemStack(Items.IRON_HELMET), CitConditions.Hand.MAIN));
        Files.writeString(rule, armor);
        assertEquals(image, load().first(CitRule.Type.ARMOR, new ItemStack(Items.IRON_HELMET), CitConditions.Hand.MAIN).textures().get(""));
        Files.writeString(rule, "type=elytra\ntexture=custom");
        var elytra = load();
        assertEquals(image, elytra.first(CitRule.Type.ELYTRA, new ItemStack(Items.ELYTRA), CitConditions.Hand.MAIN).textures().get(""));
        assertNull(elytra.first(CitRule.Type.ELYTRA, new ItemStack(Items.IRON_HELMET), CitConditions.Hand.MAIN));
        Files.writeString(rule, "type=enchantment\ntexture=custom\nitems=absent:gear");
        assertNull(load().first(CitRule.Type.ENCHANTMENT, new ItemStack(Items.IRON_HELMET), CitConditions.Hand.MAIN));
    }

    @Test
    void selectsArmorByDamageAndStackIntervals() throws Exception {
        Path folder = Files.createDirectories(directory.resolve("assets/minecraft/optifine/cit"));
        Files.createFile(folder.resolve("custom.png"));
        Path rule = folder.resolve("iron_helmet.properties");
        String base = "type=armor\ntexture=custom\n";
        Files.writeString(rule, base + "damage=5-3\ndamageMask=015\nstackSize=2-");
        var snapshot = load();
        ItemStack helmet = new ItemStack(Items.IRON_HELMET, 2, 21);
        assertNotNull(snapshot.first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY));
        helmet.setItemDamage(18);
        assertNull(snapshot.first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY));
        helmet.setItemDamage(19);
        helmet.setCount(65535);
        assertNotNull(snapshot.first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY));
        helmet.setCount(65536);
        assertNull(snapshot.first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY));
        helmet.setCount(1);
        Files.writeString(rule, base + "damageMask=invalid");
        assertNotNull(load().first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY));
        Files.writeString(rule, base + "damage=19\ndamageMask=invalid");
        assertNotNull(load().first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY));
    }

    @Test
    void interpretsEmptyConditionsUsingTheRuleDirectory() throws Exception {
        ItemStack helmet = new ItemStack(Items.IRON_HELMET);
        helmet.setItemDamage(helmet.getMaxDamage());
        for (String root : List.of("optifine", "mcpatcher")) {
            Path folder = Files.createDirectories(directory.resolve("assets/minecraft/" + root + "/cit"));
            Files.createFile(folder.resolve("custom.png"));
            Path rule = folder.resolve("iron_helmet.properties");
            for (String property : List.of("damage=", "stackSize=")) {
                Files.writeString(rule, "type=armor\ntexture=custom\n" + property);
                var match = load().first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY);
                if (root.equals("optifine")) assertNull(match, property);
                else assertNotNull(match, property);
            }
            Files.writeString(rule, "type=armor\ntexture=custom\ndamage=100%\ndamageMask=1");
            var percent = load().first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY);
            if (root.equals("optifine")) assertNull(percent);
            else assertNotNull(percent);
            Files.delete(rule);
        }
    }

    @Test
    void reloadsEnchantmentFiltersForGlintSelection() throws Exception {
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.addEnchantment(Enchantments.SHARPNESS, 1);
        sword.addEnchantment(Enchantments.UNBREAKING, 3);
        String base = "type=enchantment\ntexture=glint\n";
        Path folder = Files.createDirectories(directory.resolve("assets/minecraft/optifine/cit"));
        Files.createFile(folder.resolve("glint.png"));
        Path rule = folder.resolve("glint.properties");
        Files.writeString(rule, base + "enchantmentIDs=sharpness\nenchantmentLevels=3");
        assertEquals(new ResourceLocation("optifine/cit/glint.png"),
            load().glints(sword, CitConditions.Hand.MAIN).getFirst().texture());
        for (String filter : List.of("enchantmentLevels=3", "enchantmentIDs=", "enchantmentIDs=sharpness\nenchantmentLevels=")) {
            Files.writeString(rule, base + filter);
            assertEquals(List.of(), load().glints(sword, CitConditions.Hand.MAIN), filter);
        }
        Files.delete(rule);
        Path legacy = Files.createDirectories(directory.resolve("assets/minecraft/mcpatcher/cit"));
        Files.createFile(legacy.resolve("glint.png"));
        Files.writeString(legacy.resolve("glint.properties"), base + "enchantmentLevels=4");
        assertEquals(new ResourceLocation("mcpatcher/cit/glint.png"),
            load().glints(sword, CitConditions.Hand.MAIN).getFirst().texture());
    }

    private CitSnapshot load() {
        var pack = new FolderResourcePack(directory.toFile());
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        resources.reloadResources(List.of(pack));
        var index = ResourcePackTestSupport.index(resources, List.of(pack));
        var module = new CitModule();
        return module.finish(module.prepare(index), index, null);
    }
}
