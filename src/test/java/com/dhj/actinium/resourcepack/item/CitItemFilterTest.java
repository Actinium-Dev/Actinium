package com.dhj.actinium.resourcepack.item;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Bootstrap;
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

    private CitSnapshot load() {
        var pack = new FolderResourcePack(directory.toFile());
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        resources.reloadResources(List.of(pack));
        var index = ResourcePackTestSupport.index(resources, List.of(pack));
        var module = new CitModule();
        return module.finish(module.prepare(index), index, null);
    }
}
