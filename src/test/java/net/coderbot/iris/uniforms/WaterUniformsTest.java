package net.coderbot.iris.uniforms;

import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.HashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

class WaterUniformsTest {
    @BeforeAll
    static void bootstrap() {
        Launch.blackboard = new HashMap<>();
        Launch.blackboard.put("fml.deobfuscatedEnvironment", false);
        Bootstrap.register();
    }

    @Test
    void swimmingFollowsTheLocalPlayerAcrossStateChangesAndRespawn() {
        Rider swimmer = new Rider();
        swimmer.swimming = true;
        var local = new AtomicReference<>(swimmer);
        var uniforms = new CustomUniforms.Builder().build(
            holder -> IrisExclusiveUniforms.addWaterUniforms(holder, local::get));
        uniforms.update();
        assertFalse(read(uniforms, "inSwimmingAnimation").booleanReturn);

        IrisExclusiveUniforms.setSwimmingLookup(entity -> ((Rider) entity).swimming);
        try {
            uniforms.update();
            assertTrue(read(uniforms, "inSwimmingAnimation").booleanReturn);
            swimmer.swimming = false;
            uniforms.update();
            assertFalse(read(uniforms, "inSwimmingAnimation").booleanReturn);
            swimmer.swimming = true;
            local.set(new Rider());
            uniforms.update();
            assertFalse(read(uniforms, "inSwimmingAnimation").booleanReturn);
            local.set(null);
            uniforms.update();
            assertFalse(read(uniforms, "inSwimmingAnimation").booleanReturn);
            local.set(swimmer);
            uniforms.update();
            assertTrue(read(uniforms, "inSwimmingAnimation").booleanReturn);
        } finally {
            IrisExclusiveUniforms.setSwimmingLookup(null);
        }
        uniforms.update();
        assertFalse(read(uniforms, "inSwimmingAnimation").booleanReturn);
    }

    @Test
    void surfaceExpressionTracksWadingDivingAndHullContact() {
        Rider rider = new Rider();
        CustomUniforms.Builder builder = new CustomUniforms.Builder();
        builder.addVariable("bool", "onWaterSurface", "vehicleInWater || feetInWater", true);
        CustomUniforms uniforms = builder.build(holder -> IrisExclusiveUniforms.addWaterUniforms(holder, () -> rider));

        rider.setPosition(0.5, 62.95, 0.5);
        assertFalse(onSurface(uniforms));
        rider.setPosition(0.5, 62.75, 0.5);
        assertTrue(onSurface(uniforms));
        rider.setPosition(0.5, 62.95 - rider.getEyeHeight(), 0.5);
        assertTrue(onSurface(uniforms));
        rider.setPosition(0.5, 62.75 - rider.getEyeHeight(), 0.5);
        assertFalse(onSurface(uniforms));
        rider.setPosition(1.5, 62.75, 0.5);
        assertFalse(onSurface(uniforms));
        rider.setPosition(1.05, 62.75, 0.5);
        assertTrue(onSurface(uniforms));
        rider.setPosition(2.5, 61.5, 0.5);
        assertTrue(onSurface(uniforms));

        EntityBoat boat = new EntityBoat(null, 0.5, 62.75, 0.5);
        boat.world = rider.world;
        rider.mount = boat;
        rider.setPosition(0.5, 62.75, 0.5);
        assertTrue(onSurface(uniforms));
        assertTrue(read(uniforms, "vehicleInWater").booleanReturn);
        assertFalse(read(uniforms, "feetInWater").booleanReturn);

        boat.setPosition(0.5, 62.2, 0.5);
        assertTrue(onSurface(uniforms));
        assertFalse(read(uniforms, "vehicleInWater").booleanReturn);
        assertTrue(read(uniforms, "feetInWater").booleanReturn);

        rider.setPosition(0.5, 62.75 - rider.getEyeHeight(), 0.5);
        assertFalse(onSurface(uniforms));
        assertFalse(read(uniforms, "vehicleInWater").booleanReturn);
        assertFalse(read(uniforms, "feetInWater").booleanReturn);

        boat.setPosition(0.5, 62.95, 0.5);
        rider.setPosition(0.5, 62.95, 0.5);
        assertFalse(onSurface(uniforms));
        assertFalse(read(uniforms, "vehicleInWater").booleanReturn);
    }

    @Test
    void fluidHookDistinguishesTheHullFromTheSpaceAboveItInTheSameBlock() {
        double surface = 62.65;
        Block fluid = new Block(Material.WATER) {
            @Override
            public Boolean isAABBInsideMaterial(World world, BlockPos pos, AxisAlignedBB box, Material material) {
                return material == Material.WATER ? box.shrink(0.001).minY < surface : null;
            }

            @Override
            public Boolean isEntityInsideMaterial(IBlockAccess world, BlockPos pos, IBlockState state,
                                                  Entity entity, double y, Material material, boolean testingHead) {
                return material == Material.WATER && (testingHead ? y : entity.getEntityBoundingBox().minY) < surface;
            }
        };
        Rider rider = new Rider();
        doAnswer(call -> {
            BlockPos pos = call.getArgument(0);
            return pos.getY() == 62 ? fluid.getDefaultState() : Blocks.AIR.getDefaultState();
        }).when(rider.world).getBlockState(any());
        EntityBoat boat = new EntityBoat(null, 0.5, 62.25, 0.5);
        boat.world = rider.world;
        rider.mount = boat;
        rider.setPosition(0.5, 62.15, 0.5);

        CustomUniforms uniforms = new CustomUniforms.Builder().build(
            holder -> IrisExclusiveUniforms.addWaterUniforms(holder, () -> rider));
        uniforms.update();
        assertTrue(read(uniforms, "vehicleInWater").booleanReturn);
        assertFalse(read(uniforms, "feetInWater").booleanReturn);

        boat.setPosition(0.5, 62.0, 0.5);
        rider.setPosition(0.5, 61.9, 0.5);
        uniforms.update();
        assertFalse(read(uniforms, "vehicleInWater").booleanReturn);
        assertTrue(read(uniforms, "feetInWater").booleanReturn);

        boat.setPosition(0.5, 62.7, 0.5);
        uniforms.update();
        assertFalse(read(uniforms, "vehicleInWater").booleanReturn);
    }

    @Test
    void storedFluidSuppliesBothBoxSamplesInsideTheHost() {
        double surface = 62.65;
        Block fluid = new Block(Material.WATER) {
            @Override
            public Boolean isAABBInsideMaterial(World world, BlockPos pos, AxisAlignedBB box, Material material) {
                return material == Material.WATER ? box.shrink(0.001).minY < surface : null;
            }
        };
        BlockPos hostPos = new BlockPos(0, 62, 0);
        Rider rider = new Rider();
        doAnswer(call -> {
            BlockPos pos = call.getArgument(0);
            return hostPos.equals(pos) ? Blocks.WALL_SIGN.getDefaultState() : Blocks.AIR.getDefaultState();
        }).when(rider.world).getBlockState(any());
        EntityBoat boat = new EntityBoat(null, 0.5, 62.25, 0.5);
        boat.world = rider.world;
        rider.mount = boat;
        CustomUniforms uniforms = new CustomUniforms.Builder().build(
            holder -> IrisExclusiveUniforms.addWaterUniforms(holder, () -> rider));

        uniforms.update();
        assertFalse(read(uniforms, "vehicleInWater").booleanReturn);

        IrisExclusiveUniforms.setBoatFluidLookup(
            (world, pos) -> hostPos.equals(pos) ? fluid.getDefaultState() : world.getBlockState(pos));
        try {
            uniforms.update();
            assertTrue(read(uniforms, "vehicleInWater").booleanReturn);

            boat.setPosition(0.5, 62.0, 0.5);
            uniforms.update();
            assertFalse(read(uniforms, "vehicleInWater").booleanReturn);

            boat.setPosition(0.5, 62.7, 0.5);
            uniforms.update();
            assertFalse(read(uniforms, "vehicleInWater").booleanReturn);
        } finally {
            IrisExclusiveUniforms.setBoatFluidLookup(null);
        }
    }

    @Test
    void wakeFollowsInterpolatedBoatAndClearsOnDismount() {
        Rider rider = new Rider();
        EntityBoat boat = new EntityBoat(null, 20_000_002, 64, -6);
        boat.world = rider.world;
        boat.lastTickPosX = 20_000_000;
        boat.lastTickPosY = 62;
        boat.lastTickPosZ = -10;
        boat.rotationYaw = 90;
        rider.mount = boat;
        CustomUniforms uniforms = new CustomUniforms.Builder().build(
            holder -> IrisExclusiveUniforms.addWaterUniforms(holder, () -> rider));
        var settings = BlockRenderingSettings.INSTANCE;
        var previousIds = settings.getEntityIds();
        var camera = CameraUniforms.getUnshiftedCameraPosition();
        var previousCamera = new Vector3d(camera);
        float previousDelta = CapturedRenderingState.INSTANCE.getTickDelta();
        try {
            settings.setEntityIds(Object2IntMaps.singleton(new NamespacedId("minecraft", "boat"), 42));
            camera.set(20_000_001.25, 65, -12);
            CapturedRenderingState.INSTANCE.setTickDelta(0.5f);
            uniforms.update();
            assertTrue(read(uniforms, "isRiding").booleanReturn);
            assertEquals(42, read(uniforms, "vehicleId").intReturn);
            assertEquals(new Vector3f(-0.75f, 1, -6), read(uniforms, "relativeVehiclePosition").objectReturn);

            boat.ticksExisted++;
            uniforms.update();
            assertEquals(new Vector3f(0.25f, 2, -4), read(uniforms, "relativeVehiclePosition").objectReturn);
            assertEquals(new Vector3d(20_000_001.25, 65, -12), camera);
            Vector3f forward = (Vector3f) read(uniforms, "vehicleLookVector").objectReturn;
            assertTrue(forward.equals(new Vector3f(-1, 0, 0), 0.0001f));

            rider.mount = null;
            uniforms.update();
            assertFalse(read(uniforms, "isRiding").booleanReturn);
            assertEquals(0, read(uniforms, "vehicleId").intReturn);
            assertEquals(new Vector3f(), read(uniforms, "relativeVehiclePosition").objectReturn);
            assertEquals(new Vector3f(), read(uniforms, "vehicleLookVector").objectReturn);
        } finally {
            settings.setEntityIds(previousIds);
            camera.set(previousCamera);
            CapturedRenderingState.INSTANCE.setTickDelta(previousDelta);
        }
    }

    private static boolean onSurface(CustomUniforms uniforms) {
        uniforms.update();
        return read(uniforms, "onWaterSurface").booleanReturn;
    }

    private static FunctionReturn read(CustomUniforms uniforms, String name) {
        FunctionReturn result = new FunctionReturn();
        uniforms.getVariable(name).evaluateTo(uniforms, result);
        return result;
    }

    private static final class Rider extends EntityItem {
        Entity mount;
        boolean swimming;

        Rider() {
            super(null);
            setSize(0.6f, 1.8f);
            world = mock(World.class, withSettings().mockMaker(MockMakers.SUBCLASS));
            when(world.getBlockState(any())).thenAnswer(call -> {
                BlockPos pos = call.getArgument(0);
                if (pos.getY() > 62) return Blocks.AIR.getDefaultState();
                if (pos.getX() == 2 && pos.getY() == 61) return Blocks.WALL_SIGN.getDefaultState();
                if (pos.getX() == 1) return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 6);
                return Blocks.WATER.getDefaultState();
            });
        }

        @Override
        public float getEyeHeight() {
            return 1.62f;
        }

        @Override
        public Entity getRidingEntity() {
            return mount;
        }
    }
}
