package com.gtnewhorizons.angelica.glsm.texture;

import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static java.util.Map.entry;

/** GLSL image formats and sampler reads shared by the Iris and SDL shader transforms. */
public final class StorageImageReads {
    private static final Map<Integer, String> FORMATS = Map.ofEntries(
        entry(GL30.GL_RGBA32F, "rgba32f"),
        entry(GL30.GL_RGBA16F, "rgba16f"),
        entry(GL30.GL_RG32F, "rg32f"),
        entry(GL30.GL_RG16F, "rg16f"),
        entry(GL30.GL_R11F_G11F_B10F, "r11f_g11f_b10f"),
        entry(GL30.GL_R32F, "r32f"),
        entry(GL30.GL_R16F, "r16f"),
        entry(GL11.GL_RGBA16, "rgba16"),
        entry(GL11.GL_RGB10_A2, "rgb10_a2"),
        entry(GL11.GL_RGBA8, "rgba8"),
        entry(GL30.GL_RG16, "rg16"),
        entry(GL30.GL_RG8, "rg8"),
        entry(GL30.GL_R16, "r16"),
        entry(GL30.GL_R8, "r8"),
        entry(GL31.GL_RGBA16_SNORM, "rgba16_snorm"),
        entry(GL31.GL_RGBA8_SNORM, "rgba8_snorm"),
        entry(GL31.GL_RG16_SNORM, "rg16_snorm"),
        entry(GL31.GL_RG8_SNORM, "rg8_snorm"),
        entry(GL31.GL_R16_SNORM, "r16_snorm"),
        entry(GL31.GL_R8_SNORM, "r8_snorm"),
        entry(GL30.GL_RGBA32I, "rgba32i"),
        entry(GL30.GL_RGBA16I, "rgba16i"),
        entry(GL30.GL_RGBA8I, "rgba8i"),
        entry(GL30.GL_RG32I, "rg32i"),
        entry(GL30.GL_RG16I, "rg16i"),
        entry(GL30.GL_RG8I, "rg8i"),
        entry(GL30.GL_R32I, "r32i"),
        entry(GL30.GL_R16I, "r16i"),
        entry(GL30.GL_R8I, "r8i"),
        entry(GL30.GL_RGBA32UI, "rgba32ui"),
        entry(GL30.GL_RGBA16UI, "rgba16ui"),
        entry(GL33.GL_RGB10_A2UI, "rgb10_a2ui"),
        entry(GL30.GL_RGBA8UI, "rgba8ui"),
        entry(GL30.GL_RG32UI, "rg32ui"),
        entry(GL30.GL_RG16UI, "rg16ui"),
        entry(GL30.GL_RG8UI, "rg8ui"),
        entry(GL30.GL_R32UI, "r32ui"),
        entry(GL30.GL_R16UI, "r16ui"),
        entry(GL30.GL_R8UI, "r8ui"));
    private static final Set<String> NAMES = Set.copyOf(FORMATS.values());

    private StorageImageReads() {}

    public static boolean isFormatQualifier(String layoutId) {
        return NAMES.contains(layoutId);
    }

    public static @Nullable String formatQualifier(int glInternalFormat) {
        return FORMATS.get(glInternalFormat);
    }

    public static @Nullable String formatQualifier(@Nullable GLSLParser.Type_qualifierContext qualifier) {
        if (qualifier == null) return null;
        for (var part : qualifier.single_type_qualifier()) {
            final var layout = part.layout_qualifier();
            if (layout == null || layout.layout_qualifier_id_list() == null) continue;
            for (var id : layout.layout_qualifier_id_list().layout_qualifier_id()) {
                if (id.IDENTIFIER() != null && isFormatQualifier(id.getText())) return id.getText();
            }
        }
        return null;
    }

    public static boolean isLevelZeroRead(String callee, List<GLSLParser.Assignment_expressionContext> args) {
        final int lod = switch (callee) {
            case "texelFetch" -> 2;
            case "textureSize" -> 1;
            default -> -1;
        };
        if (lod < 0 || args.size() != lod + 1) return false;
        final String expression = args.get(lod).getText().replace("(", "").replace(")", "");
        return expression.equals("0") || expression.equals("0u") || expression.equals("0U");
    }
}
