package com.dhj.actinium.resourcepack.cem;

import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.google.gson.JsonParseException;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBoat;
import net.minecraft.client.model.ModelEnderCrystal;
import net.minecraft.client.model.ModelEvokerFangs;
import net.minecraft.client.model.ModelLeashKnot;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelSheep1;
import net.minecraft.client.model.ModelShulkerBullet;
import net.minecraft.client.model.ModelSkeletonHead;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderBoat;
import net.minecraft.client.renderer.entity.RenderEnderCrystal;
import net.minecraft.client.renderer.entity.RenderEvokerFangs;
import net.minecraft.client.renderer.entity.RenderLeashKnot;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.entity.RenderMinecart;
import net.minecraft.client.renderer.entity.RenderSheep;
import net.minecraft.client.renderer.entity.RenderShulkerBullet;
import net.minecraft.client.renderer.entity.RenderWitherSkull;
import net.minecraft.client.renderer.entity.layers.LayerSheepWool;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityEnderCrystal;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Owns the renderers and model parts created for one resource reload. */
public final class CemPack {
    private static final Logger LOGGER = LogManager.getLogger("Actinium CEM");
    private final Map<String, CemDefinition> definitions;
    private final CemExpressionCompiler.Smoothing smoothing = new CemExpressionCompiler.Smoothing();
    final Map<Class<? extends Entity>, Render<? extends Entity>> entities = new LinkedHashMap<>();
    final Map<Class<? extends TileEntity>, TileEntitySpecialRenderer<?>> tiles = new LinkedHashMap<>();
    final Map<ModelRenderer, CemPart> parts = new IdentityHashMap<>();
    final Map<Render<?>, ResourceLocation> textures = new IdentityHashMap<>();

    CemPack(Map<String, CemDefinition> definitions) {
        this.definitions = definitions;
    }

    public static List<String> names() {
        var names = new ArrayList<>(CemEntityTypes.all().keySet());
        names.add("end_crystal_no_base");
        names.add("sheep_wool");
        names.addAll(CemTileTypes.all().keySet());
        return names;
    }

    public static CemPack load(ResourcePackIndex index) {
        Map<String, CemDefinition> definitions = new LinkedHashMap<>();
        for (String name : names()) {
            ResourceLocation location = new ResourceLocation("optifine/cem/" + name + ".jem");
            if (!index.exists(location)) {
                continue;
            }
            try {
                definitions.put(name, CemDefinition.load(index, location));
            } catch (IOException | JsonParseException | IllegalArgumentException | IllegalStateException | UnsupportedOperationException exception) {
                LOGGER.warn("Could not load CEM {} from {}", location, index.packName(location), exception);
            }
        }
        return new CemPack(definitions);
    }

    void build(RenderManager manager) {
        for (var entry : definitions.entrySet()) {
            String name = entry.getKey();
            CemDefinition definition = entry.getValue();
            try {
                CemEntityTypes.Type entityType = CemEntityTypes.all().get(name);
                CemTileTypes.Type tileType = CemTileTypes.all().get(name);
                if (entityType != null) {
                    ModelBase model = entityType.model().get();
                    CemModel custom = model(definition, model, CemRenderContext::parameter);
                    Render<?> renderer = entityType.renderer().apply(manager);
                    bind(renderer, model);
                    renderer.shadowSize = definition.shadowSize() < 0 ? entityType.shadow() : definition.shadowSize();
                    entities.put(entityType.entity(), renderer);
                    if (definition.texture() != null) {
                        textures.put(renderer, definition.texture());
                    }
                    parts.putAll(custom.parts());
                } else if (tileType != null) {
                    ModelBase model = tileType.model().get();
                    CemModel custom = model(definition, model, parameter -> null);
                    custom.texture(model, definition.texture());
                    var renderer = tiles.computeIfAbsent(tileType.tile(), key -> tileType.renderer().get());
                    tileType.bind().accept(renderer, model);
                    parts.putAll(custom.parts());
                } else if (name.equals("end_crystal_no_base")) {
                    ModelBase model = new ModelEnderCrystal(0, false);
                    CemModel custom = model(definition, model, CemRenderContext::parameter);
                    var renderer = (RenderEnderCrystal) entities.computeIfAbsent(EntityEnderCrystal.class, key -> new RenderEnderCrystal(manager));
                    renderer.modelEnderCrystalNoBase = model;
                    if (definition.texture() != null) {
                        textures.put(renderer, definition.texture());
                    }
                    renderer.shadowSize = definition.shadowSize() < 0 ? 0.5F : definition.shadowSize();
                    parts.putAll(custom.parts());
                } else if (name.equals("sheep_wool")) {
                    var model = new ModelSheep1();
                    CemModel custom = model(definition, model, CemRenderContext::parameter);
                    var renderer = (RenderSheep) entities.computeIfAbsent(EntitySheep.class, key -> new RenderSheep(manager));
                    if (definition.texture() != null) {
                        textures.put(renderer, definition.texture());
                    }
                    var wool = new LayerSheepWool(renderer);
                    wool.sheepModel = model;
                    renderer.layerRenderers.removeIf(layer -> layer instanceof LayerSheepWool);
                    renderer.addLayer(wool);
                    parts.putAll(custom.parts());
                }
            } catch (IllegalArgumentException | IllegalStateException | UnsupportedOperationException exception) {
                LOGGER.warn("Could not bind CEM {}", definition.source(), exception);
            }
        }
    }

    private CemModel model(CemDefinition definition, ModelBase model, Function<String, CemExpression> parameters) {
        releaseUnusedLists(model);
        return new CemModel(definition, model, CemModelParts.of(model), parameters, CemRenderContext::time, smoothing);
    }

    static void releaseUnusedLists(ModelBase model) {
        if (model instanceof ModelBoat boat) {
            // Vanilla allocates this list in the constructor without ever using it.
            GLAllocation.deleteDisplayLists(boat.patchList);
        }
    }

    private static void bind(Render<?> renderer, ModelBase model) {
        switch (renderer) {
            case RenderLivingBase<?> living -> living.mainModel = model;
            case RenderBoat boat -> {
                releaseUnusedLists(boat.modelBoat);
                boat.modelBoat = model;
            }
            case RenderEnderCrystal crystal -> crystal.modelEnderCrystal = model;
            case RenderEvokerFangs fangs -> fangs.model = (ModelEvokerFangs) model;
            case RenderLeashKnot knot -> knot.leashKnotModel = (ModelLeashKnot) model;
            case RenderMinecart<?> minecart -> minecart.modelMinecart = model;
            case RenderShulkerBullet bullet -> bullet.model = (ModelShulkerBullet) model;
            case RenderWitherSkull skull -> skull.skeletonHeadModel = (ModelSkeletonHead) model;
            default -> throw new IllegalArgumentException("Unsupported CEM renderer: " + renderer.getClass().getName());
        }
    }
}
