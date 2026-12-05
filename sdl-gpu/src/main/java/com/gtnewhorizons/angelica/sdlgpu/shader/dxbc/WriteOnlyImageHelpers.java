package com.gtnewhorizons.angelica.sdlgpu.shader.dxbc;

import org.lwjgl.util.spvc.Spv;
import org.lwjgl.util.spvc.Spvc;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Resolves formatless GLSL image parameters to the typed UAVs supplied by reachable calls. */
final class WriteOnlyImageHelpers {
    private static final Pattern REGISTER = Pattern.compile("(?m)^(?:globallycoherent )?(RWTexture\\w+<[^>]+>) \\w+(?:\\[[^\\]]*\\])* : register\\(u(\\d+), space1\\)");
    private static final Pattern HELPER = Pattern.compile("(?m)^([^\\n(]+ (\\w+)\\([^\\n]*\\bwriteonly RWTexture[^\\n]*\\))(\\n\\{[\\s\\S]*?^\\})");
    private static final Pattern PARAMETER = Pattern.compile("\\bwriteonly RWTexture\\w+<[^>]+>");

    private static final class Function {
        final List<Integer> parameters = new ArrayList<>();
        final List<Integer> writeOnly = new ArrayList<>();
        final List<Integer> calls = new ArrayList<>();
        final Set<List<Integer>> visited = new HashSet<>();
        final Set<List<String>> overloads = new LinkedHashSet<>();
    }

    private final Map<Integer, Function> functions = new HashMap<>();
    private final Map<String, Function> helpers = new HashMap<>();
    private final Map<Integer, String> textures = new HashMap<>();
    private final Map<Integer, Integer> globals = new HashMap<>();
    private final int[] origin;
    private final IntBuffer words;

    static void nameFunctions(long compiler, IntBuffer words) {
        int function = 0;
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            switch (words.get(o) & 0xffff) {
                case Spv.SpvOpFunction -> function = words.get(o + 2);
                case Spv.SpvOpFunctionParameter -> {
                    if (isWriteOnlyImage(compiler, words, o))
                        Spvc.spvc_compiler_set_name(compiler, function, "actiniumImageHelper" + function);
                }
            }
        }
    }

    private static boolean isWriteOnlyImage(long compiler, IntBuffer words, int o) {
        return Spvc.spvc_compiler_has_decoration(compiler, words.get(o + 2), Spv.SpvDecorationNonReadable)
            && Spvc.spvc_type_get_basetype(Spvc.spvc_compiler_get_type_handle(compiler, words.get(o + 1))) == Spvc.SPVC_BASETYPE_IMAGE;
    }

    private WriteOnlyImageHelpers(long compiler, IntBuffer words, String source) {
        this.words = words;
        origin = new int[words.get(3)];
        var register = REGISTER.matcher(source);
        while (register.find()) textures.put(Integer.parseInt(register.group(2)), register.group(1));
        Function function = null;
        int entry = 0;
        int id = 0;
        for (int o = 5; o < words.limit(); o += words.get(o) >>> 16) {
            switch (words.get(o) & 0xffff) {
                case Spv.SpvOpEntryPoint -> entry = words.get(o + 2);
                case Spv.SpvOpVariable -> {
                    if (words.get(o + 3) == Spv.SpvStorageClassUniformConstant) {
                        int variable = words.get(o + 2);
                        globals.put(variable, Spvc.spvc_compiler_get_decoration(compiler, variable, Spv.SpvDecorationBinding));
                    }
                }
                case Spv.SpvOpFunction -> {
                    id = words.get(o + 2);
                    function = new Function();
                    functions.put(id, function);
                }
                case Spv.SpvOpFunctionParameter -> {
                    if (isWriteOnlyImage(compiler, words, o)) {
                        helpers.put(Spvc.spvc_compiler_get_name(compiler, id), function);
                        function.writeOnly.add(function.parameters.size());
                    }
                    function.parameters.add(words.get(o + 2));
                }
                case Spv.SpvOpFunctionCall -> function.calls.add(o);
                case Spv.SpvOpAccessChain, Spv.SpvOpInBoundsAccessChain, Spv.SpvOpLoad, Spv.SpvOpCopyObject -> {
                    int base = words.get(o + 3);
                    origin[words.get(o + 2)] = origin[base] == 0 ? base : origin[base];
                }
            }
        }
        visit(functions.get(entry), List.of());
    }

    private void visit(Function function, List<Integer> bindings) {
        if (!function.visited.add(bindings)) return;
        if (!function.writeOnly.isEmpty()) {
            var types = new ArrayList<String>();
            for (int parameter : function.writeOnly) {
                String type = textures.get(bindings.get(parameter));
                if (type == null) throw new IllegalArgumentException("Cannot resolve writable image argument at UAV register " + bindings.get(parameter));
                types.add(type);
            }
            function.overloads.add(types);
        }
        for (int call : function.calls) {
            var actuals = new ArrayList<Integer>();
            int end = call + (words.get(call) >>> 16);
            for (int i = call + 4; i < end; i++) {
                int arg = words.get(i);
                int root = origin[arg] == 0 ? arg : origin[arg];
                int formal = function.parameters.indexOf(root);
                actuals.add(formal < 0 ? globals.getOrDefault(root, -1) : bindings.get(formal));
            }
            visit(functions.get(words.get(call + 3)), actuals);
        }
    }

    static String specialize(long compiler, IntBuffer words, String source) {
        var images = new WriteOnlyImageHelpers(compiler, words, source);
        return HELPER.matcher(source).replaceAll(helper -> {
            var function = images.helpers.get(helper.group(2));
            if (function == null) throw new IllegalArgumentException("Unknown HLSL image helper " + helper.group(2));
            var out = new StringBuilder();
            for (var signature : function.overloads) {
                var types = signature.iterator();
                out.append(PARAMETER.matcher(helper.group(1)).replaceAll(parameter -> types.next()));
                out.append(helper.group(3)).append('\n');
            }
            return Matcher.quoteReplacement(out.toString());
        });
    }
}
