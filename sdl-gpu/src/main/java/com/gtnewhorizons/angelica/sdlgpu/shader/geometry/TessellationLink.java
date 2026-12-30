package com.gtnewhorizons.angelica.sdlgpu.shader.geometry;

import com.gtnewhorizons.angelica.glsm.shader.ConstantInts;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryInterface.Variable;
import com.gtnewhorizons.angelica.sdlgpu.shader.geometry.GeometryShaderCompiler.RecordLayout;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Links per-vertex fields and per-patch fields in separate location namespaces. */
final class TessellationLink {
    final RecordLayout layout;
    final int controlVertices;
    private final Map<String, GeometryType> builtins = new LinkedHashMap<>();
    private final Map<Variable, String> fields = new LinkedHashMap<>();

    TessellationLink(GeometryInterface producer, GeometryInterface consumer) {
        consumer.validateBlockArrays(producer);
        controlVertices = producer.controlVertices;
        var sizes = new LinkedHashMap<>(consumer.inputBuiltins);
        sizes.putIfAbsent("gl_Position", 0);
        producer.outputBuiltins.forEach((name, length) -> {
            if (producer.control || sizes.containsKey(name)) sizes.merge(name, length, Math::max);
        });
        sizes.forEach((name, length) -> {
            var type = GeometrySources.builtinType(name, length);
            builtins.put(name, type);
            fields.put(new Variable(name, name, type, -1, 0, false), "@in[$].@" + name.substring(3));
        });
        if (producer.control) {
            // Control-only structs need not have a definition in the evaluation stage.
            for (var output : producer.outputs) {
                if (output.type().members().isEmpty()) fields.put(output, null);
            }
        }
        for (var input : consumer.inputs) {
            if (!consumer.reads(input)) continue;
            if (input.patch() && !producer.control)
                throw new IllegalArgumentException("Patch input requires a TCS output: " + input.key());
            fields.put(producer.producer(input), input.expression());
        }
        var storage = new ArrayList<Variable>();
        for (var field : fields.keySet()) {
            if (!producer.control || field.patch()) {
                storage.add(field);
            } else {
                storage.add(new Variable(field.key(), field.expression(), field.type().array(List.of(controlVertices)),
                    field.location(), field.component(), field.flat(), false, field.blockDimensions()));
            }
        }
        layout = RecordLayout.of(storage);
    }

    void declareBuiltins(StringBuilder header, boolean output) {
        String name = output ? "@PerVertexOut" : "@PerVertexIn";
        header.append("struct ").append(name).append(" {\n");
        builtins.forEach((key, type) -> header.append("    ").append(type.name()).append(" @")
            .append(key.substring(3)).append(GeometryType.suffix(type.dimensions())).append(";\n"));
        header.append("};\n");
        if (output) header.append("shared ");
        header.append(name).append(output ? " @out[" : " @in[")
            .append(output ? controlVertices : ConstantInts.MAX_PATCH_VERTICES).append("];\n");
    }

    void load(StringBuilder wrapper) {
        var patch = new StringBuilder();
        wrapper.append("    for (int @i = 0; @i < @PatchVerticesIn; ++@i) {\n");
        if (controlVertices == 0) {
            wrapper.append("        uint @slot = @patches.indices[@patchIndex * @patches.patchVertices + uint(@i)];\n");
        }
        int i = 0;
        for (var entry : fields.entrySet()) {
            var field = layout.fields().get(i++);
            if (entry.getValue() == null) continue;
            boolean shared = entry.getKey().patch();
            var text = shared ? patch : wrapper;
            String record = "@inputs[" + (controlVertices == 0 ? "@slot" : "@patchIndex") + "]." + field.name();
            if (controlVertices > 0 && !shared) record += "[@i]";
            field.load(text.append(shared ? "    " : "        "), entry.getValue().replace("$", "@i"), record);
        }
        wrapper.append("    }\n").append(patch);
    }

    void storeControl(StringBuilder wrapper) {
        var patch = new StringBuilder();
        int i = 0;
        for (var field : fields.keySet()) {
            String source = field.expression();
            if (builtins.containsKey(field.key())) source = "@out[$].@" + source.substring(3);
            var text = field.patch() ? patch : wrapper;
            var member = layout.fields().get(i++);
            String record = "@outputs[@patchIndex]." + member.name() + (field.patch() ? "" : "[@InvocationID]");
            member.store(text.append(field.patch() ? "        " : "    "), record, source.replace("$", "@InvocationID"));
        }
        wrapper.append("    if (@InvocationID == 0) {\n").append(patch).append("""
                    for (uint i = 0u; i < 4u; i++) @levels[6u * @patchIndex + i] = @TessLevelOuter[i];
                    for (uint i = 0u; i < 2u; i++) @levels[6u * @patchIndex + 4u + i] = @TessLevelInner[i];
                }
            """);
    }
}
