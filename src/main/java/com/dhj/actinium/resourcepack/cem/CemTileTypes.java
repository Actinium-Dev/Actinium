package com.dhj.actinium.resourcepack.cem;

import net.minecraft.client.model.ModelBanner;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBed;
import net.minecraft.client.model.ModelBook;
import net.minecraft.client.model.ModelChest;
import net.minecraft.client.model.ModelDragonHead;
import net.minecraft.client.model.ModelHumanoidHead;
import net.minecraft.client.model.ModelLargeChest;
import net.minecraft.client.model.ModelShulker;
import net.minecraft.client.model.ModelSign;
import net.minecraft.client.model.ModelSkeletonHead;
import net.minecraft.client.renderer.tileentity.TileEntityBannerRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityBedRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityChestRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityEnchantmentTableRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityEnderChestRenderer;
import net.minecraft.client.renderer.tileentity.TileEntityShulkerBoxRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySignRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySkullRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBanner;
import net.minecraft.tileentity.TileEntityBed;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEnchantmentTable;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityShulkerBox;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.tileentity.TileEntitySkull;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** Groups multiple CEM models that share a vanilla block entity renderer. */
public final class CemTileTypes {
    private static final Map<String, Type> TYPES = types();

    private CemTileTypes() {}

    public record Type(Class<? extends TileEntity> tile, Supplier<ModelBase> model,
                       Supplier<TileEntitySpecialRenderer<?>> renderer,
                       BiConsumer<TileEntitySpecialRenderer<?>, ModelBase> bind) {}

    public static Map<String, Type> all() {
        return TYPES;
    }

    private static Map<String, Type> types() {
        Map<String, Type> types = new LinkedHashMap<>();
        types.put("banner", new Type(TileEntityBanner.class, ModelBanner::new, TileEntityBannerRenderer::new,
                (renderer, model) -> ((TileEntityBannerRenderer) renderer).bannerModel = (ModelBanner) model));
        types.put("bed", new Type(TileEntityBed.class, ModelBed::new, TileEntityBedRenderer::new,
                (renderer, model) -> ((TileEntityBedRenderer) renderer).model = (ModelBed) model));
        types.put("book", new Type(TileEntityEnchantmentTable.class, ModelBook::new, TileEntityEnchantmentTableRenderer::new,
                (renderer, model) -> ((TileEntityEnchantmentTableRenderer) renderer).modelBook = (ModelBook) model));
        types.put("chest", new Type(TileEntityChest.class, ModelChest::new, TileEntityChestRenderer::new,
                (renderer, model) -> ((TileEntityChestRenderer) renderer).simpleChest = (ModelChest) model));
        types.put("chest_large", new Type(TileEntityChest.class, ModelLargeChest::new, TileEntityChestRenderer::new,
                (renderer, model) -> ((TileEntityChestRenderer) renderer).largeChest = (ModelChest) model));
        types.put("ender_chest", new Type(TileEntityEnderChest.class, ModelChest::new, TileEntityEnderChestRenderer::new,
                (renderer, model) -> ((TileEntityEnderChestRenderer) renderer).modelChest = (ModelChest) model));
        types.put("head_dragon", new Type(TileEntitySkull.class, () -> new ModelDragonHead(0), TileEntitySkullRenderer::new,
                (renderer, model) -> ((TileEntitySkullRenderer) renderer).dragonHead = (ModelDragonHead) model));
        types.put("head_humanoid", new Type(TileEntitySkull.class, ModelHumanoidHead::new, TileEntitySkullRenderer::new,
                (renderer, model) -> ((TileEntitySkullRenderer) renderer).humanoidHead = (ModelSkeletonHead) model));
        types.put("head_skeleton", new Type(TileEntitySkull.class, () -> new ModelSkeletonHead(0, 0, 64, 32), TileEntitySkullRenderer::new,
                (renderer, model) -> ((TileEntitySkullRenderer) renderer).skeletonHead = (ModelSkeletonHead) model));
        types.put("shulker_box", new Type(TileEntityShulkerBox.class, ModelShulker::new,
                () -> new TileEntityShulkerBoxRenderer(new ModelShulker()),
                (renderer, model) -> ((TileEntityShulkerBoxRenderer) renderer).model = (ModelShulker) model));
        types.put("sign", new Type(TileEntitySign.class, ModelSign::new, TileEntitySignRenderer::new,
                (renderer, model) -> ((TileEntitySignRenderer) renderer).model = (ModelSign) model));
        return types;
    }
}
