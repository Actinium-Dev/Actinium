package com.dhj.actinium.resourcepack.ctm;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.dhj.actinium.resourcepack.JsonCopies;
import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmCustomLogic;
import com.dhj.actinium.resourcepack.ctm.client.ctm.CtmDefinition;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.model.IModel;

/** Resolves CTM model overrides against the resources of a single atlas generation. */
final class CtmModels {
    private final ResourcePackIndex index;
    private final Map<String, CtmCustomLogic> logics;
    private final boolean connectInside;
    private boolean hasOverrides;

    CtmModels(ResourcePackIndex index, Map<String, CtmCustomLogic> logics, boolean connectInside) {
        this.index = index;
        this.logics = logics;
        this.connectInside = connectInside;
    }

    boolean hasOverrides() {
        return hasOverrides;
    }

    IModel wrap(ResourceLocation location, IModel model) {
        String path = location.getPath();
        ResourceLocation file = new ResourceLocation(location.getNamespace(),
                (path.startsWith("models/") ? path : "models/" + path) + ".json");
        JsonObject json = CtmModelRead.forModel(file, model);
        if (json == null) {
            if (!index.exists(file)) return model;
            try (var input = index.open(file); var reader = new InputStreamReader(input, StandardCharsets.UTF_8)) {
                json = new JsonParser().parse(reader).getAsJsonObject();
            } catch (IOException ex) {
                throw new UncheckedIOException("Failed to read CTM model " + file, ex);
            }
        }
        if (!json.has("ctm_version")) {
            return model;
        }
        if (json.get("ctm_version").getAsInt() != 1) {
            throw new JsonParseException("Unsupported ctm_version in model " + file);
        }
        Map<Integer, JsonElement> overrides = new LinkedHashMap<>();
        if (json.has("ctm_overrides")) {
            for (var entry : json.getAsJsonObject("ctm_overrides").entrySet()) {
                JsonElement value = entry.getValue();
                if (!value.isJsonObject() && !(value.isJsonPrimitive() && value.getAsJsonPrimitive().isString())) {
                    throw new JsonParseException("Expected CTM texture or metadata for tint index " + entry.getKey() + " in " + file);
                }
                overrides.put(Integer.parseInt(entry.getKey()), JsonCopies.copy(value));
            }
        }
        if (overrides.isEmpty()) {
            return model;
        }
        hasOverrides = true;
        return new CtmModel(model, this, file, Map.copyOf(overrides), connectInside);
    }

    CtmDefinition metadata(ResourceLocation model, ResourceLocation texture, @Nullable JsonObject override) {
        try {
            CtmDefinition definition;
            if (override == null) {
                ResourceLocation metadata = new ResourceLocation(texture.getNamespace(), "textures/" + texture.getPath() + ".png.mcmeta");
                definition = TerrainCtmModule.resolveMetadata(index, texture, metadata, logics);
                if (definition != null) {
                    return definition;
                }
                override = new JsonObject();
            }
            if (!override.has("ctm_version")) {
                override.addProperty("ctm_version", 1);
            }
            definition = TerrainCtmModule.resolveMetadata(index, texture, override, index.packName(model), index.priority(model), logics);
            if (definition == null) {
                throw new JsonParseException("Invalid CTM override in model " + model);
            }
            return definition;
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to resolve CTM override in model " + model, ex);
        }
    }
}
