package net.coderbot.iris.uniforms;

import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.compat.mojang.GameModeUtil;
import net.coderbot.iris.block_rendering.BlockMaterialMapping;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.block_rendering.BlockRenderingSettings.Materials;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.gl.uniform.UniformUpdateFrequency;
import net.coderbot.iris.gui.option.IrisVideoSettings;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.effect.EntityLightningBolt;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.util.EnumHandSide;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;
import org.jetbrains.annotations.Nullable;
import org.joml.Math;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;

public class IrisExclusiveUniforms {
	// EntityLivingBase restores this amount when the player leaves water in 1.12.2.
	private static final float MAX_AIR = 300.0F;
	// Iris normalizes armor against 50 even when a mod changes the attribute cap.
	private static final float MAX_ARMOR = 50.0F;
	private static final Vector3d relativeEyePositionCache = new Vector3d();
	private static final Vector4f lightningBoltPositionCache = new Vector4f();
	private static final Vector4f ZERO_VECTOR_4f = new Vector4f(0, 0, 0, 0);

	private static BiFunction<World, BlockPos, IBlockState> boatFluidLookup = World::getBlockState;
	private static @Nullable Predicate<Entity> swimmingLookup;

	/** Supplies the local player's swimming flag when a movement mod adds it to 1.12.2. */
	public static void setSwimmingLookup(@Nullable Predicate<Entity> lookup) {
		swimmingLookup = lookup;
	}

	/** Registers the host's fluid lookup for boat box samples. Null restores the vanilla lookup. */
	public static void setBoatFluidLookup(@Nullable BiFunction<World, BlockPos, IBlockState> lookup) {
		boatFluidLookup = lookup == null ? World::getBlockState : lookup;
	}

	public static void addIrisExclusiveUniforms(UniformHolder uniforms) {
		addIrisExclusiveUniforms(uniforms, () -> null);
	}

	static void addIrisExclusiveUniforms(UniformHolder uniforms, Supplier<Materials> setupMaterials) {
		WorldInfoUniforms.addWorldInfoUniforms(uniforms);
		addWaterUniforms(uniforms, () -> Minecraft.getMinecraft().player, setupMaterials);

		addDisplayUniforms(uniforms);
        GlintUniforms.addStrength(uniforms);
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "heavyFog", () -> isHeavyFog(Minecraft.getMinecraft()));
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "thunderStrength", IrisExclusiveUniforms::getThunderStrength);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cloudTime", IrisExclusiveUniforms::getCloudTime);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "currentPlayerHealth", IrisExclusiveUniforms::getCurrentHealth);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "maxPlayerHealth", IrisExclusiveUniforms::getMaxHealth);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "currentPlayerHunger", IrisExclusiveUniforms::getCurrentHunger);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "maxPlayerHunger", () -> 20);
		addPlayerUniforms(uniforms, Minecraft.getMinecraft(), setupMaterials);
		uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "firstPersonCamera", IrisExclusiveUniforms::isFirstPersonCamera);
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "isSpectator", IrisExclusiveUniforms::isSpectator);
		uniforms.uniform3d(UniformUpdateFrequency.PER_FRAME, "eyePosition", IrisExclusiveUniforms::getEyePosition);
		uniforms.uniform3d(UniformUpdateFrequency.PER_FRAME, "relativeEyePosition", IrisExclusiveUniforms::getRelativeEyePosition);
		uniforms.uniform4f(UniformUpdateFrequency.PER_TICK, "lightningBoltPosition", IrisExclusiveUniforms::getLightningBoltPosition);
	}

	static void addDisplayUniforms(UniformHolder uniforms) {
		// The player can apply display settings while the world tick is paused.
		uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "currentColorSpace", () -> IrisVideoSettings.colorSpace.ordinal());
	}

	static void addWaterUniforms(UniformHolder uniforms, Supplier<Entity> player) {
		addWaterUniforms(uniforms, player, () -> null);
	}

	private static void addWaterUniforms(UniformHolder uniforms, Supplier<Entity> player, Supplier<Materials> setupMaterials) {
		Supplier<Entity> vehicle = () -> {
			Entity rider = player.get();
			return rider == null ? null : rider.getRidingEntity();
		};
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "feetInWater", () -> isFeetInWater(player.get()));
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "inSwimmingAnimation", () -> {
			Entity local = player.get();
			return local != null && swimmingLookup != null && swimmingLookup.test(local);
		});
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "isRiding", () -> vehicle.get() != null);
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "vehicleInWater", () -> isInShallowWater(vehicle.get()));
		uniforms.uniform1i(UniformUpdateFrequency.PER_TICK, "vehicleId",
			() -> EntityIdHelper.getVehicleId(vehicle.get(), setupMaterials.get()));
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

	private static boolean isFeetInWater(Entity rider) {
		if (rider == null) return false;
		if (rider.getRidingEntity() instanceof EntityBoat boat && !isHullUnderWater(boat)) return false;
		return isInShallowWater(rider);
	}

	private static boolean isInShallowWater(Entity entity) {
		if (entity == null || entity.world == null) return false;

		// Movement tests can miss the first contact with the surface.
		if (!touchesWater(entity, entity.getEntityBoundingBox().shrink(0.001))) return false;
		if (entity instanceof EntityBoat boat) return !isHullUnderWater(boat);

		double eyeY = entity.posY + entity.getEyeHeight();
		return !isWaterAt(entity, new BlockPos(entity.posX, eyeY, entity.posZ), eyeY, null);
	}

	private static boolean isHullUnderWater(EntityBoat boat) {
		AxisAlignedBB hull = boat.getEntityBoundingBox();
		// Boat status is computed before movement. Sample just above the current hull.
		double aboveHull = hull.maxY + 0.001;
		// Fluidlogged API contracts the supplied box by 0.001 on both sides.
		return touchesWater(boat, new AxisAlignedBB(hull.minX, aboveHull, hull.minZ, hull.maxX, aboveHull + 0.003, hull.maxZ));
	}

	private static boolean touchesWater(Entity entity, AxisAlignedBB box) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int y = MathHelper.floor(box.minY); y < box.maxY; y++) {
			for (int x = MathHelper.floor(box.minX); x < box.maxX; x++) {
				for (int z = MathHelper.floor(box.minZ); z < box.maxZ; z++) {
					if (isWaterAt(entity, pos.setPos(x, y, z), Math.max(box.minY, y), box)) return true;
				}
			}
		}
		return false;
	}

	private static boolean isWaterAt(Entity entity, BlockPos pos, double y, @Nullable AxisAlignedBB area) {
		World world = entity.world;
		boolean boatSample = area != null && entity instanceof EntityBoat;
		IBlockState state = boatSample ? boatFluidLookup.apply(world, pos) : world.getBlockState(pos);
		Block block = state.getBlock();
		Boolean inside = boatSample
			? block.isAABBInsideMaterial(world, pos, area, Material.WATER)
			: block.isEntityInsideMaterial(world, pos, state, entity, y, Material.WATER, area == null);
		if (inside != null) return inside;
		return state.getMaterial() == Material.WATER
			&& y <= pos.getY() + block.getBlockLiquidHeight(world, pos, state, Material.WATER);
	}

	static boolean isHeavyFog(Minecraft client) {
		return client.world != null && client.ingameGUI.getBossOverlay().shouldCreateFog();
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

	static void addPlayerUniforms(UniformHolder uniforms, Minecraft client) {
		addPlayerUniforms(uniforms, client, () -> null);
	}

	private static void addPlayerUniforms(UniformHolder uniforms, Minecraft client, Supplier<Materials> setupMaterials) {
		uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "isRightHanded",
			() -> client.gameSettings.mainHand == EnumHandSide.RIGHT);
		uniforms.uniform1b(UniformUpdateFrequency.PER_TICK, "isElytraFlying",
			() -> client.player != null && client.player.isElytraFlying());
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "currentPlayerArmor",
			() -> hasSurvivalStats(client) ? client.player.getTotalArmorValue() / MAX_ARMOR : -1.0F);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "maxPlayerArmor", () -> MAX_ARMOR);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "currentPlayerAir",
			() -> hasSurvivalStats(client) ? client.player.getAir() / MAX_AIR : -1.0F);
		uniforms.uniform1f(UniformUpdateFrequency.PER_TICK, "maxPlayerAir",
			() -> hasSurvivalStats(client) ? MAX_AIR : -1.0F);

		uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "currentSelectedBlockId",
			() -> selectedBlockId(client, setupMaterials.get()));
		Vector3f selected = new Vector3f();
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "currentSelectedBlockPos", () -> {
			BlockPos pos = selectedBlock(client);
			if (pos == null) return selected.set(-256.0f);
			Vector3dc camera = CameraUniforms.getUnshiftedCameraPosition();
			return selected.set(pos.getX() + 0.5 - camera.x(), pos.getY() + 0.5 - camera.y(), pos.getZ() + 0.5 - camera.z());
		});

		Vector3f look = new Vector3f();
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "playerLookVector", () -> {
			if (!(client.getRenderViewEntity() instanceof EntityLivingBase camera)) return look.zero();
			Vec3d direction = camera.getLook(CapturedRenderingState.INSTANCE.getTickDelta());
			return look.set(direction.x, direction.y, direction.z);
		});
		Vector3f body = new Vector3f();
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, "playerBodyVector", () -> {
			Entity camera = client.getRenderViewEntity();
			if (camera == null) return body.zero();
			Vec3d direction = camera.getForward();
			return body.set(direction.x, direction.y, direction.z);
		});
	}

	private static boolean hasSurvivalStats(Minecraft client) {
		return client.player != null && client.playerController.gameIsSurvivalOrAdventure();
	}

	@Nullable
	private static BlockPos selectedBlock(Minecraft client) {
		RayTraceResult hit = client.objectMouseOver;
		if (client.world == null || !CapturedRenderingState.INSTANCE.isBlockOutlineVisible()
			|| hit == null || hit.typeOfHit != RayTraceResult.Type.BLOCK) {
			return null;
		}
		return hit.getBlockPos();
	}

	private static int selectedBlockId(Minecraft client, @Nullable Materials setup) {
		BlockPos pos = selectedBlock(client);
		if (pos == null) return 0;
		WorldClient world = client.world;
		IBlockState state = world.getBlockState(pos);
		Block block = state.getBlock();
		if (block.isAir(state, world, pos) || !world.getWorldBorder().contains(pos)) return 0;
		if (setup != null) return setup.selectedBlockId(state, pos, world);

		BlockRenderingSettings settings = BlockRenderingSettings.INSTANCE;
		int metadata = block.getMetaFromState(state);
		var nbtMap = settings.getBlockNbtMap();
		if (nbtMap != null && nbtMap.hasConditions(block) && block.hasTileEntity(state)) {
			int id = settings.resolveBlockNbtId(block, metadata, world.getTileEntity(pos));
			if (id != -1) return id;
		}
		return settings.getBlockStateId(block, BlockMaterialMapping.resolveShaderMetadata(state, pos, world, metadata));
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
			addWorldInfoUniforms(uniforms, Minecraft.getMinecraft());
		}

		static void addWorldInfoUniforms(UniformHolder uniforms, Minecraft client) {
			uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "bedrockLevel", () -> 0);
			uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "seaLevel",
				() -> client.world == null ? 0 : client.world.getSeaLevel());
			uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "cloudHeight", () -> {
				WorldProvider provider = provider(client);
				return provider == null ? 192.0 : provider.getCloudHeight();
			});
			uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "heightLimit", () -> {
				WorldProvider provider = provider(client);
				return provider == null ? 256 : provider.getHeight();
			});
			uniforms.uniform1i(UniformUpdateFrequency.PER_FRAME, "logicalHeightLimit",
				() -> client.world == null ? 256 : client.world.getActualHeight());
			uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "hasCeiling", () -> hasCeiling(provider(client)));
			uniforms.uniform1b(UniformUpdateFrequency.PER_FRAME, "hasSkylight", () -> {
				WorldProvider provider = provider(client);
				return provider == null || provider.hasSkyLight();
			});
			uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, "ambientLight", () -> {
				WorldProvider provider = provider(client);
				return provider == null ? 0f : provider.getLightBrightnessTable()[0];
			});
		}

		// The End has no skylight. Only Nether-style providers signal a roof in 1.12.
		static boolean hasCeiling(@Nullable WorldProvider provider) {
			return provider != null && provider.isNether();
		}

		@Nullable
		private static WorldProvider provider(Minecraft client) {
			return client.world == null ? null : client.world.provider;
		}
	}
}
