package com.dhj.actinium.resourcepack.entity;

import com.google.common.cache.Cache;
import com.google.common.base.Suppliers;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.MapMaker;
import net.minecraft.block.BlockBed;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntitySlime;
import net.minecraft.entity.passive.EntityLlama;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.passive.EntityWolf;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBed;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityShulkerBox;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.IWorldNameable;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

final class RandomTextureSubjects {
    private record Origin(int height, Biome biome) {}

    private static final Map<World, Cache<UUID, Origin>> ORIGINS = new MapMaker().weakKeys().makeMap();

    private RandomTextureSubjects() {}

    static void entityAdded(Entity entity) {
        if (entity.world != null && entity.world.isRemote) entityOrigin(entity);
    }

    static RandomTextureRules.Subject entity(Entity entity, boolean usesCareer) {
        World world = entity.world;
        if (world == null || !world.isRemote) return null;
        Origin origin = entityOrigin(entity);
        int seed = (int) entity.getUniqueID().getLeastSignificantBits() & Integer.MAX_VALUE;
        EntityLiving mob = entity instanceof EntityLiving value ? value : null;
        String profession = null;
        int professionId = -1;
        int career = 0;
        if (entity instanceof EntityVillager villager) {
            ResourceLocation id = villager.getProfessionForge().getRegistryName();
            if (id != null) profession = id.toString();
            professionId = villager.getProfession();
            if (usesCareer) career = VillagerCareers.read(villager);
        }
        EnumDyeColor color = switch (entity) {
            case EntityWolf wolf when wolf.isTamed() -> wolf.getCollarColor();
            case EntitySheep sheep -> sheep.getFleeceColor();
            case EntityLlama llama -> llama.getColor();
            default -> null;
        };
        RandomTextureRules.Kind kind = switch (entity) {
            case EntityVillager ignored -> RandomTextureRules.Kind.VILLAGER;
            case EntityWolf ignored -> RandomTextureRules.Kind.WOLF;
            case EntityLivingBase ignored -> RandomTextureRules.Kind.LIVING;
            default -> RandomTextureRules.Kind.OTHER;
        };
        return subject(world, origin, seed, entity.hasCustomName() ? entity.getCustomNameTag() : null, profession, professionId, career, color,
            mob == null ? 0 : mob.getHealth(), mob == null ? 0 : mob.getMaxHealth(), entity instanceof EntityLivingBase living && living.isChild(),
            entity instanceof EntitySlime slime ? slime.getSlimeSize() : -1, kind,
            Suppliers.memoize(() -> world.getBlockState(new BlockPos(entity.posX, Math.nextDown(entity.getEntityBoundingBox().minY), entity.posZ))),
            Suppliers.memoize(() -> entity.writeToNBT(new NBTTagCompound())));
    }

    static RandomTextureRules.Subject tile(TileEntity tile) {
        World world = tile.getWorld();
        if (world == null || !world.isRemote) return null;
        BlockPos pos = tile.getPos();
        if (tile instanceof TileEntityChest chest) {
            chest.checkForAdjacentChests();
            if (chest.adjacentChestXNeg != null) pos = pos.west();
            if (chest.adjacentChestZNeg != null) pos = pos.north();
        } else if (tile instanceof TileEntityBed && world.getBlockState(pos).getBlock() instanceof BlockBed) {
            var state = world.getBlockState(pos);
            if (state.getValue(BlockBed.PART) == BlockBed.EnumPartType.FOOT) {
                pos = pos.offset(state.getValue(BlockBed.FACING));
            }
        }
        int seed = (int) MathHelper.getPositionRandom(pos) & Integer.MAX_VALUE;
        EnumDyeColor color = switch (tile) {
            case TileEntityBed bed -> bed.getColor();
            case TileEntityShulkerBox box -> box.getColor();
            default -> null;
        };
        return subject(world, origin(world, pos), seed, tile instanceof IWorldNameable named && named.hasCustomName() ? named.getName() : null,
            null, -1, -1, color, -1, -1, false, -1, RandomTextureRules.Kind.OTHER,
            Suppliers.memoize(() -> world.getBlockState(tile.getPos())), Suppliers.memoize(() -> tile.writeToNBT(new NBTTagCompound())));
    }

    private static RandomTextureRules.Subject subject(World world, Origin origin, int seed, String name,
                                                       String profession, int professionId, int career, EnumDyeColor color,
                                                       float health, float maxHealth, boolean baby, int size, RandomTextureRules.Kind kind,
                                                       Supplier<IBlockState> block, Supplier<NBTTagCompound> nbt) {
        return new RandomTextureRules.Subject(seed, origin.biome, origin.height,
            name, profession, professionId, career, color == null ? null : color.getName(), health,
            maxHealth, Math.floorMod(world.getWorldTime(), 24000), world.getMoonPhase(),
            world.isThundering() ? "thunder" : world.isRaining() ? "rain" : "clear", size, baby, kind, block, nbt);
    }

    private static Origin origin(World world, BlockPos pos) {
        return new Origin(pos.getY(), world.getBiome(pos));
    }

    private static Origin entityOrigin(Entity entity) {
        // Spawn packets contain the tracking position; vanilla does not store the original birth location.
        return ORIGINS.computeIfAbsent(entity.world, ignored -> CacheBuilder.newBuilder().maximumSize(65536).build())
            .asMap().computeIfAbsent(entity.getUniqueID(), ignored -> origin(entity.world, entity.getPosition()));
    }
}
