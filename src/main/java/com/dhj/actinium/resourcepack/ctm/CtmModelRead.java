package com.dhj.actinium.resourcepack.ctm;

import com.google.gson.JsonObject;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.resources.IResource;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.model.IModel;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/** Shares the JSON parsed by Forge with CTM for the duration of a vanilla model load. */
public final class CtmModelRead {
    private static final ThreadLocal<CtmModelRead> CURRENT = new ThreadLocal<>();
    private ModelBlock model;
    private JsonObject json;
    private ResourceLocation file;

    private CtmModelRead() {}

    public static IModel duringLoad(Supplier<IModel> load) {
        CtmModelRead previous = CURRENT.get();
        CURRENT.set(new CtmModelRead());
        try {
            return load.get();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    public static void deserialized(ModelBlock model, JsonObject json) {
        CtmModelRead read = CURRENT.get();
        if (read != null) {
            read.model = model;
            read.json = json;
            read.file = null;
        }
    }

    public static void identifyFile(ModelBlock model, @Nullable IResource resource) {
        CtmModelRead read = CURRENT.get();
        if (read != null && read.model == model && resource != null) {
            read.file = resource.getResourceLocation();
        }
    }

    @Nullable
    static JsonObject forModel(ResourceLocation file, IModel model) {
        CtmModelRead read = CURRENT.get();
        return read != null && file.equals(read.file) && model.asVanillaModel().orElse(null) == read.model
                ? read.json : null;
    }
}
