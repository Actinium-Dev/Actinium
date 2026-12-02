package com.dhj.actinium.resourcepack.gui;

import java.time.LocalDate;

import javax.annotation.Nullable;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.dhj.actinium.resourcepack.gui.mixinterface.EnchantmentScreenAccess;
import com.dhj.actinium.resourcepack.gui.mixinterface.HorseScreenAccess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/** Applies custom container textures using the client interaction that opened the screen. */
public final class ResourcePackGuis {
    private static ResourcePackReload.Handle<ContainerPack> handle;
    private static Interaction interaction;

    private ResourcePackGuis() {
    }

    public static void register() {
        handle = ResourcePackReload.register(new Module());
        MinecraftForge.EVENT_BUS.register(new ResourcePackGuis());
    }

    /** Records the block before activation can open its client screen. */
    public static void clicked(World world, BlockPos position) {
        interaction = new Interaction(world, position.toImmutable(), null);
    }

    /** Records the entity before either vanilla interaction overload runs. */
    public static void clicked(Entity entity) {
        interaction = new Interaction(entity.world, null, entity);
    }

    public static ResourceLocation select(ResourceLocation original) {
        ContainerPack pack = handle == null ? null : handle.get();
        if (pack == null || !original.getNamespace().equals("minecraft") || !original.getPath().startsWith("textures/gui/")) {
            return original;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        if (!(minecraft.currentScreen instanceof GuiContainer screen) || minecraft.world == null || minecraft.player == null) {
            return original;
        }
        ContainerGui container = ContainerGui.of(screen);
        if (container == null || !pack.contains(container)) return original;
        World world = minecraft.world;
        Interaction source = interaction != null && interaction.world == world ? interaction : null;
        ContainerSubject subject;
        if (container == ContainerGui.HORSE || container == ContainerGui.VILLAGER) {
            Entity entity = screen instanceof HorseScreenAccess horse ? horse.actinium$getHorse() : source == null ? null : source.entity;
            if (entity == null || entity.world != world) return original;
            subject = ContainerSubject.entity(container, entity, pack.usesCareer(container));
        } else {
            BlockPos position = container == ContainerGui.CREATIVE || container == ContainerGui.INVENTORY
                    ? minecraft.player.getPosition() : source == null ? null : source.position;
            if (position == null) return original;
            subject = ContainerSubject.block(container, world, position, name(container, screen), christmas(LocalDate.now()));
        }
        return pack.select(original, subject);
    }

    @Nullable
    private static String name(ContainerGui container, GuiContainer screen) {
        if (screen instanceof EnchantmentScreenAccess enchantment) {
            return enchantment.actinium$getNameable().getDisplayName().getUnformattedText();
        }
        return switch (container) {
            case BEACON, BREWING_STAND, CHEST, DISPENSER, FURNACE, HOPPER, SHULKER_BOX ->
                    screen.inventorySlots.inventorySlots.isEmpty() ? null
                            : screen.inventorySlots.inventorySlots.getFirst().inventory.getDisplayName().getUnformattedText();
            default -> null;
        };
    }

    static boolean christmas(LocalDate date) {
        return date.getMonthValue() == 12 && date.getDayOfMonth() >= 24 && date.getDayOfMonth() <= 26;
    }

    @SubscribeEvent
    public void worldUnloaded(WorldEvent.Unload event) {
        if (interaction != null && interaction.world == event.getWorld()) interaction = null;
    }

    private record Interaction(World world, @Nullable BlockPos position, @Nullable Entity entity) {
    }

    static final class Module implements ResourcePackReload.Module<ContainerPack, ContainerPack> {
        @Override
        public String option() {
            return "customGuis";
        }

        @Override
        public ContainerPack prepare(ResourcePackIndex index) {
            return ContainerPack.load(index);
        }

        @Override
        public ContainerPack finish(ContainerPack prepared, ResourcePackIndex index, TextureMap atlas) {
            return prepared;
        }

    }
}
