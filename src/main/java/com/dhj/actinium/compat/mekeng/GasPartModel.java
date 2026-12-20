package com.dhj.actinium.compat.mekeng;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.client.Minecraft;
import net.minecraftforge.common.ForgeModContainer;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** Forge cannot bake a vanilla child of an AE2 UVL model. Only pure aliases can use the parent directly. */
public final class GasPartModel {
    private GasPartModel() {
    }

    public static ResourceLocation resolve(ResourceLocation id) {
        if (!ForgeModContainer.forgeLightPipelineEnabled) return id;
        return resolve(id, Minecraft.getMinecraft().getResourceManager());
    }

    public static ResourceLocation resolve(ResourceLocation id, IResourceManager resources) {
        if (!"mekeng".equals(id.getNamespace())) return id;
        String path = id.getPath();
        switch (path) {
            case "part/gas_export_bus_on", "part/gas_export_bus_has_channel",
                 "part/gas_import_bus_on", "part/gas_import_bus_has_channel",
                 "part/gas_storage_bus_on", "part/gas_storage_bus_has_channel",
                 "part/gas_interface_on", "part/gas_interface_has_channel" -> {
                ResourceLocation parent = new ResourceLocation("appliedenergistics2", path.replace("gas_", "fluid_"));
                try {
                    JsonObject child = model(resources, id);
                    if (child.size() == 1 && new JsonPrimitive(parent.toString()).equals(child.get("parent"))
                            && new JsonPrimitive(true).equals(model(resources, parent).get("ae2_uvl_marker"))) {
                        return parent;
                    }
                } catch (IOException | JsonParseException failure) {
                    LogManager.getLogger("Actinium").debug("Deferring gas part {} to the Forge model loader", id, failure);
                }
            }
        }
        return id;
    }

    private static JsonObject model(IResourceManager resources, ResourceLocation id) throws IOException {
        ResourceLocation file = new ResourceLocation(id.getNamespace(), "models/" + id.getPath() + ".json");
        try (IResource resource = resources.getResource(file);
             InputStreamReader reader = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
            JsonElement json = new JsonParser().parse(reader);
            if (!json.isJsonObject()) throw new JsonParseException("Expected a model object in " + file);
            return json.getAsJsonObject();
        }
    }
}
