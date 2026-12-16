package com.dhj.actinium.render.terrain;

import com.dhj.actinium.runtime.ActiniumRuntime;
import com.dhj.actinium.world.cloned.ActiniumBlockAccess;
import com.gtnewhorizon.gtnhlib.compat.Mods;
import git.jbredwards.fluidlogged_api.api.util.FluidState;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeColorHelper;
import net.minecraftforge.fluids.BlockFluidClassic;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.client.model.ModelFluid;
import net.minecraftforge.common.model.TRSRTransformation;
import net.minecraftforge.common.property.IExtendedBlockState;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;

/** Exercises transformed fluid surface and height calculations used by terrain renderers. */
public final class FluidSurfaceProbe {
    public static void main(String[] arguments) throws Exception {
        verifyRebuildHooks();
        Bootstrap.register();
        ResourceLocation texture = new ResourceLocation("minecraft", "blocks/water_still");
        Fluid liquid = new Fluid("actinium_probe_liquid", texture, texture);
        Fluid gas = new Fluid("actinium_probe_gas", texture, texture).setDensity(-100).setGaseous(true);
        FluidRegistry.registerFluid(liquid);
        FluidRegistry.registerFluid(gas);
        verifyInvalidFluidLevels(1);
        verifyInvalidFluidLevels(-1);
        IBlockState[] states = {Blocks.WATER.getDefaultState(), Blocks.LAVA.getDefaultState(),
                new BlockFluidClassic(liquid, Material.WATER).getDefaultState(),
                new BlockFluidClassic(gas, Material.WATER).getDefaultState()};
        for (int i = 0; i < states.length; i++) {
            IBlockState state = states[i];
            int direction = i == 3 ? -1 : 1;
            EnumFacing side = direction == 1 ? EnumFacing.UP : EnumFacing.DOWN;
            ChunkPool pool = new ChunkPool(state, direction);
            ActiniumRuntime.options().performance.useHiddenFluidCulling = false;
            assertTrue(state.shouldSideBeRendered(pool, pool.center, side));
            ActiniumRuntime.options().performance.useHiddenFluidCulling = true;
            assertFalse(state.shouldSideBeRendered(pool, pool.center, side));
            assertTrue(state.shouldSideBeRendered(pool, pool.center, side.getOpposite()));
            pool.set(10, direction, 8, Blocks.AIR.getDefaultState());
            assertTrue(state.shouldSideBeRendered(pool, pool.center, side));
            var ordinaryWorld = new HiddenFluidTopsTest.Pool(state, direction);
            assertTrue(state.shouldSideBeRendered(ordinaryWorld, ordinaryWorld.center, side));
        }
        assertTrue(Mods.FLUIDLOGGED_API, "The probe classpath must include the Fluidlogged dependency");
        IBlockState water = Blocks.WATER.getDefaultState();
        ChunkPool storedPool = new ChunkPool(water, 1);
        storedPool.set(8, 0, 8, Blocks.OAK_FENCE.getDefaultState());
        storedPool.stored = new StoredFluid(FluidRegistry.WATER, water);
        assertFalse(water.shouldSideBeRendered(storedPool, storedPool.center, EnumFacing.UP));
        storedPool.set(10, 1, 8, Blocks.AIR.getDefaultState());
        assertTrue(water.shouldSideBeRendered(storedPool, storedPool.center, EnumFacing.UP));
        StringBuilder measurements = new StringBuilder();
        for (int index = 2; index < states.length; index++) {
            IBlockState state = states[index];
            int direction = index == 3 ? -1 : 1;
            EnumFacing surface = direction == 1 ? EnumFacing.UP : EnumFacing.DOWN;
            ChunkPool pool = new ChunkPool(state, direction);
            Fluid fluid = index == 3 ? gas : liquid;
            TextureAtlasSprite sprite = new ProbeSprite();
            var model = new ModelFluid(fluid).bake(TRSRTransformation.identity(), DefaultVertexFormats.BLOCK, location -> sprite);
            IBlockState extended = state.getBlock().getExtendedState(state, pool, pool.center);
            ActiniumRuntime.options().performance.useHiddenFluidCulling = false;
            int before = extended.shouldSideBeRendered(pool, pool.center, surface)
                    ? model.getQuads(extended, surface, 0).size() : 0;
            ActiniumRuntime.options().performance.useHiddenFluidCulling = true;
            int after = extended.shouldSideBeRendered(pool, pool.center, surface)
                    ? model.getQuads(extended, surface, 0).size() : 0;
            assertTrue(before > 0);
            assertEquals(0, after);
            measurements.append(fluid.getName()).append(" surface quads ").append(before).append(" -> ").append(after)
                    .append(System.lineSeparator());
        }
        Files.writeString(Path.of("fluid-mesh.txt"), measurements);
        Files.writeString(Path.of("fluid-surface.ok"), "passed");
    }

    private static void verifyInvalidFluidLevels(int direction) {
        ResourceLocation texture = new ResourceLocation("minecraft", "blocks/water_still");
        Fluid liquid = new Fluid(direction == 1 ? "actinium_probe_invalid_liquid" : "actinium_probe_invalid_gas",
                texture, texture).setDensity(direction * 1000).setGaseous(direction < 0);
        FluidRegistry.registerFluid(liquid);
        BlockFluidBase block = new BlockFluidClassic(liquid, Material.WATER).setQuantaPerBlock(6);
        IBlockState invalid = block.getDefaultState().withProperty(BlockFluidBase.LEVEL, 7);
        ChunkPool pool = new ChunkPool(Blocks.STONE.getDefaultState(), direction);
        HiddenFluidTopsTest.Pool ordinary = new HiddenFluidTopsTest.Pool(Blocks.STONE.getDefaultState(), direction);
        prepareFluidCorner(pool, invalid, direction);
        prepareFluidCorner(ordinary, invalid, direction);

        assertThrows(IllegalArgumentException.class, () -> block.getExtendedState(invalid, ordinary, ordinary.center));
        IExtendedBlockState extended = (IExtendedBlockState) block.getExtendedState(invalid, pool, pool.center);
        for (var corner : BlockFluidBase.LEVEL_CORNERS) {
            float height = extended.getValue(corner);
            assertTrue(Float.isFinite(height));
            assertEquals(0f, height);
        }
        assertSame(invalid, pool.getBlockState(pool.center));
        BlockPos solid = pool.center.west();
        float solidHeight = block.getFluidHeightForRender(pool, solid, Blocks.AIR.getDefaultState());
        assertTrue(solidHeight < 0);
        assertEquals(block.getFluidHeightForRender(ordinary, solid, Blocks.AIR.getDefaultState()), solidHeight);

        IBlockState valid = invalid.withProperty(BlockFluidBase.LEVEL, 5);
        pool.set(8, 0, 8, valid);
        ordinary.set(8, 0, 8, valid);
        IExtendedBlockState rendered = (IExtendedBlockState) block.getExtendedState(valid, pool, pool.center);
        IExtendedBlockState expected = (IExtendedBlockState) block.getExtendedState(valid, ordinary, ordinary.center);
        for (var corner : BlockFluidBase.LEVEL_CORNERS) {
            assertTrue(rendered.getValue(corner) > 0);
            assertEquals(expected.getValue(corner), rendered.getValue(corner));
        }
    }

    private static void prepareFluidCorner(HiddenFluidTopsTest.Pool pool, IBlockState state, int direction) {
        pool.set(8, 0, 8, state);
        for (int x = 7; x <= 9; x++) {
            for (int z = 7; z <= 9; z++) {
                pool.set(x, direction, z, Blocks.AIR.getDefaultState());
            }
        }
    }

    private static void verifyRebuildHooks() throws Exception {
        String name = "net.minecraft.client.renderer.RenderGlobal";
        byte[] original = Launch.classLoader.getClassBytes(name);
        var transformer = (IMixinTransformer) MixinEnvironment.getCurrentEnvironment().getActiveTransformer();
        var target = new ClassNode();
        new ClassReader(transformer.transformClassBytes(name, name, original)).accept(target, 0);
        for (String entry : new String[]{"notifyBlockUpdate", "markBlockRangeForRenderUpdate"}) {
            MethodNode method = target.methods.stream().filter(candidate -> candidate.name.equals(entry))
                    .findFirst().orElseThrow();
            int redirected = 0;
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call
                        && call.name.contains("actinium$updateFluidNeighbours")) redirected++;
            }
            assertEquals(1, redirected, entry + " must schedule the expanded fluid neighbourhood");
        }
    }

    private static final class ChunkPool extends HiddenFluidTopsTest.Pool implements ActiniumBlockAccess {
        FluidState stored = FluidState.EMPTY;
        ChunkPool(IBlockState state, int direction) { super(state, direction); }
        @Override public int getBlockTint(BlockPos pos, BiomeColorHelper.ColorResolver resolver) { return 0; }
        @Override public FluidState getFluidState(int x, int y, int z) {
            return x == 8 && y == 64 && z == 8 ? stored : FluidState.EMPTY;
        }
        @Override public World getWorld() { return null; }
    }

    private static final class StoredFluid extends FluidState {
        StoredFluid(Fluid fluid, IBlockState state) {
            super(fluid, state);
        }
    }

    private static final class ProbeSprite extends TextureAtlasSprite {
        ProbeSprite() {
            super("actinium:fluid_probe");
            setIconWidth(16);
            setIconHeight(16);
            initSprite(16, 16, 0, 0, false);
        }
    }
}
