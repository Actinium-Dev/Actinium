package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import org.antlr.v4.runtime.tree.ParseTree;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class SdlComputeImageFormats {
    private SdlComputeImageFormats() {}

    static void transform(Transformer transformer, Map<String, InternalTextureFormat> formats) {
        if (formats.isEmpty()) return;

        transformer.mutateTree(tree -> {
            if (tree.children == null) return;
            final var declarations = tree.children.listIterator();
            while (declarations.hasNext()) {
                final ParseTree child = declarations.next();
                if (!(child instanceof GLSLParser.External_declarationContext external) || external.declaration() == null) continue;

                final var list = external.declaration().init_declarator_list();
                if (list == null || list.single_declaration().typeless_declaration() == null) continue;
                final var single = list.single_declaration();
                final var type = single.fully_specified_type();
                if (!isUnformattedImageUniform(type)) continue;

                final List<GLSLParser.Typeless_declarationContext> declarators = new ArrayList<>();
                declarators.add(single.typeless_declaration());
                declarators.addAll(list.typeless_declaration());
                final String imageType = type.type_specifier().getText();
                final List<String> layouts = declarators.stream()
                    .map(declarator -> layoutFor(declarator, imageType, formats))
                    .toList();
                if (layouts.stream().allMatch(String::isEmpty)) continue;

                // Split declarations so each image can use the format of its own render target.
                final String prefix = GlslTransformUtils.getFormattedShader(type, "").trim();
                declarations.remove();
                for (int i = 0; i < declarators.size(); i++) {
                    final String suffix = GlslTransformUtils.getFormattedShader(declarators.get(i), "").trim();
                    final var replacement = ShaderParser.parseSnippet(layouts.get(i) + prefix + " " + suffix + ";",
                        GLSLParser::external_declaration);
                    replacement.setParent(tree);
                    declarations.add(replacement);
                }
            }
        });
    }

    private static boolean isUnformattedImageUniform(GLSLParser.Fully_specified_typeContext type) {
        final String imageType = type.type_specifier().getText();
        if (!imageType.equals("image2D") && !imageType.equals("iimage2D") && !imageType.equals("uimage2D")) return false;
        if (type.type_qualifier() == null) return false;

        boolean uniform = false;
        for (var qualifier : type.type_qualifier().single_type_qualifier()) {
            final var storage = qualifier.storage_qualifier();
            if (storage != null && storage.UNIFORM() != null) uniform = true;
            final var layout = qualifier.layout_qualifier();
            if (layout == null) continue;
            for (var id : layout.layout_qualifier_id_list().layout_qualifier_id()) {
                // Preserve bare format qualifiers, including formats provided by extensions.
                if (id.EQUAL() == null && !id.getText().equals("bindless_image") && !id.getText().equals("bound_image")) {
                    return false;
                }
            }
        }
        return uniform;
    }

    private static String layoutFor(GLSLParser.Typeless_declarationContext declarator, String imageType,
                                    Map<String, InternalTextureFormat> formats) {
        if (declarator.array_specifier() != null) return "";
        final var name = declarator.IDENTIFIER();
        if (name == null || !name.getText().startsWith("colorimg")) return "";
        final InternalTextureFormat format = formats.get(name.getText());
        if (format == null) return "";

        final String expectedType = !format.getPixelFormat().isInteger() ? "image2D"
            : format.name().endsWith("UI") ? "uimage2D" : "iimage2D";
        if (!imageType.equals(expectedType)) return "";

        final String qualifier = storageFormat(format);
        return qualifier == null ? "" : "layout(" + qualifier + ") ";
    }

    private static String storageFormat(InternalTextureFormat format) {
        return switch (format) {
            // SDL allocates these formats with four components.
            case RGBA, RGB8 -> "rgba8";
            case RGB16F -> "rgba16f";
            case RGB8_SNORM -> "rgba8_snorm";
            case RGB16_SNORM -> "rgba16_snorm";
            case RGB8I -> "rgba8i";
            case RGB16I -> "rgba16i";
            case RGB32I -> "rgba32i";
            case RGB8UI -> "rgba8ui";
            case RGB16UI -> "rgba16ui";
            case RGB32UI -> "rgba32ui";
            case R8, RG8, RGBA8, RG16, RGBA16,
                R8_SNORM, RG8_SNORM, RGBA8_SNORM, RGBA16_SNORM,
                R16F, RG16F, RGBA16F, R32F, RG32F, RGBA32F,
                R8I, RG8I, RGBA8I, R16I, RG16I, RGBA16I, R32I, RG32I, RGBA32I,
                R8UI, RG8UI, RGBA8UI, R16UI, RG16UI, RGBA16UI, R32UI, RG32UI, RGBA32UI,
                RGB10_A2, R11F_G11F_B10F -> format.name().toLowerCase(Locale.ROOT);
            default -> null;
        };
    }
}
