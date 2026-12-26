package com.gtnewhorizons.angelica.spirv.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess;
import com.gtnewhorizons.angelica.glsm.shader.GlslVulkanPreprocess.Edit;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import com.gtnewhorizons.angelica.glsm.shader.SpirvCompiler;
import org.antlr.v4.runtime.ParserRuleContext;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities.memFree;

class DerivativeHoistingTest {

    private static String hoist(String source) {
        final List<Edit> edits = new ArrayList<>();
        DerivativeHoisting.collectEdits(new ShaderIndex(GlslTransformUtils.parseFullQuiet(source), source), edits);
        return GlslVulkanPreprocess.applyEdits(source, edits);
    }

    private static void assertCompiles(String source) {
        final SpirvCompiler.Result r = SpirvCompiler.compile(source, Shaderc.shaderc_fragment_shader, "derivatives.frag", SpirvCompiler.Options.vulkanForced460Core(), false);
        assertNotNull(r.spirv(), () -> "compile failed: " + r.error() + "\n" + source);
        memFree(r.spirv());
    }

    private record Derivative(String operand, int branches, int loops) {}

    private static List<Derivative> derivatives(ShaderIndex index, String name) {
        final List<Derivative> calls = new ArrayList<>();
        for (var call : index.callsTo(name)) {
            int branches = 0;
            int loops = 0;
            for (ParserRuleContext parent = call.getParent(); parent != null; parent = parent.getParent()) {
                if (parent instanceof GLSLParser.Selection_rest_statementContext) branches++;
                if (parent instanceof GLSLParser.Iteration_statementContext) loops++;
            }
            calls.add(new Derivative(call.function_call_parameters().getText(), branches, loops));
        }
        return calls;
    }

    @Test
    void directionalBlocklightDerivativesLeaveTheLightmapBranch() {
        final String out = hoist("""
            #version 420 core
            in vec2 lmCoord;
            in vec3 viewIn;
            out vec4 color;
            float light(vec3 viewPos) {
                vec2 oldLightmap = lmCoord;
                float result = oldLightmap.x;
                if (oldLightmap.x > 0.035) {
                    vec2 dFdBlock = vec2(dFdx(oldLightmap.x), dFdy(oldLightmap.x));
                    vec3 dir = vec3(0.0);
                    if (length(dFdBlock) < 1e-6) {
                        dir = vec3(1.0);
                    } else {
                        dir = dFdx(viewPos) * dFdBlock.x + dFdy(viewPos) * dFdBlock.y;
                    }
                    result *= dot(normalize(dir), vec3(0.0, 1.0, 0.0));
                }
                return result;
            }
            void main() {
                color = vec4(light(viewIn));
            }
            """);

        final ShaderIndex index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(out), out);
        final List<Derivative> expected = List.of(new Derivative("oldLightmap.x", 0, 0), new Derivative("viewPos", 0, 0));
        assertEquals(expected, derivatives(index, "dFdx"), out);
        assertEquals(expected, derivatives(index, "dFdy"), out);
        assertCompiles(out);
    }

    @Test
    void variableWrittenInsideTheBranchStaysPut() {
        final String source = """
            #version 420 core
            in vec2 uv;
            out vec4 color;
            void bump(inout vec2 p) { p += 1.0; }
            void main() {
                vec2 a = uv;
                vec2 b = uv;
                if (uv.x > 0.5) {
                    a *= 2.0;
                    bump(b);
                    color = vec4(dFdx(a), dFdy(b));
                }
            }
            """;
        assertEquals(source, hoist(source));
    }

    @Test
    void writesHiddenInsideDirectivesBlockTheMove() {
        final String source = """
            #version 420 core
            in vec2 uv;
            out vec4 color;
            void main() {
                vec2 p = uv;
                if (true) {
            #if 1
                    p *= 2.0;
            #endif
                    color = vec4(dFdx(p), 0.0, 1.0);
                }
            }
            """;
        assertEquals(source, hoist(source));
    }

    @Test
    void parenthesizedBuiltinOutArgumentCountsAsAWrite() {
        final String source = """
            #version 420 core
            in vec2 uv;
            out vec4 color;
            void main() {
                vec2 p = uv;
                if (true) {
                    modf(uv * 2.0, (p));
                    color = vec4(dFdx(p), 0.0, 1.0);
                }
            }
            """;
        assertEquals(source, hoist(source));
    }

    @Test
    void globalsStayOnlyWhenACalleeWritesThem() {
        final String out = hoist("""
            #version 420 core
            in vec4 colorIn;
            out vec4 color;
            vec4 glColor = colorIn;
            vec2 nudged = vec2(0.0);
            float square(float x) { return x * x; }
            void nudge() { nudged += 1.0; }
            void touch() { nudge(); }
            void main() {
                if (glColor.a > 0.5) {
                    touch();
                    color = vec4(dFdx(glColor.a) + square(1.0), dFdy(nudged), 1.0);
                }
            }
            """);

        final ShaderIndex index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(out), out);
        assertEquals(List.of(new Derivative("glColor.a", 0, 0)), derivatives(index, "dFdx"), out);
        assertEquals(List.of(new Derivative("nudged", 1, 0)), derivatives(index, "dFdy"), out);
        assertCompiles(out);
    }

    @Test
    void loopsAreNotCrossed() {
        final String out = hoist("""
            #version 420 core
            in vec2 uv;
            out vec4 color;
            void main() {
                color = vec4(0.0);
                if (uv.y > 0.5) {
                    for (int i = 0; i < 4; i++) {
                        vec2 p = uv * float(i);
                        if (p.x > 1.0) {
                            color.xy += dFdx(p);
                        }
                    }
                }
            }
            """);

        final ShaderIndex index = new ShaderIndex(GlslTransformUtils.parseFullQuiet(out), out);
        assertEquals(List.of(new Derivative("p", 1, 1)), derivatives(index, "dFdx"), out);
        assertCompiles(out);
    }
}
