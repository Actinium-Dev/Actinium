package com.dhj.actinium.resourcepack.gui;

import javax.annotation.Nullable;

import com.dhj.actinium.resourcepack.entity.VillagerCareers;
import net.minecraft.block.BlockChest;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.AbstractHorse;
import net.minecraft.entity.passive.EntityDonkey;
import net.minecraft.entity.passive.EntityHorse;
import net.minecraft.entity.passive.EntityLlama;
import net.minecraft.entity.passive.EntityMule;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityDispenser;
import net.minecraft.tileentity.TileEntityDropper;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityShulkerBox;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/** Captures the container properties available to the client at texture binding time. */
record ContainerSubject(ContainerGui container, @Nullable ResourceLocation biome, int height, @Nullable String name,
                        @Nullable Details details) {
    sealed interface Details permits Chest, Beacon, Dispenser, Shulker, Horse, Villager {
    }

    record Chest(boolean large, boolean trapped, boolean christmas, boolean ender) implements Details {
    }

    record Beacon(int levels) implements Details {
    }

    record Dispenser(String variant) implements Details {
    }

    record Shulker(EnumDyeColor color) implements Details {
    }

    record Horse(@Nullable String variant, @Nullable EnumDyeColor color) implements Details {
    }

    record Villager(ResourceLocation profession, int career) implements Details {
    }

    static ContainerSubject block(ContainerGui container, IBlockAccess world, BlockPos pos, @Nullable String name,
                                  boolean christmas) {
        TileEntity tile = world.getTileEntity(pos);
        Details details = switch (container) {
            case BEACON -> tile instanceof TileEntityBeacon beacon ? new Beacon(beacon.getLevels()) : null;
            case CHEST -> chest(tile, christmas);
            case DISPENSER -> tile instanceof TileEntityDispenser
                    ? new Dispenser(tile instanceof TileEntityDropper ? "dropper" : "dispenser") : null;
            case SHULKER_BOX -> tile instanceof TileEntityShulkerBox shulker ? new Shulker(shulker.getColor()) : null;
            default -> null;
        };
        return new ContainerSubject(container, world.getBiome(pos).getRegistryName(), pos.getY(), name, details);
    }

    @Nullable
    private static Chest chest(@Nullable TileEntity tile, boolean christmas) {
        if (tile instanceof TileEntityEnderChest) {
            return new Chest(false, false, false, true);
        }
        if (tile instanceof TileEntityChest chest) {
            chest.checkForAdjacentChests();
            boolean large = chest.adjacentChestXNeg != null || chest.adjacentChestXPos != null
                    || chest.adjacentChestZNeg != null || chest.adjacentChestZPos != null;
            return new Chest(large, chest.getChestType() == BlockChest.Type.TRAP, christmas, false);
        }
        return null;
    }

    static ContainerSubject entity(ContainerGui container, Entity entity, boolean usesCareer) {
        Details details = null;
        if (container == ContainerGui.HORSE && entity instanceof AbstractHorse horse) {
            String variant = switch (horse) {
                case EntityHorse ignored -> "horse";
                case EntityDonkey ignored -> "donkey";
                case EntityMule ignored -> "mule";
                case EntityLlama ignored -> "llama";
                default -> null;
            };
            details = new Horse(variant, horse instanceof EntityLlama llama ? llama.getColor() : null);
        } else if (container == ContainerGui.VILLAGER && entity instanceof EntityVillager villager) {
            details = new Villager(villager.getProfessionForge().getRegistryName(), usesCareer ? VillagerCareers.read(villager) : 0);
        }
        BlockPos pos = entity.getPosition();
        return new ContainerSubject(container, entity.world.getBiome(pos).getRegistryName(), pos.getY(), entity.getName(), details);
    }
}
