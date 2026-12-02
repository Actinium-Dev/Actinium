package com.dhj.actinium.resourcepack.cem;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.util.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleSupplier;
import java.util.function.Function;

/** Binds custom geometry and animation assignments to one independently constructed vanilla model. */
public final class CemModel {
    private final Map<ModelRenderer, CemPart> parts = new IdentityHashMap<>();
    private final Map<String, ModelRenderer> vanilla;
    private final List<CemPart> roots = new ArrayList<>();

    public CemModel(CemDefinition definition, ModelBase model, Map<String, ModelRenderer> vanilla,
                    Function<String, CemExpression> parameters, DoubleSupplier time) {
        this(definition, model, vanilla, parameters, time, new CemExpressionCompiler.Smoothing());
    }

    public CemModel(CemDefinition definition, ModelBase model, Map<String, ModelRenderer> vanilla,
                    Function<String, CemExpression> parameters, DoubleSupplier time,
                    CemExpressionCompiler.Smoothing smoothing) {
        this.vanilla = vanilla;
        for (ModelRenderer renderer : model.boxList) {
            parts.put(renderer, new CemPart(renderer, null));
        }
        for (JsonObject object : definition.models()) {
            roots.add(definition.part(object, new ModelBase() {}, definition.textureSize(), parts));
        }
        for (int i = 0; i < roots.size(); i++) {
            JsonObject object = definition.models().get(i);
            CemPart custom = roots.get(i);
            ModelRenderer parent = vanilla.get(object.get("part").getAsString());
            if (parent == null) {
                throw new IllegalArgumentException("Unknown CEM part: " + object.get("part"));
            }
            if (!object.has("attach") || !object.get("attach").getAsBoolean()) {
                parent.cubeList.clear();
                if (parent.childModels != null) {
                    var retained = CemModelParts.retained(model);
                    parent.childModels.removeIf(child -> !retained.contains(child));
                }
            }
            parent.addChild(custom.model);
            if (object.has("animations")) {
                CemPart parentState = parts.get(parent);
                var compiler = new CemExpressionCompiler(name -> {
                    Property property = property(name, custom, parentState);
                    return property == null ? parameters.apply(name)
                            : CemExpressionCompiler.value(CemExpression.Type.FLOAT, property::get);
                }, time, System::currentTimeMillis, smoothing);
                List<Runnable> assignments = new ArrayList<>();
                for (JsonElement animation : object.getAsJsonArray("animations")) {
                    for (var entry : animation.getAsJsonObject().entrySet()) {
                        Property target = property(entry.getKey(), custom, parentState);
                        if (target == null) {
                            throw new IllegalArgumentException("Unknown CEM animation target: " + entry.getKey());
                        }
                        CemExpression expression = compiler.compile(entry.getValue().getAsString());
                        if (expression.type() != CemExpression.Type.FLOAT) {
                            throw new IllegalArgumentException("CEM model properties require numeric expressions: " + entry.getKey());
                        }
                        assignments.add(() -> target.set(expression.evaluate()));
                    }
                }
                custom.animation = () -> assignments.forEach(Runnable::run);
            }
        }
    }

    public Map<ModelRenderer, CemPart> parts() {
        return parts;
    }

    public void texture(ModelBase model, ResourceLocation texture) {
        var children = Collections.newSetFromMap(new IdentityHashMap<ModelRenderer, Boolean>());
        for (ModelRenderer renderer : model.boxList) {
            if (renderer.childModels != null) {
                children.addAll(renderer.childModels);
            }
        }
        for (ModelRenderer renderer : model.boxList) {
            if (!children.contains(renderer)) {
                parts.get(renderer).texture = texture;
            }
        }
    }

    private Property property(String name, CemPart custom, CemPart parent) {
        int separator = name.lastIndexOf('.');
        if (separator < 0) {
            return null;
        }
        String path = name.substring(0, separator);
        String field = name.substring(separator + 1);
        String[] names = path.split(":");
        CemPart part = switch (names[0]) {
            case "this" -> custom;
            case "part" -> parent;
            default -> find(names[0]);
        };
        for (int i = 1; part != null && i < names.length; i++) {
            part = descendant(part.model, names[i]);
        }
        if (part == null) {
            throw new IllegalArgumentException("Unknown CEM animation part: " + path);
        }
        part.get(field);
        return new Property(part, field);
    }

    private CemPart find(String name) {
        if (vanilla.containsKey(name)) {
            return parts.get(vanilla.get(name));
        }
        for (CemPart part : roots) {
            if (name.equals(part.id)) {
                return part;
            }
            CemPart child = descendant(part.model, name);
            if (child != null) {
                return child;
            }
        }
        return null;
    }

    private CemPart descendant(ModelRenderer parent, String name) {
        if (parent.childModels == null) {
            return null;
        }
        for (ModelRenderer child : parent.childModels) {
            CemPart part = parts.get(child);
            if (part != null && name.equals(part.id)) {
                return part;
            }
        }
        for (ModelRenderer child : parent.childModels) {
            CemPart part = descendant(child, name);
            if (part != null) {
                return part;
            }
        }
        return null;
    }

    private record Property(CemPart part, String name) {
        float get() { return part.get(name); }
        void set(float value) { part.set(name, value); }
    }
}
