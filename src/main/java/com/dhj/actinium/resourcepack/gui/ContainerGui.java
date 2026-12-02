package com.dhj.actinium.resourcepack.gui;

import javax.annotation.Nullable;

import net.minecraft.client.gui.GuiEnchantment;
import net.minecraft.client.gui.GuiHopper;
import net.minecraft.client.gui.GuiMerchant;
import net.minecraft.client.gui.GuiRepair;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiBeacon;
import net.minecraft.client.gui.inventory.GuiBrewingStand;
import net.minecraft.client.gui.inventory.GuiChest;
import net.minecraft.client.gui.inventory.GuiContainerCreative;
import net.minecraft.client.gui.inventory.GuiCrafting;
import net.minecraft.client.gui.inventory.GuiDispenser;
import net.minecraft.client.gui.inventory.GuiFurnace;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.gui.inventory.GuiScreenHorseInventory;
import net.minecraft.client.gui.inventory.GuiShulkerBox;
import net.minecraft.util.ResourceLocation;

enum ContainerGui {
    ANVIL("anvil"),
    BEACON("beacon"),
    BREWING_STAND("brewing_stand"),
    CHEST("generic_54"),
    CRAFTING("crafting_table"),
    CREATIVE(null),
    DISPENSER("dispenser"),
    ENCHANTMENT("enchanting_table"),
    FURNACE("furnace"),
    HOPPER("hopper"),
    HORSE("horse"),
    INVENTORY("inventory"),
    SHULKER_BOX("shulker_box"),
    VILLAGER("villager");

    private final ResourceLocation texture;

    ContainerGui(@Nullable String texture) {
        this.texture = texture == null ? null : new ResourceLocation("textures/gui/container/" + texture + ".png");
    }

    @Nullable
    ResourceLocation texture() {
        return texture;
    }

    @Nullable
    static ContainerGui of(GuiScreen screen) {
        return switch (screen) {
            case GuiRepair ignored -> ANVIL;
            case GuiBeacon ignored -> BEACON;
            case GuiBrewingStand ignored -> BREWING_STAND;
            case GuiChest ignored -> CHEST;
            case GuiCrafting ignored -> CRAFTING;
            case GuiContainerCreative ignored -> CREATIVE;
            case GuiDispenser ignored -> DISPENSER;
            case GuiEnchantment ignored -> ENCHANTMENT;
            case GuiFurnace ignored -> FURNACE;
            case GuiHopper ignored -> HOPPER;
            case GuiScreenHorseInventory ignored -> HORSE;
            case GuiInventory ignored -> INVENTORY;
            case GuiShulkerBox ignored -> SHULKER_BOX;
            case GuiMerchant ignored -> VILLAGER;
            default -> null;
        };
    }
}
