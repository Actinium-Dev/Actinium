package com.dhj.actinium.resourcepack.cem;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ResourcePackReload;
import com.gtnewhorizons.angelica.mixins.interfaces.IModelRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySkullRenderer;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntitySkull;
import net.minecraft.util.ResourceLocation;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/** Installs completed CEM snapshots and restores renderers when models are removed or disabled. */
public final class ResourcePackModels {
    private static ResourcePackReload.Handle<CemPack> handle;
    private static CemPack installed;
    private static final Map<Class<? extends Entity>, Render<? extends Entity>> originalEntities = new HashMap<>();
    private static final Map<Class<? extends TileEntity>, TileEntitySpecialRenderer<?>> originalTiles = new HashMap<>();

    private ResourcePackModels() {}

    public static void register() {
        handle = ResourcePackReload.register(new ResourcePackReload.Module<CemPack, CemPack>() {
            @Override public String option() { return "customEntityModels"; }
            @Override public CemPack prepare(ResourcePackIndex index) { return CemPack.load(index); }
            @Override public CemPack finish(CemPack prepared, ResourcePackIndex index, TextureMap atlas) { return prepared; }
        });
    }

    public static void refresh() {
        CemPack next = handle == null ? null : handle.get();
        if (next == installed) {
            return;
        }
        var manager = Minecraft.getMinecraft().getRenderManager();
        if (manager == null) {
            return;
        }
        var dispatcher = TileEntityRendererDispatcher.instance;
        if (next != null) {
            next.build(manager);
        }
        if (installed != null) {
            restore(manager.entityRenderMap, installed.entities, originalEntities);
            restore(dispatcher.renderers, installed.tiles, originalTiles);
            for (ModelRenderer renderer : installed.parts.keySet()) {
                ((IModelRenderer) renderer).angelica$resetDisplayList();
                if (renderer.compiled) {
                    GLAllocation.deleteDisplayLists(renderer.displayList);
                    renderer.compiled = false;
                }
            }
            var skull = dispatcher.renderers.get(TileEntitySkull.class);
            if (skull instanceof TileEntitySkullRenderer renderer) {
                TileEntitySkullRenderer.instance = renderer;
            }
        }
        if (next != null) {
            install(manager.entityRenderMap, next.entities, originalEntities);
            install(dispatcher.renderers, next.tiles, originalTiles);
            for (var renderer : next.tiles.values()) {
                renderer.setRendererDispatcher(dispatcher);
            }
        }
        installed = next;
    }

    static <K extends Class<?>, V> void install(Map<K, V> destination, Map<K, V> replacements, Map<K, V> originals) {
        replacements.forEach((key, value) -> originals.put(key, destination.put(key, value)));
        for (var entry : destination.entrySet()) {
            if (replacements.containsKey(entry.getKey())) {
                continue;
            }
            for (Class<?> parent = entry.getKey().getSuperclass(); parent != null; parent = parent.getSuperclass()) {
                if (replacements.containsKey(parent) && entry.getValue() == originals.get(parent)) {
                    originals.put(entry.getKey(), entry.getValue());
                    entry.setValue(replacements.get(parent));
                    break;
                }
            }
        }
    }

    static <K, V> void restore(Map<K, V> destination, Map<K, V> replacements, Map<K, V> originals) {
        Map<V, V> values = new IdentityHashMap<>();
        replacements.forEach((key, value) -> values.put(value, originals.get(key)));
        destination.replaceAll((key, value) -> values.containsKey(value)
                ? originals.getOrDefault(key, values.get(value)) : value);
        destination.values().removeIf(value -> value == null);
        originals.clear();
    }

    public static CemPart part(ModelRenderer renderer) {
        return installed == null ? null : installed.parts.get(renderer);
    }

    public static ResourceLocation texture(Render<?> renderer, ResourceLocation original) {
        return installed == null ? original : installed.textures.getOrDefault(renderer, original);
    }
}
