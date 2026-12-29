package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.RenderSystem;
import com.gtnewhorizons.angelica.glsm.ffp.ClipDistanceGlsl;
import com.gtnewhorizons.angelica.glsm.shader.ShaderIndex;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import net.coderbot.iris.pipeline.transform.parameter.Parameters;
import org.taumc.glsl.ShaderParser;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLParser;

public class CommonTransformer {

	// The same entity program can be bound with or without alpha testing between draws.
	private static final String RUNTIME_ALPHA_DISCARD =
		"if (iris_currentAlphaTest != -1.0 && iris_FragData0.a <= iris_currentAlphaTest) discard;";
	private static final String RUNTIME_ALPHA_TOKENS = RUNTIME_ALPHA_DISCARD.replace(" ", "");

	/** Recognizes the injected statement without matching a pack's own alpha comparisons. */
	public static boolean isRuntimeAlphaDiscard(GLSLParser.Selection_statementContext statement) {
		var body = statement.selection_rest_statement().statement(0).simple_statement();
		return body != null && body.jump_statement() != null && RUNTIME_ALPHA_TOKENS.equals(statement.getText());
	}

	public static void transform(Transformer root, Parameters parameters, boolean core, int glslVersion) {
		root.rename("gl_FogFragCoord", "iris_FogFragCoord");
		if (parameters.type == ShaderType.VERTEX) {
			root.injectVariable("out float iris_FogFragCoord;");
			root.prependMain("iris_FogFragCoord = 0.0f;");
		} else if (parameters.type == ShaderType.FRAGMENT) {
			root.injectVariable("in float iris_FogFragCoord;");
		}

		if (parameters.type == ShaderType.VERTEX) {
			root.injectVariable("out vec4 iris_FrontColor;");
			root.rename("gl_FrontColor", "iris_FrontColor");
			// Composite quads have no vertex color attribute.
			if (parameters.patch == Patch.COMPOSITE) {
				root.rename("gl_Color", "iris_FrontColor");
			}
			root.prependMain("iris_FrontColor = vec4(1.0);");
		} else if (parameters.type == ShaderType.FRAGMENT) {
			root.injectVariable("in vec4 iris_FrontColor;");
			root.rename("gl_Color", "iris_FrontColor");
		}

		if (parameters.type == ShaderType.FRAGMENT) {
			if (root.containsCall("gl_FragColor")) {
				root.replaceExpression("gl_FragColor", "gl_FragData[0]");
			}

			if (core) {
                IntSet found = new IntOpenHashSet();
				root.renameArray("gl_FragData", "iris_FragData", found);

                for (var iterator = found.iterator(); iterator.hasNext(); ) {
                    int i = iterator.nextInt();
					root.injectVariable("layout (location = " + i + ") out vec4 iris_FragData" + i + ";");
				}

				if (found.contains(0) && parameters.patch != Patch.COMPOSITE && parameters.patch != Patch.COMPUTE) {
					root.injectVariable("uniform float iris_currentAlphaTest;");
					root.appendMain(RUNTIME_ALPHA_DISCARD);
				}
			}
		}

		if (root.containsCall("texture") && root.hasVariable("texture")) {
			root.rename("texture", "gtexture");
		}

		final String legacyTexture = "actinium_renamed_texture";
		final boolean[] renameTexture = {root.hasVariable(legacyTexture)};
		final boolean[] renameGcolor = {root.containsCall("gcolor") && root.hasVariable("gcolor")};
		root.mutateTree(tree -> {
			final var target = findGlobalSampler(tree, "gtexture");
			final var texture = findGlobalSampler(tree, legacyTexture);
			final var color = findGlobalSampler(tree, "gcolor");
			renameTexture[0] &= texture != null;
			renameGcolor[0] &= color != null;
			if (hasLocalDeclaration(tree, "gtexture") || hasLocalDeclaration(tree, legacyTexture)
				|| hasLocalDeclaration(tree, "gcolor")) {
				renameTexture[0] = false;
				renameGcolor[0] = false;
				return;
			}
			if (target != null) {
				if (texture != null) renameTexture[0] &= removeMatchingSampler(tree, legacyTexture, target);
				if (color != null) renameGcolor[0] &= removeMatchingSampler(tree, "gcolor", target);
			} else if (renameTexture[0] && renameGcolor[0]) {
				if (texture.type().equals(color.type())) {
					GlslAstHelpers.removeGlobalDeclarator(texture.external(), texture.list(), texture.variable());
				} else {
					renameTexture[0] = false;
					renameGcolor[0] = false;
				}
			}
		});
		if (renameTexture[0]) root.rename(legacyTexture, "gtexture");
		if (renameGcolor[0]) root.rename("gcolor", "gtexture");

		root.rename("gl_Fog", "iris_Fog");
		root.injectVariable("uniform float iris_FogDensity;");
		root.injectVariable("uniform float iris_FogStart;");
		root.injectVariable("uniform float iris_FogEnd;");
		root.injectVariable("uniform vec4 iris_FogColor;");
		root.injectFunction("struct iris_FogParameters {vec4 color;float density;float start;float end;float scale;};");
		root.injectFunction("iris_FogParameters iris_Fog = iris_FogParameters(iris_FogColor, iris_FogDensity, iris_FogStart, iris_FogEnd, 1.0f / (iris_FogEnd - iris_FogStart));");

		root.renameFunctionCall(GlslTransformUtils.TEXTURE_RENAMES);
		root.renameAndWrapShadow("shadow2D", "texture");
		root.renameAndWrapShadow("shadow2DLod", "textureLod");
		AdaptiveShadowBoundsTransformer.transform(root, parameters.type);

		if (parameters instanceof AttributeParameters attributes) {
			injectClipDistances(root, attributes);
		}
	}

	private static boolean removeMatchingSampler(GLSLParser.Translation_unitContext tree, String name, GlobalSampler retained) {
		if (retained == null) return false;
		final var alias = findGlobalSampler(tree, name);
		if (alias != null && retained.type().equals(alias.type())) {
			GlslAstHelpers.removeGlobalDeclarator(alias.external(), alias.list(), alias.variable());
			return true;
		}
		return false;
	}

	private static boolean hasLocalDeclaration(GLSLParser.Translation_unitContext tree, String name) {
		for (var declaration : GlslAstHelpers.collectAll(tree, GLSLParser.Init_declarator_listContext.class)) {
			final var external = GlslAstHelpers.enclosingOfType(declaration, GLSLParser.External_declarationContext.class);
			if (external != null && external.declaration() != null
				&& external.declaration().init_declarator_list() == declaration) continue;
			for (var variable : ShaderIndex.declarators(declaration)) {
				if (name.equals(variable.IDENTIFIER().getText())) return true;
			}
		}
		for (var function : GlslAstHelpers.collectAll(tree, GLSLParser.Function_prototypeContext.class)) {
			final var parameters = function.function_parameters();
			if (parameters == null) continue;
			for (var parameter : parameters.parameter_declaration()) {
				final var declarator = parameter.parameter_declarator();
				if (declarator != null && declarator.IDENTIFIER() != null
					&& name.equals(declarator.IDENTIFIER().getText())) return true;
			}
		}
		return false;
	}

	private static GlobalSampler findGlobalSampler(GLSLParser.Translation_unitContext tree, String name) {
		for (var external : tree.external_declaration()) {
			final var declaration = external.declaration();
			if (declaration == null || declaration.init_declarator_list() == null) continue;
			final var list = declaration.init_declarator_list();
			final var type = list.single_declaration().fully_specified_type();
			if (!ShaderIndex.hasStorageQualifier(type.type_qualifier(), "uniform")) continue;
			final String typeName = type.type_specifier().getText();
			if (!typeName.startsWith("sampler") && !typeName.startsWith("isampler") && !typeName.startsWith("usampler")) continue;
			if (type.type_specifier().array_specifier() != null) continue;
			for (var variable : ShaderIndex.declarators(list)) {
				if (variable.array_specifier() == null && name.equals(variable.IDENTIFIER().getText())) {
					return new GlobalSampler(external, list, variable, typeName);
				}
			}
		}
		return null;
	}

	private record GlobalSampler(GLSLParser.External_declarationContext external,
	                             GLSLParser.Init_declarator_listContext list,
	                             GLSLParser.Typeless_declarationContext variable, String type) {}

	private static final String EMULATED_VERTEX_CLIP = buildEmulatedVertexClip();

	private static String buildEmulatedVertexClip() {
		String[] distances = new String[8];
		for (int plane = 0; plane < distances.length; plane++) {
			distances[plane] = "dot(actinium_ClipPlane[" + plane + "], _cp_ep)";
		}
		StringBuilder clip = new StringBuilder("{ vec4 _cp_ep = iris_ModelViewMatrix * iris_Vertex; ");
		ClipDistanceGlsl.appendVsAssign(clip, distances);
		return clip.append('}').toString();
	}

	private static void injectClipDistances(Transformer root, AttributeParameters parameters) {
		if (RenderSystem.hasClipCullDistance()) {
			if (parameters.type == ShaderType.VERTEX && !parameters.hasGeometry && !parameters.hasTesselation) {
				injectNativeClipPlanes(root, RenderSystem.requiresClipDistanceMask());
			}
			return;
		}
		if (!parameters.clipDiscard || parameters.hasGeometry || parameters.hasTesselation) return;
		if (parameters.type == ShaderType.VERTEX) {
			root.injectVariable("uniform vec4 actinium_ClipPlane[8];");
			root.injectVariable(ClipDistanceGlsl.VS_OUT_DIST0);
			root.injectVariable(ClipDistanceGlsl.VS_OUT_DIST1);
			root.prependMain(EMULATED_VERTEX_CLIP);
		} else if (parameters.type == ShaderType.FRAGMENT) {
			root.injectVariable(ClipDistanceGlsl.FS_IN_DIST0);
			root.injectVariable(ClipDistanceGlsl.FS_IN_DIST1);
			root.prependMain(ClipDistanceGlsl.FS_DISCARD);
		}
	}

	static void injectNativeClipPlanes(Transformer root, boolean requiresMask) {
		root.injectVariable("uniform vec4 actinium_ClipPlane[8];");
		if (requiresMask) {
			root.injectVariable("uniform int actinium_ClipPlaneMask;");
			// Disabled distances must stay neutral even on an early return from main.
			StringBuilder defaults = new StringBuilder("{ ");
			StringBuilder clip = new StringBuilder("{ if (actinium_ClipPlaneMask != 0) { vec4 _cp_ep = iris_ModelViewMatrix * iris_Vertex; ");
			for (int plane = 0; plane < 8; plane++) {
				defaults.append("gl_ClipDistance[").append(plane).append("] = 0.0; ");
				clip.append("if ((actinium_ClipPlaneMask & ").append(1 << plane).append(") != 0) ")
					.append("gl_ClipDistance[").append(plane).append("] = dot(actinium_ClipPlane[").append(plane).append("], _cp_ep); ");
			}
			final String applyPlanes = clip.append("} }").toString();
			root.prependMain(defaults.append('}').toString());
			root.mutateTree(tree -> {
				for (var function : GlslAstHelpers.collectAll(tree, GLSLParser.Function_definitionContext.class)) {
					if (!"main".equals(function.function_prototype().IDENTIFIER().getText())) continue;
					for (var jump : GlslAstHelpers.collectAll(function, GLSLParser.Jump_statementContext.class)) {
						if (jump.RETURN() == null) continue;
						var statement = jump.getParent().getParent();
						final String replacement = "{ " + applyPlanes + " return; }";
						if (statement instanceof GLSLParser.Statement_no_new_scopeContext) {
							GlslAstHelpers.replaceNode(statement, ShaderParser.parseSnippet(replacement, GLSLParser::statement_no_new_scope));
						} else {
							GlslAstHelpers.replaceNode(statement, ShaderParser.parseSnippet(replacement, GLSLParser::statement));
						}
					}
				}
			});
			root.appendMain(applyPlanes);
			return;
		}
		root.injectVariable("uniform bool actinium_ClipPlanesEnabled;");
		root.appendMain(
			"{ if (actinium_ClipPlanesEnabled) { vec4 _cp_ep = iris_ModelViewMatrix * iris_Vertex; "
			+ "gl_ClipDistance[0] = dot(actinium_ClipPlane[0], _cp_ep); "
			+ "gl_ClipDistance[1] = dot(actinium_ClipPlane[1], _cp_ep); "
			+ "gl_ClipDistance[2] = dot(actinium_ClipPlane[2], _cp_ep); "
			+ "gl_ClipDistance[3] = dot(actinium_ClipPlane[3], _cp_ep); "
			+ "gl_ClipDistance[4] = dot(actinium_ClipPlane[4], _cp_ep); "
			+ "gl_ClipDistance[5] = dot(actinium_ClipPlane[5], _cp_ep); "
			+ "gl_ClipDistance[6] = dot(actinium_ClipPlane[6], _cp_ep); "
			+ "gl_ClipDistance[7] = dot(actinium_ClipPlane[7], _cp_ep); } }"
		);
	}
}
