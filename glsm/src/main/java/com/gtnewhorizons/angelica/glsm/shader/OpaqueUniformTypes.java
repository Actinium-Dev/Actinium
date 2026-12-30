package com.gtnewhorizons.angelica.glsm.shader;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL42;

/** GLSL sampler and image names shared by linked uniform queries and shader pack validation. */
public final class OpaqueUniformTypes {
    private static final Int2ObjectMap<String> NAMES = new Int2ObjectOpenHashMap<>();
    private static final Object2IntMap<String> TYPES = new Object2IntOpenHashMap<>();

    static {
        family("sampler1D", GL20.GL_SAMPLER_1D, GL30.GL_INT_SAMPLER_1D, GL30.GL_UNSIGNED_INT_SAMPLER_1D);
        family("sampler2D", GL20.GL_SAMPLER_2D, GL30.GL_INT_SAMPLER_2D, GL30.GL_UNSIGNED_INT_SAMPLER_2D);
        family("sampler3D", GL20.GL_SAMPLER_3D, GL30.GL_INT_SAMPLER_3D, GL30.GL_UNSIGNED_INT_SAMPLER_3D);
        family("samplerCube", GL20.GL_SAMPLER_CUBE, GL30.GL_INT_SAMPLER_CUBE, GL30.GL_UNSIGNED_INT_SAMPLER_CUBE);
        family("sampler2DRect", GL31.GL_SAMPLER_2D_RECT, GL31.GL_INT_SAMPLER_2D_RECT, GL31.GL_UNSIGNED_INT_SAMPLER_2D_RECT);
        family("samplerBuffer", GL31.GL_SAMPLER_BUFFER, GL31.GL_INT_SAMPLER_BUFFER, GL31.GL_UNSIGNED_INT_SAMPLER_BUFFER);
        family("sampler1DArray", GL30.GL_SAMPLER_1D_ARRAY, GL30.GL_INT_SAMPLER_1D_ARRAY, GL30.GL_UNSIGNED_INT_SAMPLER_1D_ARRAY);
        family("sampler2DArray", GL30.GL_SAMPLER_2D_ARRAY, GL30.GL_INT_SAMPLER_2D_ARRAY, GL30.GL_UNSIGNED_INT_SAMPLER_2D_ARRAY);
        family("samplerCubeArray", GL40.GL_SAMPLER_CUBE_MAP_ARRAY, GL40.GL_INT_SAMPLER_CUBE_MAP_ARRAY, GL40.GL_UNSIGNED_INT_SAMPLER_CUBE_MAP_ARRAY);
        family("sampler2DMS", GL32.GL_SAMPLER_2D_MULTISAMPLE, GL32.GL_INT_SAMPLER_2D_MULTISAMPLE, GL32.GL_UNSIGNED_INT_SAMPLER_2D_MULTISAMPLE);
        family("sampler2DMSArray", GL32.GL_SAMPLER_2D_MULTISAMPLE_ARRAY, GL32.GL_INT_SAMPLER_2D_MULTISAMPLE_ARRAY,
            GL32.GL_UNSIGNED_INT_SAMPLER_2D_MULTISAMPLE_ARRAY);
        register("sampler1DShadow", GL20.GL_SAMPLER_1D_SHADOW);
        register("sampler2DShadow", GL20.GL_SAMPLER_2D_SHADOW);
        register("samplerCubeShadow", GL30.GL_SAMPLER_CUBE_SHADOW);
        register("sampler2DRectShadow", GL31.GL_SAMPLER_2D_RECT_SHADOW);
        register("sampler1DArrayShadow", GL30.GL_SAMPLER_1D_ARRAY_SHADOW);
        register("sampler2DArrayShadow", GL30.GL_SAMPLER_2D_ARRAY_SHADOW);
        register("samplerCubeArrayShadow", GL40.GL_SAMPLER_CUBE_MAP_ARRAY_SHADOW);

        family("image1D", GL42.GL_IMAGE_1D, GL42.GL_INT_IMAGE_1D, GL42.GL_UNSIGNED_INT_IMAGE_1D);
        family("image2D", GL42.GL_IMAGE_2D, GL42.GL_INT_IMAGE_2D, GL42.GL_UNSIGNED_INT_IMAGE_2D);
        family("image3D", GL42.GL_IMAGE_3D, GL42.GL_INT_IMAGE_3D, GL42.GL_UNSIGNED_INT_IMAGE_3D);
        family("imageCube", GL42.GL_IMAGE_CUBE, GL42.GL_INT_IMAGE_CUBE, GL42.GL_UNSIGNED_INT_IMAGE_CUBE);
        family("image2DRect", GL42.GL_IMAGE_2D_RECT, GL42.GL_INT_IMAGE_2D_RECT, GL42.GL_UNSIGNED_INT_IMAGE_2D_RECT);
        family("imageBuffer", GL42.GL_IMAGE_BUFFER, GL42.GL_INT_IMAGE_BUFFER, GL42.GL_UNSIGNED_INT_IMAGE_BUFFER);
        family("image1DArray", GL42.GL_IMAGE_1D_ARRAY, GL42.GL_INT_IMAGE_1D_ARRAY, GL42.GL_UNSIGNED_INT_IMAGE_1D_ARRAY);
        family("image2DArray", GL42.GL_IMAGE_2D_ARRAY, GL42.GL_INT_IMAGE_2D_ARRAY, GL42.GL_UNSIGNED_INT_IMAGE_2D_ARRAY);
        family("imageCubeArray", GL42.GL_IMAGE_CUBE_MAP_ARRAY, GL42.GL_INT_IMAGE_CUBE_MAP_ARRAY, GL42.GL_UNSIGNED_INT_IMAGE_CUBE_MAP_ARRAY);
        family("image2DMS", GL42.GL_IMAGE_2D_MULTISAMPLE, GL42.GL_INT_IMAGE_2D_MULTISAMPLE, GL42.GL_UNSIGNED_INT_IMAGE_2D_MULTISAMPLE);
        family("image2DMSArray", GL42.GL_IMAGE_2D_MULTISAMPLE_ARRAY, GL42.GL_INT_IMAGE_2D_MULTISAMPLE_ARRAY,
            GL42.GL_UNSIGNED_INT_IMAGE_2D_MULTISAMPLE_ARRAY);
    }

    private OpaqueUniformTypes() {}

    private static void family(String name, int floating, int signed, int unsigned) {
        register(name, floating);
        register("i" + name, signed);
        register("u" + name, unsigned);
    }

    private static void register(String name, int type) {
        NAMES.put(type, name);
        TYPES.put(name, type);
    }

    public static int glType(String name) {
        int type = TYPES.getInt(name);
        if (type == GL11.GL_NONE) throw new IllegalArgumentException("Unknown GLSL sampler or image type " + name);
        return type;
    }

    public static @Nullable String name(int type) {
        return NAMES.get(type);
    }

    public static boolean isSampler(int type) {
        String name = NAMES.get(type);
        return name != null && name.contains("sampler");
    }
}
