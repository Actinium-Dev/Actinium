package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import org.lwjgl.util.shaderc.Shaderc;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryInterface.Variable;
import static com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.*;

/** Generates per-invocation strip assembly and the final vertex fetch from the same record layout. */
final class GeometrySources {
    private static final Pattern VERSION = Pattern.compile("(?m)^[ \\t]*#\\s*version[^\\r\\n]*");
    private static final Pattern EXTENSION = Pattern.compile("(?m)^[ \\t]*#\\s*extension[^\\r\\n]*");
    private final String p;
    private final GeometryInterface gs;
    private final Bindings bindings;
    private final boolean tessellated;
    private final boolean vertexOnly;
    private final int arity;
    private final int slots;
    private final List<Variable> consumers = new ArrayList<>();
    private final List<Variable> results = new ArrayList<>();
    private final Map<String, GeometryType> inBuiltins = new LinkedHashMap<>();
    private final Map<String, GeometryType> outBuiltins = new LinkedHashMap<>();
    private final RecordLayout in;
    private final RecordLayout out;
    private final String fragment;
    private String primitiveId;
    private String rasterPrimitiveCount;
    private String rasterPrimitiveOffset;

    static Plan compile(String vs, String gs, String fs, Bindings bindings, Boolean firstProvoking) {
        String prefix = "sdlGeometry";
        while (gs.contains(prefix) || vs.contains(prefix)) prefix += "_";
        var code = new GeometrySources(new GeometryInterface(vs, false, prefix), new GeometryInterface(gs, true, prefix),
            fs, bindings, prefix, null);
        return code.plan(firstProvoking);
    }

    private Plan plan(Boolean firstProvoking) {
        return new Plan(compute(firstProvoking), vertex(), gs.inputTopology, gs.outputTopology,
            gs.invocations, gs.maxVertices, slots, in, out, primitiveId,
            firstProvoking == null ? p + "FirstProvoking" : null, p + "PrimitiveBase",
            p + "InstanceBase", p + "PrimitiveCount", p + "PrimitiveOffset", fragment);
    }

    static Plan vertexOnly(String vertexSource, String fragmentSource, Bindings bindings) {
        String prefix = "sdlVertexResult";
        while (vertexSource.contains(prefix) || fragmentSource.contains(prefix)) prefix += "_";
        var vertex = new GeometryInterface(vertexSource, Shaderc.shaderc_vertex_shader, prefix, true);
        var code = new GeometrySources(vertex, vertex, fragmentSource, bindings, prefix, null);
        return new Plan(null, code.vertex(), null, null, 1, 0, 0, code.out, code.out, null,
            null, null, null, code.rasterPrimitiveCount, code.rasterPrimitiveOffset, code.fragment);
    }

    static Plan tessellated(GeometryInterface evaluation, Topology topology, String geometrySource,
                            String fragmentSource, Bindings bindings) {
        String prefix = evaluation.prefix;
        if (geometrySource == null) {
            var code = new GeometrySources(evaluation, evaluation, fragmentSource, bindings, prefix, topology);
            return new Plan(null, code.vertex(), topology, topology, 1, code.arity, code.slots,
                null, code.out, code.primitiveId, null, null, null, null, null, code.fragment);
        }
        var geometry = new GeometryInterface(geometrySource, true, prefix);
        if (geometry.inputTopology != topology)
            throw new IllegalArgumentException("TES output " + topology + " conflicts with GS input " + geometry.inputTopology);
        return new GeometrySources(evaluation, geometry, fragmentSource, bindings, prefix, null).plan(null);
    }

    private GeometrySources(GeometryInterface producer, GeometryInterface gs, String fragmentSource, Bindings bindings,
                            String prefix, Topology direct) {
        this.p = prefix;
        this.bindings = bindings;
        this.gs = gs;
        tessellated = producer.evaluation;
        vertexOnly = producer == gs && !gs.evaluation;
        arity = vertexOnly ? 0 : (direct == null ? gs.outputTopology : direct).vertices();
        slots = direct == null ? Math.multiplyExact(arity, Math.max(0, gs.maxVertices - arity + 1)) : arity;
        in = direct == null && !vertexOnly ? linkInputs(producer) : null;
        gs.outputBuiltins.putIfAbsent("gl_Position", 0);
        if (!vertexOnly) results.add(builtin("$valid", "$valid", GeometryType.of("uint", List.of()), false));
        for (var entry : gs.outputBuiltins.entrySet()) {
            String name = entry.getKey();
            var type = builtinType(name, entry.getValue());
            outBuiltins.put(name, type);
            boolean flat = type.name().equals("int");
            results.add(builtin(name, name, type, flat));
            if (name.equals("gl_PrimitiveID")) primitiveId = renamed(name);
        }
        var fs = fragmentSource == null ? null : new GeometryInterface(fragmentSource, Shaderc.shaderc_fragment_shader, p);
        if (fs != null) fs.validateBlockArrays(gs);
        if (vertexOnly && fs != null && !fs.index.occurrences("gl_PrimitiveID").isEmpty()) {
            // Native raster draws restart the ID at each page and concatenate any batched instances.
            rasterPrimitiveCount = p + "PrimitiveCount";
            rasterPrimitiveOffset = p + "PrimitiveOffset";
            int start = fs.index.root().external_declaration(0).getStart().getStartIndex();
            fs.edits.add(new Edit(start, start - 1, "uniform int " + rasterPrimitiveCount
                + ", " + rasterPrimitiveOffset + ";\n"));
            String id = "((gl_PrimitiveID + " + rasterPrimitiveOffset + ") % " + rasterPrimitiveCount + ")";
            for (var token : fs.index.occurrences("gl_PrimitiveID"))
                fs.edits.add(new Edit(token.getStartIndex(), token.getStopIndex(), id));
        }
        fragment = fs == null || fs.edits.isEmpty() ? fragmentSource : GlslVulkanPreprocess.applyEdits(fs.index.source(), fs.edits);
        if (gs.evaluation && fs != null && !fs.index.occurrences("gl_PrimitiveID").isEmpty()) {
            primitiveId = renamed("gl_PrimitiveID");
            results.add(builtin("gl_PrimitiveID", "gl_PrimitiveID", builtinType("gl_PrimitiveID", 0), true));
        }
        for (var output : gs.outputs) {
            if (fs == null || fs.flatAtRaster(output) == output.flat()) results.add(output);
            else results.add(new Variable(output.key(), output.expression(), output.type(), output.location(),
                output.component(), !output.flat(), output.patch(), output.blockDimensions()));
        }
        out = RecordLayout.of(results);
    }

    private RecordLayout linkInputs(GeometryInterface producer) {
        gs.validateBlockArrays(producer);
        var producers = new ArrayList<Variable>();
        gs.inputBuiltins.putIfAbsent("gl_Position", 0);
        for (var entry : gs.inputBuiltins.entrySet()) {
            String name = entry.getKey();
            int length = entry.getValue();
            if (name.endsWith("Distance")) length = Math.max(length, producer.outputBuiltins.getOrDefault(name, -1));
            var type = builtinType(name, length);
            inBuiltins.put(name, type);
            producers.add(builtin(name, name, type, false));
            consumers.add(builtin(name, p + "in[$]." + renamed(name), type, false));
            if (producer.evaluation) producer.outputBuiltins.merge(name, length, Math::max);
        }
        for (var variable : gs.inputs) {
            if (!gs.reads(variable)) continue;
            producers.add(producer.producer(variable));
            consumers.add(variable);
        }
        // Every corner of a tessellated primitive belongs to the same original patch.
        if (producer.evaluation && !gs.index.occurrences("gl_PrimitiveIDIn").isEmpty()) {
            var id = builtinType("gl_PrimitiveID", 0);
            producers.add(builtin("gl_PrimitiveID", "gl_PrimitiveID", id, true));
            consumers.add(builtin("gl_PrimitiveIDIn", p + "PrimitiveIDIn", id, true));
        }
        return RecordLayout.of(producers);
    }

    private static Variable builtin(String key, String expression, GeometryType type, boolean flat) {
        return new Variable(key, expression, type, -1, 0, flat);
    }

    static GeometryType builtinType(String name, int length) {
        return switch (name) {
            case "gl_Position" -> GeometryType.of("vec4", List.of());
            case "gl_PointSize" -> GeometryType.of("float", List.of());
            case "gl_ClipDistance", "gl_CullDistance" -> GeometryType.of("float", List.of(length));
            case "gl_PrimitiveID", "gl_Layer", "gl_ViewportIndex" -> GeometryType.of("int", List.of());
            default -> throw new IllegalArgumentException("Unsupported shader built-in " + name);
        };
    }

    private String renamed(String name) { return p + name.substring(3); }

    private String buffer(int set, int binding, String access, String type, String name) {
        return "layout(std430,column_major,set=" + set + ",binding=" + binding + ") " + access + " buffer " + p + name
            + "Block { " + type + " " + p + name + "[]; };\n";
    }

    private String compute(Boolean first) {
        var header = new StringBuilder("\nlayout(local_size_x=1, local_size_y=1, local_size_z=1) in;\n");
        if (first == null) header.append("uniform int ").append(p).append("FirstProvoking;\n");
        header.append("uniform uint ").append(p).append("PrimitiveBase, ").append(p).append("InstanceBase, ")
            .append(p).append("PrimitiveCount, ").append(p).append("PrimitiveOffset;\n");
        header.append("struct ").append(p).append("PerVertex {\n");
        inBuiltins.forEach((name, type) -> header.append(type.name()).append(' ').append(renamed(name))
            .append(GeometryType.suffix(type.dimensions())).append(";\n"));
        header.append("} ").append(p).append("in[").append(gs.inputTopology.vertices()).append("];\n");
        outBuiltins.forEach((name, type) -> header.append(type.name()).append(' ').append(renamed(name))
            .append(GeometryType.suffix(type.dimensions())).append(";\n"));
        header.append("int ").append(p).append("PrimitiveIDIn, ").append(p).append("InvocationID;\n")
            .append("void ").append(p).append("Emit();\nvoid ").append(p).append("End();\n");

        for (String name : inBuiltins.keySet()) rename(name, renamed(name));
        for (String name : outBuiltins.keySet()) {
            if (!inBuiltins.containsKey(name)) rename(name, renamed(name));
        }
        rename("gl_in", p + "in");
        rename("gl_PrimitiveIDIn", p + "PrimitiveIDIn");
        rename("gl_InvocationID", p + "InvocationID");
        rename("EmitVertex", p + "Emit");
        rename("EndPrimitive", p + "End");
        streamCalls("EmitStreamVertex", "Emit");
        streamCalls("EndStreamPrimitive", "End");
        var externals = gs.index.root().external_declaration();
        boolean main = false;
        for (var ext : externals) {
            var func = ext.function_definition();
            if (func != null && func.function_prototype().IDENTIFIER().getText().equals("main")) {
                var token = func.function_prototype().IDENTIFIER().getSymbol();
                gs.edits.add(new Edit(token.getStartIndex(), token.getStopIndex(), p + "Main"));
                main = true;
            }
        }
        if (!main) throw new IllegalArgumentException("Missing GS main function");
        int start = externals.getFirst().getStart().getStartIndex();
        gs.edits.add(new Edit(start, start - 1, header.toString()));
        var body = GlslVulkanPreprocess.applyEdits(gs.index.source(), gs.edits);
        String versioned = VERSION.matcher(body).replaceFirst("#version 460 core");
        return versioned + "\n" + in.declaration(p + "Input") + out.declaration(p + "Output")
            + buffer(bindings.inputSet(), bindings.inputBinding(), "readonly", p + "Input", "Inputs")
            + buffer(bindings.indexSet(), bindings.indexBinding(), "readonly", "uint", "Indices")
            + buffer(bindings.outputSet(), bindings.outputBinding(), "writeonly", p + "Output", "Outputs")
            + assembly(first) + wrapper();
    }

    private void rename(String name, String replacement) {
        for (var token : gs.index.occurrences(name))
            gs.edits.add(new Edit(token.getStartIndex(), token.getStopIndex(), replacement));
    }

    private void streamCalls(String name, String target) {
        for (GLSLParser.Postfix_expressionContext call : gs.index.callsTo(name)) {
            var args = call.function_call_parameters();
            if (args == null || !args.getText().matches("0[uU]?"))
                throw new IllegalArgumentException(name + " requires transform feedback for streams other than zero");
            gs.edits.add(GeometryInterface.edit(call, p + target + "()"));
        }
    }

    private String assembly(Boolean first) {
        var text = new StringBuilder("""
            uint @base, @written;
            int @strip, @emits;
            @Output @older, @previous;
            void @End() { @strip = 0; }
            void @Store(@Output vertex, @Output provoking) {
            """);
        for (int i = 1; i < results.size(); i++) {
            if (results.get(i).flat()) {
                String field = out.fields().get(i).name();
                text.append("    vertex.").append(field).append(" = provoking.").append(field).append(";\n");
            }
        }
        text.append("""
                @Outputs[@base + @written++] = vertex;
            }
            void @Emit() {
            """).append("    if (@emits >= ").append(gs.maxVertices).append(") return;\n")
            .append("    ++@emits;\n    @Output @current;\n    @current.f0 = 1u;\n");
        for (int i = 1; i < results.size(); i++) {
            var result = results.get(i);
            String expr = outBuiltins.containsKey(result.key()) ? renamed(result.key()) : result.expression();
            var field = out.fields().get(i);
            field.store(text.append("    "), "@current." + field.name(), expr);
        }
        switch (arity) {
            case 1 -> text.append("    @Store(@current, @current);\n");
            case 2 -> text.append("""
                    if (@strip >= 1) {
                        @Output provoking = PROVOKING;
                        @Store(@previous, provoking);
                        @Store(@current, provoking);
                    }
                    @previous = @current;
                """.replace("PROVOKING", provoking(first, "@previous")));
            case 3 -> text.append("""
                    if (@strip >= 2) {
                        @Output provoking = PROVOKING;
                        if ((@strip & 1) == 0) {
                            @Store(@older, provoking);
                            @Store(@previous, provoking);
                        } else {
                            @Store(@previous, provoking);
                            @Store(@older, provoking);
                        }
                        @Store(@current, provoking);
                    }
                    @older = @previous;
                    @previous = @current;
                """.replace("PROVOKING", provoking(first, "@older")));
            default -> throw new IllegalStateException("Invalid GS output arity " + arity);
        }
        return text.append("    ++@strip;\n}\n").toString().replace("@", p);
    }

    private static String provoking(Boolean fixed, String first) {
        if (fixed == null) return "@FirstProvoking != 0 ? " + first + " : @current";
        return fixed ? first : "@current";
    }

    private String wrapper() {
        int corners = gs.inputTopology.vertices();
        var text = new StringBuilder("""
            void main() {
                uint @id = @PrimitiveBase + gl_WorkGroupID.x;
                uint @primitive = (@InstanceBase + gl_WorkGroupID.y) * @PrimitiveCount + @id;
                @PrimitiveIDIn = int(@PrimitiveOffset + @id);
                @InvocationID = int(gl_WorkGroupID.z);
            """).append("    @base = (@primitive * ").append(gs.invocations).append("u + gl_WorkGroupID.z) * ")
            .append(slots).append("u;\n    @written = 0u; @strip = 0; @emits = 0;\n")
            .append("    for (uint @corner = 0u; @corner < ").append(corners).append("u; ++@corner) {\n")
            .append("        @Input @record = @Inputs[@Indices[")
            .append(tessellated ? "(@primitive + @PrimitiveOffset)" : "@primitive").append(" * ").append(corners).append("u + @corner]];\n");
        for (int i = 0; i < consumers.size(); i++) {
            var field = in.fields().get(i);
            field.load(text.append("        "), consumers.get(i).expression().replace("$", "@corner"), "@record." + field.name());
        }
        text.append("    }\n    @Main();\n    for (uint i = @written; i < ").append(slots)
            .append("u; ++i) @Outputs[@base + i].f0 = 0u;\n}\n");
        return text.toString().replace("@", p);
    }

    private String vertex() {
        var text = new StringBuilder("#version 460 core\n");
        var extensions = EXTENSION.matcher(gs.index.source());
        while (extensions.find()) text.append(extensions.group()).append('\n');
        if (outBuiltins.containsKey("gl_Layer") || outBuiltins.containsKey("gl_ViewportIndex"))
            text.append("#extension GL_ARB_shader_viewport_layer_array : require\n");
        if (outBuiltins.containsKey("gl_ClipDistance") || outBuiltins.containsKey("gl_CullDistance")) {
            text.append("out gl_PerVertex { vec4 gl_Position; float gl_PointSize;\n");
            outBuiltins.forEach((name, type) -> {
                if (name.endsWith("Distance")) text.append("float ").append(name)
                    .append(GeometryType.suffix(type.dimensions())).append(";\n");
            });
            text.append("};\n");
        }
        gs.declareOutputStructures(text);
        text.append(out.declaration(p + "Output"))
            .append(buffer(bindings.vertexSet(), bindings.vertexBinding(), "readonly", p + "Output", "Outputs"))
            .append(gs.vertexDeclarations);
        if (primitiveId != null) text.append("flat out int ").append(primitiveId).append(";\n");
        text.append("void main() {\n    uint " + p + "Slot = uint(gl_VertexIndex);\n");
        if (!vertexOnly) text.append("    if (").append(p)
            .append("Outputs[" + p + "Slot].f0 == 0u) {\n        gl_Position = vec4(2.0, 0.0, 0.0, 1.0);\n    } else {\n");
        for (int i = vertexOnly ? 0 : 1; i < results.size(); i++) {
            var result = results.get(i);
            String target = result.key().equals("gl_PrimitiveID") ? primitiveId : result.expression();
            var field = out.fields().get(i);
            field.loadRaster(text.append("        "), target, p + "Outputs[" + p + "Slot]." + field.name());
        }
        if (!vertexOnly) text.append("    }\n");
        return text.append("}\n").toString().replace("@", p);
    }
}
