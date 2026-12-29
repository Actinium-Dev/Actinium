package net.coderbot.iris.pipeline.transform;

import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.ShaderPrinter;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class CompatibilityTransformer {

    private static final PatchShaderType[] GRAPHICS_STAGES = {
        PatchShaderType.VERTEX, PatchShaderType.TESS_CONTROL, PatchShaderType.TESS_EVAL,
        PatchShaderType.GEOMETRY, PatchShaderType.FRAGMENT
    };

    private static final Pattern CLOUD_RGB_SKYHOLE = Pattern.compile(
        "VolumetricClouds\\.rgb\\s*\\*=\\s*1\\.0\\s*-\\s*skyhole\\s*;"
    );
    private static final Pattern CLOUD_ALPHA_SKYHOLE = Pattern.compile(
        "VolumetricClouds\\.a\\s*=\\s*mix\\s*\\(\\s*VolumetricClouds\\.a\\s*,\\s*1\\.0\\s*,\\s*skyhole\\s*\\)\\s*;"
    );
    private static final Pattern SKY_COLOR_SKYHOLE = Pattern.compile(
        "isSky\\s*\\?\\s*skyhole\\s*\\*\\s*caveDetection\\s*\\*\\s*caveFactor\\s*:\\s*0\\.0"
    );
    private static final Pattern VLC_REFERENCE_DISTANCE = Pattern.compile(
        "float\\s+lViewPosM\\s*=\\s*length\\s*\\(\\s*(viewPos|FragPosition)\\s*\\)\\s*<\\s*maxdist"
            + "\\s*\\?\\s*length\\s*\\(\\s*(?:viewPos|FragPosition)\\s*\\)\\s*-\\s*1\\.0\\s*:\\s*100000000\\.0\\s*;"
    );
    private static final Pattern DEPTHTEX0_DECLARATION = Pattern.compile(
        "uniform\\s+sampler2D\\s+depthtex0"
    );
    private static final Pattern DEPTHTEX1_DECLARATION = Pattern.compile(
        "uniform\\s+sampler2D\\s+depthtex1"
    );
    private static final Pattern DEPTHTEX1_USAGE = Pattern.compile(
        "texelFetch(?:2D)?\\s*\\(\\s*depthtex1"
    );
    private static final Pattern DH_DEPTHTEX_DECLARATION = Pattern.compile(
        "uniform\\s+sampler2D\\s+dhDepthTex"
    );
    private static final Pattern DH_DEPTHTEX_USAGE = Pattern.compile(
        "texelFetch(?:2D)?\\s*\\(\\s*(?:dhVoxyDepthTex|dhDepthTex)"
    );
    private static final Pattern DH_DEPTHTEX1_DECLARATION = Pattern.compile(
        "uniform\\s+sampler2D\\s+dhDepthTex1"
    );
    private static final Pattern DH_DEPTHTEX1_USAGE = Pattern.compile(
        "texelFetch(?:2D)?\\s*\\(\\s*(?:dhVoxyDepthTex1|dhDepthTex1)"
    );
    private static final Pattern VERSION_DIRECTIVE = Pattern.compile(
        "(?m)^\\s*#version\\s+\\d+(?:\\s+\\w+)?"
    );
    private static final Pattern CLOUD_MOVEMENT_TIME = Pattern.compile(
        "float\\s+cloud_movement\\s*=\\s*\\(\\s*(?:worldTime|worldTimeSmooth)"
            + "\\s*\\+\\s*mod\\s*\\(\\s*worldDay\\s*,\\s*100\\s*\\)\\s*\\*\\s*24000(?:\\.0)?"
            + "\\s*\\)\\s*/\\s*24(?:\\.0)?\\s*\\*\\s*Cloud_Speed\\s*;"
    );
    private static final String CLOUD_MOVEMENT_TIME_REPLACEMENT =
        "float cloud_movement = (iris_worldTimeSmooth + mod(worldDay,100)*24000.0) / 24.0 * Cloud_Speed;";

    static String patchCaveSkyholeClouds(String fragment) {
        String patched = CLOUD_RGB_SKYHOLE.matcher(fragment).replaceAll("VolumetricClouds.rgb *= 1.0;");
        patched = CLOUD_ALPHA_SKYHOLE.matcher(patched).replaceAll("VolumetricClouds.a = mix(VolumetricClouds.a, 1.0, 0.0);");
        return SKY_COLOR_SKYHOLE.matcher(patched).replaceAll("isSky ? 0.0 : 0.0");
    }

    static String patchVolumetricCloudReferenceDistance(String fragment) {
        Matcher referenceMatcher = VLC_REFERENCE_DISTANCE.matcher(fragment);
        if (!referenceMatcher.find()) {
            return fragment;
        }

        String position = referenceMatcher.group(1);
        String replacement;
        if (DEPTHTEX0_DECLARATION.matcher(fragment).find()) {
            final StringBuilder depthSamples = new StringBuilder();
            if (DEPTHTEX1_DECLARATION.matcher(fragment).find() && DEPTHTEX1_USAGE.matcher(fragment).find()) {
                depthSamples.append("_irisCloudDepth = min(_irisCloudDepth, texelFetch(depthtex1, _irisCloudTexel, 0).x);\n");
            }
            if (DH_DEPTHTEX_DECLARATION.matcher(fragment).find() && DH_DEPTHTEX_USAGE.matcher(fragment).find()) {
                depthSamples.append("_irisCloudDepth = min(_irisCloudDepth, texelFetch(dhDepthTex, _irisCloudTexel, 0).x);\n");
            }
            if (DH_DEPTHTEX1_DECLARATION.matcher(fragment).find() && DH_DEPTHTEX1_USAGE.matcher(fragment).find()) {
                depthSamples.append("_irisCloudDepth = min(_irisCloudDepth, texelFetch(dhDepthTex1, _irisCloudTexel, 0).x);\n");
            }
            String depthReplacement = """
                float lViewPosM = length(%s) < maxdist ? length(%s) - 1.0 : 100000000.0;
                ivec2 _irisCloudTexel = ivec2(floor(gl_FragCoord.xy) * 2.0 + 0.5);
                float _irisCloudDepth = texelFetch(depthtex0, _irisCloudTexel, 0).x;
                """ + depthSamples + """
                if (_irisCloudDepth < 1.0 - 1e-5) {
                    lViewPosM = length(%s) - 1.0;
                } else if (length(%s) >= far - 1.0) {
                    lViewPosM = 100000000.0;
                }
                """;
            replacement = depthReplacement.formatted(position, position, position, position);
        } else {
            replacement = """
                float lViewPosM = length(%s) >= far - 1.0 ? 100000000.0
                    : length(%s) < maxdist ? length(%s) - 1.0 : 100000000.0;
                """.formatted(position, position, position);
        }
        return referenceMatcher.replaceAll(Matcher.quoteReplacement(replacement));
    }

    static String patchCloudMovementTime(String fragment) {
        Matcher cloudMatcher = CLOUD_MOVEMENT_TIME.matcher(fragment);
        if (!cloudMatcher.find()) {
            return fragment;
        }

        String patched = cloudMatcher.replaceAll(CLOUD_MOVEMENT_TIME_REPLACEMENT);
        if (patched.contains("uniform float iris_worldTimeSmooth;")) {
            return patched;
        }

        Matcher versionMatcher = VERSION_DIRECTIVE.matcher(patched);
        if (versionMatcher.find()) {
            int versionEnd = versionMatcher.end();
            return patched.substring(0, versionEnd)
                + "\nuniform float iris_worldTimeSmooth;"
                + patched.substring(versionEnd);
        }

        return "uniform float iris_worldTimeSmooth;\n" + patched;
    }

    public static void transformEach(Transformer transformer, Parameters parameters) {
        if (parameters.type == ShaderType.VERTEX) {
            // Sildur's water animation relies on rounding near block boundaries.
            transformer.replaceExpression("fract(worldpos.y + 0.001)", "fract(worldpos.y + 0.01)");
        }

        transformer.removeUnusedFunctions();
        transformer.removeConstAssignment();
    }

    /** Repair missing outputs on the stage that actually feeds each input. */
    public static void transformGrouped(Map<PatchShaderType, Transformer> trees, Parameters parameters) {
        PatchShaderType previous = null;
        for (PatchShaderType current : GRAPHICS_STAGES) {
            Transformer consumer = trees.get(current);
            if (consumer == null) continue;
            if (previous != null) {
                connectStages(trees.get(previous), consumer, previous == PatchShaderType.TESS_CONTROL);
            }
            previous = current;
        }
    }

    private static void connectStages(Transformer producer, Transformer consumer, boolean control) {
        var outputs = producer.findQualifiers(GLSLLexer.OUT);
        for (var entry : consumer.findQualifiers(GLSLLexer.IN).entrySet()) {
            String name = entry.getKey();
            if (name.startsWith("gl_")) continue;
            var input = entry.getValue();
            var output = outputs.get(name);
            if (output == null) {
                if (!consumer.containsCall(name)) continue;
                var qualifiers = input.fully_specified_type().type_qualifier().single_type_qualifier();
                // Explicit locations may link different names across the two stages.
                if (qualifiers.stream().anyMatch(q -> q.layout_qualifier() != null
                        && q.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id().stream()
                            .anyMatch(id -> id.IDENTIFIER() != null && "location".equals(id.IDENTIFIER().getText())))) continue;
                boolean perVertex = control && qualifiers.stream().noneMatch(q -> "patch".equals(q.getText()));
                producer.variable = null;
                producer.injectVariable(outputDeclaration(input, perVertex ? name + "[]" : name));
                if (!producer.hasAssigment(name)) {
                    producer.initialize(input, perVertex ? name + "[gl_InvocationID]" : name);
                }
            } else if (!control) {
                var type = output.fully_specified_type().type_specifier();
                if (type.array_specifier() == null && type.type_specifier_nonarray().getText().equals(
                        input.fully_specified_type().type_specifier().type_specifier_nonarray().getText())
                        && !producer.hasAssigment(name)) {
                    producer.initialize(input, name);
                }
            }
        }
    }

    private static String outputDeclaration(GLSLParser.Single_declarationContext input, String name) {
        final var type = input.fully_specified_type();
        final StringBuilder declaration = new StringBuilder();
        if (type.type_qualifier() != null) {
            for (var qualifier : type.type_qualifier().single_type_qualifier()) {
                final var storage = qualifier.storage_qualifier();
                declaration.append(storage != null && storage.IN() != null ? "out" : ShaderPrinter.getFormattedShader(qualifier));
                declaration.append(' ');
            }
        }
        return declaration.append(ShaderPrinter.getFormattedShader(type.type_specifier()))
            .append(' ').append(name).append(';').toString();
    }
}
