package net.coderbot.iris.uniforms;

import com.gtnewhorizons.angelica.compat.mojang.InteractionHand;
import it.unimi.dsi.fastutil.objects.Object2IntFunction;
import net.coderbot.iris.gl.uniform.DynamicUniformHolder;
import net.coderbot.iris.gl.uniform.UniformHolder;
import net.coderbot.iris.shaderpack.IdMap;
import net.coderbot.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.api.v0.item.IrisItemLightProvider;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import org.joml.Vector3f;

import static net.coderbot.iris.gl.uniform.UniformUpdateFrequency.PER_FRAME;

public final class IdMapUniforms {

	private IdMapUniforms() {
	}

	public static void addIdMapUniforms(FrameUpdateNotifier notifier, UniformHolder uniforms, IdMap idMap, boolean isOldHandLight) {
		addHeldItemUniforms(notifier, uniforms, idMap.getItemIdMap(), isOldHandLight, Minecraft.getMinecraft());
	}

	static void addHeldItemUniforms(FrameUpdateNotifier notifier, UniformHolder uniforms,
			Object2IntFunction<NamespacedId> ids, boolean oldHandLight, Minecraft client) {
		HeldItem main = new HeldItem();
		HeldItem off = new HeldItem();
		notifier.addListener(() -> {
			main.update(client.player, InteractionHand.MAIN_HAND, ids);
			off.update(client.player, InteractionHand.OFF_HAND, ids);
			// Legacy packs use the brighter hand's light but still identify the main item separately.
			if (oldHandLight && off.light > main.light) {
				main.light = off.light;
				main.color.set(off.color);
			}
		});
		uniforms.uniform1i(PER_FRAME, "heldItemId", () -> main.id)
			.uniform1i(PER_FRAME, "heldItemId2", () -> off.id)
			.uniform1i(PER_FRAME, "heldBlockLightValue", () -> main.light)
			.uniform1i(PER_FRAME, "heldBlockLightValue2", () -> off.light)
			.uniform3f(PER_FRAME, "heldBlockLightColor", () -> main.color)
			.uniform3f(PER_FRAME, "heldBlockLightColor2", () -> off.color);
	}

    public static void addEntityIdMapUniforms(DynamicUniformHolder uniforms) {
        uniforms.uniform1i("entityId", CapturedRenderingState.INSTANCE::getCurrentRenderedEntity,
            CapturedRenderingState.INSTANCE.getEntityIdNotifier());

        uniforms.uniform1i("blockEntityId", CapturedRenderingState.INSTANCE::getCurrentRenderedBlockEntity,
            CapturedRenderingState.INSTANCE.getBlockEntityIdNotifier());

        uniforms.uniform1i("currentRenderedItemId", CapturedRenderingState.INSTANCE::getCurrentRenderedItem,
            CapturedRenderingState.INSTANCE.getItemIdNotifier());
    }

	private static final class HeldItem {
		private int id = -1;
		private int light;
		private final Vector3f color = new Vector3f(IrisItemLightProvider.DEFAULT_LIGHT_COLOR);

		private void update(EntityPlayer player, InteractionHand hand, Object2IntFunction<NamespacedId> ids) {
			ItemStack stack = player == null ? null : hand.getItemInHand(player);
			Item item = stack == null ? null : stack.getItem();
			if (item == null) {
				id = -1;
				light = 0;
				color.set(IrisItemLightProvider.DEFAULT_LIGHT_COLOR);
				return;
			}
			ResourceLocation name = Item.REGISTRY.getNameForObject(item);
			id = name == null ? -1 : ids.getInt(new NamespacedId(name.getNamespace(), name.getPath()));
			IrisItemLightProvider provider = (IrisItemLightProvider) item;
			light = provider.getLightEmission(player, stack);
			color.set(provider.getLightColor(player, stack));
		}
	}
}
