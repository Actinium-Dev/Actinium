package com.dhj.actinium.resourcepack.entity;

import java.io.IOException;
import java.io.StringReader;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.entity.passive.EntityWolf;
import net.minecraft.init.Biomes;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntityBeacon;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        var properties = new Properties();
        properties.load(new StringReader("textures.1=2\nprofessions.1=farmer\ncollarColors.1=red\nbaby.1=true\ntextures.2=4"));
        return RandomTextureRules.parse(properties, new TreeSet<>(List.of(1, 2, 4)), false, message -> fail(message));
    }

    private static final class FixtureWorld extends World {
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
