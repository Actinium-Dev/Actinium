package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.imageIdentifier;
import static com.gtnewhorizons.angelica.glsm.shader.ShaderIndex.hasStorageQualifier;
import static net.coderbot.iris.pipeline.transform.RwImageStoreExtractor.VG_FRAGMENT_SSBO_BINDING;
import static net.coderbot.iris.pipeline.transform.StorageWrites.straightLineMain;

/** Transfers the result of a single fragment invocation to rasterization when storage effects determine the output. */
final class FragmentResults {
    private final String prefix;
    private final StringBuilder declarations = new StringBuilder();
    private final StringBuilder stores = new StringBuilder();
    private final StringBuilder loads = new StringBuilder();
    private final StringBuilder vertices = new StringBuilder();
    private int vertexWords;
    private final Map<String, String> builtins = new Object2ObjectOpenHashMap<>();
    private final ConstantInts constants;
    private final FragmentGradients gradients;
    private int words = 1;
    private String discarded;

    static boolean requiresImageResults(ImageArguments images, List<GLSLParser.Postfix_expressionContext> expressions) {
        for (var call : images.stores.keySet()) {
            String name = GlslAstHelpers.extractCallName(call);
            if (!"imageStore".equals(name) && !"imageAtomicStore".equals(name)
                && !RwImageStoreExtractor.isCallTopLevelStatement(call)) return true;
        }
        if (Collections.disjoint(images.loaded, images.written)) return false;
        for (var read : expressions) {
            String name = GlslAstHelpers.extractCallName(read);
            if (!"imageLoad".equals(name) && !"imageAtomicLoad".equals(name)) continue;
            String image = imageIdentifier(GlslAstHelpers.argsOf(read).get(0));
            if (!images.written.contains(image) && images.loaded.contains(image)) continue;
            if (!straightLineMain(read)) return true;
            for (var entry : images.stores.entrySet()) {
                var store = entry.getKey();
                if (!straightLineMain(store)) return true;
                // Reads in the arguments of a store finish before the store itself.
                if (image.equals(entry.getValue()) && read.getStop().getStopIndex() > store.getStop().getStopIndex()) return true;
            }
        }
        return false;
    }

    FragmentResults(ShaderIndex index, Set<String> writtenBuffers) {
        String candidate = "_vg_result_";
        while (index.source().contains(candidate)) candidate += "_";
        prefix = candidate;
        gradients = new FragmentGradients(index, prefix);
        constants = new ConstantInts(index);
        // SDL_GPU binds up to eight writable buffers in a single compute pass.
        if (writtenBuffers.size() >= 8) throw new IllegalArgumentException("Composite output replay needs one free writable SSBO");
        for (String name : List.of("gl_SampleID", "gl_SamplePosition", "gl_SampleMaskIn", "gl_SampleMask", "gl_HelperInvocation",
            "gl_PointCoord", "gl_FrontFacing", "gl_PrimitiveID", "gl_FragStencilRefARB")) {
            if (!index.occurrences(name).isEmpty()) throw unavailable(name);
        }
        for (String name : List.of("dFdx", "dFdy", "fwidth", "dFdxFine", "dFdyFine", "fwidthFine", "dFdxCoarse", "dFdyCoarse",
            "fwidthCoarse", "textureQueryLod", "interpolateAtCentroid", "interpolateAtSample", "interpolateAtOffset")) {
            if (!index.callsTo(name).isEmpty()) throw unavailable(name);
        }
        for (var declaration : index.globalDeclarations()) {
            var list = declaration.init_declarator_list();
            var type = list == null ? null : list.single_declaration().fully_specified_type();
            var q = type == null ? declaration.type_qualifier() : type.type_qualifier();
            if (q == null) continue;
            for (var id : GlslAstHelpers.collectAll(q, GLSLParser.Layout_qualifier_idContext.class)) {
                switch (id.getStart().getText()) {
                    case "early_fragment_tests", "origin_upper_left", "pixel_center_integer" -> throw unavailable(id.getText());
                    case "binding" -> {
                        if (hasStorageQualifier(q, "buffer") && Integer.valueOf(VG_FRAGMENT_SSBO_BINDING).equals(constants.value(id.constant_expression())))
                            throw new IllegalArgumentException("Composite output replay reserves SSBO binding " + VG_FRAGMENT_SSBO_BINDING);
                    }
                }
            }
            if (type == null || !hasStorageQualifier(q, "out")) continue;
            String base = type.type_specifier().type_specifier_nonarray().getText();
            for (var variable : ShaderIndex.declarators(list)) {
                if (variable.IDENTIFIER() == null) continue;
                String name = variable.IDENTIFIER().getText();
                var dimensions = new ShaderIndex.Variable(type.type_specifier(), variable.array_specifier(), true).dimensions(constants);
                if (dimensions == null || dimensions.size() > 1) throw unavailable("output array " + name);
                int count = dimensions.isEmpty() ? 1 : dimensions.get(0);
                declarations.append(qualifiers(q)).append(base).append(' ').append(name);
                if (!dimensions.isEmpty()) declarations.append('[').append(count).append(']');
                declarations.append(";\n");
                if ("gl_FragDepth".equals(name)) {
                    builtins.put(name, "");
                    transfer(base, prefix + name, name);
                } else {
                    for (int i = 0; i < count; i++) {
                        String value = dimensions.isEmpty() ? name : name + "[" + i + "]";
                        transfer(base, value, value);
                    }
                }
            }
        }
        if (!index.occurrences("gl_FragDepth").isEmpty() && !builtins.containsKey("gl_FragDepth")) {
            builtins.put("gl_FragDepth", "float");
            transfer("float", prefix + "gl_FragDepth", "gl_FragDepth");
        }
        if (!index.occurrences("gl_FragColor").isEmpty()) {
            builtins.put("gl_FragColor", "vec4");
            legacyColor(0, prefix + "gl_FragColor");
        }
        if (!index.occurrences("gl_FragData").isEmpty()) {
            var locations = new TreeSet<Integer>();
            for (var ref : GlslAstHelpers.collectAll(index.root(), GLSLParser.Postfix_expressionContext.class)) {
                if (ref.LEFT_BRACKET() == null || !"gl_FragData".equals(ref.postfix_expression().getText())) continue;
                Integer location = constants.value(ref.integer_expression());
                if (location == null || location < 0) throw unavailable(ref.getText());
                locations.add(location);
            }
            if (locations.isEmpty()) throw unavailable("unindexed gl_FragData");
            builtins.put("gl_FragData", "vec4[" + (locations.last() + 1) + "]");
            for (int location : locations) legacyColor(location, prefix + "gl_FragData[" + location + "]");
        }
    }

    private static IllegalArgumentException unavailable(String name) {
        return new IllegalArgumentException("Composite fragment results cannot reproduce " + name + " in compute");
    }

    private void legacyColor(int location, String expression) {
        String name = prefix + "color" + location;
        declarations.append("layout(location=").append(location).append(") out vec4 ").append(name).append(";\n");
        transfer("vec4", expression, name);
    }

    private String qualifiers(GLSLParser.Type_qualifierContext q) {
        var out = new StringBuilder();
        for (var part : q.single_type_qualifier()) {
            if (part.layout_qualifier() == null) {
                out.append(part.getText()).append(' ');
                continue;
            }
            out.append("layout(");
            for (var id : part.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                out.append(id.getStart().getText());
                if (id.constant_expression() != null) {
                    Integer value = constants.value(id.constant_expression());
                    if (value == null) throw unavailable(id.getText());
                    out.append('=').append(value);
                }
                out.append(',');
            }
            out.setCharAt(out.length() - 1, ')');
            out.append(' ');
        }
        return out.toString();
    }

    private void transfer(String type, String source, String destination) {
        String base = switch (type) {
            case "vec2", "vec3", "vec4", "float" -> "float";
            case "ivec2", "ivec3", "ivec4", "int" -> "int";
            case "uvec2", "uvec3", "uvec4", "uint" -> "uint";
            default -> throw unavailable("output type " + type);
        };
        int count = base.equals(type) ? 1 : type.charAt(type.length() - 1) - '0';
        for (int i = 0; i < count; i++) {
            String suffix = count == 1 ? "" : "." + "xyzw".charAt(i);
            String slot = prefix + "pixels_data[" + prefix + "offset + " + words++ + "u]";
            stores.append(slot).append(" = ").append(base.equals("float") ? "floatBitsToUint(" : "uint(").append(source).append(suffix).append(");\n");
            loads.append(destination).append(suffix).append(" = ").append(base.equals("float") ? "uintBitsToFloat" : base).append('(').append(slot).append(");\n");
        }
    }

    void renameBuiltins(Transformer transformer) {
        gradients.rewrite();
        gradients.declarations().lines().forEach(transformer::injectVariable);
        builtins.forEach((name, type) -> {
            transformer.rename(name, prefix + name);
            if (!type.isEmpty()) transformer.injectVariable(type + " " + prefix + name + ";");
        });
    }

    void discardFlag(String flag) {
        discarded = flag;
    }

    int words() {
        return words;
    }

    void vertexArray(String type, String name) {
        vertices.append(type).append(' ').append(name).append("[4];\n");
        // std430 arrays use a column's base alignment as its stride, including vec3 padding.
        int matrix = type.indexOf("mat");
        int columns = matrix < 0 ? 1 : type.charAt(matrix + 3) - '0';
        int rows = matrix < 0 && !type.contains("vec") ? 1 : type.charAt(type.length() - 1) - '0';
        int stride = (rows == 3 ? 4 : rows) * (type.startsWith("d") ? 2 : 1);
        vertexWords = (vertexWords + stride - 1) / stride * stride + 4 * columns * stride;
    }

    int vertexWords() {
        return vertexWords;
    }

    String buffer(boolean raster) {
        String access = raster ? "readonly " : vertexWords == 0 ? "writeonly " : "";
        return "layout(std430, binding=" + VG_FRAGMENT_SSBO_BINDING + ") " + access + "buffer " + prefix
            + "Buffer {\n" + vertices + "uint @pixels_x, @pixels_y, @pixels_width;\nuint @pixels_data[];\n};\n".replace("@", prefix);
    }

    String raster() {
        return "#version 460 core\n" + declarations + buffer(true) + """
            void main() {
                uvec2 @pos = uvec2(gl_FragCoord.xy) - uvec2(@pixels_x, @pixels_y);
                if (@pos.x >= @pixels_width) discard;
                uint @offset = (@pos.y * @pixels_width + @pos.x) * %du;
                if (@offset >= uint(@pixels_data.length()) || @pixels_data[@offset] == 0u) discard;
            """.formatted(words).replace("@", prefix) + loads + "}\n";
    }

    void writeViewport(StringBuilder out) {
        out.append("""
            uvec2 @start = uvec2(max(_vg_viewport_origin, ivec2(0)));
            uint @width = uint(_vg_viewport_end.x) - @start.x;
            if (all(equal(gl_GlobalInvocationID.xy, uvec2(0)))) {
                @pixels_x = @start.x;
                @pixels_y = @start.y;
                @pixels_width = @width;
            }
            """.replace("@", prefix));
    }

    void beginPixel(StringBuilder out) {
        gradients.begin(out);
        out.append("""
            uint @offset = (gl_GlobalInvocationID.y * @width + gl_GlobalInvocationID.x) * %du;
            @pixels_data[@offset] = 0u;
            """.formatted(words).replace("@", prefix));
    }

    void interpolate(StringBuilder out, String quad, List<CompositeVaryings.Link> links) {
        gradients.interpolate(out, quad, links);
    }

    void store(StringBuilder out) {
        gradients.verify();
        if (discarded != null) out.append("if (").append(discarded).append(") return;\n");
        out.append(stores).append("@pixels_data[@offset] = 1u;\n".replace("@", prefix));
    }
}
