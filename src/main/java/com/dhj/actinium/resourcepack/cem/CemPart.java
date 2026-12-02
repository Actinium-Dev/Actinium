package com.dhj.actinium.resourcepack.cem;

import net.minecraft.client.model.ModelRenderer;
import net.minecraft.util.ResourceLocation;

/** Stores CEM properties absent from the vanilla model part. */
public final class CemPart {
    public final ModelRenderer model;
    public final String id;
    public float scaleX = 1;
    public float scaleY = 1;
    public float scaleZ = 1;
    public ResourceLocation texture;
    public Runnable animation;

    public CemPart(ModelRenderer model, String id) {
        this.model = model;
        this.id = id;
    }

    public float get(String property) {
        return switch (property) {
            case "tx" -> model.rotationPointX;
            case "ty" -> model.rotationPointY;
            case "tz" -> model.rotationPointZ;
            case "rx" -> model.rotateAngleX;
            case "ry" -> model.rotateAngleY;
            case "rz" -> model.rotateAngleZ;
            case "ox" -> model.offsetX;
            case "oy" -> model.offsetY;
            case "oz" -> model.offsetZ;
            case "sx" -> scaleX;
            case "sy" -> scaleY;
            case "sz" -> scaleZ;
            default -> throw new IllegalArgumentException("Unknown CEM model property: " + property);
        };
    }

    public void set(String property, float value) {
        switch (property) {
            case "tx" -> model.rotationPointX = value;
            case "ty" -> model.rotationPointY = value;
            case "tz" -> model.rotationPointZ = value;
            case "rx" -> model.rotateAngleX = value;
            case "ry" -> model.rotateAngleY = value;
            case "rz" -> model.rotateAngleZ = value;
            case "ox" -> model.offsetX = value;
            case "oy" -> model.offsetY = value;
            case "oz" -> model.offsetZ = value;
            case "sx" -> scaleX = value;
            case "sy" -> scaleY = value;
            case "sz" -> scaleZ = value;
            default -> throw new IllegalArgumentException("Unknown CEM model property: " + property);
        }
    }
}
