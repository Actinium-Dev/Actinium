package net.coderbot.iris.pipeline.transform;

import com.gtnewhorizons.angelica.glsm.GlslTransformUtils;
import com.gtnewhorizons.angelica.glsm.ffp.InstancedGlslHelpers;
import com.gtnewhorizons.angelica.glsm.ffp.Instancing;
import com.gtnewhorizons.angelica.glsm.ffp.ProjectedShadowGlsl;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.gl.shader.ShaderType;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters;
import net.coderbot.iris.pipeline.transform.parameter.AttributeParameters.LineMode;
import org.taumc.glsl.Transformer;
import org.taumc.glsl.grammar.GLSLLexer;

import java.util.Map;

/**
 * Implements AttributeShaderTransformer using glsl-transformer AST
 * transformation methods.
 */
class AttributeTransformer {
	public static void transform(Transformer transformer, AttributeParameters parameters, int version) {
		if (parameters.instancing == Instancing.SHARED_CUBE) CoreTransformHelper.checkSharedCubeBindings(transformer);
		if (parameters.instancing == Instancing.PROJECTED_SHADOW) {
			if (parameters.hasGeometry || parameters.hasTesselation) {
				throw new IllegalStateException("Projected shadows require vertex and fragment stages only");
			}
			CoreTransformHelper.checkProjectedShadowBindings(transformer);
		}
		CommonTransformer.transform(transformer, parameters, true, version);

		EntityPatcher.patchEntityId(transformer, parameters);
		if (parameters.type == ShaderType.VERTEX && parameters.instancing == Instancing.TEMPLATE_ATLAS) {
			CoreTransformHelper.checkTemplateAtlasInputs(transformer);
		}
		EntityPatcher.patchOverlayColor(transformer, parameters);

		if (parameters.lineMode != LineMode.NONE) {
			mapLineInputs(transformer, parameters.type == ShaderType.VERTEX);
		}
		transformCore(transformer, parameters);
		if (parameters.lineMode == LineMode.WIDE && parameters.type == ShaderType.VERTEX) {
			widenLines(transformer);
		}
	}

	private static void transformCore(Transformer transformer, AttributeParameters parameters) {
		final boolean instancedVertex = parameters.type == ShaderType.VERTEX && parameters.instancing != Instancing.NONE;
		final boolean cubeVertex = instancedVertex && parameters.instancing.isCube();
		final boolean templateAtlasVertex = instancedVertex && parameters.instancing == Instancing.TEMPLATE_ATLAS;
		final boolean sharedCubeVertex = instancedVertex && parameters.instancing == Instancing.SHARED_CUBE;
		final boolean particleVertex = instancedVertex && parameters.instancing == Instancing.PARTICLE;
		final boolean weatherVertex = instancedVertex && parameters.instancing == Instancing.WEATHER;
		final boolean shadowVertex = instancedVertex && parameters.instancing.isShadow();
		final boolean projectedShadowVertex = instancedVertex && parameters.instancing == Instancing.PROJECTED_SHADOW;
		// Later declarations keep midpoint replacement from removing the transformer's insertion anchor.
		ShaderTransformer.patchMultiTexCoord3(transformer, parameters);
		CoreTransformHelper.injectMatrixUniforms(transformer, instancedVertex ? parameters.instancing : Instancing.NONE);

		if (parameters.type == ShaderType.VERTEX) {
			if (CoreTransformHelper.takeChunkFadeInput(transformer)) {
				transformer.injectVariable("const float mc_chunkFade = -1.0;");
			}
			if (projectedShadowVertex) {
				transformer.injectVariable("bool iris_projectedShadowValid;");
				transformer.appendMain("if (!iris_projectedShadowValid) gl_Position = vec4(2.0, 2.0, 2.0, 1.0);");
			}
			if (particleVertex || weatherVertex || shadowVertex) {
				// The quad layouts have no normal attribute.
				transformer.injectVariable(weatherVertex || shadowVertex
					? "const vec3 iris_Normal = vec3(0.0, 1.0, 0.0);"
					: "const vec3 iris_Normal = vec3(0.0, 0.0, 1.0);");
				transformer.injectVariable("uniform vec4 iris_ColorModulator;");
				transformer.replaceExpression("gl_Color", "(iris_Color * iris_ColorModulator)");
			} else {
				if (parameters.lineMode == LineMode.WIDE) {
					transformer.injectVariable("layout(location = 0) in vec4 iris_LineVertex;");
					transformer.injectVariable("vec4 iris_Vertex;");
				} else {
					transformer.injectVariable("layout(location = 0) in vec4 iris_Vertex;");
				}
				// The cube layout carries its own texture net; the per-instance head replaces the lightmap.
				if (templateAtlasVertex) {
					transformer.injectVariable("layout(location = 2) in vec4 iris_TemplateTexCoord;");
					transformer.injectVariable("vec4 iris_MultiTexCoord0;");
				} else {
					transformer.injectVariable(cubeVertex
						? "vec4 iris_MultiTexCoord0;"
						: "layout(location = 2) in vec4 iris_MultiTexCoord0;");
				}
				transformer.injectVariable(instancedVertex
					? "vec4 iris_MultiTexCoord1;"
					: "layout(location = 3) in vec4 iris_MultiTexCoord1;");
				if (parameters.lineMode == LineMode.WIDE) {
					transformer.injectVariable("layout(location = 4) in vec3 iris_LineDirection;");
					transformer.injectVariable("const vec3 iris_Normal = vec3(0.0, 0.0, 1.0);");
				} else {
					transformer.injectVariable("layout(location = 4) in vec3 iris_Normal;");
				}
				if (instancedVertex) {
					transformer.injectVariable("layout(location = 1) in vec4 iris_Color;");
					transformer.injectVariable("uniform vec4 iris_ColorModulator;");
					transformer.replaceExpression("gl_Color", "(iris_Color * iris_ColorModulator * iris_InstColor)");
				} else if (parameters.inputs.color) {
					transformer.injectVariable("layout(location = 1) in vec4 iris_Color;");
					transformer.rename("gl_Color", "iris_Color");
				} else {
					transformer.injectVariable("uniform vec4 iris_CurrentColor;");
					transformer.rename("gl_Color", "iris_CurrentColor");
				}
			}

			transformer.rename("gl_Vertex", "iris_Vertex");
			transformer.rename("gl_Normal", "iris_Normal");

			transformer.renameFunctionCall("ftransform", "iris_ftransform");
			transformer.injectFunction("vec4 iris_ftransform() { return (iris_ProjectionMatrix * iris_ModelViewMatrix) * iris_Vertex; }");

			// gl_MultiTexCoord1 and gl_MultiTexCoord2 are both lightmap
			if (parameters.inputs.lightmap) {
				transformer.rename("gl_MultiTexCoord2", "gl_MultiTexCoord1");
			}

            Map<String, String> texCoordReplacements = new Object2ObjectOpenHashMap<>();
			if (!parameters.inputs.lightmap) {
				texCoordReplacements.put("gl_MultiTexCoord1", "vec4(240.0, 240.0, 0.0, 1.0)");
				texCoordReplacements.put("gl_MultiTexCoord2", "vec4(240.0, 240.0, 0.0, 1.0)");
			}
			if (!parameters.inputs.texture) {
				texCoordReplacements.put("gl_MultiTexCoord0", "vec4(240.0, 240.0, 0.0, 1.0)");
			}
			texCoordReplacements.forEach(transformer::replaceExpression);

			transformer.rename("gl_MultiTexCoord0", "iris_MultiTexCoord0");
			transformer.rename("gl_MultiTexCoord1", "iris_MultiTexCoord1");
			GlslTransformUtils.replaceUnusedMultiTexCoords(transformer, 4);

			if (!instancedVertex || weatherVertex) {
				patchIntegerEntityInput(transformer);
			}

			if (instancedVertex) {
				if (!particleVertex && !weatherVertex) {
					foldConstantAttribute(transformer, "mc_Entity", "-1.0", "vec2(-1.0, -1.0)", "vec3(-1.0, -1.0, 0.0)", "vec4(-1.0, -1.0, 0.0, 1.0)");
				}

				final StringBuilder init = new StringBuilder(256).append("{ ");
				if (sharedCubeVertex) {
					init.append(InstancedGlslHelpers.sharedCubeLoad("iris_", " "));
				}
				if (particleVertex) {
					// The mesh stores the corner offset in the billboard basis.
					init.append("iris_Vertex = ").append(InstancedGlslHelpers.particlePos("iris_InstCenterHalf", "iris_ParticleOffset")).append(';');
					init.append(" iris_Color = iris_InstColor;");
					init.append(" iris_MultiTexCoord0 = ").append(InstancedGlslHelpers.particleUv("iris_InstUv", "iris_ParticleCorner")).append(';');
					init.append(" iris_MultiTexCoord1 = vec4(iris_InstLightmap, 0.0, 1.0);");
					replaceEntityInput(transformer, "vec4(round(iris_InstParticleIds * 65535.0) - 1.0, 0.0, 1.0)");
					assignMidTexCoord(transformer, init, "vec4((iris_InstUv.x + iris_InstUv.z) * 0.5, (iris_InstUv.y + iris_InstUv.w) * 0.5, 0.0, 1.0)");
				} else if (projectedShadowVertex) {
					init.append(ProjectedShadowGlsl.prologue("iris_", "iris_ShadowCorner",
						"iris_Vertex", "iris_Color", "iris_MultiTexCoord0", "iris_MultiTexCoord1", " "));
					init.append(" iris_InstOverlay = iris_shadowOverlay; iris_InstEntity = iris_shadowEntity;");
					init.append(" iris_projectedShadowValid = iris_shadowValid;");
					assignMidTexCoord(transformer, init, ProjectedShadowGlsl.midUv("iris_"));
				} else if (shadowVertex) {
					init.append("iris_Vertex = ").append(InstancedGlslHelpers.shadowPos("iris_InstShadowOrigin", "iris_InstShadowSpan", "iris_ShadowCorner")).append(';');
					init.append(" iris_Color = iris_InstColor;");
					init.append(" iris_MultiTexCoord0 = ").append(InstancedGlslHelpers.particleUv("iris_InstUv", "iris_ShadowCorner")).append(';');
					init.append(" iris_MultiTexCoord1 = vec4(iris_InstLightmap, 0.0, 1.0);");
					assignMidTexCoord(transformer, init, "vec4((iris_InstUv.xy + iris_InstUv.zw) * 0.5, 0.0, 1.0)");
				} else if (weatherVertex) {
					init.append(InstancedGlslHelpers.weatherPrologue("iris_", "iris_", "iris_WeatherCorner",
						"iris_Vertex", "iris_Color", "iris_MultiTexCoord0", "iris_MultiTexCoord1", " "));
					assignMidTexCoord(transformer, init, "vec4(0.5, 0.5, 0.0, 1.0)");
				} else {
					init.append("iris_ModelViewMatrix = ").append(InstancedGlslHelpers.mat4FromRows("iris_InstRow0", "iris_InstRow1", "iris_InstRow2")).append(';');
					init.append(" iris_NormalMatrix = ").append(InstancedGlslHelpers.mat3FromRows("iris_InstRow0", "iris_InstRow1", "iris_InstRow2")).append(';');
					// The inverse is only rebuilt when the pack reads it, matching the uniform path's upload.
					if (transformer.containsCall("iris_ModelViewMatrixInverse")) {
						init.append(" iris_ModelViewMatrixInverse = inverse(iris_ModelViewMatrix);");
					}
					init.append(" iris_MultiTexCoord1 = vec4(").append(cubeVertex ? "iris_InstLightmapScale.xy" : "iris_InstLightmap").append(", 0.0, 1.0);");
					if (cubeVertex) {
						appendCubeTexCoords(transformer, init);
					} else if (templateAtlasVertex) {
						appendTemplateAtlasTexCoords(transformer, init);
					}
				}
				init.append(" }");
				transformer.prependMain(init.toString());
			}
		}
	}

	private static void mapLineInputs(Transformer transformer, boolean vertex) {
		final var uniforms = transformer.findQualifiers(GLSLLexer.UNIFORM);
		Map.of("modelViewMatrix", "gl_ModelViewMatrix", "modelViewMatrixInverse", "gl_ModelViewMatrixInverse",
			"projectionMatrix", "gl_ProjectionMatrix", "projectionMatrixInverse", "gl_ProjectionMatrixInverse",
			"normalMatrix", "gl_NormalMatrix", "textureMatrix", "gl_TextureMatrix[0]").forEach((name, builtin) -> {
				if (uniforms.containsKey(name)) {
					transformer.removeVariable(name);
					transformer.replaceExpression(name, builtin);
				}
			});
		if (!vertex) return;
		final var inputs = transformer.findQualifiers(GLSLLexer.IN);
		final var attributes = transformer.findQualifiers(GLSLLexer.ATTRIBUTE);
		final String light = transformer.findType("vaUV2") == GLSLLexer.IVEC2
			? "ivec2(gl_MultiTexCoord1.xy)" : "gl_MultiTexCoord1.xy";
		final String overlay = transformer.findType("vaUV1") == GLSLLexer.IVEC2 ? "ivec2(0, 10)" : "vec2(0.0, 10.0)";
		Map.of("vaPosition", "gl_Vertex.xyz", "vaColor", "gl_Color", "vaNormal", "gl_Normal",
			"vaUV0", "gl_MultiTexCoord0.xy", "vaUV1", overlay, "vaUV2", light).forEach((name, builtin) -> {
				if (inputs.containsKey(name) || attributes.containsKey(name)) {
					transformer.removeVariable(name);
					transformer.replaceExpression(name, builtin);
				}
			});
	}

	private static void widenLines(Transformer transformer) {
		transformer.injectVariable("uniform float iris_LineWidth;");
		transformer.injectVariable("uniform vec2 iris_ScreenSize;");
		transformer.rename("main", "irisLineMain");
		transformer.injectAtEnd("""
			void main() {
			    iris_Vertex = iris_LineVertex + vec4(iris_LineDirection, 0.0);
			    gl_Position = vec4(0.0);
			    irisLineMain();
			    vec4 ahead = gl_Position;
			    iris_Vertex = iris_LineVertex;
			    gl_Position = vec4(0.0);
			    irisLineMain();
			    // The numerator of the projected direction avoids dividing by w at the camera plane.
			    vec2 direction = (ahead.xy * gl_Position.w - gl_Position.xy * ahead.w) * iris_ScreenSize;
			    float lengthSquared = dot(direction, direction);
			    if (lengthSquared > 0.0) {
			        vec2 offset = vec2(-direction.y, direction.x) * inversesqrt(lengthSquared);
			        if (offset.x < 0.0) offset = -offset;
			        if ((gl_VertexID & 1) != 0) offset = -offset;
			        gl_Position.xy += offset * iris_LineWidth / iris_ScreenSize * gl_Position.w;
			    }
			}
			""");
	}

	private static void patchIntegerEntityInput(Transformer transformer) {
		final int type = transformer.findType("mc_Entity");
		if (type != GLSLLexer.INT && type != GLSLLexer.IVEC2 && type != GLSLLexer.IVEC3 && type != GLSLLexer.IVEC4) return;
		transformer.injectVariable("layout(location = " + ProgramCreator.MC_ENTITY + ") in vec4 iris_CurrentEntityAttribute;");
		replaceEntityInput(transformer, "iris_CurrentEntityAttribute");
	}

	private static void replaceEntityInput(Transformer transformer, String value) {
		final int type = transformer.findType("mc_Entity");
		if (type == 0) return;
		final String token = switch (type) {
			case GLSLLexer.FLOAT -> "float";
			case GLSLLexer.INT -> "int";
			case GLSLLexer.IVEC2 -> "ivec2";
			case GLSLLexer.IVEC3 -> "ivec3";
			case GLSLLexer.IVEC4 -> "ivec4";
			default -> vecName(type);
		};
		if (token == null) throw new IllegalStateException("Unsupported mc_Entity type token " + type);
		final String component = switch (type) {
			case GLSLLexer.FLOAT, GLSLLexer.INT -> ".x";
			case GLSLLexer.IVEC2 -> ".xy";
			case GLSLLexer.IVEC3 -> ".xyz";
			default -> swizzle(type);
		};
		transformer.replaceExpression("mc_Entity", token + "((" + value + ')' + component + ')');
		transformer.removeVariable("mc_Entity");
	}

	private static void appendTemplateAtlasTexCoords(Transformer transformer, StringBuilder init) {
		init.append(" iris_MultiTexCoord0 = ").append(InstancedGlslHelpers.templateAtlasUv(
			"iris_TemplateTexCoord", "iris_InstAtlasRect")).append(';');
		final int midType = transformer.findType("mc_midTexCoord");
		if (midType == 0) return;
		final String name = vecName(midType);
		if (name == null) throw new IllegalStateException("Unsupported mc_midTexCoord type token " + midType + " for template atlas");
		transformer.removeVariable("mc_midTexCoord");
		transformer.injectVariable("layout(location = " + ProgramCreator.MC_MID_TEX_COORD + ") in vec4 iris_TemplateMidTexCoord;");
		transformer.injectVariable(name + " mc_midTexCoord;");
		init.append(" mc_midTexCoord = (").append(InstancedGlslHelpers.templateAtlasUv(
			"iris_TemplateMidTexCoord", "iris_InstAtlasRect")).append(')').append(swizzle(midType)).append(';');
	}

	private static void appendCubeTexCoords(Transformer transformer, StringBuilder init) {
		init.append(' ').append(InstancedGlslHelpers.cubePrelude("iris_", "iris_CubeMid", "iris_CubeDelta", "iris_Normal", "iris_CubeTex", " "));
		init.append(" iris_MultiTexCoord0 = ").append(InstancedGlslHelpers.cubeUv("iris_CubeTex", "iris_InstLightmapScale", "iris_cubeU.x", "iris_cubeU.y", "iris_cubeV.x", "iris_cubeV.y")).append(';');

		final int tangentType = transformer.findType("at_tangent");
		if (tangentType != 0) {
			final String name = vecName(tangentType);
			if (name == null || tangentType == GLSLLexer.VEC2) {
				throw new IllegalStateException("Unsupported at_tangent type token " + tangentType + " for the cube instanced variant");
			}
			transformer.removeVariable("at_tangent");
			transformer.injectVariable("layout(location = " + ProgramCreator.AT_TANGENT + ") in vec4 iris_CubeTangent;");
			transformer.injectVariable(name + " at_tangent;");
			init.append(" at_tangent = (iris_CubeTangent * (1.0 - 2.0 * iris_cubeMirror))").append(swizzle(tangentType)).append(';');
		}

		assignMidTexCoord(transformer, init, InstancedGlslHelpers.cubeUv("iris_CubeTex", "iris_InstLightmapScale", "iris_cubeMidU.x", "iris_cubeMidU.y", "iris_CubeMid.z", "iris_CubeMid.w"));
	}

	private static void assignMidTexCoord(Transformer transformer, StringBuilder init, String midExpression) {
		final int midType = transformer.findType("mc_midTexCoord");
		if (midType == 0) {
			return;
		}
		final String name = vecName(midType);
		if (name == null) {
			throw new IllegalStateException("Unsupported mc_midTexCoord type token " + midType + " for the instanced variant");
		}
		transformer.removeVariable("mc_midTexCoord");
		transformer.injectVariable(name + " mc_midTexCoord;");
		init.append(" mc_midTexCoord = (").append(midExpression).append(')').append(swizzle(midType)).append(';');
	}

	private static String vecName(int type) {
		return switch (type) {
			case GLSLLexer.VEC2 -> "vec2";
			case GLSLLexer.VEC3 -> "vec3";
			case GLSLLexer.VEC4 -> "vec4";
			default -> null;
		};
	}

	private static String swizzle(int type) {
		return switch (type) {
			case GLSLLexer.VEC2 -> ".xy";
			case GLSLLexer.VEC3 -> ".xyz";
			default -> "";
		};
	}

	private static void foldConstantAttribute(Transformer transformer, String name, String floatVal, String vec2Val, String vec3Val, String vec4Val) {
		final int type = transformer.findType(name);
		if (type == 0) {
			return;
		}
		final String replacement = switch (type) {
			case GLSLLexer.FLOAT -> floatVal;
			case GLSLLexer.VEC2 -> vec2Val;
			case GLSLLexer.VEC3 -> vec3Val;
			case GLSLLexer.VEC4 -> vec4Val;
			default -> throw new IllegalStateException("Unsupported " + name + " type token " + type + " for instanced variant");
		};
		transformer.removeVariable(name);
		transformer.replaceExpression(name, replacement);
	}
}
