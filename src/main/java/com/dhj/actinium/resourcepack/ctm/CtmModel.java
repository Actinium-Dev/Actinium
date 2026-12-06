package com.dhj.actinium.resourcepack.ctm;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import com.dhj.actinium.resourcepack.JsonCopies;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmDefinition;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.model.IModel;
import net.minecraftforge.common.model.IModelState;
import net.minecraftforge.common.model.animation.IClip;

/** Keeps tint-index overrides independent across Forge model variants. */
final class CtmModel implements IModel {
    private final IModel original;
    private final CtmModels resources;
    private final ResourceLocation location;
    private final Map<Integer, JsonElement> overrides;
    private final boolean connectInside;
    private Map<Integer, Map<ResourceLocation, CtmDefinition>> definitions;

    CtmModel(IModel original, CtmModels resources, ResourceLocation location, Map<Integer, JsonElement> overrides,
            boolean connectInside) {
        this.original = original;
        this.resources = resources;
        this.location = location;
        this.overrides = overrides;
        this.connectInside = connectInside;
    }

    @Override
    public Collection<ResourceLocation> getDependencies() {
        return original.getDependencies();
    }

    @Override
    public Collection<ResourceLocation> getTextures() {
        Set<ResourceLocation> textures = new HashSet<>(original.getTextures());
        for (var byTexture : definitions().values()) {
            for (CtmDefinition definition : byTexture.values()) {
                textures.addAll(definition.getSpriteDependencies());
            }
        }
        return Set.copyOf(textures);
    }

    private Map<Integer, Map<ResourceLocation, CtmDefinition>> definitions() {
        if (definitions != null) {
            return definitions;
        }
        original.getTextures();
        ModelBlock model = original.asVanillaModel().orElseThrow();
        Map<Integer, Set<ResourceLocation>> faces = new HashMap<>();
        for (var part : model.getElements()) {
            for (var face : part.mapFaces.values()) {
                if (overrides.containsKey(face.tintIndex)) {
                    faces.computeIfAbsent(face.tintIndex, key -> new HashSet<>())
                            .add(texture(model, face.texture));
                }
            }
        }
        Map<Integer, Map<ResourceLocation, CtmDefinition>> parsed = new HashMap<>();
        for (var entry : faces.entrySet()) {
            JsonElement value = overrides.get(entry.getKey());
            JsonObject metadata = value.isJsonObject() ? resolveTextures(model, value.getAsJsonObject()) : null;
            ResourceLocation replacement = value.isJsonPrimitive() ? texture(model, value.getAsString())
                    : metadata.has("texture") ? new ResourceLocation(metadata.get("texture").getAsString()) : null;
            Map<ResourceLocation, CtmDefinition> byTexture = new HashMap<>();
            for (ResourceLocation source : entry.getValue()) {
                byTexture.put(source, resources.metadata(location, replacement == null ? source : replacement,
                        metadata == null ? null : JsonCopies.copy(metadata)));
            }
            parsed.put(entry.getKey(), Map.copyOf(byTexture));
        }
        definitions = Map.copyOf(parsed);
        return definitions;
    }

    private static ResourceLocation texture(ModelBlock model, String name) {
        return new ResourceLocation(name.startsWith("#") ? model.resolveTextureName(name) : name);
    }

    private static JsonObject resolveTextures(ModelBlock model, JsonObject input) {
        JsonObject metadata = JsonCopies.copy(input);
        for (String key : new String[] { "texture", "proxy" }) {
            if (metadata.has(key)) {
                metadata.addProperty(key, texture(model, metadata.get(key).getAsString()).toString());
            }
        }
        if (metadata.has("textures")) {
            JsonArray textures = new JsonArray();
            for (JsonElement element : metadata.getAsJsonArray("textures")) {
                textures.add(texture(model, element.getAsString()).toString());
            }
            metadata.add("textures", textures);
        }
        return metadata;
    }

    @Override
    public IBakedModel bake(IModelState state, VertexFormat format, Function<ResourceLocation, TextureAtlasSprite> sprites) {
        IBakedModel baked = original.bake(state, format, sprites);
        Map<Integer, Map<String, CtmBakedModel.FaceOverride>> rules = new HashMap<>();
        for (var entry : definitions().entrySet()) {
            Map<String, CtmBakedModel.FaceOverride> byTexture = new HashMap<>();
            for (var definition : entry.getValue().entrySet()) {
                CtmDefinition metadata = definition.getValue();
                byTexture.put(definition.getKey().toString(), new CtmBakedModel.FaceOverride(
                        sprites.apply(metadata.getSpriteIds().getFirst()),
                        TerrainCtmModule.bakeMetadata(metadata, sprites, connectInside)));
            }
            rules.put(entry.getKey(), Map.copyOf(byTexture));
        }
        return new CtmBakedModel(baked, Map.copyOf(rules));
    }

    @Override
    public IModelState getDefaultState() {
        return original.getDefaultState();
    }

    @Override
    public Optional<? extends IClip> getClip(String name) {
        return original.getClip(name);
    }

    @Override
    public Optional<ModelBlock> asVanillaModel() {
        return original.asVanillaModel();
    }

    private IModel withOriginal(IModel model) {
        return model == original ? this : new CtmModel(model, resources, location, overrides, connectInside);
    }

    @Override
    public IModel process(ImmutableMap<String, String> customData) {
        return withOriginal(original.process(customData));
    }

    @Override
    public IModel smoothLighting(boolean value) {
        return withOriginal(original.smoothLighting(value));
    }

    @Override
    public IModel gui3d(boolean value) {
        return withOriginal(original.gui3d(value));
    }

    @Override
    public IModel uvlock(boolean value) {
        return withOriginal(original.uvlock(value));
    }

    @Override
    public IModel retexture(ImmutableMap<String, String> textures) {
        return withOriginal(original.retexture(textures));
    }
}
