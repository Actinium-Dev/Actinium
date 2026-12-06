package com.dhj.actinium.resourcepack;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Copies mutable JSON containers using the API available in Gson 2.8.0. */
public final class JsonCopies {
    private JsonCopies() {
    }

    /** Keeps nested objects and arrays independent from the original tree. */
    public static JsonObject copy(JsonObject source) {
        JsonObject result = new JsonObject();
        for (var entry : source.entrySet()) {
            result.add(entry.getKey(), copy(entry.getValue()));
        }
        return result;
    }

    /** Copies containers while retaining immutable primitive and null values. */
    public static JsonElement copy(JsonElement source) {
        if (source.isJsonObject()) {
            return copy(source.getAsJsonObject());
        }
        if (source.isJsonArray()) {
            JsonArray result = new JsonArray();
            for (JsonElement element : source.getAsJsonArray()) {
                result.add(copy(element));
            }
            return result;
        }
        return source;
    }
}
