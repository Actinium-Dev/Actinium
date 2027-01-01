package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedGlslHelpers;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ProjectedShadowInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.ffp.TemplateAtlasInstancedAttribs;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Map;

/**
 * Shared core-profile transformation logic for matrix uniforms, texture matrices, and vertex attribute replacement.
 */
class CoreTransformHelper {
    private static final String IDENTITY = "mat4(1.0)";
    private static final String CORE_TEXTURE_MATRICES = textureMatrices("iris_TextureMatrix", "iris_LightmapTextureMatrix", "iris_LightmapTextureMatrix");
    static final String COMPOSITE_TEXTURE_MATRICES = textureMatrices("iris_TextureMatrix", "iris_LightmapTextureMatrix", IDENTITY);
    static final String IDENTITY_TEXTURE_MATRICES = textureMatrices(IDENTITY, IDENTITY, IDENTITY);

    /**
     * Inject matrix uniforms and rename FFP matrix builtins to iris_* equivalents.
     * Handles: ModelView, ModelViewInverse, Projection, ProjectionInverse, NormalMatrix, ModelViewProjectionMatrix, TextureMatrix[0..1], and LightmapTextureMatrix.
     */
    static void injectMatrixUniforms(Transformer transformer) {
        injectMatrixUniforms(transformer, Instancing.NONE);
    }

    /**
     * Declares the model-view and normal matrices as per-instance globals when the stage reads the
     * instance head, so the vertex stage can rebuild them from the instance rows. Every other stage
     * keeps them as uniforms, which the per-draw matrix upload still fills.
     */
    static void injectMatrixUniforms(Transformer transformer, Instancing instancing) {
        final boolean instanced = instancing != Instancing.NONE;
        if (instanced) {
            injectAttributeDecls(transformer, instancing);
        }
        if (instancing == Instancing.SHARED_CUBE) {
            for (String declaration : InstancedGlslHelpers.sharedCubeStorageDecls("iris_")) {
                transformer.injectVariable(declaration);
            }
        }
        if (instancing == Instancing.PARTICLE) {
            injectParticleInputs(transformer);
        } else if (instancing == Instancing.WEATHER) {
            injectWeatherInputs(transformer);
        } else if (instancing.isShadow()) {
            injectShadowInputs(transformer);
        }
        final boolean perInstanceMatrices = instancing.hasInstanceHead();

        transformer.injectVariable(perInstanceMatrices ? "mat4 iris_ModelViewMatrix;" : "uniform mat4 iris_ModelViewMatrix;");
        transformer.injectVariable(perInstanceMatrices ? "mat4 iris_ModelViewMatrixInverse;" : "uniform mat4 iris_ModelViewMatrixInverse;");
        transformer.injectVariable("uniform mat4 iris_ProjectionMatrix;");
        transformer.injectVariable("uniform mat4 iris_ProjectionMatrixInverse;");
        transformer.injectVariable(perInstanceMatrices ? "mat3 iris_NormalMatrix;" : "uniform mat3 iris_NormalMatrix;");
        transformer.injectVariable("uniform mat4 iris_LightmapTextureMatrix;");
        transformer.injectVariable("uniform mat4 iris_TextureMatrix;");

        if (perInstanceMatrices && !declaresInvariantPosition(transformer)) {
            transformer.injectVariable("invariant gl_Position;");
        }

        final Map<String, String> renames = new Object2ObjectOpenHashMap<>();
        renames.put("gl_ModelViewMatrix", "iris_ModelViewMatrix");
        renames.put("gl_ModelViewMatrixInverse", "iris_ModelViewMatrixInverse");
        renames.put("gl_ProjectionMatrix", "iris_ProjectionMatrix");
        renames.put("gl_ProjectionMatrixInverse", "iris_ProjectionMatrixInverse");
        renames.put("gl_NormalMatrix", "iris_NormalMatrix");
        transformer.rename(renames);

        final Map<String, String> replacements = new Object2ObjectOpenHashMap<>();
        replacements.put("gl_ModelViewProjectionMatrix", "(iris_ProjectionMatrix * iris_ModelViewMatrix)");
        replacements.put("gl_TextureMatrix[0]", "iris_TextureMatrix");
        replacements.put("gl_TextureMatrix[1]", "iris_LightmapTextureMatrix");
        replacements.forEach(transformer::replaceExpression);

        transformer.replaceExpression("gl_TextureMatrix", CORE_TEXTURE_MATRICES);
    }

    private static String textureMatrices(String unit0, String unit1, String unit2) {
        return "mat4[8](" + String.join(", ", unit0, unit1, unit2, IDENTITY, IDENTITY, IDENTITY, IDENTITY, IDENTITY) + ")";
    }

    /**
     * Declares the two per-vertex inputs of the particle quad and the assembled vertex values the
     * rest of the patch reads. The quad carries only a corner offset and the corner's share of the
     * texture rectangle; position, colour, texture coordinate and lightmap are built in
     * {@code main} from the instance, so the stage must not declare the per-vertex attributes the
     * other layouts use.
     */
    private static void injectParticleInputs(Transformer transformer) {
        transformer.injectVariable("layout(location = " + VertexFormatElement.Usage.POSITION.getAttributeLocation() + ") in vec3 iris_ParticleOffset;");
        transformer.injectVariable("layout(location = " + VertexFormatElement.Usage.PRIMARY_UV.getAttributeLocation() + ") in vec2 iris_ParticleCorner;");
        transformer.injectVariable("vec4 iris_Vertex;");
        transformer.injectVariable("vec4 iris_Color;");
        transformer.injectVariable("vec4 iris_MultiTexCoord0;");
        transformer.injectVariable("vec4 iris_MultiTexCoord1;");
    }

    private static void injectWeatherInputs(Transformer transformer) {
        transformer.injectVariable("layout(location = " + VertexFormatElement.Usage.PRIMARY_UV.getAttributeLocation() + ") in vec2 iris_WeatherCorner;");
        transformer.injectVariable("uniform vec4 iris_WeatherParams0;");
        transformer.injectVariable("uniform vec4 iris_WeatherParams1;");
        transformer.injectVariable("uniform vec4 iris_WeatherParams2;");
        transformer.injectVariable("uniform vec4 iris_WeatherParams3;");
        transformer.injectVariable("vec4 iris_Vertex;");
        transformer.injectVariable("vec4 iris_Color;");
        transformer.injectVariable("vec4 iris_MultiTexCoord0;");
        transformer.injectVariable("vec4 iris_MultiTexCoord1;");
    }

    private static void injectShadowInputs(Transformer transformer) {
        transformer.injectVariable("layout(location = " + VertexFormatElement.Usage.PRIMARY_UV.getAttributeLocation() + ") in vec2 iris_ShadowCorner;");
        transformer.injectVariable("vec4 iris_Vertex;");
        transformer.injectVariable("vec4 iris_Color;");
        transformer.injectVariable("vec4 iris_MultiTexCoord0;");
        transformer.injectVariable("vec4 iris_MultiTexCoord1;");
    }

    private static void injectAttributeDecls(Transformer transformer, Instancing instancing) {
        for (String decl : InstancedGlslHelpers.attributeDecls("iris_", instancing)) {
            transformer.injectVariable(decl);
        }
    }

    static void checkTemplateAtlasInputs(Transformer transformer) {
        transformer.mutateTree(tree -> {
            for (GLSLParser.External_declarationContext external : tree.external_declaration()) {
                final GLSLParser.DeclarationContext declaration = external.declaration();
                if (declaration == null || declaration.init_declarator_list() == null) continue;
                final GLSLParser.Init_declarator_listContext list = declaration.init_declarator_list();
                final GLSLParser.Fully_specified_typeContext type = list.single_declaration().fully_specified_type();
                final GLSLParser.Type_qualifierContext qualifiers = type.type_qualifier();
                if (!ShaderIndex.hasStorageQualifier(qualifiers, "in")
                    && !ShaderIndex.hasStorageQualifier(qualifiers, "attribute")) continue;
                int location = -1;
                for (GLSLParser.Single_type_qualifierContext qualifier : qualifiers.single_type_qualifier()) {
                    if (qualifier.layout_qualifier() == null) continue;
                    for (GLSLParser.Layout_qualifier_idContext entry
                        : qualifier.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                        if (entry.IDENTIFIER() != null && entry.IDENTIFIER().getText().equals("location")) {
                            final String text = entry.getText();
                            location = atlasInputInteger(text.substring(text.indexOf('=') + 1), text);
                        }
                    }
                }
                if (location < 0 || location > TemplateAtlasInstancedAttribs.LOC_RECT) continue;
                for (GLSLParser.Typeless_declarationContext variable : ShaderIndex.declarators(list)) {
                    final int slots = Math.multiplyExact(atlasInputSlots(type.type_specifier()),
                        atlasArrayElements(variable.array_specifier()));
                    if (location <= 2 && location + slots > 2) {
                        throw new IllegalStateException("Template atlas cannot remap the shader's explicit raw UV input "
                            + variable.IDENTIFIER().getText() + " at location 2");
                    }
                    if (location <= TemplateAtlasInstancedAttribs.LOC_RECT
                        && location + slots > TemplateAtlasInstancedAttribs.LOC_RECT) {
                        throw new IllegalStateException("Template atlas rectangle at location 15 conflicts with shader input "
                            + variable.IDENTIFIER().getText());
                    }
                    location += slots;
                }
            }
        });
    }

    private static int atlasInputSlots(GLSLParser.Type_specifierContext type) {
        final String name = type.type_specifier_nonarray().getText();
        final boolean doubleType = name.startsWith("d");
        final String base = doubleType ? name.substring(1) : name;
        int slots = 1;
        if (base.startsWith("mat")) {
            final int columns = base.charAt(3) - '0';
            final int rows = base.length() == 4 ? columns : base.charAt(5) - '0';
            slots = columns * (doubleType && rows > 2 ? 2 : 1);
        } else if (doubleType && (base.equals("vec3") || base.equals("vec4"))) {
            slots = 2;
        }
        return Math.multiplyExact(slots, atlasArrayElements(type.array_specifier()));
    }

    private static int atlasArrayElements(GLSLParser.Array_specifierContext array) {
        if (array == null) return 1;
        final String text = array.getText();
        int elements = 1;
        for (int start = 0; start < text.length();) {
            final int end = text.indexOf(']', start);
            elements = Math.multiplyExact(elements, atlasInputInteger(text.substring(start + 1, end), text));
            start = end + 1;
        }
        return elements;
    }

    private static int atlasInputInteger(String value, String declaration) {
        try {
            return Integer.decode(value.replaceAll("[uU]$", ""));
        } catch (NumberFormatException failure) {
            throw new IllegalStateException("Template atlas requires literal vertex-input locations and array sizes: "
                + declaration, failure);
        }
    }

    static void checkSharedCubeBindings(Transformer transformer) {
        checkStorageBindings(transformer, false);
    }

    static void checkProjectedShadowBindings(Transformer transformer) {
        checkStorageBindings(transformer, true);
    }

    private static void checkStorageBindings(Transformer transformer, boolean projectedShadow) {
        transformer.mutateTree(tree -> {
            for (GLSLParser.External_declarationContext external : tree.external_declaration()) {
                final GLSLParser.DeclarationContext declaration = external.declaration();
                if (declaration == null) continue;
                if (declaration.type_qualifier() == null) continue;
                final boolean storage = ShaderIndex.hasStorageQualifier(declaration.type_qualifier(), "buffer");
                if (!storage) continue;
                for (GLSLParser.Single_type_qualifierContext qualifier : declaration.type_qualifier().single_type_qualifier()) {
                    if (qualifier.layout_qualifier() == null) continue;
                    for (GLSLParser.Layout_qualifier_idContext entry
                        : qualifier.layout_qualifier().layout_qualifier_id_list().layout_qualifier_id()) {
                        if (entry.IDENTIFIER() == null) continue;
                        final String name = entry.IDENTIFIER().getText();
                        if (!name.equals("binding")) continue;
                        final String text = entry.getText();
                        final String value = text.substring(text.indexOf('=') + 1).replaceAll("[uU]$", "");
                        final int binding;
                        try {
                            binding = Integer.decode(value);
                        } catch (NumberFormatException failure) {
                            throw new IllegalStateException("Model instance variant requires literal storage-buffer bindings: " + text, failure);
                        }
                        if (projectedShadow ? binding == ProjectedShadowInstancedAttribs.STORAGE_BINDING
                            : binding == InstancedAttribs.CUBE_PART_BINDING || binding == InstancedAttribs.CUBE_DESCRIPTION_BINDING) {
                            throw new IllegalStateException("Model instance storage binding conflicts with shader buffer " + binding);
                        }
                    }
                }
            }
        });
    }

    /** Whether the stage already declares {@code invariant gl_Position;}, which a second declaration rejects. */
    private static boolean declaresInvariantPosition(Transformer transformer) {
        final boolean[] found = new boolean[1];
        transformer.mutateTree(root -> {
            for (int i = 0; i < root.getChildCount(); i++) {
                if ("invariantgl_Position;".equals(root.getChild(i).getText())) {
                    found[0] = true;
                    return;
                }
            }
        });
        return found[0];
    }

    /**
     * Inject vertex attributes and ftransform() replacement for composite/depth shaders. Uses locations matching FullScreenQuadRenderer's POSITION_TEXTURE VAO layout.
     */
    static void injectCompositeVertexAttributes(Transformer transformer) {
        transformer.injectVariable("layout(location = 0) in vec4 iris_Vertex;");
        transformer.injectVariable("layout(location = 2) in vec4 iris_MultiTexCoord0;");

        transformer.rename("gl_Vertex", "iris_Vertex");
        transformer.rename("gl_MultiTexCoord0", "iris_MultiTexCoord0");
        GlslTransformUtils.replaceUnusedMultiTexCoords(transformer, 1);

        transformer.renameFunctionCall("ftransform", "iris_ftransform");
        transformer.injectFunction("vec4 iris_ftransform() { return (iris_ProjectionMatrix * iris_ModelViewMatrix) * iris_Vertex; }");

        ShaderTransformer.applyIntelHd4000Workaround(transformer);
    }

    static boolean takeChunkFadeInput(Transformer transformer) {
        final String name = "mc_chunkFade";
        if (!transformer.containsCall(name)) return false;
        boolean[] useBuiltIn = {true};
        transformer.mutateTree(root -> {
            for (var external : root.external_declaration()) {
                var declaration = external.declaration();
                if (declaration == null || declaration.init_declarator_list() == null) continue;
                var list = declaration.init_declarator_list();
                var first = list.single_declaration();
                var qualifiers = first.fully_specified_type().type_qualifier();
                for (var variable : ShaderIndex.declarators(list)) {
                    if (variable.IDENTIFIER() == null || !name.equals(variable.IDENTIFIER().getText())) continue;
                    useBuiltIn[0] = ShaderIndex.hasStorageQualifier(qualifiers, "in")
                            || ShaderIndex.hasStorageQualifier(qualifiers, "attribute");
                    if (useBuiltIn[0]) {
                        GlslAstHelpers.removeGlobalDeclarator(external, list, variable);
                    }
                    return;
                }
            }
        });
        return useBuiltIn[0];
    }
}
