package com.dhj.actinium.resourcepack.cem;

import com.dhj.actinium.resourcepack.JsonCopies;
import com.dhj.actinium.resourcepack.ResourcePackIndex;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Loads a JEM and resolves its ordered inheritance and external JPM resources. */
public record CemDefinition(ResourceLocation source, ResourceLocation texture, float shadowSize,
                            int[] textureSize, List<JsonObject> models) {
    private static final Logger LOGGER = LogManager.getLogger("Actinium CEM");

    public static CemDefinition load(ResourcePackIndex index, ResourceLocation source) throws IOException {
        JsonObject object = read(index, source);
        var models = new ArrayList<JsonObject>();
        var bases = new HashMap<String, JsonObject>();
        for (JsonElement element : required(object, "models").getAsJsonArray()) {
            JsonObject part = JsonCopies.copy(element.getAsJsonObject());
            if (part.has("baseId")) {
                String baseId = part.get("baseId").getAsString();
                JsonObject base = bases.get(baseId);
                if (base == null) {
                    LOGGER.warn("Unknown baseId '{}' in {}", baseId, source);
                } else {
                    inherit(part, base);
                }
            }
            if (part.has("model")) {
                ResourceLocation external = path(source, part.get("model").getAsString(), ".jpm");
                try {
                    inherit(part, read(index, external));
                } catch (IOException | JsonParseException e) {
                    LOGGER.warn("Cannot read external model {} referenced by {}", external, source, e);
                }
            }
            required(part, "part");
            if (part.has("id")) {
                String id = part.get("id").getAsString();
                if (id.isEmpty()) {
                    LOGGER.warn("Empty model id in {}", source);
                } else if (bases.putIfAbsent(id, part) != null) {
                    LOGGER.warn("Duplicate model id '{}' in {}; baseId uses the first definition", id, source);
                }
            }
            models.add(part);
        }
        ResourceLocation texture = object.has("texture") ? path(source, object.get("texture").getAsString(), ".png") : null;
        return new CemDefinition(source, texture, number(object, "shadowSize", -1),
                ints(object, "textureSize", 2), List.copyOf(models));
    }

    private static JsonObject read(ResourcePackIndex index, ResourceLocation source) throws IOException {
        try (var input = new InputStreamReader(index.open(source), StandardCharsets.UTF_8)) {
            JsonElement root = new JsonParser().parse(input);
            if (!root.isJsonObject()) throw new JsonParseException("Expected a JSON object in " + source);
            return root.getAsJsonObject();
        }
    }

    private static void inherit(JsonObject target, JsonObject base) {
        for (var entry : base.entrySet()) {
            if (!entry.getKey().equals("id") && !target.has(entry.getKey())) {
                target.add(entry.getKey(), JsonCopies.copy(entry.getValue()));
            }
        }
    }

    static ResourceLocation path(ResourceLocation source, String value, String suffix) {
        String name = value;
        if (!name.endsWith(suffix)) {
            name += suffix;
        }
        if (!name.contains("/") && !name.contains(":")) {
            name = source.getPath().substring(0, source.getPath().lastIndexOf('/') + 1) + name;
        } else if (name.startsWith("./")) {
            name = source.getPath().substring(0, source.getPath().lastIndexOf('/') + 1) + name.substring(2);
        } else if (name.startsWith("~/")) {
            name = "optifine/" + name.substring(2);
        }
        ResourceLocation location = new ResourceLocation(name.contains(":") ? name : source.getNamespace() + ":" + name);
        var segments = new ArrayDeque<String>();
        for (String segment : location.getPath().split("/")) {
            if (segment.equals("..")) {
                if (segments.isEmpty()) {
                    throw new IllegalArgumentException("CEM path escapes its namespace: " + value);
                }
                segments.removeLast();
            } else if (!segment.isEmpty() && !segment.equals(".")) {
                segments.add(segment);
            }
        }
        return new ResourceLocation(location.getNamespace(), String.join("/", segments));
    }

    CemPart part(JsonObject object, ModelBase owner, int[] inheritedSize, Map<ModelRenderer, CemPart> parts) {
        ModelRenderer renderer = new ModelRenderer(owner);
        CemPart part = new CemPart(renderer, object.has("id") ? object.get("id").getAsString() : null);
        parts.put(renderer, part);
        float scale = number(object, "scale", 1);
        part.scaleX = part.scaleY = part.scaleZ = scale;
        if (object.has("texture")) {
            part.texture = path(source, object.get("texture").getAsString(), ".png");
        }
        int[] size = ints(object, "textureSize", 2);
        if (size == null) {
            size = inheritedSize;
        }
        if (size != null) {
            if (size[0] <= 0 || size[1] <= 0) {
                throw new IllegalArgumentException("CEM textureSize must be positive");
            }
            renderer.setTextureSize(size[0], size[1]);
        }
        String invert = string(object, "invertAxis", "").toLowerCase(Locale.ROOT);
        float[] translate = floats(object, "translate", 3, new float[3]);
        float[] rotate = floats(object, "rotate", 3, new float[3]);
        for (int i = 0; i < 3; i++) {
            float sign = invert.indexOf("xyz".charAt(i)) >= 0 ? -1 : 1;
            translate[i] *= sign;
            rotate[i] *= sign * (float) Math.PI / 180;
        }
        renderer.setRotationPoint(translate[0], translate[1], translate[2]);
        renderer.rotateAngleX = rotate[0];
        renderer.rotateAngleY = rotate[1];
        renderer.rotateAngleZ = rotate[2];
        String mirror = string(object, "mirrorTexture", "").toLowerCase(Locale.ROOT);
        renderer.mirror = mirror.contains("u");
        geometry(object, "boxes", renderer, invert, mirror.contains("v"));
        geometry(object, "sprites", renderer, invert, mirror.contains("v"));
        if (object.has("submodel")) {
            renderer.addChild(part(object.getAsJsonObject("submodel"), owner, size, parts).model);
        }
        if (object.has("submodels")) {
            for (JsonElement child : object.getAsJsonArray("submodels")) {
                renderer.addChild(part(child.getAsJsonObject(), owner, size, parts).model);
            }
        }
        return part;
    }

    private static void geometry(JsonObject object, String name, ModelRenderer renderer, String invert, boolean mirrorV) {
        if (!object.has(name)) {
            return;
        }
        for (JsonElement element : object.getAsJsonArray(name)) {
            JsonObject box = element.getAsJsonObject();
            float[] coordinates = floats(box, "coordinates", 6, null);
            if (coordinates == null) {
                throw new IllegalArgumentException("Missing CEM coordinates");
            }
            for (int i = 0; i < 3; i++) {
                if (coordinates[i + 3] < 0) {
                    throw new IllegalArgumentException("Negative CEM box size");
                }
                if (invert.indexOf("xyz".charAt(i)) >= 0) {
                    coordinates[i] = -coordinates[i] - coordinates[i + 3];
                }
            }
            int[] offset = ints(box, "textureOffset", 2);
            if (name.equals("sprites")) {
                if (offset == null) {
                    throw new IllegalArgumentException("Missing CEM sprite textureOffset");
                }
                renderer.cubeList.add(CemBox.sprite(renderer, coordinates, offset, mirrorV));
            } else {
                int[][] faces = faces(box);
                if (offset == null && faces == null) {
                    throw new IllegalArgumentException("Missing CEM box UVs");
                }
                if (faces == null) {
                    for (int i = 3; i < 6; i++) {
                        coordinates[i] = (int) coordinates[i];
                    }
                }
                renderer.cubeList.add(CemBox.box(renderer, coordinates, number(box, "sizeAdd", 0), offset, faces));
            }
        }
    }

    private static int[][] faces(JsonObject object) {
        String[] names = {"uvDown", "uvUp", "uvNorth", "uvSouth", "uvWest", "uvEast"};
        String[] aliases = {"uvDown", "uvUp", "uvFront", "uvBack", "uvLeft", "uvRight"};
        int[][] faces = new int[6][];
        boolean defined = false;
        for (int i = 0; i < names.length; i++) {
            faces[i] = ints(object, object.has(names[i]) ? names[i] : aliases[i], 4);
            defined |= faces[i] != null;
        }
        return defined ? faces : null;
    }

    private static JsonElement required(JsonObject object, String name) {
        JsonElement value = object.get(name);
        if (value == null) {
            throw new IllegalArgumentException("Missing CEM " + name);
        }
        return value;
    }

    private static String string(JsonObject object, String name, String fallback) {
        return object.has(name) ? object.get(name).getAsString() : fallback;
    }

    private static float number(JsonObject object, String name, float fallback) {
        float value = object.has(name) ? object.get(name).getAsFloat() : fallback;
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException("Non-finite CEM " + name);
        }
        return value;
    }

    private static int[] ints(JsonObject object, String name, int count) {
        if (!object.has(name)) {
            return null;
        }
        JsonArray values = object.getAsJsonArray(name);
        if (values.size() != count) {
            throw new IllegalArgumentException("CEM " + name + " requires " + count + " values");
        }
        int[] result = new int[count];
        for (int i = 0; i < count; i++) {
            result[i] = values.get(i).getAsInt();
        }
        return result;
    }

    private static float[] floats(JsonObject object, String name, int count, float[] fallback) {
        if (!object.has(name)) {
            return fallback;
        }
        JsonArray values = object.getAsJsonArray(name);
        if (values.size() != count) {
            throw new IllegalArgumentException("CEM " + name + " requires " + count + " values");
        }
        float[] result = new float[count];
        for (int i = 0; i < count; i++) {
            result[i] = values.get(i).getAsFloat();
            if (!Float.isFinite(result[i])) {
                throw new IllegalArgumentException("Non-finite CEM " + name);
            }
        }
        return result;
    }
}
