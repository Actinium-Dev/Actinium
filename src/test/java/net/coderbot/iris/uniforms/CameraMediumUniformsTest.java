package net.coderbot.iris.uniforms;

import com.gtnewhorizons.angelica.compat.mojang.CameraCoordinates;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.HashMap;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class CameraMediumUniformsTest {
    @BeforeAll
    static void bootstrap() {
        Launch.blackboard = new HashMap<>();
        Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
        Bootstrap.register();
    }

    @Test
    void displacedCameraCanEnterAndLeaveLiquidsIndependentlyOfTheViewEntity() {
        World world = mock(World.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(world.getBlockState(any())).thenAnswer(call -> {
            BlockPos pos = call.getArgument(0);
            if (pos.getY() != 64) return Blocks.AIR.getDefaultState();
            return switch (pos.getZ()) {
                case 0, 8 -> Blocks.WATER.getDefaultState();
                case 4 -> Blocks.LAVA.getDefaultState();
                default -> Blocks.AIR.getDefaultState();
            };
        });

        CameraCoordinates camera = new CameraCoordinates();
        Matrix4f thirdPerson = new Matrix4f().translation(0, -1.5f, -4);
        camera.update(thirdPerson, 0.5, 63.25, 0.5, 1.5);
        assertSame(Material.WATER, CommonUniforms.getCameraMaterial(world, camera.getEyePosition(), null));
        assertSame(Material.LAVA, CommonUniforms.getCameraMaterial(world, camera.getPosition(), null));

        camera.update(thirdPerson, 0.5, 63.25, 2.5, 1.5);
        assertSame(Material.AIR, CommonUniforms.getCameraMaterial(world, camera.getPosition(), null));

        camera.update(thirdPerson, 0.5, 63.25, 4.5, 1.5);
        assertSame(Material.LAVA, CommonUniforms.getCameraMaterial(world, camera.getEyePosition(), null));
        assertSame(Material.WATER, CommonUniforms.getCameraMaterial(world, camera.getPosition(), null));
    }

    @Test
    void flowingSurfaceAndConnectedLavaColumnHaveDifferentUpperBoundaries() {
        World world = mock(World.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(world.getBlockState(any())).thenReturn(Blocks.AIR.getDefaultState());
        when(world.getBlockState(new BlockPos(0, 64, 0)))
            .thenReturn(Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 6));
        when(world.getBlockState(new BlockPos(1, 64, 0))).thenReturn(Blocks.LAVA.getDefaultState());
        when(world.getBlockState(new BlockPos(1, 65, 0))).thenReturn(Blocks.LAVA.getDefaultState());

        assertSame(Material.WATER, CommonUniforms.getCameraMaterial(world, new Vector3d(0.5, 64.1, 0.5), null));
        assertSame(Material.AIR, CommonUniforms.getCameraMaterial(world, new Vector3d(0.5, 64.9, 0.5), null));
        assertSame(Material.LAVA, CommonUniforms.getCameraMaterial(world, new Vector3d(1.5, 64.99, 0.5), null));
        assertSame(Material.AIR, CommonUniforms.getCameraMaterial(world, new Vector3d(1.5, 65.99, 0.5), null));
    }

    @Test
    void storedFluidUsesItsOwnViewpointSurfaceInsideTheHost() {
        BlockPos pos = new BlockPos(0, 64, 0);
        IBlockState host = Blocks.STONE_SLAB.getDefaultState();
        BlockLiquid fluid = new BlockLiquid(Material.WATER) {
            @Override
            public IBlockState getStateAtViewpoint(IBlockState state, IBlockAccess world, BlockPos pos, Vec3d point) {
                return point.y < pos.getY() + 0.95 ? state : host;
            }
        };
        IBlockState stored = fluid.getDefaultState().withProperty(BlockLiquid.LEVEL, 6);
        World world = mock(World.class, withSettings().mockMaker(MockMakers.SUBCLASS));
        when(world.getBlockState(any())).thenReturn(Blocks.AIR.getDefaultState());
        when(world.getBlockState(pos)).thenReturn(host);
        BiFunction<IBlockAccess, BlockPos, IBlockState> fluidLookup =
            (access, query) -> query.equals(pos) ? stored : access.getBlockState(query);

        Vector3d inside = new Vector3d(0.5, 64.9, 0.5);
        assertSame(host.getMaterial(), CommonUniforms.getCameraMaterial(world, inside, null));
        assertSame(Material.WATER, CommonUniforms.getCameraMaterial(world, inside, fluidLookup));
        Vector3d above = new Vector3d(0.5, 64.98, 0.5);
        assertSame(host.getMaterial(), CommonUniforms.getCameraMaterial(world, above, fluidLookup));

        when(world.getBlockState(pos)).thenReturn(stored);
        assertSame(Material.WATER, CommonUniforms.getCameraMaterial(world, inside, null));
        assertSame(host.getMaterial(), CommonUniforms.getCameraMaterial(world, above, null));
    }
}
