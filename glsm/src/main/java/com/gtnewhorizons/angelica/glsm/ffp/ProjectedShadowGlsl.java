package com.gtnewhorizons.angelica.glsm.ffp;

/** Generates projection calculations shared by fixed-function and shader-pack shadow vertices. */
public final class ProjectedShadowGlsl {
    private static final String LOAD = """
        uint @P@shadowEntityOffset = (@P@ShadowEntityIndex + uint(actinium_CubePartBase)) * 12u;
        vec4 @P@shadowOrigin = uintBitsToFloat(uvec4(
            @P@shadowEntities[@P@shadowEntityOffset],
            @P@shadowEntities[@P@shadowEntityOffset + 1u],
            @P@shadowEntities[@P@shadowEntityOffset + 2u],
            @P@shadowEntities[@P@shadowEntityOffset + 3u]));
        vec4 @P@shadowFraction = uintBitsToFloat(uvec4(
            @P@shadowEntities[@P@shadowEntityOffset + 4u],
            @P@shadowEntities[@P@shadowEntityOffset + 5u],
            @P@shadowEntities[@P@shadowEntityOffset + 6u],
            @P@shadowEntities[@P@shadowEntityOffset + 7u]));
        float @P@shadowOpacity = ((@P@shadowFraction.w -
            (@P@shadowFraction.y - @P@ShadowReceiver1.y) * 0.5) * 0.5) * @P@ShadowReceiver1.z;
        bool @P@shadowValid = !(@P@shadowOpacity < 0.0);
        float @P@shadowAlpha = float(uint(clamp(@P@shadowOpacity, 0.0, 1.0) * 255.0)) / 255.0;
        vec2 @P@shadowMaximum = vec2(@P@ShadowReceiver0.w, @P@ShadowReceiver1.x);
        vec2 @P@shadowCorner = @P@shadowValid ? @CORNER@ : vec2(0.0);
        vec3 @P@shadowReceiver = vec3(
            mix(@P@ShadowReceiver0.x, @P@shadowMaximum.x, @P@shadowCorner.x),
            @P@ShadowReceiver0.y,
            mix(@P@ShadowReceiver0.z, @P@shadowMaximum.y, @P@shadowCorner.y));
        vec4 @P@shadowPosition = vec4(@P@shadowOrigin.xyz + @P@shadowReceiver -
            @P@shadowFraction.xyz + vec3(0.0, 0.015625, 0.0), 1.0);
        vec4 @P@shadowColor = vec4(1.0, 1.0, 1.0, @P@shadowAlpha);
        vec2 @P@shadowUvMin = ((@P@shadowFraction.xz -
            @P@ShadowReceiver0.xz) * 0.5) / @P@shadowOrigin.w + vec2(0.5);
        vec2 @P@shadowUvMax = ((@P@shadowFraction.xz -
            @P@shadowMaximum) * 0.5) / @P@shadowOrigin.w + vec2(0.5);
        vec4 @P@shadowTexCoord = vec4(mix(@P@shadowUvMin, @P@shadowUvMax,
            @P@shadowCorner), 0.0, 1.0);
        vec4 @P@shadowUvMid = vec4((@P@shadowUvMin + @P@shadowUvMax) * 0.5, 0.0, 1.0);
        uint @P@shadowPackedLight = @P@shadowEntities[@P@shadowEntityOffset + 8u];
        vec4 @P@shadowLight = vec4(float(@P@shadowPackedLight & 65535u),
            float(@P@shadowPackedLight >> 16u), 0.0, 1.0);
        vec4 @P@shadowEntity = vec4(
            unpackUnorm2x16(@P@shadowEntities[@P@shadowEntityOffset + 9u]),
            unpackUnorm2x16(@P@shadowEntities[@P@shadowEntityOffset + 10u]));
        vec4 @P@shadowOverlay = unpackUnorm4x8(@P@shadowEntities[@P@shadowEntityOffset + 11u]);
        """;

    private ProjectedShadowGlsl() {}

    /** Declares sampled receiver attributes and shared entity projection storage. */
    public static String[] declarations(String prefix) {
        return new String[] {
            "layout(location = 5) in vec4 " + prefix + "ShadowReceiver0;",
            "layout(location = 6) in vec3 " + prefix + "ShadowReceiver1;",
            "layout(location = 7) in uint " + prefix + "ShadowEntityIndex;",
            "layout(std430, binding = 6) readonly buffer " + prefix
                + "ShadowEntities { uint " + prefix + "shadowEntities[]; };",
            "uniform int actinium_CubePartBase;"
        };
    }

    /** Computes receiver projection and material values into named shader local variables. */
    public static String load(String prefix, String corner, String separator) {
        return LOAD.replace("@P@", prefix).replace("@CORNER@", corner).replace("\n", separator);
    }

    /** Loads projection values and assigns the caller's previously declared shader inputs. */
    public static String prologue(String prefix, String corner, String vertex, String color,
                                  String tex0, String tex1, String separator) {
        final StringBuilder out = new StringBuilder(load(prefix, corner, separator));
        assign(out, vertex, prefix + "shadowPosition", separator);
        assign(out, color, prefix + "shadowColor", separator);
        assign(out, tex0, prefix + "shadowTexCoord", separator);
        assign(out, tex1, prefix + "shadowLight", separator);
        return out.toString();
    }

    /** Returns the projected texture centre expected by shader-pack mid-UV inputs. */
    public static String midUv(String prefix) { return prefix + "shadowUvMid"; }

    private static void assign(StringBuilder out, String target, String value, String separator) {
        if (target != null) out.append(target).append(" = ").append(value).append(';').append(separator);
    }
}
