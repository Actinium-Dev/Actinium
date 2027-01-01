package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.ShaderType;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** SDL exposes whole storage buffers. The format and logical length follow the texture at draw time. */
public final class BufferSamplers {
    public static final String PREFIX = "actinium_tbo_";
    public static final int FIRST_BINDING = 32;
    private static final Pattern BINDING = Pattern.compile("\\bbinding\\s*=\\s*([0-9]+)");

    private BufferSamplers() {}

    static void collectEdits(ShaderIndex index, List<TextureDeclarations.Declaration> declarations,
                             Set<String> stripped, ShaderType stage, List<Edit> edits) {
        Set<String> names = new HashSet<>();
        int slot = FIRST_BINDING;
        for (var declaration : declarations) {
            String type = declaration.type().getText();
            if (!type.endsWith("samplerBuffer") || stripped.containsAll(declaration.names())) continue;
            StringBuilder replacement = new StringBuilder();
            var binding = BINDING.matcher(index.source().substring(declaration.start(), declaration.stop()));
            int unit = binding.find() ? Integer.parseInt(binding.group(1)) : 0;
            for (var variable : declaration.declarators()) {
                String name = variable.IDENTIFIER().getText();
                names.add(name);
                String id = PREFIX + stage.name() + "_" + slot + "_" + unit + "_" + name;
                replacement.append(block(type, name, id, slot++));
            }
            edits.add(new Edit(declaration.start(), declaration.stop(), replacement.toString()));
        }
        if (names.isEmpty()) return;
        for (String function : List.of("texelFetch", "textureSize")) {
            for (var call : index.callsTo(function)) {
                var args = call.function_call_parameters();
                if (args == null || args.assignment_expression().isEmpty()) continue;
                String name = args.assignment_expression(0).getText();
                if (!names.contains(name)) continue;
                if (function.equals("textureSize")) {
                    edits.add(new Edit(call.getStart().getStartIndex(), call.getStop().getStopIndex(), PREFIX + "size_" + name + "()"));
                } else if (args.assignment_expression().size() == 2) {
                    edits.add(new Edit(call.getStart().getStartIndex(), args.assignment_expression(1).getStart().getStartIndex() - 1,
                        PREFIX + "fetch_" + name + "("));
                }
            }
        }
    }

    private static String block(String type, String name, String id, int slot) {
        String vector = switch (type) {
            case "usamplerBuffer" -> "uvec4";
            case "isamplerBuffer" -> "ivec4";
            default -> "vec4";
        };
        String decode = switch (type) {
            case "usamplerBuffer" -> "bitfieldExtract(word, shift, bits)";
            case "isamplerBuffer" -> "bitfieldExtract(int(word), shift, bits)";
            default -> "bits == 32 ? uintBitsToFloat(word) : (%1$s.w == 1 ? unpackHalf2x16(word)[shift / 16] : float(bitfieldExtract(word, shift, bits)) / float((1u << bits) - 1u))".formatted(id);
        };
        return """
            layout(std430, binding=%1$d) readonly buffer %2$s_block { uint %2$s_data[]; };
            uniform ivec4 %2$s;
            int actinium_tbo_size_%3$s() { return %2$s.x; }
            %4$s actinium_tbo_fetch_%3$s(int i) {
                %4$s result = %4$s(0,0,0,1);
                if (i < 0 || i >= %2$s.x) return result;
                int bits = %2$s.z;
                int perWord = 32 / bits;
                for (int c = 0; c < %2$s.y; c++) {
                    int component = i * %2$s.y + c;
                    uint word = %2$s_data[component / perWord];
                    int shift = (component %% perWord) * bits;
                    result[c] = %5$s;
                }
                return result;
            }
            """.formatted(slot, id, name, vector, decode);
    }
}
