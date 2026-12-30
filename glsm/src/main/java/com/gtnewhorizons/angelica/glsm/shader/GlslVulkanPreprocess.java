package com.gtnewhorizons.angelica.glsm.shader;

import com.gtnewhorizon.gtnhlib.util.FastutilIterators;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.GL20;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

public final class GlslVulkanPreprocess {

    private static final Logger LOGGER = LogManager.getLogger("GlslVulkanPreprocess");
    private static final Pattern MATRIX_TYPE = Pattern.compile("d?mat[2-4](x[2-4])?");

    public static final String SAMPLER_RENAMED = "actinium_sampler_renamed";

    public static final String RESERVED_RENAMED_PREFIX = "actinium_renamed_";
    private static final String ESCAPED_PREFIX = "actinium_escaped_";

    private static final Set<String> TARGET_RESERVED = Set.of(
        "try", "catch", "throw", "delete", "operator", "private", "protected", "friend", "virtual", "explicit",
        "mutable", "typename", "typeid", "register", "signed", "char", "auto", "nullptr", "constexpr", "decltype",
        "noexcept", "alignas", "alignof", "static_assert", "thread_local", "wchar_t", "char16_t", "char32_t",
        "const_cast", "dynamic_cast", "reinterpret_cast", "static_cast", "export",
        "and", "or", "xor", "bitand", "bitor", "compl", "and_eq", "or_eq", "xor_eq", "not_eq");

    private static final Object2ObjectLinkedOpenHashMap<String, String> IDENTIFIER_RENAMES = identifierRenames();

    private static Object2ObjectLinkedOpenHashMap<String, String> identifierRenames() {
        final Object2ObjectLinkedOpenHashMap<String, String> renames = new Object2ObjectLinkedOpenHashMap<>();
        renames.put("sampler", SAMPLER_RENAMED);
        renames.put("gl_VertexID", "gl_VertexIndex");
        renames.put("gl_InstanceID", "gl_InstanceIndex");
        for (String reserved : TARGET_RESERVED) renames.put(reserved, RESERVED_RENAMED_PREFIX + reserved);
        return renames;
    }

    public static final String SAMPLERLESS_EXTENSION = "#extension GL_EXT_samplerless_texture_functions : require";

    private static final int CACHE_MAX = 256;
    private static final Object2ObjectLinkedOpenHashMap<CacheKey, Result> CACHE = new Object2ObjectLinkedOpenHashMap<>();


    private GlslVulkanPreprocess() {}

    private record CacheKey(String source, int glShaderType, boolean separateReadOnlyImages) {}

    public record Result(String rewrittenSource, Set<String> boolUniforms, Map<String, int[]> uniformDefaults,
                         Set<String> explicitVsInputs) {
        public Result(String rewrittenSource, Set<String> boolUniforms, Set<String> explicitVsInputs) {
            this(rewrittenSource, boolUniforms, Map.of(), explicitVsInputs);
        }
    }

    /** Replace {@code [startIdx, stopIdx]} with {@code replacement}. */
    public record Edit(int startIdx, int stopIdx, String replacement) {}

    public static int startIdx(ParserRuleContext ctx) {
        return ctx.getStart().getStartIndex();
    }
    public static int stopIdx(ParserRuleContext ctx) {
        return ctx.getStop().getStopIndex();
    }

    /** Apply non-overlapping edits to the source in one pass. */
    public static String applyEdits(String src, List<Edit> edits) {
        if (edits.isEmpty()) return src;
        if (edits.size() == 1) {
            Edit edit = edits.get(0);
            if (edit.startIdx() < 0) return src;
            return src.substring(0, edit.startIdx()) + edit.replacement() + src.substring(edit.stopIdx() + 1);
        }
        final ObjectArrayList<Edit> sorted = new ObjectArrayList<>(edits);
        sorted.sort(Comparator.comparingInt(Edit::startIdx).thenComparingInt(Edit::stopIdx));
        final StringBuilder sb = new StringBuilder(src.length());
        int cursor = 0;
        final var sorted1Size = sorted.size();
        final Object[] sorted1Array = sorted.elements();
        for (int eIndex = 0; eIndex < sorted1Size; eIndex++) {
            Edit e = (Edit) sorted1Array[eIndex];
            if (e.startIdx < cursor) continue;
            sb.append(src, cursor, e.startIdx);
            sb.append(e.replacement);
            cursor = e.stopIdx + 1;
        }
        sb.append(src, cursor, src.length());
        return sb.toString();
    }

    /** A parse failure is reported to the caller as a shader compilation failure. */
    public static @Nullable Result run(String source, int glShaderType, String debugName, boolean separateReadOnlyImages) {
        final CacheKey key = new CacheKey(source, glShaderType, separateReadOnlyImages);
        synchronized (CACHE) {
            final Result hit = CACHE.getAndMoveToFirst(key);
            if (hit != null) return hit;
        }

        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(source);
        } catch (Exception e) {
            LOGGER.warn("glsl-transformation-lib parse failed for '{}': {}", debugName, e.getMessage());
            return null;
        }

        final List<Edit> edits = new ObjectArrayList<>();
        final Metadata meta = collectEdits(new ShaderIndex(root, source), glShaderType, debugName, separateReadOnlyImages, edits);

        final Result out = new Result(applyEdits(source, edits), meta.boolUniforms(), meta.uniformDefaults(), meta.explicitVsInputs());
        synchronized (CACHE) {
            CACHE.putAndMoveToFirst(key, out);
            while (CACHE.size() > CACHE_MAX) CACHE.removeLast();
        }
        return out;
    }

    /** Uniforms use rewritten names. An empty array marks an initializer that could not be evaluated. */
    public record Metadata(Set<String> boolUniforms, Map<String, int[]> uniformDefaults, Set<String> explicitVsInputs,
                           boolean needsSamplerless) {
        public Metadata(Set<String> boolUniforms, Set<String> explicitVsInputs, boolean needsSamplerless) {
            this(boolUniforms, Map.of(), explicitVsInputs, needsSamplerless);
        }
    }

    public static Metadata collectEdits(ShaderIndex index, int glShaderType, String debugName, boolean separateReadOnlyImages, List<Edit> edits) {
        return collectEdits(index, glShaderType, separateReadOnlyImages, false, edits);
    }

    public static Metadata collectEdits(ShaderIndex index, int glShaderType, boolean separateReadOnlyImages,
                                        boolean relativeInstanceId, List<Edit> edits) {
        return collectEdits(index, glShaderType, separateReadOnlyImages, edits, true, relativeInstanceId);
    }

    static Map<String, int[]> collectOpenGlInitializers(ShaderIndex index, int glShaderType, List<Edit> edits) {
        return collectEdits(index, glShaderType, false, edits, false, false).uniformDefaults();
    }

    private static Metadata collectEdits(ShaderIndex index, int glShaderType, boolean separateReadOnlyImages,
                                         List<Edit> edits, boolean renameIdentifiers, boolean relativeInstanceId) {
        final boolean isVertex = glShaderType == GL20.GL_VERTEX_SHADER;
        final Set<String> bools = new ObjectOpenHashSet<>();
        Map<String, List<String>> structures = Map.of();
        Map<String, int[]> defaults = Map.of();
        ConstantValues constants = null;
        final Set<String> explicitInputs = new ObjectOpenHashSet<>();
        final Set<String> readOnlyImages = new ObjectOpenHashSet<>();
        boolean needsSamplerless = false;

        final var declarations = index.globalDeclarations();
        final var declarations1Size = declarations.size();
        final Object[] declarations1Array = ((ObjectArrayList<GLSLParser.DeclarationContext>) declarations).elements();
        for (int declarationIndex = 0; declarationIndex < declarations1Size; declarationIndex++) {
            GLSLParser.DeclarationContext declaration = (GLSLParser.DeclarationContext) declarations1Array[declarationIndex];
            final GLSLParser.Init_declarator_listContext list = declaration.init_declarator_list();
            if (list == null) continue;
            final GLSLParser.Single_declarationContext single = list.single_declaration();
            if (single == null || single.fully_specified_type() == null) continue;

            final GLSLParser.Fully_specified_typeContext fst = single.fully_specified_type();
            if (fst.type_specifier() == null || fst.type_specifier().type_specifier_nonarray() == null) continue;
            final var specifier = fst.type_specifier().type_specifier_nonarray();
            final var structure = specifier.struct_specifier();
            List<String> fields = null;
            if (renameIdentifiers && structure != null) {
                fields = booleanFields(structure, structures);
                if (structure.IDENTIFIER() != null && !fields.isEmpty()) {
                    if (structures.isEmpty()) structures = new Object2ObjectOpenHashMap<>();
                    structures.put(structure.IDENTIFIER().getText(), fields);
                }
            }
            final GLSLParser.Type_qualifierContext tq = fst.type_qualifier();
            if (tq == null) continue;

            boolean hasUniform = false, hasIn = false, hasLocation = false, hasReadonly = false;
            String bindingExpression = null;
            for (GLSLParser.Single_type_qualifierContext stq : tq.single_type_qualifier()) {
                if (stq.storage_qualifier() != null) {
                    final String s = stq.storage_qualifier().getText();
                    if ("uniform".equals(s)) hasUniform = true;
                    else if ("in".equals(s) || "attribute".equals(s)) hasIn = true;
                    else if ("readonly".equals(s)) hasReadonly = true;
                } else if (stq.layout_qualifier() != null) {
                    for (GLSLParser.Layout_qualifier_idContext id : stq.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                        if (id.IDENTIFIER() == null) continue;
                        final String qualifier = id.IDENTIFIER().getText();
                        if ("location".equals(qualifier)) {
                            hasLocation = true;
                        } else if ("binding".equals(qualifier) && id.constant_expression() != null) {
                            bindingExpression = index.source().substring(startIdx(id.constant_expression()), stopIdx(id.constant_expression()) + 1);
                        }
                    }
                }
            }

            final String type = hasUniform && structure == null ? specifier.getText() : "";
            final boolean boolDecl = isBool(type);
            if (!type.isEmpty() && !structures.isEmpty()) fields = structures.get(type);
            // Name bindings and active array sizes are known at link time. Preserve the pack's explicit locations.
            final boolean explicitInputDecl = isVertex && hasIn && hasLocation;
            final List<GLSLParser.Typeless_declarationContext> declarators = ShaderIndex.declarators(list);
            for (GLSLParser.Typeless_declarationContext td : declarators) {
                if (td.IDENTIFIER() == null) continue;
                final String name = td.IDENTIFIER().getText();
                final String key = renameIdentifiers ? targetIdentifier(name) : name;
                if (boolDecl) bools.add(key);
                if (hasUniform && fields != null) {
                    for (String field : fields) bools.add(key + "." + field);
                }
                if (explicitInputDecl && renameIdentifiers) explicitInputs.add(key);
                if (!hasUniform || td.EQUAL() == null || td.initializer() == null) continue;
                if (constants == null) {
                    constants = new ConstantValues(index);
                    defaults = new Object2ObjectOpenHashMap<>();
                }
                int length = constants.collect(fst.type_specifier(), td, defaults, renameIdentifiers);
                if (length > 0) {
                    final var array = td.array_specifier() != null ? td.array_specifier() : fst.type_specifier().array_specifier();
                    if (td.array_specifier() != null || declarators.size() == 1) {
                        sizeUnsizedArray(array, length, edits);
                    }
                }
                edits.add(new Edit(td.EQUAL().getSymbol().getStartIndex(), stopIdx(td.initializer()), ""));
            }

            if (separateReadOnlyImages && hasUniform) {
                if (separateTextureType(type) != null) {
                    needsSamplerless = true;
                } else if (hasReadonly) {
                    final String asTexture = separateTextureTypeForImage(type);
                    if (asTexture != null) {
                        needsSamplerless = true;
                        for (GLSLParser.Typeless_declarationContext td : declarators) {
                            if (td.IDENTIFIER() != null) readOnlyImages.add(td.IDENTIFIER().getText());
                        }
                        final String binding = bindingExpression == null ? "" : "layout(binding = " + bindingExpression + ") ";
                        edits.add(new Edit(startIdx(fst), stopIdx(specifier), binding + "uniform " + asTexture));
                    }
                }
            }
        }

        if (!readOnlyImages.isEmpty()) {
            rewriteReadOnlyImageCalls(index.callsTo("imageLoad"), "texelFetch", readOnlyImages, edits);
            rewriteReadOnlyImageCalls(index.callsTo("imageSize"), "textureSize", readOnlyImages, edits);
        }
        if (needsSamplerless) {
            addSamplerlessExtension(index, edits);
        }

        if (renameIdentifiers) {
            // Stages are cached separately. Keep the mapping reversible even when only one stage uses the reserved word.
            if (index.source().contains(RESERVED_RENAMED_PREFIX) || index.source().contains(SAMPLER_RENAMED)
                || index.source().contains(ESCAPED_PREFIX)) {
                for (String name : index.identifierNames()) {
                    if (needsEscape(name)) rename(index, name, ESCAPED_PREFIX + name, edits);
                }
            }
            for (var it = FastutilIterators.fastIterator(IDENTIFIER_RENAMES); it.hasNext(); ) {
                final var rename = it.next();
                // Vulkan's InstanceIndex includes firstInstance. GL applies it only to instanced attributes.
                final String replacement = relativeInstanceId && isVertex && "gl_InstanceID".equals(rename.getKey())
                    ? "(gl_InstanceIndex - gl_BaseInstance)" : rename.getValue();
                rename(index, rename.getKey(), replacement, edits);
            }
        }

        return new Metadata(bools, defaults, explicitInputs, needsSamplerless);
    }

    public static String targetName(String name) {
        return mapFields(name, GlslVulkanPreprocess::targetIdentifier);
    }

    public static String sourceName(String name) {
        return mapFields(name, GlslVulkanPreprocess::sourceIdentifier);
    }

    private static String mapFields(String name, UnaryOperator<String> rename) {
        if (name.indexOf('.') < 0 && name.indexOf('[') < 0) return rename.apply(name);
        StringBuilder result = new StringBuilder(name.length());
        for (int start = 0; start < name.length();) {
            int end = name.indexOf('.', start);
            if (end < 0) end = name.length();
            int bracket = name.indexOf('[', start);
            int limit = bracket < 0 ? end : Math.min(end, bracket);
            result.append(rename.apply(name.substring(start, limit))).append(name, limit, end);
            if (end < name.length()) result.append('.');
            start = end + 1;
        }
        return result.toString();
    }

    private static String targetIdentifier(String name) {
        if (needsEscape(name)) return ESCAPED_PREFIX + name;
        return IDENTIFIER_RENAMES.getOrDefault(name, name);
    }

    private static boolean needsEscape(String name) {
        return name.startsWith(ESCAPED_PREFIX) || SAMPLER_RENAMED.equals(name)
            || name.startsWith(RESERVED_RENAMED_PREFIX) && TARGET_RESERVED.contains(name.substring(RESERVED_RENAMED_PREFIX.length()));
    }

    private static String sourceIdentifier(String name) {
        if (name.startsWith(ESCAPED_PREFIX)) return name.substring(ESCAPED_PREFIX.length());
        if (SAMPLER_RENAMED.equals(name)) return "sampler";
        if (!name.startsWith(RESERVED_RENAMED_PREFIX)) return name;
        final String source = name.substring(RESERVED_RENAMED_PREFIX.length());
        return TARGET_RESERVED.contains(source) ? source : name;
    }

    public static boolean renamesIdentifier(String name) {
        return IDENTIFIER_RENAMES.containsKey(name) || needsEscape(name);
    }

    public static void addSamplerlessExtension(ShaderIndex index, List<Edit> edits) {
        final int versionEnd = index.directives().versionEnd();
        if (versionEnd >= 0) edits.add(new Edit(versionEnd, versionEnd - 1, "\n" + SAMPLERLESS_EXTENSION));
    }

    private static void rename(ShaderIndex index, String name, String replacement, List<Edit> edits) {
        final var tokens = index.occurrences(name);
        final var tokens1Size = tokens.size();
        if (tokens1Size == 0) return;
        final Object[] tokens1Array = ((ObjectArrayList<Token>) tokens).elements();
        for (int tokIndex = 0; tokIndex < tokens1Size; tokIndex++) {
            Token tok = (Token) tokens1Array[tokIndex];
            edits.add(new Edit(tok.getStartIndex(), tok.getStopIndex(), replacement));
        }
    }

    static @Nullable String renameUserFunctions(String source) {
        final GLSLParser.Translation_unitContext root;
        try {
            root = GlslTransformUtils.parseFullQuiet(source);
        } catch (Exception e) {
            return null;
        }

        Object2IntOpenHashMap<String> prototypes = null;
        for (GLSLParser.External_declarationContext external : root.external_declaration()) {
            final GLSLParser.Function_definitionContext function = external.function_definition();
            final GLSLParser.DeclarationContext declaration = function == null ? external.declaration() : null;
            final GLSLParser.Function_prototypeContext prototype = function != null ? function.function_prototype() : declaration != null ? declaration.function_prototype() : null;
            final TerminalNode identifier = prototype == null ? null : prototype.IDENTIFIER();
            if (identifier == null) continue;
            final String name = identifier.getText();
            if ("main".equals(name)) continue;
            if (prototypes == null) prototypes = new Object2IntOpenHashMap<>();
            prototypes.addTo(name, 1);
        }
        if (prototypes == null) return null;

        final ShaderIndex index = new ShaderIndex(root, source);
        final Set<String> inDirectives = index.directives().identifiers();
        final List<Edit> edits = new ObjectArrayList<>();
        for (var iterator = FastutilIterators.fastIterator(prototypes); iterator.hasNext(); ) {
            Object2IntMap.Entry<String> prototype = iterator.next();
            final String name = prototype.getKey();
            if (inDirectives.contains(name)) continue;
            if (index.occurrences(name).size() != prototype.getIntValue() + index.callsTo(name).size()) continue;
            rename(index, name, RESERVED_RENAMED_PREFIX + name, edits);
        }
        return edits.isEmpty() ? null : applyEdits(source, edits);
    }

    /** shaderc accepts constant matrix component access even when it rejects a constant transpose. */
    static @Nullable String expandConstantTransposes(String source) {
        final ShaderIndex index;
        try {
            index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(source), source);
        } catch (RuntimeException e) {
            LOGGER.debug("Could not parse shader for constant transpose expansion", e);
            return null;
        }
        var calls = index.callsTo("transpose");
        if (calls.isEmpty() || index.directives().hasConditionalOrMacro()) return null;
        var matrices = new Object2ObjectLinkedOpenHashMap<String, String>();
        var edits = new ObjectArrayList<Edit>();
        for (var declaration : index.globalDeclarations()) {
            var list = declaration.init_declarator_list();
            if (list == null || list.single_declaration() == null) continue;
            var type = list.single_declaration().fully_specified_type();
            if (type == null || !ShaderIndex.hasStorageQualifier(type.type_qualifier(), "const")) continue;
            String typeName = type.type_specifier().getText();
            boolean isMatrix = MATRIX_TYPE.matcher(typeName).matches();
            for (var variable : ShaderIndex.declarators(list)) {
                if (variable.IDENTIFIER() == null || variable.array_specifier() != null || variable.initializer() == null) continue;
                var initializer = variable.initializer();
                for (var call : calls) {
                    if (startIdx(call) < startIdx(initializer) || stopIdx(call) > stopIdx(initializer)) continue;
                    var args = call.function_call_parameters();
                    if (args == null || args.assignment_expression().size() != 1) continue;
                    String operand = args.assignment_expression(0).getText();
                    String operandType = matrices.get(operand);
                    if (operandType == null) continue;
                    edits.add(new Edit(startIdx(call), stopIdx(call), transposedMatrix(operandType, operand)));
                }
                if (isMatrix) matrices.put(variable.IDENTIFIER().getText(), typeName);
            }
        }
        return edits.isEmpty() ? null : applyEdits(source, edits);
    }

    private static String transposedMatrix(String type, String operand) {
        int dimensionStart = type.indexOf('t') + 1;
        int columns = type.charAt(dimensionStart) - '0';
        int rows = type.charAt(type.length() - 1) - '0';
        var result = new StringBuilder(type.substring(0, dimensionStart)).append(rows).append('x').append(columns).append('(');
        for (int row = 0; row < rows; row++) {
            for (int column = 0; column < columns; column++) {
                if (row != 0 || column != 0) result.append(", ");
                result.append(operand).append('[').append(column).append("][").append(row).append(']');
            }
        }
        return result.append(')').toString();
    }

    private static void rewriteReadOnlyImageCalls(List<GLSLParser.Postfix_expressionContext> calls, String replacement, Set<String> readOnlyImages, List<Edit> edits) {
        final var calls1Size = calls.size();
        if (calls1Size == 0) return;
        final Object[] calls1Array = ((ObjectArrayList<GLSLParser.Postfix_expressionContext>) calls).elements();
        for (int callIndex = 0; callIndex < calls1Size; callIndex++) {
            GLSLParser.Postfix_expressionContext call = (GLSLParser.Postfix_expressionContext) calls1Array[callIndex];
            if (call.RIGHT_PAREN() == null) continue;
            final GLSLParser.Function_call_parametersContext params = call.function_call_parameters();
            if (params == null || params.assignment_expression().isEmpty()) continue;
            if (!isReadOnlyImage(params.assignment_expression(0), readOnlyImages)) continue;

            final ParserRuleContext callee = (ParserRuleContext) call.getChild(0);
            edits.add(new Edit(startIdx(callee), stopIdx(callee), replacement));
            final int rparen = call.RIGHT_PAREN().getSymbol().getStartIndex();
            edits.add(new Edit(rparen, rparen - 1, ", 0"));
        }
    }

    private static boolean isReadOnlyImage(ParserRuleContext image, Set<String> readOnlyImages) {
        // Resolve the declaration through parentheses and subscripts without changing the index expression.
        while (image.getStart() != image.getStop()) {
            if (image instanceof GLSLParser.Postfix_expressionContext subscript && subscript.LEFT_BRACKET() != null) {
                image = subscript.postfix_expression();
            } else if (image instanceof GLSLParser.Primary_expressionContext group && group.expression() != null) {
                image = group.expression();
            } else if (image.getChildCount() == 1 && image.getChild(0) instanceof ParserRuleContext nested) {
                image = nested;
            } else {
                return false;
            }
        }
        return readOnlyImages.contains(image.getStart().getText());
    }

    public static void clearCache() {
        synchronized (CACHE) { CACHE.clear(); }
    }

    private static @Nullable String separateTextureTypeForImage(String typeText) {
        final String dim = switch (typeText) {
            case "image1D", "iimage1D", "uimage1D" -> "1D";
            case "image2D", "iimage2D", "uimage2D" -> "2D";
            case "image3D", "iimage3D", "uimage3D" -> "3D";
            default -> null;
        };
        if (dim == null) return null;
        if (typeText.startsWith("iimage")) return "itexture" + dim;
        if (typeText.startsWith("uimage")) return "utexture" + dim;
        return "texture" + dim;
    }

    private static @Nullable String separateTextureType(String typeText) {
        return switch (typeText) {
            case "texture1D", "itexture1D", "utexture1D",
                 "texture2D", "itexture2D", "utexture2D",
                 "texture3D", "itexture3D", "utexture3D" -> typeText;
            default -> null;
        };
    }

    private static void sizeUnsizedArray(GLSLParser.Array_specifierContext array, int length, List<Edit> edits) {
        if (array.dimension(0).constant_expression() != null) return;
        final int bracket = array.dimension(0).RIGHT_BRACKET().getSymbol().getStartIndex();
        edits.add(new Edit(bracket, bracket - 1, Integer.toString(length)));
    }

    private static List<String> booleanFields(GLSLParser.Struct_specifierContext structure,
                                               Map<String, List<String>> structures) {
        var fields = new ObjectArrayList<String>();
        for (var declaration : structure.struct_declaration_list().struct_declaration()) {
            String type = declaration.type_specifier().type_specifier_nonarray().getText();
            for (var declarator : declaration.struct_declarator_list().struct_declarator()) {
                String name = targetIdentifier(declarator.IDENTIFIER().getText());
                if (isBool(type)) fields.add(name);
                for (String field : structures.getOrDefault(type, List.of())) fields.add(name + "." + field);
            }
        }
        return fields;
    }

    private static boolean isBool(String type) {
        return switch (type) {
            case "bool", "bvec2", "bvec3", "bvec4" -> true;
            default -> false;
        };
    }
}
