package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.antlr.v4.runtime.CommonToken;
import org.antlr.v4.runtime.tree.ParseTree;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.List;
import java.util.Map;

import static com.gtnewhorizons.angelica.glsm.shader.ShaderIndex.hasStorageQualifier;
import static net.coderbot.iris.pipeline.transform.RwImageStoreExtractor.VG_FRAGMENT_SSBO_BINDING;

/** Interpolates the strip at covered pixels. Stateful vertices must execute once before any fragment. */
final class CompositeVaryings {
    record Link(String name, CompositeInterface.Slot input, String output) {}

    private final String prefix;
    private final Transformer vertex;
    private final List<Link> links = new ObjectArrayList<>();
    private final StringBuilder inputs = new StringBuilder();
    private boolean flat;
    private final boolean captured;

    static CompositeVaryings link(ShaderIndex fragment, ShaderIndex vs, ImageArguments images, boolean capture) {
        String prefix = "_vg_quad_";
        while (vs.source().contains(prefix) || fragment.source().contains(prefix)) prefix += "_";
        return new CompositeVaryings(vs, fragment, images, prefix, capture);
    }

    private CompositeVaryings(ShaderIndex vs, ShaderIndex fragment, ImageArguments images, String prefix, boolean capture) {
        this.prefix = prefix;
        captured = capture;
        var fs = new CompositeInterface(fragment, false);
        var outputs = new CompositeInterface(vs, true);
        for (var input : fs.slots) {
            var output = outputs.producer(input);
            links.add(new Link(prefix + "value" + links.size(), input, prefix + "vs_" + output.expression()));
            if ("flat".equals(input.interpolation())) flat = true;
        }
        var names = new Object2ObjectOpenHashMap<String, String>();
        for (String name : outputs.privateNames) names.put(name, prefix + "vs_" + name);
        names.put("gl_Position", prefix + "position");
        names.put("gl_VertexID", prefix + "id");
        names.put("gl_VertexIndex", prefix + "id");
        names.put("gl_InstanceID", "0");
        names.put("gl_InstanceIndex", "0");
        names.put("gl_Vertex", prefix + "corner");
        names.put("gl_MultiTexCoord0", prefix + "corner");
        names.put("gl_PointSize", prefix + "pointSize");
        names.put("gl_ClipDistance", prefix + "clip");
        for (var attribute : outputs.attributes.entrySet()) {
            String type = attribute.getValue();
            String value = prefix + "corner" + ("float".equals(type) ? ".x" : "");
            inputs.append(names.get(attribute.getKey())).append(" = ").append(type).append('(').append(value).append(");\n");
        }
        for (var external : vs.root().external_declaration()) {
            var d = external.declaration();
            if (d == null) continue;
            if (d.struct_declaration_list() != null) {
                String block = d.IDENTIFIER(0).getText();
                if (!outputs.blocks.containsKey(block)) continue;
                if (capture && outputs.usesBinding(d, VG_FRAGMENT_SSBO_BINDING)) {
                    throw new IllegalArgumentException("Composite output replay reserves SSBO binding " + VG_FRAGMENT_SSBO_BINDING);
                }
                var shared = fs.blocks.get(block);
                if (shared == null) continue;
                if (d.IDENTIFIER().size() != shared.IDENTIFIER().size()) {
                    throw new IllegalArgumentException("Composite interface block instances disagree for " + block);
                }
                if (d.IDENTIFIER().size() > 1 && !d.IDENTIFIER(1).getText().equals(shared.IDENTIFIER(1).getText())) {
                    String instance = prefix + "block_" + block;
                    renameInstance(vs, d, instance);
                    renameInstance(fragment, shared, instance);
                }
                // A buffer read in one stage may be written in the other.
                shared.type_qualifier().children.removeIf(q -> ("readonly".equals(q.getText()) || "writeonly".equals(q.getText()))
                    && !hasStorageQualifier(d.type_qualifier(), q.getText()));
                external.children.clear();
            } else if (d.init_declarator_list() != null) {
                var list = d.init_declarator_list();
                for (var variable : ShaderIndex.declarators(list)) {
                    if (variable.IDENTIFIER() == null) continue;
                    String name = variable.IDENTIFIER().getText();
                    if (!outputs.uniforms.containsKey(name)) continue;
                    if (!images.written.contains(name) && (!fs.uniforms.containsKey(name) || images.unused.contains(name))) continue;
                    if (fs.uniforms.containsKey(name) && !outputs.uniforms.get(name).equals(fs.uniforms.get(name))) {
                        throw new IllegalArgumentException("Incompatible composite uniform " + name);
                    }
                    if (!capture && images.written.contains(name) && vs.occurrences(name).size() > 1) images.nonWriteonly.add(name);
                    GlslAstHelpers.removeGlobalDeclarator(external, list, variable);
                }
            }
        }
        rename(vs.root(), names, outputs);
        vertex = new Transformer(vs.root());
    }

    // Either stage may shadow the other stage's instance name in a local scope.
    private static void renameInstance(ShaderIndex index, GLSLParser.DeclarationContext block, String target) {
        var instance = (CommonToken) block.IDENTIFIER(1).getSymbol();
        String name = instance.getText();
        for (var use : GlslAstHelpers.collectAll(index.root(), GLSLParser.Variable_identifierContext.class)) {
            if (name.equals(use.getText()) && !(use.getParent() instanceof GLSLParser.Field_selectionContext)
                && ShaderIndex.variableAt(use, name) == null) ((CommonToken) use.getStart()).setText(target);
        }
        instance.setText(target);
    }

    // Struct fields and vector swizzles do not share the namespace of global variables.
    private static void rename(ParseTree node, Map<String, String> names, CompositeInterface outputs) {
        if (node instanceof GLSLParser.Field_selectionContext) return;
        if (node instanceof GLSLParser.Layout_qualifier_idContext layout) {
            if (layout.constant_expression() != null) rename(layout.constant_expression(), names, outputs);
            return;
        }
        if (node instanceof TerminalNode terminal && terminal.getSymbol() instanceof CommonToken token
            && token.getType() == GLSLLexer.IDENTIFIER) {
            String name = token.getText();
            String target = names.get(name);
            if (target != null && (!(terminal.getParent() instanceof GLSLParser.Struct_declaratorContext member)
                || outputs.anonymousMembers.contains(member))) token.setText(target);
            return;
        }
        for (int i = 0; i < node.getChildCount(); i++) rename(node.getChild(i), names, outputs);
    }

    Transformer vertex() {
        return vertex;
    }

    String captureOnce(FragmentResults fragment) {
        fragment.vertexArray("vec4", prefix + "positions");
        for (var link : links) fragment.vertexArray(link.input.type(), link.name);
        return "#version 460 core\n" + fragment.buffer(true)
            + "void main() { gl_Position = " + prefix + "positions[gl_VertexID]; }\n";
    }

    void emit(StringBuilder out) {
        if (flat) out.append("uniform int _vg_first_provoking;\n");
        out.append("""
            int @id;
            vec4 @corner, @position;
            float @pointSize, @clip[8];
            """.replace("@", prefix));
        if (captured) {
            out.append("uniform int _vg_capture_vertices;\n");
        } else {
            out.append("shared vec4 ").append(prefix).append("positions[4];\n");
            for (var link : links) out.append("shared ").append(link.input.type()).append(' ').append(link.name).append("[4];\n");
        }
        vertex.mutateTree(tree -> {
            for (var external : tree.external_declaration()) {
                var function = external.function_definition();
                if (function == null) continue;
                var token = function.function_prototype().IDENTIFIER().getSymbol();
                if ("_vg_body".equals(token.getText())) ((CommonToken) token).setText(prefix + "invoke");
            }
            out.append(GlslTransformUtils.getFormattedShader(tree, "")).append('\n');
        });
        // Solving in homogeneous space gives screen barycentrics divided by each vertex's clip w.
        out.append("""
            bool @coverage(ivec3 tri, vec3 pixel, out vec3 linearWeights, out vec3 smoothWeights, out vec2 depth, bool clip) {
                vec4 a = @positions[tri.x], b = @positions[tri.y], c = @positions[tri.z];
                vec3 bc = cross(b.xyw, c.xyw);
                float area = dot(a.xyw, bc);
                if (area == 0.0) return false;
                vec3 weights = vec3(dot(pixel, bc), dot(pixel, cross(c.xyw, a.xyw)), dot(pixel, cross(a.xyw, b.xyw))) / area;
                float reciprocal = dot(weights, vec3(1.0));
                float z = dot(weights, vec3(a.z, b.z, c.z));
                if (clip && (any(lessThan(weights, vec3(0.0))) || reciprocal <= 0.0 || abs(z) > 1.0)) return false;
                linearWeights = weights * vec3(a.w, b.w, c.w);
                smoothWeights = weights / reciprocal;
                depth = vec2(z * 0.5 + 0.5, reciprocal);
                return true;
            }
            """.replace("@", prefix));
    }

    void capture(StringBuilder out) {
        if (captured) out.append("if (_vg_capture_vertices != 0) {\n");
        out.append("""
            @id = int(gl_LocalInvocationIndex);
            if (@id < 4) {
                @corner = vec4(1 - (@id & 1), 1 - (@id >> 1), 0, 1);
            """.replace("@", prefix)).append(inputs);
        out.append(prefix).append("invoke();\n");
        out.append("@positions[@id] = @position;\n".replace("@", prefix));
        for (var link : links) out.append(link.name).append('[').append(prefix).append("id] = ").append(link.output).append(";\n");
        // Edge workgroups must rendezvous before any invocation returns for viewport clipping.
        out.append(captured ? "}\nreturn;\n}\n" : "}\nbarrier();\n");
    }

    void interpolate(StringBuilder out, FragmentGradients gradients) {
        out.append("""
            vec3 @pixel = vec3((vec2(px) * 2.0 + 1.0 - vec2(_vg_target_size)) / vec2(_vg_target_size), 1.0);
            vec3 @affine, @smooth;
            ivec3 @tri = ivec3(0, 1, 2);
            if (!@coverage(@tri, @pixel, @affine, @smooth, _vg_gl_fragcoord_raw.zw, true)) {
                @tri = ivec3(2, 1, 3);
                if (!@coverage(@tri, @pixel, @affine, @smooth, _vg_gl_fragcoord_raw.zw, true)) return;
            }
            """.replace("@", prefix));
        if (flat) out.append("int @provoking = @tri.z - (_vg_first_provoking != 0 ? 2 : 0);\n".replace("@", prefix));
        for (var link : links) {
            out.append(link.input.expression()).append(" = ");
            if ("flat".equals(link.input.interpolation())) {
                out.append(link.name).append('[').append(prefix).append("provoking]");
            } else {
                String weight = "noperspective".equals(link.input.interpolation()) ? "affine" : "smooth";
                for (String axis : List.of("x", "y", "z")) {
                    if (!"x".equals(axis)) out.append(" + ");
                    out.append(link.name).append('[').append(prefix).append("tri.").append(axis).append("] * ")
                        .append(prefix).append(weight).append('.').append(axis);
                }
            }
            out.append(";\n");
        }
        if (gradients != null) gradients.interpolate(out, prefix, links);
    }
}
