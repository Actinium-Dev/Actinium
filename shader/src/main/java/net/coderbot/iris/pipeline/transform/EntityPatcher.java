package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.ffp.InstancedAttribs;
import com.gtnewhorizons.angelica.glsm.hooks.ImmediateExtendedAttribHandler;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import org.antlr.v4.runtime.ParserRuleContext;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

import java.util.Map;

/** Supplies the current draw's entity IDs to shader globals from the vertex or instance layout. */
class EntityPatcher {

    private static final String[] ID_NAMES = { "entityId", "blockEntityId", "currentRenderedItemId" };
    private static final String[] ID_COMPONENTS = { ".x", ".y", ".z" };

    public static void patchEntityId(Transformer transformer, AttributeParameters parameters) {
        final String evaluationIn = parameters.hasTessellationControl ? "iris_entityInfoTCS" : "iris_entityInfo";
        final String geometryIn = parameters.hasTesselation ? "iris_entityInfoTES" : "iris_entityInfo";
        final String info = switch (parameters.type) {
            case GEOMETRY -> geometryIn + "[0]";
            case TESSELATION_CONTROL -> "iris_entityInfo[gl_InvocationID]";
            case TESSELATION_EVAL -> evaluationIn + "[0]";
            default -> "iris_entityInfo";
        };

        final StringBuilder assignments = new StringBuilder();
        for (int i = 0; i < ID_NAMES.length; i++) {
            final String name = ID_NAMES[i];
            final boolean blockVertex = parameters.type == ShaderType.VERTEX && name.equals("blockEntityId");
            final boolean used = transformer.containsCall(name);
            if (!used && !blockVertex) continue;
            final GLSLParser.Typeless_declarationContext global = topLevelDeclarator(transformer, name);
            String value = info + ID_COMPONENTS[i];
            if (global == null) {
                if (name.equals("blockEntityId")) continue;
                transformer.injectVariable("int " + name + ";");
            } else {
                final GLSLParser.Init_declarator_listContext list = declarationList(global);
                final GLSLParser.Fully_specified_typeContext type = list.single_declaration().fully_specified_type();
                final String scalar = type.type_specifier().getText();
                if (global.array_specifier() != null || !(scalar.equals("int") || scalar.equals("uint"))) continue;
                final boolean vertexInput = blockVertex
                    && (ShaderIndex.hasStorageQualifier(type.type_qualifier(), "in")
                        || ShaderIndex.hasStorageQualifier(type.type_qualifier(), "attribute"));
                final boolean uniformId = used && scalar.equals("int") && ShaderIndex.hasStorageQualifier(type.type_qualifier(), "uniform");
                if (!vertexInput && !uniformId) continue;
                makePrivateGlobal(transformer, list, global, scalar);
                if (scalar.equals("uint")) value = "uint(" + value + ")";
            }
            if (used) assignments.append(name).append(" = ").append(value).append("; ");
        }

        if (parameters.type != ShaderType.VERTEX && assignments.length() > 0) {
            transformer.prependMain("{ " + assignments + "}");
        }

        switch (parameters.type) {
            case VERTEX -> {
                final boolean instanced = hasInstanceAttributes(parameters);
                final String input = instanced ? "iris_InstEntity" : "iris_Entity";
                final int location = instanced ? InstancedAttribs.LOC_ENTITY : ImmediateExtendedAttribHandler.LOC_ENTITY_IDS;
                removeIfDeclared(transformer, "iris_Entity");
                removeIfDeclared(transformer, "iris_InstEntity");
                if (!parameters.instancing.usesVertexStorage()) {
                    transformer.injectVariable("layout(location = " + location + ") in vec4 " + input + ";");
                }
                transformer.injectVariable("flat out ivec3 iris_entityInfo;");
                transformer.prependMain("{ ivec3 iris_ids = ivec3(round(" + input + ".xyz * 65535.0)); "
                    + "iris_entityInfo = ivec3(iris_ids.x == 65535 ? -1 : iris_ids.x, "
                    + "iris_ids.y == 65535 ? -1 : iris_ids.y, iris_ids.z == 65535 ? -1 : iris_ids.z); "
                    + assignments + "}");
            }
            case TESSELATION_CONTROL -> {
                transformer.injectVariable("flat out ivec3 iris_entityInfoTCS[];");
                transformer.injectVariable("flat in ivec3 iris_entityInfo[];");
                transformer.prependMain("iris_entityInfoTCS[gl_InvocationID] = iris_entityInfo[gl_InvocationID];");
            }
            case TESSELATION_EVAL -> {
                transformer.injectVariable("flat out ivec3 iris_entityInfoTES;");
                transformer.injectVariable("flat in ivec3 " + evaluationIn + "[];");
                transformer.prependMain("iris_entityInfoTES = " + evaluationIn + "[0];");
            }
            case GEOMETRY -> {
                transformer.injectVariable("flat in ivec3 " + geometryIn + "[];");
            }
            case FRAGMENT -> {
                if (transformer.containsCall("iris_entityInfo")) {
                    transformer.injectVariable("flat in ivec3 iris_entityInfo;");
                    if (parameters.hasGeometry) {
                        transformer.rename("iris_entityInfo", "iris_entityInfoGS");
                    } else if (parameters.hasTesselation) {
                        transformer.rename("iris_entityInfo", "iris_entityInfoTES");
                    }
                }
            }
            default -> {}
        }
    }

    /**
     * Reads the hurt overlay from the instance head instead of a per-draw uniform when the stage is
     * one of the instanced variants, carrying it to later stages as a varying. The uniform path is
     * left alone for every other layout.
     */
    public static void patchOverlayColor(Transformer transformer, AttributeParameters parameters) {
        if (!hasInstanceAttributes(parameters)) {
            injectUniformIfUndeclared(transformer, "entityColor", "uniform vec4 entityColor;");
            return;
        }

        removeIfDeclared(transformer, "entityColor");

        switch (parameters.type) {
            case VERTEX -> {
                transformer.injectVariable("out vec4 entityColor;");
                transformer.prependMain("{ entityColor = iris_InstOverlay; entityColor.rgb *= float(entityColor.a != 0.0); }");
            }
            case TESSELATION_CONTROL -> {
                transformer.replaceExpression("entityColor", "entityColor[gl_InvocationID]", GLSLParser::postfix_expression);
                transformer.injectVariable("patch out vec4 entityColorTCS;");
                transformer.injectVariable("in vec4 entityColor[];");
                transformer.prependMain("if (gl_InvocationID == 0) entityColorTCS = entityColor[gl_InvocationID];");
            }
            case TESSELATION_EVAL -> {
                String input = parameters.hasTessellationControl ? "entityColorTCS" : "entityColor[0]";
                transformer.replaceExpression("entityColor", input, GLSLParser::postfix_expression);
                transformer.injectVariable("out vec4 entityColorTES;");
                transformer.injectVariable(parameters.hasTessellationControl ? "patch in vec4 entityColorTCS;" : "in vec4 entityColor[];");
                transformer.prependMain("entityColorTES = " + input + ";");
            }
            case GEOMETRY -> {
                final String geometryIn = parameters.hasTesselation ? "entityColorTES" : "entityColor";
                transformer.replaceExpression("entityColor", geometryIn + "[0]", GLSLParser::postfix_expression);
                transformer.injectVariable("in vec4 " + geometryIn + "[];");
            }
            case FRAGMENT -> {
                if (transformer.containsCall("entityColor")) {
                    transformer.injectVariable("in vec4 entityColor;");
                    if (parameters.hasGeometry) {
                        transformer.rename("entityColor", "entityColorGS");
                    } else if (parameters.hasTesselation) {
                        transformer.rename("entityColor", "entityColorTES");
                    }
                }
            }
            default -> {}
        }
    }

    /** EmitVertex leaves all geometry outputs undefined, even flat per-instance values. */
    static void connectGeometry(Map<PatchShaderType, Transformer> stages, AttributeParameters parameters) {
        Transformer geometry = stages.get(PatchShaderType.GEOMETRY);
        Transformer fragment = stages.get(PatchShaderType.FRAGMENT);
        if (geometry == null || fragment == null) return;
        String suffix = parameters.hasTesselation ? "TES" : "";
        StringBuilder assignments = new StringBuilder();
        if (fragment.containsCall("iris_entityInfoGS")) {
            geometry.injectVariable("flat out ivec3 iris_entityInfoGS;");
            assignments.append("iris_entityInfoGS = iris_entityInfo").append(suffix).append("[0];");
        }
        if (hasInstanceAttributes(parameters) && fragment.containsCall("entityColorGS")) {
            geometry.injectVariable("out vec4 entityColorGS;");
            assignments.append("entityColorGS = entityColor").append(suffix).append("[0];");
        }
        if (assignments.length() != 0) VaryingTransformer.forwardGeometry(geometry, assignments.toString());
    }

    private static GLSLParser.Typeless_declarationContext topLevelDeclarator(Transformer transformer, String name) {
        final GLSLParser.Typeless_declarationContext[] found = new GLSLParser.Typeless_declarationContext[1];
        transformer.mutateTree(root -> {
            for (GLSLParser.External_declarationContext external : root.external_declaration()) {
                final GLSLParser.DeclarationContext declaration = external.declaration();
                if (declaration == null || declaration.init_declarator_list() == null) continue;
                for (GLSLParser.Typeless_declarationContext declarator
                    : ShaderIndex.declarators(declaration.init_declarator_list())) {
                    if (declarator.IDENTIFIER().getText().equals(name)) found[0] = declarator;
                }
            }
        });
        return found[0];
    }

    private static GLSLParser.Init_declarator_listContext declarationList(GLSLParser.Typeless_declarationContext declarator) {
        final ParserRuleContext parent = declarator.getParent();
        return (GLSLParser.Init_declarator_listContext)
            (parent instanceof GLSLParser.Single_declarationContext ? parent.getParent() : parent);
    }

    private static void makePrivateGlobal(Transformer transformer, GLSLParser.Init_declarator_listContext list,
                                          GLSLParser.Typeless_declarationContext variable, String scalar) {
        final GLSLParser.Single_declarationContext first = list.single_declaration();
        if (list.typeless_declaration().isEmpty()) {
            final GLSLParser.Fully_specified_typeContext type = first.fully_specified_type();
            type.children.remove(type.type_qualifier());
            if (variable.initializer() != null) {
                variable.children.remove(variable.EQUAL());
                variable.children.remove(variable.initializer());
            }
            final ParserRuleContext external = list.getParent().getParent();
            transformer.mutateTree(root -> {
                for (GLSLParser.External_declarationContext entry : root.external_declaration()) {
                    if (entry == external) break;
                    if (entry.function_definition() != null) {
                        root.children.remove(external);
                        root.children.add(root.children.indexOf(entry), external);
                        break;
                    }
                }
            });
            return;
        }
        GLSLParser.Typeless_declarationContext removed = variable;
        if (variable == first.typeless_declaration()) {
            removed = list.typeless_declaration(0);
            first.children.set(first.children.indexOf(variable), removed);
            removed.setParent(first);
        }
        final int index = list.children.indexOf(removed);
        list.children.subList(index - 1, index + 1).clear();
        transformer.injectVariable(scalar + " " + variable.IDENTIFIER().getText() + ";");
    }

    private static boolean hasInstanceAttributes(AttributeParameters parameters) {
        return parameters.instancing.hasInstanceMaterial();
    }

    private static void injectUniformIfUndeclared(Transformer transformer, String name, String declaration) {
        if (transformer.containsCall(name) && !transformer.hasVariable(name)) {
            transformer.injectVariable(declaration);
        }
    }

    private static void removeIfDeclared(Transformer transformer, String name) {
        if (transformer.hasVariable(name)) {
            transformer.removeVariable(name);
        }
    }
}
