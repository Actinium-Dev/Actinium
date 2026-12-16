package net.coderbot.iris.uniforms;

import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import kroppeb.stareval.function.FunctionReturn;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.coderbot.iris.uniforms.custom.CustomUniforms;
import net.minecraft.block.BlockLiquid;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;

import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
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
    void surfaceExpressionTracksWadingDivingAndBoatStatus() {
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

        EntityBoat boat = new EntityBoat(null);
        rider.mount = boat;
        boat.status = EntityBoat.Status.IN_WATER;
        assertTrue(onSurface(uniforms));
        boat.status = EntityBoat.Status.UNDER_FLOWING_WATER;
        assertFalse(onSurface(uniforms));
        boat.status = EntityBoat.Status.ON_LAND;
        assertFalse(onSurface(uniforms));
    }

    @Test
    void wakeFollowsInterpolatedBoatAndClearsOnDismount() {
        Rider rider = new Rider();
        EntityBoat boat = new EntityBoat(null, 20_000_002, 64, -6);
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
