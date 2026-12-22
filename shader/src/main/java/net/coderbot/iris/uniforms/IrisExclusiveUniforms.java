package net.coderbot.iris.uniforms;

import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.compat.mojang.GameModeUtil;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.world.DimensionType;
import net.minecraft.entity.Entity;
import net.minecraft.entity.effect.EntityLightningBolt;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.joml.Math;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector4f;

import java.util.List;
import java.util.function.Supplier;

public class IrisExclusiveUniforms {
	private static final Vector3d relativeEyePositionCache = new Vector3d();
	private static final Vector4f lightningBoltPositionCache = new Vector4f();
	private static final Vector4f ZERO_VECTOR_4f = new Vector4f(0, 0, 0, 0);

	public static void addIrisExclusiveUniforms(UniformHolder uniforms) {
		WorldInfoUniforms.addWorldInfoUniforms(uniforms);
		addWaterUniforms(uniforms, () -> Minecraft.getMinecraft().player);

		uniforms.uniform1f(UniformUpdateFrequency.ONCE, "glintAlpha", () -> 1.0f);
		uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "heavyFog", IrisExclusiveUniforms::isHeavyFog);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "thunderStrength", IrisExclusiveUniforms::getThunderStrength);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cloudTime", IrisExclusiveUniforms::getCloudTime);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "currentPlayerHealth", IrisExclusiveUniforms::getCurrentHealth);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "maxPlayerHealth", IrisExclusiveUniforms::getMaxHealth);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "currentPlayerHunger", IrisExclusiveUniforms::getCurrentHunger);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "maxPlayerHunger", () -> 20);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "currentPlayerAir", IrisExclusiveUniforms::getCurrentAir);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "maxPlayerAir", IrisExclusiveUniforms::getMaxAir);
		uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "firstPersonCamera", IrisExclusiveUniforms::isFirstPersonCamera);
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "isSpectator", IrisExclusiveUniforms::isSpectator);
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "isRightHanded", () -> true);
		uniforms.uniform3d(UniformUpdateFrequency.PER_FRAME, "eyePosition", IrisExclusiveUniforms::getEyePosition);
		uniforms.uniform3d(UniformUpdateFrequency.PER_FRAME, "relativeEyePosition", IrisExclusiveUniforms::getRelativeEyePosition);
		uniforms.uniform4f(UniformUpdateFrequency.PER_TICK, "lightningBoltPosition", IrisExclusiveUniforms::getLightningBoltPosition);
	}

	static void addWaterUniforms(UniformHolder uniforms, Supplier<Entity> player) {
		Supplier<Entity> vehicle = () -> {
			Entity rider = player.get();
			return rider == null ? null : rider.getRidingEntity();
		};
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "feetInWater", () -> isInShallowWater(player.get()));
		// Vanilla 1.12.2 has no swimming pose.
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "inSwimmingAnimation", () -> false);
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "isRiding", () -> vehicle.get() != null);
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "vehicleInWater", () -> isInShallowWater(vehicle.get()));
		uniforms.uniform1i(UniformUpdateFrequency.PER_TICK, "vehicleId", () -> EntityIdHelper.getVehicleId(vehicle.get()));
		Vector3d direction = new Vector3d();
		uniforms.uniform3d(UniformUpdateFrequency.PER_FRAME, "vehicleLookVector", () -> {
			Entity mount = vehicle.get();
			if (mount == null) return direction.zero();
			Vec3d forward = mount.getForward();
			return direction.set(forward.x, forward.y, forward.z);
		});
		Vector3d offset = new Vector3d();
		uniforms.uniform3d(UniformUpdateFrequency.PER_FRAME, "relativeVehiclePosition", () -> {
			Entity mount = vehicle.get();
			if (mount == null) return offset.zero();
			// RenderManager uses the spawn position until the vehicle has a previous tick.
			double delta = mount.ticksExisted == 0 ? 1.0 : CapturedRenderingState.INSTANCE.getTickDelta();
			return offset.set(CameraUniforms.getUnshiftedCameraPosition()).sub(
				Math.lerp(mount.lastTickPosX, mount.posX, delta),
				Math.lerp(mount.lastTickPosY, mount.posY, delta),
				Math.lerp(mount.lastTickPosZ, mount.posZ, delta));
		});
	}

	private static boolean isInShallowWater(Entity entity) {
		if (entity == null || entity.getRidingEntity() instanceof EntityBoat) return false;
		if (entity instanceof EntityBoat boat) return boat.status == EntityBoat.Status.IN_WATER;

		// Legacy movement raises the water test by 0.4 blocks, missing the first contact with the surface.
		AxisAlignedBB box = entity.getEntityBoundingBox().shrink(0.001);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int y = MathHelper.floor(box.minY); y < box.maxY; y++) {
			for (int x = MathHelper.floor(box.minX); x < box.maxX; x++) {
				for (int z = MathHelper.floor(box.minZ); z < box.maxZ; z++) {
					if (isWaterAt(entity, pos.setPos(x, y, z), Math.max(box.minY, y), false)) {
						double eyeY = entity.posY + entity.getEyeHeight();
						return !isWaterAt(entity, pos.setPos(entity.posX, eyeY, entity.posZ), eyeY, true);
					}
				}
			}
		}
		return false;
	}

	private static boolean isWaterAt(Entity entity, BlockPos pos, double y, boolean eyes) {
		IBlockState state = entity.world.getBlockState(pos);
		Boolean inside = state.getBlock().isEntityInsideMaterial(entity.world, pos, state, entity, y, Material.WATER, eyes);
		if (inside != null) return inside;
		return state.getMaterial() == Material.WATER
			&& y <= pos.getY() + state.getBlock().getBlockLiquidHeight(entity.world, pos, state, Material.WATER);
	}

	private static boolean isHeavyFog() {
		final Minecraft client = Minecraft.getMinecraft();
		return client.world != null
			&& client.world.provider.getDimension() == DimensionType.THE_END.getId()
			&& client.world.provider.getDimensionType() == DimensionType.THE_END
			&& client.ingameGUI.getBossOverlay().shouldCreateFog();
	}

	private static float getThunderStrength() {
		WorldClient world = Minecraft.getMinecraft().world;
		return world == null ? 0.0F : Math.clamp(0.0F, 1.0F,
			world.getThunderStrength(CapturedRenderingState.INSTANCE.getTickDelta()));
	}

	private static float getCloudTime() {
		final WorldClient level = Minecraft.getMinecraft().world;
		if (level == null) return 0.0F;
		final long cycle = CloudAnimationCycle.ticks();
		if (cycle <= 0L) return 0.0F;
		final long t = level.getTotalWorldTime() % cycle;
		return (t + Minecraft.getMinecraft().getRenderPartialTicks()) * 0.03F;
	}

	private static float getCurrentHealth() {
		if (Minecraft.getMinecraft().player == null || !Minecraft.getMinecraft().playerController.gameIsSurvivalOrAdventure()) {
			return -1;
		}

		return Minecraft.getMinecraft().player.getHealth() / Minecraft.getMinecraft().player.getMaxHealth();
	}

	private static float getCurrentHunger() {
		if (Minecraft.getMinecraft().player == null || !Minecraft.getMinecraft().playerController.gameIsSurvivalOrAdventure()) {
			return -1;
		}

		return Minecraft.getMinecraft().player.getFoodStats().getFoodLevel() / 20f;
	}

	private static float getCurrentAir() {
		if (Minecraft.getMinecraft().player == null || !Minecraft.getMinecraft().playerController.gameIsSurvivalOrAdventure()) {
			return -1;
		}

		return (float) Minecraft.getMinecraft().player.getAir() / (float) Minecraft.getMinecraft().player.getAir();
	}

	private static float getMaxAir() {
		if (Minecraft.getMinecraft().player == null || !Minecraft.getMinecraft().playerController.gameIsSurvivalOrAdventure()) {
			return -1;
		}

		return 300.0F;
	}

	private static float getMaxHealth() {
		if (Minecraft.getMinecraft().player == null || !Minecraft.getMinecraft().playerController.gameIsSurvivalOrAdventure()) {
			return -1;
		}

		return Minecraft.getMinecraft().player.getMaxHealth();
	}

	private static boolean isFirstPersonCamera() {
		return !Camera.INSTANCE.isThirdPerson();
	}

	private static boolean isSpectator() {
		return GameModeUtil.isSpectator();
	}

	private static Vector3d getEyePosition() {
        return Camera.INSTANCE.getEntityPos();
	}

	private static Vector3d getRelativeEyePosition() {
		final Vector3dc cameraPos = CameraUniforms.getUnshiftedCameraPosition();
		final Vector3d eyePos = getEyePosition();
		return relativeEyePositionCache.set(cameraPos).sub(eyePos);
	}

	private static Vector4f getLightningBoltPosition() {
		if (Minecraft.getMinecraft().world != null) {
			final List<Entity> weatherEffects = Minecraft.getMinecraft().world.weatherEffects;
			for (Entity entity : weatherEffects) {
				if (entity instanceof EntityLightningBolt bolt) {
                    final Vector3dc cameraPos = CameraUniforms.getUnshiftedCameraPosition();
					return lightningBoltPositionCache.set(
						(float)(bolt.posX - cameraPos.x()),
						(float)(bolt.posY - cameraPos.y()),
						(float)(bolt.posZ - cameraPos.z()),
						1.0f
					);
				}
			}
		}
		return ZERO_VECTOR_4f;
	}

	public static class WorldInfoUniforms {
		public static void addWorldInfoUniforms(UniformHolder uniforms) {
			final WorldClient level = Minecraft.getMinecraft().world;
			uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "bedrockLevel", () -> 0);
            uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cloudHeight", () -> {
                if (level != null && level.provider != null) {
                    return level.provider.getCloudHeight();
                } else {
                    return 192.0;
                }
            });
			uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "heightLimit", () -> {
                if (level != null && level.provider != null) {
                    return level.provider.getHeight();
				} else {
					return 256;
				}
			});
			uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "hasCeiling", () -> {
				if (level != null && level.provider != null) {
					return !level.provider.hasSkyLight();
				} else {
					return false;
				}
			});
			uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "hasSkylight", () -> {
				if (level != null && level.provider != null) {
					return level.provider.hasSkyLight();
				} else {
					return true;
				}
			});
			uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "ambientLight", () -> {
				if (level != null && level.provider != null) {
                    return level.provider.getLightBrightnessTable()[0];
				} else {
					return 0f;
				}
			});

		}
	}
}
