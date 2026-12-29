package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.coderbot.iris.gl.image.ImageBinding;
import net.coderbot.iris.gl.texture.InternalTextureFormat;
import net.coderbot.iris.gl.texture.PixelFormat;
import org.antlr.v4.runtime.tree.ParseTree;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

final class StorageImageLayouts {
    private static final Pattern IMAGE_ARGUMENT = Pattern.compile("^\\(*([A-Za-z_][A-Za-z_0-9]*)(?=[\\[)]|$)");

    private StorageImageLayouts() {}

    // ES fixes image units at link time. Reserve explicit bindings from every stage first.
    static void prepareGlesImages(Iterable<Transformer> stages, Map<String, InternalTextureFormat> targetFormats) {
        Map<String, Integer> bindings = new LinkedHashMap<>();
        for (Transformer stage : stages) {
            stage.mutateTree(tree -> {
                for (var external : tree.external_declaration()) {
                    if (external.declaration() == null) continue;
                    var list = external.declaration().init_declarator_list();
                    if (!isImage(list)) continue;
                    var binding = explicitBinding(list.single_declaration().fully_specified_type());
                    for (var variable : ShaderIndex.declarators(list)) {
                        String name = variable.IDENTIFIER().getText();
                        Integer previous = bindings.putIfAbsent(name, binding);
                        if (binding != null && previous != null && !binding.equals(previous)) {
                            throw new IllegalArgumentException("Image " + name + " has conflicting bindings " + previous + " and " + binding);
                        }
                    }
                }
            });
        }
        if (bindings.isEmpty()) return;

        var used = new IntOpenHashSet();
        for (var entry : bindings.entrySet()) {
            Integer unit = entry.getValue();
            if (unit != null && !used.add(unit)) entry.setValue(null);
        }
        int nextUnit = 0;
        for (var entry : bindings.entrySet()) {
            if (entry.getValue() != null) continue;
            while (used.contains(nextUnit)) nextUnit++;
            entry.setValue(nextUnit++);
        }
        Map<String, InternalTextureFormat> formats = new HashMap<>(targetFormats);
        RwImageStoreExtractor.activeCustomImages().forEach((name, image) -> formats.put(name, image.internalTextureFormat()));
        var loads = new HashSet<String>();
        var stores = new HashSet<String>();
        Map<Transformer, List<GLSLParser.Postfix_expressionContext>> imageLoads = new IdentityHashMap<>();
        for (Transformer stage : stages) {
            stage.mutateTree(tree -> {
                var stageLoads = new ArrayList<GLSLParser.Postfix_expressionContext>();
                for (var call : GlslAstHelpers.collectAll(tree, GLSLParser.Postfix_expressionContext.class)) {
                    String operation = GlslAstHelpers.extractCallName(call);
                    if (!"imageLoad".equals(operation) && !"imageStore".equals(operation)) continue;
                    var argument = IMAGE_ARGUMENT.matcher(GlslAstHelpers.firstArgIdentifier(call));
                    if (!argument.find()) continue;
                    String image = argument.group(1);
                    if (!bindings.containsKey(image)) continue;
                    if ("imageLoad".equals(operation)) {
                        loads.add(image);
                        stageLoads.add(call);
                    } else {
                        stores.add(image);
                    }
                }
                imageLoads.put(stage, stageLoads);
            });
        }

        for (Transformer stage : stages) {
            stage.mutateTree(tree -> {
                Map<String, String> readAliases = new HashMap<>();
                Map<String, String> loadConstructors = new HashMap<>();
                rewriteDeclarations(tree, list -> {
                    var type = list.single_declaration().fully_specified_type();
                    String layout = RwImageStoreExtractor.extractLayoutFormat(type);
                    InternalTextureFormat declared = layout == null ? null
                        : InternalTextureFormat.fromString(layout.toUpperCase(Locale.ROOT)).orElse(null);
                    String imageType = type.type_specifier().getText();
                    boolean qualified = type.type_qualifier().single_type_qualifier().stream()
                        .anyMatch(q -> q.getText().equals("readonly") || q.getText().equals("writeonly"));
                    List<String> declarations = new ArrayList<>();
                    for (var variable : ShaderIndex.declarators(list)) {
                        String name = variable.IDENTIFIER().getText();
                        InternalTextureFormat requested = formats.getOrDefault(name, declared);
                        InternalTextureFormat storage = requested == null ? null : requested.getGlesImageFormat();
                        if (isScalar32(requested) && isScalar32(declared)) storage = declared;
                        String physicalLayout = storage == null ? layout : storage.name().toLowerCase(Locale.ROOT);
                        // Use the same split declarations in every stage of an ESSL program.
                        boolean reads = loads.contains(name);
                        boolean writes = stores.contains(name);
                        boolean split = !isScalar32(storage) && reads && writes;
                        String access = "";
                        if (split || (!qualified && !isScalar32(storage) && writes)) access = "writeonly ";
                        else if (!qualified && !isScalar32(storage) && reads) access = "readonly ";
                        String prefix = glesPrefix(type, bindings.get(name), layout, physicalLayout, split);
                        String suffix = GlslTransformUtils.getFormattedShader(variable, "").trim();
                        declarations.add(prefix + access + imageType + " " + suffix + ";");
                        if (split) {
                            String alias = ImageBinding.readAlias(name);
                            readAliases.put(name, alias);
                            declarations.add(prefix + "readonly " + imageType + " " + alias + suffix.substring(name.length()) + ";");
                        }
                        if (requested != null && requested.getGlesImageFormat().getPixelFormat() != requested.getPixelFormat()) {
                            loadConstructors.put(name, loadConstructor(requested.getPixelFormat(), imageType));
                        }
                    }
                    return declarations;
                });

                // Keep edits to an inner load when replacing the expression that contains it.
                var calls = imageLoads.get(stage);
                for (int i = calls.size() - 1; i >= 0; i--) {
                    var call = calls.get(i);
                    var imageArg = GlslAstHelpers.argsOf(call).getFirst();
                    String image = imageArg.getText();
                    var argument = IMAGE_ARGUMENT.matcher(image);
                    if (!argument.find()) continue;
                    String name = argument.group(1);
                    String alias = readAliases.get(name);
                    if (alias != null) {
                        String rewritten = image.substring(0, argument.start(1)) + alias + image.substring(argument.end(1));
                        GlslAstHelpers.replaceNode(imageArg, ShaderParser.parseSnippet(rewritten, GLSLParser::assignment_expression));
                    }
                    String constructor = loadConstructors.get(name);
                    if (constructor != null) {
                        String read = GlslTransformUtils.getFormattedShader(call, "");
                        GlslAstHelpers.replaceNode(call, ShaderParser.parseSnippet(constructor.formatted(read), GLSLParser::postfix_expression));
                    }
                }
            });
        }
    }

    private static boolean isScalar32(InternalTextureFormat format) {
        return format == InternalTextureFormat.R32F || format == InternalTextureFormat.R32I || format == InternalTextureFormat.R32UI;
    }

    private static String loadConstructor(PixelFormat format, String imageType) {
        String vector = GlslAstHelpers.componentTypeFor(imageType);
        String zero = imageType.startsWith("uimage") ? "0u" : "0";
        String one = imageType.startsWith("uimage") ? "1u" : "1";
        return switch (format) {
            case RED, RED_INTEGER -> vector + "((%s).x, " + zero + ", " + zero + ", " + one + ")";
            case RG, RG_INTEGER -> vector + "((%s).xy, " + zero + ", " + one + ")";
            case RGB, RGB_INTEGER -> vector + "((%s).xyz, " + one + ")";
            default -> throw new IllegalArgumentException("Cannot widen image pixel format " + format);
        };
    }

    private static String glesPrefix(GLSLParser.Fully_specified_typeContext type, int binding, String originalFormat,
                                     String format, boolean split) {
        List<String> layoutIds = new ArrayList<>();
        layoutIds.add("binding = " + binding);
        if (format != null) layoutIds.add(format);
        List<String> qualifiers = new ArrayList<>();
        for (var qualifier : type.type_qualifier().single_type_qualifier()) {
            var layout = qualifier.layout_qualifier();
            if (layout != null) {
                for (var id : layout.layout_qualifier_id_list().layout_qualifier_id()) {
                    String key = id.IDENTIFIER() == null ? "" : id.IDENTIFIER().getText();
                    if (!key.equals("binding") && !key.equals(originalFormat)) layoutIds.add(id.getText());
                }
            } else {
                String key = qualifier.getText();
                if (!split || !key.equals("restrict") && !key.equals("readonly") && !key.equals("writeonly")) {
                    qualifiers.add(key);
                }
            }
        }
        return "layout(" + String.join(", ", layoutIds) + ") " + String.join(" ", qualifiers) + " ";
    }

    private static boolean isImage(GLSLParser.Init_declarator_listContext list) {
        if (list == null || list.single_declaration().typeless_declaration() == null) return false;
        var type = list.single_declaration().fully_specified_type();
        return ShaderIndex.hasStorageQualifier(type.type_qualifier(), "uniform")
            && RwImageStoreExtractor.isImageToken(type.type_specifier().getStart().getType());
    }

    private static Integer explicitBinding(GLSLParser.Fully_specified_typeContext type) {
        for (var qualifier : type.type_qualifier().single_type_qualifier()) {
            var layout = qualifier.layout_qualifier();
            if (layout == null) continue;
            for (var id : layout.layout_qualifier_id_list().layout_qualifier_id()) {
                if (id.IDENTIFIER() != null && id.IDENTIFIER().getText().equals("binding")) {
                    return Integer.decode(id.constant_expression().getText().replaceFirst("[uU]$", ""));
                }
            }
        }
        return null;
    }

    static void addFormats(Transformer transformer, Map<String, InternalTextureFormat> formats) {
        if (formats.isEmpty()) return;
        transformer.mutateTree(tree -> rewriteDeclarations(tree, list -> {
            var type = list.single_declaration().fully_specified_type();
            if (!isUnformattedImageUniform(type)) return List.of();
            var declarators = ShaderIndex.declarators(list);
            var layouts = declarators.stream().map(d -> layoutFor(d, type.type_specifier().getText(), formats)).toList();
            if (layouts.stream().allMatch(String::isEmpty)) return List.of();
            String prefix = GlslTransformUtils.getFormattedShader(type, "").trim();
            List<String> declarations = new ArrayList<>(declarators.size());
            for (int i = 0; i < declarators.size(); i++) {
                String suffix = GlslTransformUtils.getFormattedShader(declarators.get(i), "").trim();
                declarations.add(layouts.get(i) + prefix + " " + suffix + ";");
            }
            return declarations;
        }));
    }

    private static void rewriteDeclarations(GLSLParser.Translation_unitContext tree,
                                            Function<GLSLParser.Init_declarator_listContext, List<String>> rewrite) {
        if (tree.children == null) return;
        var declarations = tree.children.listIterator();
        while (declarations.hasNext()) {
            ParseTree child = declarations.next();
            if (!(child instanceof GLSLParser.External_declarationContext external) || external.declaration() == null) continue;
            var list = external.declaration().init_declarator_list();
            if (!isImage(list)) continue;
            List<String> replacements = rewrite.apply(list);
            if (replacements.isEmpty()) continue;
            declarations.remove();
            for (String source : replacements) {
                var replacement = ShaderParser.parseSnippet(source, GLSLParser::external_declaration);
                replacement.setParent(tree);
                declarations.add(replacement);
            }
        }
    }

    private static boolean isUnformattedImageUniform(GLSLParser.Fully_specified_typeContext type) {
        final String imageType = type.type_specifier().getText();
        if (!imageType.equals("image2D") && !imageType.equals("iimage2D") && !imageType.equals("uimage2D")) return false;
        for (var qualifier : type.type_qualifier().single_type_qualifier()) {
            final var layout = qualifier.layout_qualifier();
            if (layout == null) continue;
            for (var id : layout.layout_qualifier_id_list().layout_qualifier_id()) {
                // Preserve bare format qualifiers, including formats provided by extensions.
                if (id.EQUAL() == null && !id.getText().equals("bindless_image") && !id.getText().equals("bound_image")) {
                    return false;
                }
            }
        }
        return true;
    }

    private static String layoutFor(GLSLParser.Typeless_declarationContext declarator, String imageType,
                                    Map<String, InternalTextureFormat> formats) {
        if (declarator.array_specifier() != null) return "";
        final var name = declarator.IDENTIFIER();
        if (name == null) return "";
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
                RGB10_A2, RGB10_A2UI, R11F_G11F_B10F -> format.name().toLowerCase(Locale.ROOT);
            default -> null;
        };
    }
}
