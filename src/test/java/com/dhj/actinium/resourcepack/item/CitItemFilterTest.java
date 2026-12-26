package com.dhj.actinium.resourcepack.item;

import com.dhj.actinium.resourcepack.ResourcePackTestSupport;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.EnumHandSide;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CitItemFilterTest {
    @TempDir Path directory;

    @BeforeAll
    static void bootstrap() { Bootstrap.register(); }

    @Test
    void modernArmorSortsByLayerThenWeightThenDirectoryBeforeFilename() throws Exception {
        Path folder = Files.createDirectories(directory.resolve("assets/minecraft/optifine/cit"));
        Path nested = Files.createDirectories(folder.resolve("a"));
        Files.createFile(folder.resolve("root.png"));
        Files.createFile(nested.resolve("inner.png"));
        String armor = "type=armor\nitems=iron_helmet\n";
        Files.writeString(folder.resolve("z.properties"), armor + "texture=root\nlayer=0\nweight=1");
        Path other = nested.resolve("a.properties");
        var helmet = new ItemStack(Items.IRON_HELMET);
        var root = new ResourceLocation("optifine/cit/root.png");
        var inner = new ResourceLocation("optifine/cit/a/inner.png");
        Files.writeString(other, armor + "texture=inner\nlayer=1\nweight=10");
        assertEquals(root, load().first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY).textures().get(""));
        Files.writeString(other, armor + "texture=inner\nweight=10");
        assertEquals(inner, load().first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY).textures().get(""));
        Files.writeString(other, armor + "texture=inner\nweight=1");
        assertEquals(root, load().first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY).textures().get(""));
    }

    @Test
    void legacyArmorUsesFullResourceNamesAfterWeightAndLoadsOverridesFromTheTopPack() throws Exception {
        Path low = directory.resolve("low");
        Path high = directory.resolve("high");
        Path a = Files.createDirectories(low.resolve("assets/minecraft/mcpatcher/cit/a"));
        Path z = Files.createDirectories(high.resolve("assets/minecraft/mcpatcher/cit"));
        Files.createFile(a.resolve("low.png"));
        Files.createFile(z.resolve("high.png"));
        String armor = "type=armor\nitems=iron_helmet\n";
        Files.writeString(a.resolve("first.properties"), armor + "texture=low\nlayer=9");
        Files.writeString(z.resolve("last.properties"), armor + "texture=high");
        List<IResourcePack> packs = List.of(new FolderResourcePack(low.toFile()), new FolderResourcePack(high.toFile()));
        var helmet = new ItemStack(Items.IRON_HELMET);
        assertEquals(new ResourceLocation("mcpatcher/cit/a/low.png"),
            load(packs).first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY).textures().get(""));
        Files.createDirectories(z.resolve("a"));
        Files.writeString(z.resolve("a/first.properties"), armor + "texture=../high");
        assertEquals(new ResourceLocation("mcpatcher/cit/high.png"),
            load(packs).first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.ANY).textures().get(""));
    }

    @Test
    void selectsRootAndRuleRelativeModelsFromTheSameCitRule() throws Exception {
        Path assets = Files.createDirectories(directory.resolve("assets/minecraft"));
        Path rule = Files.createDirectories(assets.resolve("optifine/cit/bows"));
        Files.createDirectories(rule.resolve("item"));
        Files.createDirectories(assets.resolve("models/item"));
        Files.createDirectories(assets.resolve("models/block"));
        Files.writeString(assets.resolve("models/item/shared.json"), "{}");
        Files.writeString(assets.resolve("models/block/charged.json"), "{}");
        Files.writeString(rule.resolve("item/shared.json"), "{}");
        Files.writeString(rule.resolve("bow.properties"), """
                items=minecraft:bow
                model=item/shared
                model.bow_pulling_0=./item/shared
                model.bow_pulling_1=block/charged.json
                """);
        var selected = load().first(CitRule.Type.ITEM, new ItemStack(Items.BOW), CitConditions.Hand.MAIN);
        assertNotNull(selected);
        assertEquals(new ResourceLocation("models/item/shared.json"), selected.models().get(""));
        assertEquals(new ResourceLocation("optifine/cit/bows/item/shared.json"), selected.models().get("bow_pulling_0"));
        assertEquals(new ResourceLocation("models/block/charged.json"), selected.models().get("bow_pulling_1"));
    }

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
    void mergesWildcardsAndItemRulesInPackOrderAcrossStackChangesAndReloads() throws Exception {
        Path folder = Files.createDirectories(directory.resolve("assets/minecraft/mcpatcher/cit"));
        String overlay = "type=overlay\n";
        String swords = "items=iron_sword diamond_sword\n";
        for (String name : List.of("a", "b", "c", "d")) Files.createFile(folder.resolve(name + ".png"));
        Files.writeString(folder.resolve("a.properties"), overlay + "hand=off");
        Files.writeString(folder.resolve("b.properties"), overlay + swords + "stackSize=2\ndamage=3\nnbt.display.Name=Chosen");
        Files.writeString(folder.resolve("c.properties"), overlay + "enchantmentIDs=sharpness");
        Path last = folder.resolve("d.properties");
        Files.writeString(last, overlay + swords);
        CitSnapshot snapshot = load();
        var type = CitRule.Type.ENCHANTMENT;
        var main = CitConditions.Hand.MAIN;
        var off = CitConditions.Hand.OFF;
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD, 2, 3);
        assertNull(snapshot.first(type, ItemStack.EMPTY, off));
        assertNull(snapshot.first(CitRule.Type.ITEM, sword, off));
        assertNull(snapshot.first(type, new ItemStack(Items.BOW), main));
        var a = new ResourceLocation("mcpatcher/cit/a.png");
        var b = new ResourceLocation("mcpatcher/cit/b.png");
        var c = new ResourceLocation("mcpatcher/cit/c.png");
        var d = new ResourceLocation("mcpatcher/cit/d.png");
        assertEquals(d, snapshot.first(type, sword, main).glint().texture());
        sword.addEnchantment(Enchantments.SHARPNESS, 1);
        assertEquals(c, snapshot.first(type, sword, main).glint().texture());
        sword.setStackDisplayName("Chosen");
        assertEquals(b, snapshot.first(type, sword, main).glint().texture());
        assertEquals(a, snapshot.first(type, sword, off).glint().texture());
        sword.setCount(1);
        assertEquals(c, snapshot.first(type, sword, main).glint().texture());
        sword.setCount(2);
        sword.setItemDamage(4);
        assertEquals(c, snapshot.first(type, sword, main).glint().texture());
        assertEquals(c, snapshot.glints(sword, main).getFirst().effect().texture());

        Files.writeString(last, overlay + swords + "weight=1");
        CitSnapshot reloaded = load();
        assertEquals(d, reloaded.first(type, sword, off).glint().texture());
        assertEquals(d, reloaded.glints(sword, off).getFirst().effect().texture());
        assertEquals(a, snapshot.first(type, sword, off).glint().texture());
        assertNull(load(List.of()).first(type, sword, off));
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
            load().glints(sword, CitConditions.Hand.MAIN).getFirst().effect().texture());
        for (String filter : List.of("enchantmentLevels=3", "enchantmentIDs=", "enchantmentIDs=sharpness\nenchantmentLevels=")) {
            Files.writeString(rule, base + filter);
            assertEquals(List.of(), load().glints(sword, CitConditions.Hand.MAIN), filter);
        }
        Files.delete(rule);
        Path legacy = Files.createDirectories(directory.resolve("assets/minecraft/mcpatcher/cit"));
        Files.createFile(legacy.resolve("glint.png"));
        Files.writeString(legacy.resolve("glint.properties"), base + "enchantmentLevels=4");
        assertEquals(new ResourceLocation("mcpatcher/cit/glint.png"),
            load().glints(sword, CitConditions.Hand.MAIN).getFirst().effect().texture());
    }

    @Test
    void selectsArmorUsingTypedLegacyAndTextualModernNbtConditions() throws Exception {
        ItemStack helmet = new ItemStack(Items.IRON_HELMET);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setByte("flag", (byte) 1);
        tag.setInteger("color", 0xab);
        tag.setString("name", "!rare*");
        tag.setString("lines", "a\nb");
        NBTTagList list = new NBTTagList();
        NBTTagCompound entry = new NBTTagCompound();
        entry.setString("label", "metal");
        list.appendTag(entry);
        tag.setTag("entries", list);
        helmet.setTagCompound(tag);
        for (String root : List.of("mcpatcher", "optifine")) {
            boolean legacy = root.equals("mcpatcher");
            Path folder = Files.createDirectories(directory.resolve("assets/minecraft/" + root + "/cit"));
            Files.createFile(folder.resolve("custom.png"));
            Path rule = folder.resolve("iron_helmet.properties");
            for (String condition : List.of("flag=001", "entries.*.label=metal", "name=pattern:!rare\\\\*",
                "color=#0000ab", "entries.count=1", "lines=a\\\\nb", "color=pattern:#*")) {
                Files.writeString(rule, "type=armor\ntexture=custom\nnbt." + condition);
                var selected = load().first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.MAIN);
                boolean expected = switch (condition) {
                    case "flag=001", "entries.*.label=metal" -> legacy;
                    case "name=pattern:!rare\\\\*" -> true;
                    case "color=pattern:#*" -> false;
                    default -> !legacy;
                };
                if (expected) {
                    assertNotNull(selected, root + " " + condition);
                    assertEquals(new ResourceLocation(root + "/cit/custom.png"), selected.textures().get(""));
                } else assertNull(selected, root + " " + condition);
            }
            Files.delete(rule);
        }
    }

    @Test
    void selectsHandTexturesForNestedItemPerspectives() throws Exception {
        Path folder = Files.createDirectories(directory.resolve("assets/minecraft/optifine/cit"));
        String base = "type=armor\nitems=iron_helmet\n";
        for (String hand : List.of("main", "off")) {
            Files.createFile(folder.resolve(hand + ".png"));
            Files.writeString(folder.resolve(hand + ".properties"), base + "texture=" + hand + "\nhand=" + hand);
        }
        var snapshot = load();
        var helmet = new ItemStack(Items.IRON_HELMET);
        Runnable main = () -> assertEquals(new ResourceLocation("optifine/cit/main.png"),
            snapshot.first(CitRule.Type.ARMOR, helmet, ItemPackRendering.hand()).textures().get(""));
        Runnable off = () -> assertEquals(new ResourceLocation("optifine/cit/off.png"),
            snapshot.first(CitRule.Type.ARMOR, helmet, ItemPackRendering.hand()).textures().get(""));
        ItemPackRendering.withPerspective(TransformType.THIRD_PERSON_LEFT_HAND, EnumHandSide.LEFT, main);
        ItemPackRendering.withPerspective(TransformType.FIRST_PERSON_RIGHT_HAND, EnumHandSide.LEFT, () -> {
            off.run();
            ItemPackRendering.withPerspective(TransformType.GUI, EnumHandSide.RIGHT, main);
            off.run();
            ItemPackRendering.withPerspective(null, EnumHandSide.LEFT, main);
            off.run();
        });
        ItemPackRendering.withPerspective(TransformType.GROUND, EnumHandSide.RIGHT, main);
        main.run();

        Files.writeString(folder.resolve("off.properties"), base + "texture=off\nhand=unknown\nweight=10\nstackSize=2");
        var reloaded = load();
        assertEquals(new ResourceLocation("optifine/cit/main.png"),
            reloaded.first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.MAIN).textures().get(""));
        helmet.setCount(2);
        for (var hand : List.of(CitConditions.Hand.OFF, CitConditions.Hand.MAIN)) {
            assertEquals(new ResourceLocation("optifine/cit/off.png"),
                reloaded.first(CitRule.Type.ARMOR, helmet, hand).textures().get(""));
        }
    }

    @Test
    void selectsTextureAliasesAndNamespacedEquipmentLayers() throws Exception {
        ItemStack helmet = new ItemStack(Items.IRON_HELMET);
        var iron = new ResourceLocation("textures/models/armor/iron_layer_1.png");
        var modded = new ResourceLocation("other", iron.getPath());
        for (String root : List.of("mcpatcher", "optifine")) {
            String prefix = root + "/cit/";
            Path folder = Files.createDirectories(directory.resolve("assets/minecraft/" + prefix));
            Path rule = folder.resolve("iron_helmet.properties");
            for (String image : List.of("base", "old", "layer")) Files.createFile(folder.resolve(image + ".png"));
            String base = "type=armor\nsource=old\ntexture=base\ntile=missing\n";
            Files.writeString(rule, base + "source.textures/models/armor/iron_layer_1.png=layer");
            var selected = load().first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.MAIN);
            boolean legacy = root.equals("mcpatcher");
            assertEquals(new ResourceLocation(prefix + (legacy ? "layer.png" : "base.png")),
                ItemPackRendering.equipmentTexture(selected, iron));
            assertEquals(new ResourceLocation(prefix + (legacy ? "old.png" : "base.png")),
                ItemPackRendering.equipmentTexture(selected, modded));
            Files.writeString(rule, "type=armor\nsource=\ntile=old\ntile../iron_layer_1=layer");
            selected = load().first(CitRule.Type.ARMOR, helmet, CitConditions.Hand.MAIN);
            assertEquals(new ResourceLocation(prefix + (legacy ? "layer.png" : "old.png")),
                ItemPackRendering.equipmentTexture(selected, iron));
            Files.delete(rule);
        }
    }

    @Test
    void loadsOverlayAsALegacyEnchantmentLayer() throws Exception {
        ItemStack plain = new ItemStack(Items.DIAMOND_SWORD);
        ItemStack enchanted = plain.copy();
        enchanted.addEnchantment(Enchantments.SHARPNESS, 1);
        for (String root : List.of("mcpatcher", "optifine")) {
            String prefix = root + "/cit/";
            Path folder = Files.createDirectories(directory.resolve("assets/minecraft/" + prefix));
            Files.createFile(folder.resolve("shine.png"));
            Path rule = folder.resolve("shine.properties");
            Files.writeString(rule, "type=overlay\nsource=shine\nenchantmentIDs=sharpness\nlayer=2");
            var snapshot = load();
            var layers = snapshot.glints(enchanted, CitConditions.Hand.MAIN);
            if (root.equals("mcpatcher")) {
                assertEquals(1, layers.size());
                assertEquals(new ResourceLocation(prefix + "shine.png"), layers.getFirst().effect().texture());
                assertEquals(2, layers.getFirst().effect().layer());
            } else assertEquals(List.of(), layers);
            assertEquals(List.of(), snapshot.glints(plain, CitConditions.Hand.MAIN));
            Files.delete(rule);
        }
    }

    @Test
    void preservesOtherGlintSettingsWhenOnePropertyIsInvalid() throws Exception {
        Path folder = Files.createDirectories(directory.resolve("assets/minecraft/mcpatcher/cit"));
        Path settings = folder.resolveSibling("cit.properties");
        Files.createFile(folder.resolve("shine.png"));
        for (int layer : List.of(3, 1, 5)) {
            Files.writeString(folder.resolve("layer" + layer + ".properties"),
                "type=overlay\nsource=shine\nenchantmentIDs=sharpness\nlayer=" + layer);
        }
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.addEnchantment(Enchantments.SHARPNESS, 1);
        record Scenario(String options, CitGlint.Method method, List<Integer> layers) {}
        for (var scenario : List.of(
            new Scenario("method=unknown\ncap=2", CitGlint.Method.AVERAGE, List.of(3, 5)),
            new Scenario("method=layered\ncap=2\nfade=invalid", CitGlint.Method.LAYERED, List.of(3, 5)),
            new Scenario("method=cycle\ncap=invalid", CitGlint.Method.CYCLE, List.of(1, 3, 5)))) {
            Files.writeString(settings, "useGlint=false\n" + scenario.options());
            var snapshot = load();
            assertFalse(snapshot.vanillaGlint());
            List<Integer> layers = snapshot.glints(sword, CitConditions.Hand.MAIN).stream().map(layer -> layer.effect().layer()).toList();
            assertEquals(scenario.layers(), layers);
            assertEquals(scenario.method(), snapshot.glintSettings().method());
        }
    }

    @Test
    void weightsSelectedLegacyLayersByTheirMatchingEnchantmentLevels() throws Exception {
        Path folder = Files.createDirectories(directory.resolve("assets/minecraft/mcpatcher/cit"));
        Path settings = folder.resolveSibling("cit.properties");
        Files.createFile(folder.resolve("shine.png"));
        String base = "type=overlay\nsource=shine\n";
        Files.writeString(folder.resolve("damage.properties"), base + "layer=1\nenchantmentIDs=sharpness");
        Files.writeString(folder.resolve("both.properties"), base + "layer=2\nenchantmentIDs=sharpness unbreaking");
        Files.writeString(folder.resolve("replace.properties"), base + "layer=3\nblend=replace\nenchantmentLevels=4");
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.addEnchantment(Enchantments.SHARPNESS, 1);
        sword.addEnchantment(Enchantments.UNBREAKING, 3);
        record Scenario(String settings, List<Float> intensities) {}
        for (var scenario : List.of(
            new Scenario("method=average", List.of(0.25f, 0.75f, 1f)),
            new Scenario("method=layered", List.of(1f / 3f, 1f, 1f)),
            new Scenario("method=average\ncap=2", List.of(1f, 1f)))) {
            Files.writeString(settings, scenario.settings());
            var snapshot = load();
            var layers = snapshot.glints(sword, CitConditions.Hand.MAIN);
            double denominator = snapshot.glintSettings().denominator(layers);
            assertEquals(scenario.intensities(), layers.stream().map(layer -> layer.intensity(denominator)).toList());
        }
    }

    @Test
    void reloadsLegacyArmorScaleFromTheSelectedImagesOrExplicitPair() throws Exception {
        Path assets = directory.resolve("assets/minecraft");
        Path armor = Files.createDirectories(assets.resolve("textures/models/armor")).resolve("iron_layer_1.png");
        Path folder = Files.createDirectories(assets.resolve("mcpatcher/cit"));
        Path image = folder.resolve("shine.png");
        Path rule = folder.resolve("shine.properties");
        String base = "type=overlay\nsource=shine\nenchantmentIDs=protection\n";
        var helmet = new ItemStack(Items.IRON_HELMET);
        helmet.addEnchantment(Enchantments.PROTECTION, 1);
        ImageIO.write(new BufferedImage(32, 64, BufferedImage.TYPE_INT_ARGB), "png", image.toFile());
        Files.writeString(rule, base);
        assertEquals(new CitArmorScale(2, 0.5f), load().glints(helmet, CitConditions.Hand.MAIN).getFirst().effect().armorScale());
        ImageIO.write(new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB), "png", armor.toFile());
        for (String pair : List.of("", "armorScaleX=7", "armorScaleX=7\narmorScaleY=bad")) {
            Files.writeString(rule, base + pair);
            assertEquals(new CitArmorScale(4, 1), load().glints(helmet, CitConditions.Hand.MAIN).getFirst().effect().armorScale());
        }
        Files.writeString(rule, base + "armorScaleX=-2\narmorScaleY=0");
        assertEquals(new CitArmorScale(-2, 0), load().glints(helmet, CitConditions.Hand.MAIN).getFirst().effect().armorScale());
    }

    @Test
    void reloadsModernGlintWidthFromTheSelectedTexture() throws Exception {
        Path folder = Files.createDirectories(directory.resolve("assets/minecraft/optifine/cit"));
        Files.writeString(folder.resolve("shine.properties"), "type=enchantment\ntexture=custom\nenchantmentIDs=protection");
        var helmet = new ItemStack(Items.IRON_HELMET);
        helmet.addEnchantment(Enchantments.PROTECTION, 1);
        for (int width : List.of(32, 64)) {
            ImageIO.write(new BufferedImage(width, 16, BufferedImage.TYPE_INT_ARGB), "png", folder.resolve("custom.png").toFile());
            assertEquals(width, load().glints(helmet, CitConditions.Hand.MAIN).getFirst().effect().textureWidth());
        }
    }

    @Test
    void selectsG5GlintsOncePerEnchantmentInStackOrder() throws Exception {
        Path folder = Files.createDirectories(directory.resolve("assets/minecraft/optifine/cit"));
        Files.writeString(folder.resolveSibling("cit.properties"), "cap=0\nmethod=cycle");
        for (String file : List.of("first", "second", "unused")) Files.createFile(folder.resolve(file + ".png"));
        String base = "type=enchantment\nlayer=2\n";
        Files.writeString(folder.resolve("first.properties"), base + "texture=first\nenchantmentIDs=sharpness\nweight=2");
        Files.writeString(folder.resolve("second.properties"), base + "texture=second\nenchantmentIDs=unbreaking");
        Files.writeString(folder.resolve("other.properties"), base + "texture=unused\nenchantmentIDs=sharpness\nweight=1");
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.addEnchantment(Enchantments.UNBREAKING, 3);
        sword.addEnchantment(Enchantments.SHARPNESS, 1);
        sword.addEnchantment(Enchantments.UNBREAKING, 1);
        var sharp = new ResourceLocation("optifine/cit/first.png");
        var durable = new ResourceLocation("optifine/cit/second.png");
        assertEquals(List.of(durable, sharp), load().glints(sword, CitConditions.Hand.MAIN).stream()
            .map(layer -> layer.effect().texture()).toList());
        Files.writeString(folder.resolve("lower.properties"),
            "type=enchantment\nlayer=1\nweight=-3\ntexture=unused\nenchantmentIDs=sharpness\nstackSize=2");
        assertEquals(List.of(durable), load().glints(sword, CitConditions.Hand.MAIN).stream()
            .map(layer -> layer.effect().texture()).toList());
        Files.writeString(folder.resolve("lower.properties"),
            "type=enchantment\nlayer=1\ntexture=first\nenchantmentIDs=sharpness unbreaking");
        assertEquals(List.of(sharp, sharp), load().glints(sword, CitConditions.Hand.MAIN).stream()
            .map(layer -> layer.effect().texture()).toList());
    }

    @Test
    void reloadsGlobalSettingsFromTheLegacyFallbackAcrossPacks() throws Exception {
        Path low = directory.resolve("low");
        Path high = directory.resolve("high");
        Path legacy = Files.createDirectories(high.resolve("assets/minecraft/mcpatcher/cit"));
        Path fallback = legacy.resolve("cit.properties");
        Files.createFile(legacy.resolve("shine.png"));
        String rule = "type=overlay\nsource=shine\nenchantmentIDs=sharpness\n";
        Files.writeString(legacy.resolve("shine.properties"), rule);
        Files.writeString(fallback, rule + "layer=3\nuseGlint=false\ncap=2");
        Path primary = Files.createDirectories(low.resolve("assets/minecraft/mcpatcher")).resolve("cit.properties");
        Path modern = Files.createDirectories(low.resolve("assets/minecraft/optifine")).resolve("cit.properties");
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.addEnchantment(Enchantments.SHARPNESS, 1);
        var lowPack = new FolderResourcePack(low.toFile());
        var highPack = new FolderResourcePack(high.toFile());
        List<IResourcePack> packs = List.of(lowPack, highPack);
        Files.writeString(modern, "cap=0");
        var snapshot = load(packs);
        assertFalse(snapshot.vanillaGlint());
        assertEquals(List.of(0), snapshot.glints(sword, CitConditions.Hand.MAIN).stream().map(layer -> layer.effect().layer()).toList());
        assertEquals(List.of(), load(List.of(highPack, lowPack)).glints(sword, CitConditions.Hand.MAIN));
        Files.delete(modern);
        Files.writeString(primary, "useGlint=true\ncap=0");
        snapshot = load(packs);
        assertTrue(snapshot.vanillaGlint());
        assertEquals(List.of(), snapshot.glints(sword, CitConditions.Hand.MAIN));
        Files.delete(primary);
        assertFalse(load(packs).vanillaGlint());
        Files.delete(fallback);
        assertTrue(load(packs).vanillaGlint());
    }

    private CitSnapshot load() {
        return load(List.of(new FolderResourcePack(directory.toFile())));
    }

    private static CitSnapshot load(List<IResourcePack> packs) {
        var resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        resources.reloadResources(packs);
        var index = ResourcePackTestSupport.index(resources, packs);
        var module = new CitModule();
        return module.finish(module.prepare(index), index, null);
    }
}
